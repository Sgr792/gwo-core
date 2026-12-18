package com.sgr792.gwo.client.render.warmup;

import com.sgr792.gwo.GwoMod;
import com.sgr792.gwo.client.GltfModelCache;
import com.sgr792.gwo.client.animation.GunAnimationSetCache;
import com.sgr792.gwo.client.arm.IndependentArmHandlerModel;
import com.sgr792.gwo.client.render.GwoRenderPass;
import com.sgr792.gwo.client.render.fx.muzzleFlash.MuzzleFlashRenderer;
import com.sgr792.gwo.client.render.fx.bulletshell.BulletShellDisplay;
import com.sgr792.gwo.client.render.fx.bulletshell.BulletShellModel;
import com.sgr792.gwo.client.render.gpu.BufferedGltfModelRenderer;
import com.sgr792.gwo.client.render.gpu.GwoShaders;
import com.sgr792.gwo.client.render.gpu.GltfRenderMaterial;
import com.sgr792.gwo.client.runtime.ClientModuleTreeCache;
import com.sgr792.gwo.compat.IrisCompat;
import com.sgr792.gwo.config.GwoClientConfig;
import com.sgr792.gwo.content.AmmoContentRegistry;
import com.sgr792.gwo.content.AmmoDefinition;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.item.GunData;
import com.sgr792.gwo.modular.GunAmmoResolver;
import com.sgr792.gwo.modular.ModuleTree;
import com.mojang.logging.LogUtils;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import net.minecraft.util.Util;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;
import com.sgr792.gwo.mixin.TextureManagerAccessor;
import net.minecraft.client.renderer.texture.TextureContents;
import net.minecraft.client.renderer.texture.TextureProvider2d;

public final class GwoRenderWarmup {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final long DEFAULT_FRAME_BUDGET_NANOS = 2_000_000L;
    private static final Identifier WHITE_TEXTURE = Identifier.withDefaultNamespace("textures/misc/white.png");
    private static final RenderWarmupQueue QUEUE = new RenderWarmupQueue();
    private static final WarmupRequestCache<String> HOTBAR_KEYS = new WarmupRequestCache<>(16);
    private static final WarmupRequestCache<Residency> REQUESTS = new WarmupRequestCache<>(16);
    private static final Set<String> WARNED_FAILURES = new LinkedHashSet<>();
    private static final Map<String, Residency> RESIDENCIES = new LinkedHashMap<>(16, 0.75F, true);
    private static final Map<Identifier, TexturePreload> TEXTURE_PRELOADS = new LinkedHashMap<>();
    private static final WarmupMemoryBudget MEMORY = new WarmupMemoryBudget();
    private static final Set<Identifier> MEASURED_TEXTURES = new LinkedHashSet<>();
    private static Residency enqueueResidency;
    private static String currentKey = "";
    private static String targetKey = "";
    private static String enqueuePrefix = "";
    private static RenderWarmupQueue.Priority requestPriority = RenderWarmupQueue.Priority.NORMAL;
    private static int delayTicks;
    private static long accessSequence;
    private static long textureGeneration;

    private GwoRenderWarmup() {
    }

    public static void requestCurrentGun(ItemStack stack) {
        if (!renderWarmupEnabled() || !GwoClientConfig.WARMUP_CURRENT_GUN.get()) return;
        selectCurrent(requestStack(stack, RenderWarmupQueue.Priority.CRITICAL, true));
    }

    private static void selectCurrent(String key) {
        currentKey = key;
        if (currentKey.equals(targetKey)) targetKey = "";
    }

    /**
     * Keeps first-person rendering off the synchronous model/upload path. A newly encountered
     * weapon may be absent for a few frames while its background decode and budgeted GPU upload
     * finish, but selecting it can no longer stall one render frame on the complete GLB pipeline.
     */
    public static boolean allowFirstPersonRender(ItemStack stack) {
        if (!renderWarmupEnabled() || !GwoClientConfig.WARMUP_CURRENT_GUN.get()) return true;
        String key = requestStack(stack, RenderWarmupQueue.Priority.CRITICAL, true);
        if (key.isBlank()) return true;
        currentKey = key;
        Residency residency = RESIDENCIES.get(key);
        return residency != null && residency.ready;
    }

    /**
     * Prevents the HUD from permanently caching a partially prepared MODIFY_SCREEN scene.
     * This barrier is deliberately narrower than first-person readiness: it waits only for the
     * receiver, installed modules, their textures/materials, and their modify-screen draw paths.
     */
    public static boolean allowHudIconRender(ItemStack stack) {
        if (!renderWarmupEnabled()) return true;
        String key = requestStack(stack, RenderWarmupQueue.Priority.CRITICAL, true);
        if (key.isBlank()) return true;
        Residency residency = RESIDENCIES.get(key);
        return residency != null && residency.modifyScreenReady;
    }

    public static void requestTarget(ItemStack stack) {
        if (!renderWarmupEnabled()) return;
        targetKey = requestStack(stack, RenderWarmupQueue.Priority.CRITICAL, true);
    }

    public static void clearTarget() {
        targetKey = "";
    }

    public static void requestHotbar(LocalPlayer player) {
        if (!renderWarmupEnabled() || player == null) return;
        Inventory inventory = player.getInventory();
        int selected = inventory.getSelectedSlot();
        Set<String> hotbarKeys = new LinkedHashSet<>();
        int settings = requestSettings();
        ItemStack selectedStack = inventory.getItem(selected);
        String selectedKey = requestStack(selectedStack, RenderWarmupQueue.Priority.CRITICAL, true, settings);
        if (!selectedKey.isBlank()) hotbarKeys.add(selectedKey);
        Residency selectedResidency = RESIDENCIES.get(selectedKey);
        boolean currentReady = selectedKey.isBlank() || (selectedResidency != null && selectedResidency.ready);
        boolean mayAdmit = GwoClientConfig.WARMUP_HOTBAR_GUNS.get() && currentReady;
        if (mayAdmit) {
            for (Residency residency : RESIDENCIES.values()) {
                if (residency.loads.pending() > 0 && !residency.key.equals(selectedKey)
                        && !residency.key.equals(targetKey)) {
                    mayAdmit = false;
                    break;
                }
            }
        }
        for (int distance = 1; distance <= 4; distance++) {
            for (int offset = distance; offset >= -distance; offset -= 2 * distance) {
                ItemStack stack = inventory.getItem(Math.floorMod(selected + offset, 9));
                RenderWarmupQueue.Priority priority = distance == 1
                        ? RenderWarmupQueue.Priority.NORMAL : RenderWarmupQueue.Priority.LOW;
                if (visitHotbarSlot(stack, settings, priority, hotbarKeys, mayAdmit)) mayAdmit = false;
            }
        }
        trimResidencies(hotbarKeys);
        if (GwoClientConfig.WARMUP_CURRENT_GUN.get()) {
            ItemStack held = player.getMainHandItem();
            if (held == selectedStack) selectCurrent(selectedKey);
            else requestCurrentGun(held);
        }
    }

    /** Return true only when this slot consumed the single predictive admission for this tick. */
    private static boolean visitHotbarSlot(ItemStack stack, int settings, RenderWarmupQueue.Priority priority,
                                           Set<String> keys, boolean mayAdmit) {
        if (stack == null || stack.isEmpty()) return false;
        Identifier contentId = GunData.contentId(stack);
        GunDefinition definition = contentId == null ? null
                : com.sgr792.gwo.content.WeaponContentRegistry.get(contentId);
        if (definition == null || definition.gltfModel() == null) return false;
        CustomData data = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY);
        Residency resident = REQUESTS.get(data, definition, settings);
        if (resident != null) {
            keys.add(resident.key);
            touch(resident, priority, false);
            return false;
        }
        String key = HOTBAR_KEYS.get(data, definition, settings);
        if (key == null) {
            key = warmupKey(contentId, ClientModuleTreeCache.get(stack), settings);
            HOTBAR_KEYS.put(data, definition, settings, key);
        }
        if (key.isBlank()) return false;
        keys.add(key);
        boolean missing = !RESIDENCIES.containsKey(key);
        if (missing && !mayAdmit) return false;
        requestStack(stack, priority, false, settings);
        return missing;
    }

    private static String requestStack(ItemStack stack, RenderWarmupQueue.Priority priority, boolean pinned) {
        if (stack == null || stack.isEmpty()) return "";
        return requestStack(stack, priority, pinned, requestSettings());
    }

    private static String requestStack(ItemStack stack, RenderWarmupQueue.Priority priority, boolean pinned, int settings) {
        if (stack == null || stack.isEmpty()) return "";
        Identifier contentId = GunData.contentId(stack);
        GunDefinition definition = contentId == null ? null : com.sgr792.gwo.content.WeaponContentRegistry.get(contentId);
        if (definition == null || definition.gltfModel() == null) return "";
        CustomData data = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY);
        Residency cached = REQUESTS.get(data, definition, settings);
        if (cached != null) {
            touch(cached, priority, pinned);
            return cached.key;
        }
        ClientModuleTreeCache.Snapshot snapshot = ClientModuleTreeCache.get(stack);
        String key = HOTBAR_KEYS.get(data, definition, settings);
        if (key == null) key = warmupKey(contentId, snapshot, settings);
        Residency existing = RESIDENCIES.get(key);
        if (existing != null && existing.definition != definition) {
            QUEUE.cancelPrefix(existing.prefix);
            REQUESTS.invalidate(existing);
            RESIDENCIES.remove(key);
            existing = null;
        }
        if (existing != null) {
            touch(existing, priority, pinned);
            REQUESTS.put(data, definition, settings, existing);
            return key;
        }
        // The caches outlive these request records. A logical eviction does not free their
        // textures or geometry, and must never create fictitious headroom for another gun.
        if (!pinned && !admitPredictiveResources()) return "";
        boolean queueWasIdle = QUEUE.pending() == 0;
        String prefix = "weapon." + Integer.toUnsignedString(key.hashCode(), 16) + "." + (accessSequence + 1) + ".";
        Residency residency = new Residency(key, contentId, definition, prefix, ++accessSequence, pinned, priority, stack.copy());
        RESIDENCIES.put(key, residency);
        REQUESTS.put(data, definition, settings, residency);
        if (queueWasIdle) delayTicks = startDelayTicks();
        buildQueue(stack.copy(), definition, snapshot, residency, prefix, priority);
        updateReadiness(residency);
        return key;
    }

    private static void touch(Residency existing, RenderWarmupQueue.Priority priority, boolean pinned) {
        existing.lastAccess = ++accessSequence;
        existing.pinned |= pinned;
        // All tasks are enqueued at no lower urgency than requestedPriority. Retry keeps it.
        // Repeated readiness checks therefore never need another queue scan.
        if (priority.ordinal() < existing.requestedPriority.ordinal()) {
            QUEUE.promotePrefix(existing.prefix, priority);
            existing.requestedPriority = priority;
        }
    }

    private static int requestSettings() {
        return (IrisCompat.isShaderPackInUse() ? 1 : 0)
                | (GwoClientConfig.WARMUP_OPTIONAL_ATTACHMENTS.get() ? 2 : 0)
                | (GwoClientConfig.WARMUP_SOUNDS.get() ? 4 : 0)
                | (GwoClientConfig.WARMUP_FX.get() ? 8 : 0);
    }

    static Set<String> protectedResidencyKeys(String current, String target) {
        Set<String> keys = new LinkedHashSet<>(2);
        if (current != null && !current.isBlank()) keys.add(current);
        if (target != null && !target.isBlank()) keys.add(target);
        return keys;
    }

    public static void tick() {
        if (!renderWarmupEnabled()) {
            clear();
            return;
        }
        if (QUEUE.pending() <= 0) return;
        if (delayTicks > 0) {
            delayTicks--;
            return;
        }
        // Uploads and precompilation now use explicit passes, never the window framebuffer.
        QUEUE.tick(frameBudgetNanos());
        RESIDENCIES.values().forEach(GwoRenderWarmup::updateReadiness);
    }

    public static void clear() {
        textureGeneration++;
        currentKey = "";
        targetKey = "";
        enqueuePrefix = "";
        delayTicks = 0;
        QUEUE.clear();
        RESIDENCIES.clear();
        REQUESTS.clear();
        HOTBAR_KEYS.clear();
        TEXTURE_PRELOADS.clear();
        enqueueResidency = null;
        WARNED_FAILURES.clear();
    }

    /** Call at the actual resource reload boundary, after global render caches are invalidated. */
    public static void resourceReloaded() {
        clear();
        MEMORY.clear();
        MEASURED_TEXTURES.clear();
    }

    public static LoadStatus currentStatus() {
        Residency current = RESIDENCIES.get(currentKey);
        return current == null ? new LoadStatus("", null, WarmupLoadTracker.Phase.READY,
                true, true, 0, 0, 0, List.of()) : status(current);
    }

    public static List<LoadStatus> statuses() { return RESIDENCIES.values().stream().map(GwoRenderWarmup::status).toList(); }

    public static int retryCurrent() {
        Residency current = RESIDENCIES.get(currentKey);
        return current == null ? 0 : retry(List.of(current));
    }

    public static int retryFailed() {
        return retry(RESIDENCIES.values().stream()
                .filter(value -> value.loads.snapshot().failures().stream().anyMatch(WarmupLoadTracker.Failure::terminal))
                .toList());
    }

    private static int retry(List<Residency> retries) {
        if (retries.isEmpty()) return 0;
        GltfModelCache.retryFailed();
        GunAnimationSetCache.retryFailed();
        for (Residency old : retries) {
            QUEUE.cancelPrefix(old.prefix);
            RESIDENCIES.remove(old.key);
            REQUESTS.invalidate(old);
            requestStack(old.stack, old.requestedPriority, true);
        }
        return retries.size();
    }

    private static LoadStatus status(Residency residency) {
        WarmupLoadTracker.Snapshot state = residency.loads.snapshot();
        return new LoadStatus(residency.key, residency.gun, state.phase(), state.firstPersonReady(),
                state.hudReady(), state.completed(), state.pending(), state.total(), state.failures());
    }

    private static void updateReadiness(Residency residency) {
        var state = residency.loads;
        residency.ready = state.firstPersonReady();
        residency.modifyScreenReady = state.hudReady();
    }

    public static MemoryBudget memoryBudget() {
        var geometry = GltfModelCache.geometryMemory();
        return new MemoryBudget(geometry.estimatedBytes() + MEMORY.textureBytes(), residencyBudgetBytes(),
                geometry.cpuNumericBytes(), geometry.gpuEstimateBytes(), MEMORY.textureBytes(),
                geometry.models(), MEMORY.textures(), geometry.nativeUnknownModels(),
                (int) TEXTURE_PRELOADS.keySet().stream().filter(id -> !MEASURED_TEXTURES.contains(id)).count());
    }

    public record LoadStatus(String key, Identifier gun, WarmupLoadTracker.Phase state,
                             boolean firstPersonReady, boolean hudReady, int completed, int pending,
                             int total, List<WarmupLoadTracker.Failure> failures) {}
    /** Soft admission estimate; deliberately does not claim total Java heap or actual VRAM. */
    public record MemoryBudget(long estimatedRetainedBytes, long budgetBytes, long geometryCpuNumericBytes,
                               long geometryGpuEstimateBytes, long textureRgbaEstimateBytes, int models,
                               int textures, int nativeUnknownModels, int unknownTextures) {}

    public static List<String> debugLines() {
        java.util.ArrayList<String> lines = new java.util.ArrayList<>();
        lines.add("warmup.gun: " + (currentKey.isBlank() ? "none" : currentKey));
        lines.add("warmup.config: enabled=" + renderWarmupEnabled()
                + " current=" + GwoClientConfig.WARMUP_CURRENT_GUN.get()
                + " hotbar=" + GwoClientConfig.WARMUP_HOTBAR_GUNS.get()
                + " optional=" + GwoClientConfig.WARMUP_OPTIONAL_ATTACHMENTS.get()
                + " sounds=" + GwoClientConfig.WARMUP_SOUNDS.get()
                + " fx=" + GwoClientConfig.WARMUP_FX.get());
        lines.add(String.format(java.util.Locale.ROOT, "warmup.timing: delay=%d budget=%.3f ms",
                delayTicks, frameBudgetNanos() / 1_000_000.0D));
        lines.add("warmup.residency: ready=" + RESIDENCIES.values().stream().filter(value -> value.ready).count()
                + "/" + RESIDENCIES.size() + " retained-estimate=" + projectedResidentBytes() / (1024L * 1024L)
                + "/" + GwoClientConfig.WARMUP_CACHE_BUDGET_MB.get() + " MiB");
        for (LoadStatus status : statuses()) {
            lines.add("warmup.state: " + status.gun() + "=" + status.state());
            status.failures().forEach(failure -> lines.add("warmup.resource: " + failure.task() + " "
                    + (failure.required() ? "required" : "optional") + " attempts=" + failure.attempts()
                    + " retry=" + failure.retryInMillis() + "ms " + failure.reason()));
        }
        lines.addAll(QUEUE.debugLines());
        return lines;
    }

    private static void buildQueue(ItemStack stack, GunDefinition definition,
                                   ClientModuleTreeCache.Snapshot snapshot, Residency residency, String prefix,
                                   RenderWarmupQueue.Priority priority) {
        enqueuePrefix = prefix;
        enqueueResidency = residency;
        requestPriority = priority;
        prepareModels(definition, snapshot);
        enqueueModifyScreenRequirement(residency, RenderWarmupQueue.Priority.CRITICAL, "shader.core",
                timed(GwoRenderWarmup::warmupShaders));
        if (GwoClientConfig.WARMUP_FX.get()) {
            enqueue(RenderWarmupQueue.Priority.NORMAL, "shader.fx", timed(GwoRenderWarmup::warmupFxShaders));
            var muzzle = definition.muzzleEffect();
            if (muzzle != null && muzzle.enabled()) {
                enqueue(RenderWarmupQueue.Priority.NORMAL, "muzzle.render_types",
                        timed(() -> MuzzleFlashRenderer.prepareRenderTypes(muzzle.visual())));
            }
        }
        for (Identifier texture : collectCurrentTextures(definition, snapshot)) {
            boolean required = requiredTexture(texture, definition, snapshot);
            enqueueTracked(RenderWarmupQueue.Priority.CRITICAL, "texture." + texture,
                    timedReady(() -> warmupTexture(texture)), required, required);
        }
        if (GwoClientConfig.WARMUP_FX.get()) {
            for (Identifier texture : collectFxTextures(definition)) {
                enqueue(RenderWarmupQueue.Priority.NORMAL, "texture.fx." + texture,
                        timedReady(() -> warmupTexture(texture)));
            }
        }
        if (GwoClientConfig.WARMUP_OPTIONAL_ATTACHMENTS.get()) {
            for (Identifier texture : collectOptionalTextures(definition, snapshot)) {
                enqueue(RenderWarmupQueue.Priority.LOW, "texture.optional." + texture,
                        timedReady(() -> warmupTexture(texture)));
            }
        }
        enqueueModifyScreenRequirement(residency, RenderWarmupQueue.Priority.CRITICAL, "model.gun",
                timedReady(() -> warmupGunModel(definition)));
        if (!definition.animationSources().isEmpty()) {
            enqueue(RenderWarmupQueue.Priority.CRITICAL, "model.animations",
                    timedReady(() -> warmupGunAnimations(definition)));
        }
        if (definition.armSettings().enabled() && definition.armSettings().model() != null) {
            enqueue(RenderWarmupQueue.Priority.NORMAL, "model.arms", timedReady(() -> warmupArmModel(definition)));
        }
        if (GwoClientConfig.WARMUP_FX.get()) {
            Identifier ammoId = GunAmmoResolver.selectedAmmo(stack, definition);
            enqueueAmmoFx(definition, ammoId, ammoId == null ? null : AmmoContentRegistry.get(ammoId));
        }
        for (ModuleTree.Unit unit : snapshot.units()) {
            GunDefinition.ModuleDefinition module = definition.moduleTree().modules().get(unit.moduleId());
            if (module != null && module.model() != null) {
                enqueueModifyScreenRequirement(residency, RenderWarmupQueue.Priority.CRITICAL,
                        "model.module." + module.id(),
                        timedReady(() -> warmupModuleModel(module)));
            }
        }
        if (GwoClientConfig.WARMUP_OPTIONAL_ATTACHMENTS.get()) {
            for (GunDefinition.ModuleDefinition module : optionalModules(definition, snapshot)) {
                if (module.model() != null) {
                    enqueue(RenderWarmupQueue.Priority.LOW, "model.optional." + module.id(),
                            timedReady(() -> warmupModuleModel(module)));
                }
            }
        }
        if (GwoClientConfig.WARMUP_SOUNDS.get()) {
            for (Identifier sound : collectSounds(definition)) {
                enqueue(RenderWarmupQueue.Priority.LOW, "sound." + sound, timed(() -> warmupSound(sound)));
            }
        }
        enqueueGunSceneDraws(definition, residency);
        for (ModuleTree.Unit unit : snapshot.units()) {
            GunDefinition.ModuleDefinition module = definition.moduleTree().modules().get(unit.moduleId());
            if (module != null && module.model() != null) {
                enqueueModuleSceneDraws(RenderWarmupQueue.Priority.CRITICAL, module, definition, residency);
            }
        }
        if (GwoClientConfig.WARMUP_OPTIONAL_ATTACHMENTS.get()) {
            for (GunDefinition.ModuleDefinition module : optionalModules(definition, snapshot)) {
                if (module.model() != null) {
                    enqueueModuleSceneDraws(RenderWarmupQueue.Priority.LOW, module, definition, null);
                }
            }
        }
        enqueueResidency = null;
    }

    private static Set<Identifier> collectCurrentTextures(GunDefinition definition,
                                                                ClientModuleTreeCache.Snapshot snapshot) {
        LinkedHashSet<Identifier> textures = new LinkedHashSet<>();
        add(textures, definition.gltfTexture());
        add(textures, definition.gltfNormalTexture());
        add(textures, definition.gltfSpecularTexture());
        add(textures, definition.gltfRoughnessTexture());
        add(textures, definition.gltfMetallicTexture());
        add(textures, definition.gltfEmissiveTexture());
        add(textures, definition.iconTexture());
        if (definition.animatedSurface() != null) textures.addAll(definition.animatedSurface().textures());
        definition.transparentNodes().values().forEach(node -> {
            add(textures, node.texture()); add(textures, node.emissive());
            if (node.pbr() != null) textures.addAll(node.pbr().textures());
            if (node.animatedSurface() != null) textures.addAll(node.animatedSurface().textures());
        });
        for (ModuleTree.Unit unit : snapshot.units()) {
            GunDefinition.ModuleDefinition module = definition.moduleTree().modules().get(unit.moduleId());
            if (module != null) {
                addModuleTextures(textures, module);
            }
        }
        return textures;
    }

    private static boolean requiredTexture(Identifier texture, GunDefinition definition,
                                           ClientModuleTreeCache.Snapshot snapshot) {
        if (texture.equals(definition.gltfTexture())) return true;
        if (definition.animatedSurface() != null && definition.animatedSurface().textures().contains(texture)) return true;
        if (definition.transparentNodes().values().stream().anyMatch(node -> node.animatedSurface() != null
                && node.animatedSurface().textures().contains(texture))) return true;
        if (definition.transparentNodes().values().stream().anyMatch(node -> texture.equals(node.texture()))) return true;
        for (ModuleTree.Unit unit : snapshot.units()) {
            var module = definition.moduleTree().modules().get(unit.moduleId());
            if (module != null && (texture.equals(module.texture()) || module.transparentNodes().values()
                    .stream().anyMatch(node -> texture.equals(node.texture()) || node.animatedSurface() != null
                            && node.animatedSurface().textures().contains(texture)))) return true;
        }
        return false;
    }

    private static Set<Identifier> collectFxTextures(GunDefinition definition) {
        LinkedHashSet<Identifier> textures = new LinkedHashSet<>();
        add(textures, Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "textures/fx/muzzle_flash/common.png"));
        add(textures, Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "textures/fx/muzzle_smoke/common_0.png"));
        if (definition.muzzleEffect() != null) {
            GunDefinition.MuzzleVisualSettings visual = definition.muzzleEffect().visual();
            add(textures, visual.flameFrontTexture());
            add(textures, visual.flameSideTexture());
            for (GunDefinition.MuzzleFlashLayer layer : visual.flameLayers()) {
                add(textures, layer.texture());
            }
            add(textures, visual.smokePuffTexture());
            add(textures, visual.smokeSustainedTexture());
        }
        add(textures, Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "textures/entity/basic_bullet.png"));
        for (AmmoDefinition ammunition : AmmoContentRegistry.definitions().values()) {
            if (ammunition == null || ammunition.models() == null) continue;
            addAmmoModelTextures(textures, ammunition.models().cartridge());
            addAmmoModelTextures(textures, ammunition.models().casing());
            addAmmoModelTextures(textures, ammunition.models().projectile());
        }
        return textures;
    }

    private static void addAmmoModelTextures(Set<Identifier> textures,
                                             AmmoDefinition.ModelSettings model) {
        if (model == null) return;
        add(textures, model.texture());
        add(textures, model.normal());
        add(textures, model.specular());
        add(textures, model.roughness());
        add(textures, model.metallic());
        add(textures, model.emissive());
    }

    private static Set<Identifier> collectOptionalTextures(GunDefinition definition,
                                                                 ClientModuleTreeCache.Snapshot snapshot) {
        LinkedHashSet<Identifier> textures = new LinkedHashSet<>();
        for (GunDefinition.ModuleDefinition module : optionalModules(definition, snapshot)) {
            addModuleTextures(textures, module);
        }
        return textures;
    }

    private static void addModuleTextures(Set<Identifier> textures, GunDefinition.ModuleDefinition module) {
        add(textures, module.texture());
        add(textures, module.normal());
        add(textures, module.specular());
        add(textures, module.emissive());
        add(textures, module.iconTexture());
        module.transparentNodes().values().forEach(node -> {
            add(textures, node.texture()); add(textures, node.emissive());
            if (node.pbr() != null) textures.addAll(node.pbr().textures());
            if (node.animatedSurface() != null) textures.addAll(node.animatedSurface().textures());
        });
        add(textures, resource(module.states().get("reticle_texture")));
        add(textures, resource(module.states().get("scope_reflection_texture")));
        if (module.opticModes() != null) {
            for (GunDefinition.OpticModeDefinition mode : java.util.List.of(
                    module.opticModes().holo(), module.opticModes().scope())) {
                add(textures, resource(mode.states().get("reticle_texture")));
                add(textures, resource(mode.states().get("scope_reflection_texture")));
            }
        }
    }

    private static Set<Identifier> collectSounds(GunDefinition definition) {
        LinkedHashSet<Identifier> sounds = new LinkedHashSet<>();
        if (definition == null) return sounds;
        add(sounds, definition.soundEvents().fire());
        add(sounds, definition.soundEvents().fireAds());
        add(sounds, definition.soundEvents().fireAuto());
        add(sounds, definition.soundEvents().fireAutoAds());
        add(sounds, definition.soundEvents().fireLast());
        add(sounds, definition.soundEvents().fireLastAds());
        add(sounds, definition.soundEvents().fireInterrupt());
        add(sounds, definition.soundEvents().dryFire());
        add(sounds, definition.soundEvents().dryFireAds());
        definition.animationCommands().values().forEach(commands ->
                commands.forEach(command -> add(sounds, command.sound())));
        definition.moduleTree().modules().values().forEach(module -> {
            add(sounds, resource(module.states().get("fire_sound")));
            add(sounds, resource(module.states().get("fire_ads_sound")));
            add(sounds, resource(module.states().get("fire_auto_sound")));
            add(sounds, resource(module.states().get("fire_auto_ads_sound")));
            add(sounds, resource(module.states().get("fire_last_sound")));
            add(sounds, resource(module.states().get("fire_last_ads_sound")));
            add(sounds, resource(module.states().get("fire_interrupt_sound")));
            add(sounds, resource(module.states().get("dry_fire_sound")));
            add(sounds, resource(module.states().get("dry_fire_ads_sound")));
            module.eventActions().values().forEach(commands ->
                    commands.forEach(command -> add(sounds, command.sound())));
        });
        return sounds;
    }

    private static void warmupShaders() {
        if (!GwoShaders.ready()) {
            warnOnce("shader.core.not_ready.bone_ubo",
                    "gwo render warmup failed because the bone UBO shader is not ready");
            throw new IllegalStateException("GWO bone UBO shader is not ready");
        }
    }

    private static void warmupFxShaders() {
        for (var pass : com.sgr792.gwo.client.render.fx.PostPipeline.values()) {
            com.mojang.blaze3d.systems.RenderSystem.getCompiledPipeline(pass.pipeline,
                    net.minecraft.client.renderer.RenderPassLayouts.COLOR_ONLY.subpass(0));
        }
    }

    private static boolean warmupTexture(Identifier texture) {
        if (texture == null) return true;
        try {
            CompletableFuture<Void> preload = TEXTURE_PRELOADS.computeIfAbsent(texture,
                    GwoRenderWarmup::startTexturePreload).future;
            if (!preload.isDone()) return false;
            preload.join();
            if (!MEASURED_TEXTURES.contains(texture)) {
                long bytes = textureRgbaBytes(texture);
                if (bytes == 0) return false;
                MEMORY.texture(texture.toString(), bytes);
                MEASURED_TEXTURES.add(texture);
            }
            return true;
        } catch (RuntimeException exception) {
            warnOnce("texture." + texture, "gwo render warmup failed texture {}", texture, exception);
            TexturePreload attempt = TEXTURE_PRELOADS.remove(texture);
            var textures = Minecraft.getInstance().getTextureManager();
            if (attempt != null && attempt.registered != null
                    && ((TextureManagerAccessor) textures).gwo$entries().get(texture) == attempt.registered) {
                textures.release(texture);
            }
            throw exception;
        }
    }

    private static TexturePreload startTexturePreload(Identifier id) {
        var minecraft = Minecraft.getInstance();
        var textures = minecraft.getTextureManager();
        var entries = ((TextureManagerAccessor) textures).gwo$entries();
        var attempt = new TexturePreload();
        // Preserve existing external providers, including dynamic content not present on disk.
        if (entries.containsKey(id)) {
            attempt.future = CompletableFuture.completedFuture(null);
            return attempt;
        }
        var resources = minecraft.getResourceManager();
        long generation = textureGeneration;
        var decoded = CompletableFuture.supplyAsync(() -> {
            try {
                return TextureContents.load(resources, id);
            } catch (java.io.IOException failure) {
                throw new java.util.concurrent.CompletionException(failure);
            }
        }, Util.backgroundExecutor());
        attempt.future = decoded.thenCompose(contents -> AsyncTextureReplacement.afterDecode(
                new PreloadedProvider(contents), CompletableFuture.completedFuture(null),
                () -> generation == textureGeneration && !entries.containsKey(id),
                provider -> {
                    textures.registerProvider(id, provider);
                    attempt.registered = entries.get(id);
                    textures.getTexture(id);
                }, PreloadedProvider::discard, minecraft::execute));
        return attempt;
    }

    /** Only the first upload consumes our decode. Later pack reloads use vanilla's provider. */
    private static final class PreloadedProvider extends TextureProvider2d {
        private TextureContents decoded;
        PreloadedProvider(TextureContents decoded) { this.decoded = decoded; }

        void discard() {
            if (decoded != null) decoded.close();
            decoded = null;
        }

        @Override public TextureContents prepareState(net.minecraft.server.packs.resources.ResourceManager resources,
                                                      Identifier id) throws java.io.IOException {
            var contents = decoded;
            decoded = null;
            return contents != null ? contents : super.prepareState(resources, id);
        }
    }

    private static final class TexturePreload {
        CompletableFuture<Void> future;
        Object registered;
    }

    private static long textureRgbaBytes(Identifier location) {
        var texture = Minecraft.getInstance().getTextureManager().getTexture(location).textureView().texture();
        long bytes = 0;
        for (int level = 0; level < texture.getMipLevels(); level++) {
            bytes += WarmupMemoryBudget.rgbaBytes(texture.getWidth(level), texture.getHeight(level));
        }
        return bytes;
    }

    private static void warmupSound(Identifier sound) {
        if (sound == null) return;
        if (Minecraft.getInstance().getSoundManager().getSoundEvent(sound) == null) {
            warnOnce("sound." + sound, "gwo render warmup could not find sound {}", sound);
            throw new IllegalStateException("Sound event unavailable: " + sound);
        }
    }

    private static GltfModelCache.BakedGltfModel requiredModel(Identifier location, boolean gun) {
        var model = gun ? GltfModelCache.getGunIfReady(location) : GltfModelCache.getIfReady(location);
        if (model == null) {
            String failure = GltfModelCache.failureReason(location, gun);
            if (!failure.isBlank()) throw new IllegalStateException(failure);
        } else if (model.isEmpty()) {
            throw new IllegalStateException("Model contains no renderable geometry: " + location);
        }
        return model;
    }

    private static boolean warmupGunModel(GunDefinition definition) {
        return requiredModel(definition.gltfModel(), true) != null;
    }

    private static boolean warmupGunAnimations(GunDefinition definition) {
        GltfModelCache.BakedGltfModel model = requiredModel(definition.gltfModel(), true);
        if (model == null) return false;
        if (!GunAnimationSetCache.sourcesReady(definition)) {
            String failure = GunAnimationSetCache.sourceFailureReason(definition);
            if (!failure.isBlank()) throw new IllegalStateException(failure);
            return false;
        }
        if (GunAnimationSetCache.resolveIfReady(model, definition).orElseThrow().isEmpty()) {
            warnOnce("model.animations." + definition.gltfModel(),
                    "gwo render warmup could not load gun animations for {}", definition.gltfModel());
            throw new IllegalStateException("No usable animation clips for " + definition.gltfModel());
        }
        return true;
    }

    private static boolean warmupArmModel(GunDefinition definition) {
        GltfModelCache.BakedGltfModel arms = requiredModel(definition.armSettings().model(), false);
        if (arms == null) return false;
        // Protected rigs are consumed by the native arm path. The public CPU handler must
        // never request their private inverse-bind matrices during preparation.
        if (!arms.hasNativePose()) IndependentArmHandlerModel.get(arms);
        return true;
    }

    private static boolean warmupModuleModel(GunDefinition.ModuleDefinition module) {
        return requiredModel(module.model(), false) != null;
    }

    private static boolean warmupShellModel(BulletShellDisplay shell) {
        if (shell == null) return true;
        GltfModelCache.BakedGltfModel model = requiredModel(shell.modelId, false);
        if (model == null) return false;
        BulletShellModel.get(shell.modelId);
        return true;
    }

    private static boolean warmupAmmoModel(AmmoDefinition.ModelSettings settings, String kind) {
        if (settings == null || !settings.renderable()) return true;
        return requiredModel(settings.model(), false) != null;
    }

    private static void enqueueAmmoFx(GunDefinition gun, Identifier ammoId, AmmoDefinition ammunition) {
        AmmoDefinition.VisualModels visuals = ammunition == null ? null : ammunition.models();
        if (ammoId == null || visuals == null) return;
        String key = ammoId.toString().replace(':', '.');
        AmmoDefinition.ModelSettings cartridge = visuals.cartridge();
        if (cartridge != null && cartridge.renderable()) {
            enqueue(RenderWarmupQueue.Priority.NORMAL, "model.ammo.cartridge." + key,
                    timedReady(() -> warmupAmmoModel(cartridge, "cartridge")));
            enqueue(RenderWarmupQueue.Priority.NORMAL, "draw.ammo.cartridge." + key,
                    timedReady(() -> warmupAmmoDraw(cartridge, "cartridge")));
        }
        AmmoDefinition.ModelSettings casing = visuals.casing();
        if (casing != null && casing.renderable()) {
            BulletShellDisplay shell = BulletShellDisplay.from(gun, ammunition);
            enqueue(RenderWarmupQueue.Priority.NORMAL, "model.ammo.casing." + key,
                    timedReady(() -> warmupShellModel(shell)));
            enqueue(RenderWarmupQueue.Priority.NORMAL, "draw.ammo.casing." + key,
                    timedReady(() -> warmupShellDraw(shell)));
        }
        AmmoDefinition.ModelSettings projectile = visuals.projectile();
        BulletShellDisplay link = BulletShellDisplay.link(gun);
        if (link != null) {
            enqueue(RenderWarmupQueue.Priority.NORMAL, "model.link." + key,
                    timedReady(() -> {
                        if (requiredModel(link.modelId, false) == null) return false;
                        BulletShellModel.get(link.modelId, gun.linkEffect().sourceBone());
                        return true;
                    }));
        }
        if (projectile != null && projectile.renderable()) {
            enqueue(RenderWarmupQueue.Priority.NORMAL, "model.ammo.projectile." + key,
                    timedReady(() -> warmupAmmoModel(projectile, "projectile")));
            enqueue(RenderWarmupQueue.Priority.NORMAL, "draw.ammo.projectile." + key,
                    timedReady(() -> warmupAmmoDraw(projectile, "projectile")));
        }
    }

    private static boolean warmupAmmoDraw(AmmoDefinition.ModelSettings settings, String kind) {
        if (settings == null || !settings.renderable()) return true;
        GltfModelCache.BakedGltfModel model = requiredModel(settings.model(), false);
        if (model == null) return false;
        return BufferedGltfModelRenderer.warmup(model, new GltfRenderMaterial(
                settings.texture(), settings.normal(), settings.specular(), settings.roughness(),
                settings.metallic(), settings.emissive(), settings.specularStrength(),
                settings.roughnessValue(), settings.metallicValue(), settings.emissiveStrength()));
    }

    private static void enqueueGunSceneDraws(GunDefinition definition, Residency residency) {
        enqueue(RenderWarmupQueue.Priority.CRITICAL, "draw.gun.first_person",
                timedReady(() -> warmupGunDraw(definition, GwoRenderPass.FIRST_PERSON)));
        enqueue(RenderWarmupQueue.Priority.NORMAL, "draw.gun.world",
                timedReady(() -> warmupGunDraw(definition, GwoRenderPass.WORLD_ITEM)));
        enqueue(RenderWarmupQueue.Priority.NORMAL, "draw.gun.gui",
                timedReady(() -> warmupGunDraw(definition, GwoRenderPass.GUI_ITEM)));
        enqueueModifyScreenRequirement(residency, RenderWarmupQueue.Priority.NORMAL, "draw.gun.refit",
                timedReady(() -> warmupGunDraw(definition, GwoRenderPass.MODIFY_SCREEN)));
    }

    private static void enqueueModuleSceneDraws(RenderWarmupQueue.Priority priority,
                                                GunDefinition.ModuleDefinition module,
                                                GunDefinition definition,
                                                Residency residency) {
        enqueueTracked(priority, "draw.module.first_person." + module.id(),
                timedReady(() -> warmupModuleDraw(module, definition, GwoRenderPass.FIRST_PERSON)), residency != null, false);
        enqueue(priority, "draw.module.world." + module.id(),
                timedReady(() -> warmupModuleDraw(module, definition, GwoRenderPass.WORLD_ITEM)));
        enqueue(priority, "draw.module.gui." + module.id(),
                timedReady(() -> warmupModuleDraw(module, definition, GwoRenderPass.GUI_ITEM)));
        if (residency == null) {
            enqueue(priority, "draw.module.refit." + module.id(),
                    timedReady(() -> warmupModuleDraw(module, definition, GwoRenderPass.MODIFY_SCREEN)));
        } else {
            enqueueModifyScreenRequirement(residency, priority, "draw.module.refit." + module.id(),
                    timedReady(() -> warmupModuleDraw(module, definition, GwoRenderPass.MODIFY_SCREEN)));
        }
    }

    private static boolean warmupGunDraw(GunDefinition definition, GwoRenderPass pass) {
        GltfModelCache.BakedGltfModel model = requiredModel(definition.gltfModel(), true);
        if (model == null) return false;
        GwoRenderPass previous = BufferedGltfModelRenderer.renderPass();
        BufferedGltfModelRenderer.setRenderPass(pass);
        try {
            GltfRenderMaterial material = new GltfRenderMaterial(
                    definition.gltfTexture() == null ? WHITE_TEXTURE : definition.gltfTexture(),
                    definition.gltfNormalTexture(), definition.gltfSpecularTexture(),
                    definition.gltfRoughnessTexture(), definition.gltfMetallicTexture(),
                    definition.gltfEmissiveTexture(),
                    definition.gltfSpecularStrength(), definition.gltfRoughnessValue(),
                    definition.gltfMetallicValue(), definition.gltfEmissiveStrength())
                    .withAnimatedSurface(definition.animatedSurface());
            if (!BufferedGltfModelRenderer.warmup(model, material)) return false;
            Set<GltfRenderMaterial> transparentMaterials = new LinkedHashSet<>();
            for (GunDefinition.TransparentNodeSettings settings : definition.transparentNodes().values()) {
                if (settings.alpha() > 0.0F) {
                    transparentMaterials.add(material.forTransparentNode(settings));
                }
            }
            return transparentMaterials.stream().allMatch(variant -> BufferedGltfModelRenderer.warmup(model, variant));
        } finally {
            BufferedGltfModelRenderer.setRenderPass(previous);
        }
    }

    private static boolean warmupModuleDraw(GunDefinition.ModuleDefinition module, GunDefinition definition,
                                         GwoRenderPass pass) {
        GltfModelCache.BakedGltfModel model = requiredModel(module.model(), false);
        if (model == null) return false;
        Identifier texture = module.texture() == null
                ? (definition.gltfTexture() == null ? WHITE_TEXTURE : definition.gltfTexture())
                : module.texture();
        GltfRenderMaterial material = new GltfRenderMaterial(texture, module.normal(), module.specular(),
                null, null, module.emissive(), 0.35F, 0.55F, 0.0F, module.emissiveStrength());
        GwoRenderPass previous = BufferedGltfModelRenderer.renderPass();
        BufferedGltfModelRenderer.setRenderPass(pass);
        try {
            if (!BufferedGltfModelRenderer.warmup(model, material)) return false;
            Set<GltfRenderMaterial> transparentMaterials = new LinkedHashSet<>();
            for (GunDefinition.TransparentNodeSettings settings : module.transparentNodes().values()) {
                if (settings.alpha() > 0.0F) {
                    transparentMaterials.add(material.forTransparentNode(settings));
                }
            }
            return transparentMaterials.stream().allMatch(variant -> BufferedGltfModelRenderer.warmup(model, variant));
        } finally {
            BufferedGltfModelRenderer.setRenderPass(previous);
        }
    }

    private static boolean warmupShellDraw(BulletShellDisplay shell) {
        if (shell == null) return true;
        GltfModelCache.BakedGltfModel model = requiredModel(shell.modelId, false);
        if (model == null) return false;
        BulletShellModel.get(shell.modelId);
        return BufferedGltfModelRenderer.warmup(model, new GltfRenderMaterial(shell.texture, shell.normal, shell.specular,
                shell.roughness, shell.metallic, shell.emissive,
                shell.specularStrength, shell.roughnessValue, shell.metallicValue, shell.emissiveStrength));
    }

    private static void warnOnce(String key, String message, Object... args) {
        if (WARNED_FAILURES.add(key)) {
            LOGGER.warn(message, args);
        }
    }

    private static void enqueue(RenderWarmupQueue.Priority priority, String name, RenderWarmupQueue.WarmupTask task) {
        boolean firstPerson = name.equals("model.animations") || name.equals("model.arms")
                || name.equals("draw.gun.first_person");
        enqueueTracked(priority, name, task, firstPerson && enqueueResidency != null, false);
    }

    private static void enqueueTracked(RenderWarmupQueue.Priority priority, String name,
                                       RenderWarmupQueue.WarmupTask task, boolean firstPerson, boolean hud) {
        RenderWarmupQueue.Priority effective = priority.ordinal() < requestPriority.ordinal()
                ? priority : requestPriority;
        String fullName = enqueuePrefix + name;
        if (enqueueResidency == null) throw new IllegalStateException("Warmup task has no owning request: " + name);
        RenderWarmupQueue.WarmupTask controlled = () -> {
            // Maps of the admitted/installed scene are optional for failure handling, but its
            // renderer will use them. Let them preload even when this one scene exceeds the
            // soft budget, rather than forcing an eventual synchronous texture load.
            boolean installedMaterial = name.startsWith("texture.") && !name.startsWith("texture.fx.")
                    && !name.startsWith("texture.optional.");
            if (!firstPerson && !hud && !installedMaterial && !admitPredictiveResources()) {
                throw new WarmupLoadTracker.DeferredPreload("Optional preload deferred by the resource admission budget");
            }
            return task.run();
        };
        QUEUE.enqueue(effective, fullName, enqueueResidency.loads.track(fullName, firstPerson, hud, controlled));
    }

    private static void enqueueModifyScreenRequirement(Residency residency,
                                                       RenderWarmupQueue.Priority priority,
                                                       String name,
                                                       RenderWarmupQueue.WarmupTask task) {
        enqueueTracked(priority, name, task, !name.startsWith("draw."), true);
    }

    private static void prepareModels(GunDefinition definition, ClientModuleTreeCache.Snapshot snapshot) {
        GltfModelCache.prepareGun(definition.gltfModel());
        GunAnimationSetCache.prepareSources(definition);
        if (definition.armSettings().enabled() && definition.armSettings().model() != null) {
            GltfModelCache.prepare(definition.armSettings().model());
        }
        for (ModuleTree.Unit unit : snapshot.units()) {
            GunDefinition.ModuleDefinition module = definition.moduleTree().modules().get(unit.moduleId());
            if (module != null && module.model() != null) GltfModelCache.prepare(module.model());
        }
        // Optional models start from their budgeted tasks, never all at once ahead of admission.
    }

    private static long projectedResidentBytes() {
        return GltfModelCache.geometryMemory().estimatedBytes() + MEMORY.textureBytes();
    }

    private static boolean admitPredictiveResources() {
        return MEMORY.admit(GltfModelCache.geometryMemory().estimatedBytes(), residencyBudgetBytes());
    }

    private static long residencyBudgetBytes() {
        return GwoClientConfig.WARMUP_CACHE_BUDGET_MB.get() * 1024L * 1024L;
    }

    private static void trimResidencies(Set<String> hotbarKeys) {
        boolean hasVictim = false;
        for (Residency residency : RESIDENCIES.values()) {
            residency.pinned = hotbarKeys.contains(residency.key)
                    || residency.key.equals(currentKey) || residency.key.equals(targetKey);
            if (!residency.pinned) hasVictim = true;
        }
        // No global geometry census when every request is pinned. Dropping a request never
        // releases geometry or textures, so the budget result is invariant during this trim.
        if (!hasVictim) return;
        boolean overBudget = projectedResidentBytes() > residencyBudgetBytes();
        while (RESIDENCIES.size() > 32 || overBudget) {
            if (!evictOldestLogicalResidency(hotbarKeys)) break;
        }
    }

    private static boolean evictOldestLogicalResidency(Set<String> protectedKeys) {
        Residency victim = RESIDENCIES.values().stream()
                .filter(residency -> !residency.pinned && !protectedKeys.contains(residency.key))
                .min(java.util.Comparator.comparingLong(residency -> residency.lastAccess))
                .orElse(null);
        if (victim == null) return false;
        QUEUE.cancelPrefix(victim.prefix);
        RESIDENCIES.remove(victim.key);
        REQUESTS.invalidate(victim);
        return true;
    }

    private static boolean renderWarmupEnabled() {
        return GwoClientConfig.RENDER_WARMUP.get();
    }

    private static int startDelayTicks() {
        return Math.max(0, GwoClientConfig.WARMUP_DELAY_TICKS.get());
    }

    private static long frameBudgetNanos() {
        double budgetMs = GwoClientConfig.WARMUP_BUDGET_MS_PER_FRAME.get();
        if (budgetMs <= 0.0D) {
            return DEFAULT_FRAME_BUDGET_NANOS;
        }
        return Math.max(1L, Math.round(budgetMs * 1_000_000.0D));
    }

    private static RenderWarmupQueue.WarmupTask timed(Runnable runnable) {
        return () -> {
            long started = System.nanoTime();
            runnable.run();
            return RenderWarmupQueue.TaskResult.done(System.nanoTime() - started);
        };
    }

    private static RenderWarmupQueue.WarmupTask timedReady(BooleanSupplier supplier) {
        return () -> {
            long started = System.nanoTime();
            boolean ready = supplier.getAsBoolean();
            long elapsed = System.nanoTime() - started;
            return ready ? RenderWarmupQueue.TaskResult.done(elapsed)
                    : RenderWarmupQueue.TaskResult.retry(elapsed);
        };
    }

    private static void add(Set<Identifier> values, Identifier value) {
        if (value != null) {
            values.add(value);
        }
    }

    private static Identifier resource(String value) {
        return value == null || value.isBlank() ? null : Identifier.tryParse(value);
    }

    private static List<GunDefinition.ModuleDefinition> optionalModules(GunDefinition definition,
                                                                        ClientModuleTreeCache.Snapshot snapshot) {
        if (definition == null || definition.moduleTree().modules().isEmpty()) {
            return List.of();
        }
        Set<String> installed = new LinkedHashSet<>();
        if (snapshot != null) {
            for (ModuleTree.Unit unit : snapshot.units()) {
                installed.add(unit.moduleId());
            }
        }
        return definition.moduleTree().modules().values().stream()
                .filter(module -> !installed.contains(module.id()))
                .toList();
    }

    static String moduleSignature(ClientModuleTreeCache.Snapshot snapshot) {
        return snapshot == null ? "" : snapshot.warmupSignature();
    }

    static String warmupKey(Identifier contentId, ClientModuleTreeCache.Snapshot snapshot,
                                    int settings) {
        return contentId + "|" + moduleSignature(snapshot)
                + "|iris=" + ((settings & 1) != 0)
                + "|optional=" + ((settings & 2) != 0)
                + "|sounds=" + ((settings & 4) != 0)
                + "|fx=" + ((settings & 8) != 0);
    }

    private static final class Residency {
        private final String key;
        private final Identifier gun;
        private final GunDefinition definition;
        private RenderWarmupQueue.Priority requestedPriority;
        private final String prefix;
        private long lastAccess;
        private boolean pinned;
        private boolean ready;
        private boolean modifyScreenReady;
        private final ItemStack stack;
        private final WarmupLoadTracker loads = new WarmupLoadTracker();

        private Residency(String key, Identifier gun, GunDefinition definition, String prefix,
                          long lastAccess, boolean pinned, RenderWarmupQueue.Priority priority, ItemStack stack) {
            this.key = key;
            this.gun = gun;
            this.definition = definition;
            this.requestedPriority = priority;
            this.prefix = prefix;
            this.lastAccess = lastAccess;
            this.pinned = pinned;
            this.stack = stack;
        }
    }
}

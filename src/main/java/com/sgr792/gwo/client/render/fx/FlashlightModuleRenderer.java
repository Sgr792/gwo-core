package com.sgr792.gwo.client.render.fx;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.sgr792.gwo.client.render.context.GunRenderSession;
import com.sgr792.gwo.client.runtime.RuntimeBonePoseCache;
import com.sgr792.gwo.client.runtime.IdentityPairSnapshot;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.component.CustomData;
import com.sgr792.gwo.compat.IrisCompat;
import com.sgr792.gwo.config.GwoClientConfig;
import com.sgr792.gwo.content.AxisDirection;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.item.GunData;
import com.sgr792.gwo.modular.ModuleTree;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import com.sgr792.gwo.client.render.HandProjection;
import java.util.UUID;
import static com.sgr792.gwo.content.ModuleStateValues.bool;
import static com.sgr792.gwo.content.ModuleStateValues.decimal;

/** Frame-scoped screen-space lights. Does not change world light levels. */
public final class FlashlightModuleRenderer {
    private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger(FlashlightModuleRenderer.class);
    private static final Matrix4f PROJECTION = new Matrix4f();
    private static final IdentityPairSnapshot<Boolean> INSTALLED_LIGHT = new IdentityPairSnapshot<>();
    private static final IdentityPairSnapshot<Double> REMOTE_RANGE = new IdentityPairSnapshot<>();
    private static final FlashlightLightBudget LIGHTS = new FlashlightLightBudget();
    private static TextureTarget world, handDepth, material;
    private static long materialFrame = Long.MIN_VALUE;
    private static Object level;
    private static String pipeline = "", localIdentity = "";
    private static long worldFrame = Long.MIN_VALUE, handFrame = Long.MIN_VALUE;
    private static long compositedFrame = Long.MIN_VALUE;
    private static long localFrame = Long.MIN_VALUE, handsStartedFrame = Long.MIN_VALUE, diagnosticTime;
    private static java.lang.reflect.Method packNameMethod, projectionMethod;
    private static Object capturedState;
    private static boolean iris;
    private static int width, height;
    private FlashlightModuleRenderer() {}
    public static void init() {} // Full-stage events are dispatched by ClientRenderEvents.
    private static long frame() { return RuntimeBonePoseCache.frameIndex(); }
    private static boolean enabled() { return GwoClientConfig.FLASHLIGHT_ENABLED.get(); }
    private static void diagnostic(String message) {
        if (!GwoClientConfig.FLASHLIGHT_DIAGNOSTICS.get()) return;
        long now = System.nanoTime();
        if (now - diagnosticTime >= 5_000_000_000L) {
            diagnosticTime = now; LOGGER.info("GWO flashlight: {}", message);
        }
    }
    public static boolean hasInstalled(ItemStack stack, GunDefinition definition) {
        if (stack == null || stack.isEmpty() || definition == null) return false;
        var data = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY);
        return INSTALLED_LIGHT.get(data, definition, () -> findInstalledLight(stack, definition));
    }

    private static boolean findInstalledLight(ItemStack stack, GunDefinition definition) {
        for (ModuleTree.Unit unit : ModuleTree.read(GunData.modulesTag(stack))) {
            var module = definition.moduleTree().modules().get(unit.moduleId());
            if (module != null && bool(module.states(), "flashlight_enabled", false)) return true;
        }
        return false;
    }
    /** Keep nearby off-screen holders in the entity pass so their actual animated emitter is sampled. */
    public static boolean needsOffscreenPose(net.minecraft.world.entity.Entity entity) {
        if (!(entity instanceof net.minecraft.world.entity.LivingEntity holder)) return false;
        ItemStack stack = holder.getMainHandItem();
        if (stack.isEmpty()) return false;
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null || !holder.isAlive() || holder.isSpectator() || !GunData.laserEnabled(stack)) return false;
        var id = GunData.contentId(stack);
        if (id == null) return false;
        GunDefinition definition = com.sgr792.gwo.content.WeaponContentRegistry.get(id);
        if (definition == null || !enabled() || !GwoClientConfig.FLASHLIGHT_REMOTE_PLAYERS.get()) return false;
        var mc = Minecraft.getInstance();
        if (mc.level == null || IrisCompat.isRenderingShadowPass()) return false;
        double range = REMOTE_RANGE.get(data, definition, () -> remoteRange(stack, definition));
        return range > 0 && holder.position().distanceToSqr(mc.gameRenderer.mainCamera().position())
                < (range + 4) * (range + 4);
    }

    private static double remoteRange(ItemStack stack, GunDefinition definition) {
        double range = 0;
        for (var unit : ModuleTree.read(GunData.modulesTag(stack))) {
            var module = definition.moduleTree().modules().get(unit.moduleId());
            if (module != null && bool(module.states(), "flashlight_enabled", false)
                    && bool(module.states(), "flashlight_third_person", true)) {
                range = Math.max(range, decimal(module.states(), "flashlight_range", 24));
            }
        }
        return range;
    }

    private static String packName() {
        if (!iris) return "vanilla";
        try {
            if (packNameMethod == null) packNameMethod = Class.forName("net.irisshaders.iris.Iris").getMethod("getCurrentPackName");
            return String.valueOf(packNameMethod.invoke(null)).toLowerCase(java.util.Locale.ROOT);
        } catch (ReflectiveOperationException failure) { return "iris-unknown"; }
    }
    public static void beginFrame() {
        FlashlightBlockShadows.beginFrame();
        LIGHTS.clear(); localIdentity = "";
        worldFrame = handFrame = localFrame = handsStartedFrame = materialFrame = Long.MIN_VALUE;
        var mc = Minecraft.getInstance();
        iris = IrisCompat.isShaderPackInUse();
        String next = packName();
        var main = mc.gameRenderer.mainRenderTarget();
        if (level != mc.level || !pipeline.equals(next) || width != main.width || height != main.height
                || !enabled() || mc.level == null) {
            releaseTargets();
            level = mc.level; pipeline = next; width = main.width; height = main.height;
        }

    }
    public static void onRenderStage(RenderLevelStageEvent event) {
        if (!(event instanceof RenderLevelStageEvent.AfterLevel)) return;
        if (!enabled() || IrisCompat.isRenderingShadowPass() || Minecraft.getInstance().level == null || !anyLight()) return;
        PROJECTION.set(event.getLevelRenderState().cameraRenderState.projectionMatrix);
        if (iris && FlashlightMaterialLayout.supported(pipeline)) {
            material = FlashlightFramebufferState.capture(material, "GWO opaque light material", true);
            materialFrame = frame();
        }
        copyWorld();
        if (!iris) {
            if (LIGHTS.size() > 0) draw(false);
            LIGHTS.clear();
        }
    }

    private static boolean anyLight() {
        var mc = Minecraft.getInstance();
        if (LIGHTS.size() > 0) return true;
        if (mc.player == null || !mc.options.getCameraType().isFirstPerson()) return false;
        var gun = mc.player.getMainHandItem();
        return !gun.isEmpty() && GunData.laserEnabled(gun) && hasInstalled(gun,
                com.sgr792.gwo.content.WeaponContentRegistry.get(GunData.contentId(gun)));
    }
    private static void copyWorld() {
        if (width <= 0 || height <= 0 || worldFrame == frame()) return;
        world = FlashlightFramebufferState.capture(world, "GWO world light", !iris);
        worldFrame = frame();
    }
    public static void renderFirstPerson(GunRenderSession session) {
        if (!valid(session) || localFrame == frame() || !Minecraft.getInstance().options.getCameraType().isFirstPerson()) return;
        if (!hasInstalled(session.stack(), session.definition())) return;
        if (iris) {
            readIrisProjection();
            // World depth is no longer valid here. Only consume this frame’s earlier snapshot.
        }
        if (worldFrame != frame()) { diagnostic("world depth unavailable; light skipped"); return; }
        localFrame = frame(); localIdentity = GunData.identityId(session.stack());
        capture(session, true, null);
        if (!iris) { draw(false); LIGHTS.clear(); }
    }
    private static void readIrisProjection() {
        try {
            if (projectionMethod == null) {
                Class<?> type = Class.forName("net.irisshaders.iris.uniforms.CapturedRenderingState");
                projectionMethod = type.getMethod("getGbufferProjection"); capturedState = type.getField("INSTANCE").get(null);
            }
            Object projection = projectionMethod.invoke(capturedState);
            if (projection instanceof org.joml.Matrix4fc matrix) PROJECTION.set(matrix);
        } catch (ReflectiveOperationException ignored) { diagnostic("using world-event projection for this Iris version"); }
    }
    private static boolean valid(GunRenderSession session) {
        return enabled() && !IrisCompat.isRenderingShadowPass() && session != null && session.stack() != null
                && session.renderContext() != null && session.moduleRenderPlan() != null
                && GunData.laserEnabled(session.stack());
    }
    public static void captureThirdPerson(GunRenderSession session, UUID owner) {
        var mc = Minecraft.getInstance();
        if (!valid(session) || owner == null || !GwoClientConfig.FLASHLIGHT_REMOTE_PLAYERS.get()) return;
        if (mc.player != null && owner.equals(mc.player.getUUID()) && mc.options.getCameraType().isFirstPerson()) return;
        capture(session, false, owner);
    }
    private static void capture(GunRenderSession session, boolean local, UUID owner) {
        var context = session.renderContext();
        for (var instance : session.moduleRenderPlan().instances()) {
            var states = instance.module().states();
            if (!bool(states, "flashlight_enabled", false) || !bool(states,
                    local ? "flashlight_first_person" : "flashlight_third_person", true)) continue;
            var emitter = instance.modularModel().compiledModel().nodeGlobal(states.getOrDefault("flashlight_emitter_node", "tag_laser"));
            var pose = session.moduleRenderPlan().resolveNodePose(instance.unit().nodeId(), name -> {
                var cached = context.statusCache().marker(name); return cached == null ? null : new Matrix4f(cached);
            });
            if (emitter == null || pose == null) { diagnostic("missing flashlight emitter or attachment pose"); continue; }
            Matrix4f transform = FlashlightPose.viewEmitter(local, Minecraft.getInstance().gameRenderer.gameRenderState().levelRenderState.cameraRenderState.viewRotationMatrix,
                    context.poseStack().last().pose(), pose.matrix(), emitter);
            Vector3f position = transform.transformPosition(new Vector3f());
            var axis = AxisDirection.parse(states.getOrDefault("flashlight_forward_axis", "+x"), "flashlight.forward_axis");
            Vector3f direction = transform.transformDirection(new Vector3f(axis.x(), axis.y(), axis.z()));
            if (local) {
                Matrix4f hand = HandProjection.matrix();
                float sx = LaserEffectRenderer.projectionScale(hand.m00(), PROJECTION.m00());
                float sy = LaserEffectRenderer.projectionScale(hand.m11(), PROJECTION.m11());
                position.x *= sx; position.y *= sy; direction.x *= sx; direction.y *= sy;
            }
            if (!position.isFinite() || !direction.isFinite() || direction.lengthSquared() < 1e-8F) continue;
            float range = decimal(states, "flashlight_range", 24F);
            if (!local && position.length() > range + 64F) continue;
            String key = (local ? "local" : owner.toString()) + ':' + GunData.identityId(session.stack()) + ':' + instance.unit().nodeId();
            float inner = decimal(states, "flashlight_inner_angle", 12F);
            LIGHTS.offer(new FlashlightLightBudget.Light(key, position, direction.normalize(), range,
                    decimal(states, "flashlight_intensity", 1.8F), inner,
                    Math.max(inner + 1F, decimal(states, "flashlight_outer_angle", 24F)),
                    Integer.parseInt(states.getOrDefault("flashlight_color", "#fff5e0").substring(1), 16),
                    decimal(states, "flashlight_hotspot", 0.35F), decimal(states, "flashlight_edge_softness", 1F),
                    decimal(states, "flashlight_distance_falloff", 0.025F), local));
        }
    }
    public static void beforeIrisHands() {
        if (!enabled() || !iris || IrisCompat.isRenderingShadowPass() || handsStartedFrame == frame() || !anyLight()
                || !Minecraft.getInstance().options.getCameraType().isFirstPerson()) return;
        handsStartedFrame = frame();
        readIrisProjection();
        copyWorld();
    }
    public static void captureHandDepth() {
        if (!enabled() || !iris || IrisCompat.isRenderingShadowPass() || LIGHTS.size() == 0 || world == null) return;
        handDepth = FlashlightFramebufferState.captureHand(handDepth, HandProjection.depth());
        handFrame = frame();
    }
    public static void compositeAfterShaders() {
        if (!enabled() || !iris || IrisCompat.isRenderingShadowPass() || compositedFrame == frame()
                || worldFrame != frame() || LIGHTS.size() == 0) return;
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.level != level) return;
        if (localFrame == frame() && (!localIdentity.equals(GunData.identityId(mc.player.getMainHandItem()))
                || !GunData.laserEnabled(mc.player.getMainHandItem()) || handFrame != frame())) LIGHTS.removeLocal();
        if (LIGHTS.size() == 0) return;
        if (mc.options.getCameraType().isFirstPerson() && handFrame != frame() && !mc.player.isSpectator() && !mc.gui.hud.isHidden()) {
            diagnostic("hand-depth hook unavailable; suppressing late light to protect hand surfaces"); return;
        }
        world.copyColorFrom(mc.gameRenderer.mainRenderTarget());
        if (draw(true)) compositedFrame = frame();
    }
    private static boolean draw(boolean late) {
        int samples = switch (GwoClientConfig.FLASHLIGHT_QUALITY.get()) { case LOW -> 8; case MEDIUM -> 16; case HIGH -> 24; };
        int limit = samples == 24 ? 8 : samples / 4;
        boolean result = FlashlightShader.draw(world, PROJECTION, LIGHTS, limit, samples,
                late && handFrame == frame() ? handDepth.getDepthTextureView() : null,
                late && materialFrame == frame() ? material : null);
        diagnostic("pipeline=" + pipeline + ", lights=" + Math.min(LIGHTS.size(), limit) + ", samples=" + samples);
        return result;
    }
    private static void releaseTargets() {
        FlashlightBlockShadows.clear();
        if(material!=null) { material.destroyBuffers(); material=null; }
        materialFrame=Long.MIN_VALUE;
        if (world != null) { world.destroyBuffers(); world = null; }
        if (handDepth != null) { handDepth.destroyBuffers(); handDepth = null; }
        LIGHTS.clear(); worldFrame = handFrame = localFrame = handsStartedFrame = compositedFrame = Long.MIN_VALUE;
    }
    public static void clearOnRenderThread() {
        if (!RenderSystem.isOnRenderThread()) { net.minecraft.client.Minecraft.getInstance().execute(FlashlightModuleRenderer::clearOnRenderThread); return; }
        INSTALLED_LIGHT.clear();
        REMOTE_RANGE.clear();
        releaseTargets(); FlashlightShader.reset(); level = null; pipeline = ""; packNameMethod = projectionMethod = null; capturedState = null;
    }
    public static void reloadShaders() { clearOnRenderThread(); }
}

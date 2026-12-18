package com.sgr792.gwo.client.render.ammo;

import com.mojang.logging.LogUtils;
import com.sgr792.gwo.client.GltfModelCache;
import com.sgr792.gwo.client.render.context.AmmoSlotLayout;
import com.sgr792.gwo.client.render.context.AmmoSlotSettings;
import com.sgr792.gwo.client.render.context.GunRenderContext;
import com.sgr792.gwo.client.render.context.ModuleBonePose;
import com.sgr792.gwo.client.render.context.ModuleRenderInstance;
import com.sgr792.gwo.client.render.direct.DirectFramePlan;
import com.sgr792.gwo.client.render.direct.FirstPersonFrameData;
import com.sgr792.gwo.client.runtime.VisualAmmoState;
import com.sgr792.gwo.content.AmmoContentRegistry;
import com.sgr792.gwo.content.AmmoDefinition;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.item.WeaponHand;
import com.sgr792.gwo.modular.ModuleTree;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import net.minecraft.resources.Identifier;
import org.joml.Matrix4f;
import org.slf4j.Logger;

/** Resolves and submits cartridge instances owned by modular magazines. */
public final class ModuleAmmoRenderer {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Set<String> SLOT_DIAGNOSTICS = ConcurrentHashMap.newKeySet();

    private ModuleAmmoRenderer() {
    }

    public static void render(ModuleRenderInstance instance,
                              GltfModelCache.BakedGltfModel moduleModel,
                              GunRenderContext context,
                              Matrix4f graphPose,
                              ModuleBonePose bonePose,
                              SlotFilterFactory filterFactory) {
        PreparedMagazine prepared = prepare(instance, moduleModel, context, null, true);
        if (prepared == null || graphPose == null) return;
        Predicate<AmmoSlotLayout.Slot> hidden = filterFactory == null
                ? slot -> false : filterFactory.create(prepared.visualAmmo());
        List<Matrix4f> matrices = new ArrayList<>();
        for (AmmoSlotLayout.Slot slot : prepared.layout().visibleSlots(context, prepared.visualAmmo().ammo())) {
            if (hidden.test(slot)) continue;
            Matrix4f marker = marker(instance, bonePose, slot.nodeName());
            if (marker != null) matrices.add(new Matrix4f(graphPose).mul(marker).scale(prepared.cartridgeScale()));
        }
        if (matrices.isEmpty()) return;
        AmmoCartridgeBatchModel batch = AmmoCartridgeBatchModel.get(
                prepared.cartridge(), prepared.layout().slots().size());
        if (batch != null) {
            batch.render(matrices, context.poseStack().last(), context.buffers(),
                    context.packedLight(), context.packedOverlay());
        }
    }

    public static void collectDirect(FirstPersonFrameData frame,
                                     int modelIndex,
                                     DirectFramePlan.ModelPlan modelPlan,
                                     GltfModelCache.BakedGltfModel moduleModel,
                                     GunRenderContext context,
                                     Matrix4f graphPose,
                                     ModuleBonePose bonePose,
                                     VisualAmmoState visualAmmo,
                                     SlotFilterFactory filterFactory) {
        ModuleRenderInstance instance = modelPlan == null ? null : modelPlan.instance();
        if (frame == null || modelPlan == null || !modelPlan.magazine() || graphPose == null) return;
        PreparedMagazine prepared = prepare(instance, moduleModel, context, visualAmmo, false);
        if (prepared == null) return;
        AmmoCartridgeBatchModel batch = AmmoCartridgeBatchModel.get(
                prepared.cartridge(), prepared.layout().slots().size());
        FirstPersonFrameData.CartridgeFrameData direct = frame.cartridge(modelIndex);
        if (batch == null || direct == null) return;
        direct.configure(batch);
        Predicate<AmmoSlotLayout.Slot> hidden = filterFactory == null
                ? slot -> false : filterFactory.create(prepared.visualAmmo());
        for (AmmoSlotLayout.Slot slot : prepared.layout().visibleSlots(context, prepared.visualAmmo().ammo())) {
            if (!hidden.test(slot)) {
                Matrix4f marker = marker(instance, bonePose, slot.nodeName());
                if (marker != null) direct.add(graphPose, new Matrix4f(marker).scale(prepared.cartridgeScale()));
            }
        }
    }

    static boolean magazineRole(String type, String slot, String unitSlot) {
        return "magazine".equalsIgnoreCase(type)
                || "magazine".equalsIgnoreCase(slot)
                || "magazine".equalsIgnoreCase(unitSlot);
    }

    public static void clear() {
        SLOT_DIAGNOSTICS.clear();
    }

    private static PreparedMagazine prepare(ModuleRenderInstance instance,
                                            GltfModelCache.BakedGltfModel moduleModel,
                                            GunRenderContext context,
                                            VisualAmmoState suppliedAmmo,
                                            boolean diagnoseMismatch) {
        if (instance == null || instance.module() == null || moduleModel == null || context == null) return null;
        ModuleTree.Unit unit = instance.unit();
        GunDefinition.ModuleDefinition module = instance.module();
        if (!magazineRole(module.type(), module.slot(), unit == null ? "" : unit.slotName())) return null;
        VisualAmmoState visualAmmo = suppliedAmmo == null ? VisualAmmoState.resolve(context.stack()) : suppliedAmmo;
        visualAmmo = VisualAmmoState.forHand(context.stack(), ammoHand(module.states()), visualAmmo);
        Identifier ammoId = visualAmmo.loadedAmmoId() == null
                ? visualAmmo.selectedAmmoId() : visualAmmo.loadedAmmoId();
        AmmoDefinition ammo = AmmoContentRegistry.get(ammoId);
        AmmoDefinition.ModelSettings cartridge = ammo == null || ammo.models() == null
                ? null : ammo.models().cartridge();
        if (cartridge == null || !cartridge.renderable()) return null;
        AmmoSlotSettings settings = instance.ammoSlotSettings();
        AmmoSlotLayout layout = instance.modularModel().compiledModel().ammoSlotLayout(settings);
        if (layout.empty()) return null;
        if (!layout.supportsExpectedSlots(AmmoSlotLayout.Scope.MAGAZINE_IN_GUN, settings)) {
            if (diagnoseMismatch) warnMismatch(module, settings, layout);
            return null;
        }
        return new PreparedMagazine(cartridge, layout, visualAmmo, cartridgeScale(module.states()));
    }

    static WeaponHand ammoHand(java.util.Map<String, String> states) {
        return switch (states.getOrDefault("ammo_slot_hand", "")) {
            case "left" -> WeaponHand.LEFT;
            case "right" -> WeaponHand.RIGHT;
            default -> WeaponHand.SINGLE;
        };
    }

    static float cartridgeScale(java.util.Map<String, String> states) {
        try {
            float scale = Float.parseFloat(states.getOrDefault("ammo_slot_cartridge_scale", "1"));
            return Float.isFinite(scale) && scale > 0 ? scale : 1;
        } catch (NumberFormatException ignored) {
            return 1;
        }
    }

    private static void warnMismatch(GunDefinition.ModuleDefinition module,
                                     AmmoSlotSettings settings,
                                     AmmoSlotLayout layout) {
        String key = module.id() + "|" + settings.expectedSlots() + "|"
                + layout.size(AmmoSlotLayout.Scope.MAGAZINE_IN_GUN);
        if (SLOT_DIAGNOSTICS.add(key)) {
            LOGGER.warn("Skipping cartridge instances for module {}: expected {} visible in-gun ammo markers, found {}",
                    module.id(), settings.expectedSlots(),
                    layout.size(AmmoSlotLayout.Scope.MAGAZINE_IN_GUN));
        }
    }

    private static Matrix4f marker(ModuleRenderInstance instance,
                                   ModuleBonePose bonePose,
                                   String nodeName) {
        if (!instance.includesModelPart(nodeName)) return null;
        return bonePose != null
                ? bonePose.markerGlobal(nodeName)
                : instance.modularModel().compiledModel().markerGlobal(nodeName);
    }

    @FunctionalInterface
    public interface SlotFilterFactory {
        Predicate<AmmoSlotLayout.Slot> create(VisualAmmoState visualAmmo);
    }

    private record PreparedMagazine(AmmoDefinition.ModelSettings cartridge,
                                    AmmoSlotLayout layout,
                                    VisualAmmoState visualAmmo, float cartridgeScale) {
    }
}

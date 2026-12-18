package com.sgr792.gwo.client.render.ammo;

import com.mojang.logging.LogUtils;
import com.sgr792.gwo.client.render.context.AmmoSlotLayout;
import com.sgr792.gwo.client.render.context.AmmoSlotSettings;
import com.sgr792.gwo.client.render.context.GunRenderContext;
import com.sgr792.gwo.client.render.direct.FirstPersonFrameData;
import com.sgr792.gwo.client.runtime.VisualAmmoState;
import com.sgr792.gwo.content.AmmoContentRegistry;
import com.sgr792.gwo.content.AmmoDefinition;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import net.minecraft.resources.Identifier;
import org.joml.Matrix4f;
import org.slf4j.Logger;

/** Resolves cartridges attached directly to receiver/root-gun markers. */
public final class RootAmmoRenderer {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Set<String> SLOT_DIAGNOSTICS = ConcurrentHashMap.newKeySet();

    private RootAmmoRenderer() {
    }

    public static void render(GunRenderContext context, SlotFilterFactory filterFactory) {
        PreparedRoot prepared = prepare(context, null, true);
        if (prepared == null) return;
        Predicate<AmmoSlotLayout.Slot> hidden = filterFactory.create(prepared.visualAmmo());
        List<Matrix4f> matrices = new ArrayList<>();
        for (AmmoSlotLayout.Slot slot : prepared.layout().visibleSlots(context, prepared.visualAmmo().ammo())) {
            if (hidden.test(slot)) continue;
            Matrix4f marker = marker(context, slot.nodeName());
            if (marker != null) matrices.add(marker);
        }
        if (matrices.isEmpty()) return;
        AmmoCartridgeBatchModel batch = AmmoCartridgeBatchModel.get(
                prepared.cartridge(), prepared.layout().slots().size());
        if (batch != null) {
            batch.render(matrices, context.poseStack().last(), context.buffers(),
                    context.packedLight(), context.packedOverlay());
        }
    }

    public static void collectDirect(FirstPersonFrameData frame, int modelIndex,
                                     GunRenderContext context, VisualAmmoState visualAmmo,
                                     Predicate<AmmoSlotLayout.Slot> hidden) {
        if (frame == null) return;
        PreparedRoot prepared = prepare(context, visualAmmo, false);
        if (prepared == null) return;
        AmmoCartridgeBatchModel batch = AmmoCartridgeBatchModel.get(
                prepared.cartridge(), prepared.layout().slots().size());
        FirstPersonFrameData.CartridgeFrameData direct = frame.cartridge(modelIndex);
        if (batch == null || direct == null) return;
        direct.configure(batch);
        for (AmmoSlotLayout.Slot slot : prepared.layout().visibleSlots(context, prepared.visualAmmo().ammo())) {
            if (hidden.test(slot)) continue;
            Matrix4f marker = marker(context, slot.nodeName());
            if (marker != null) direct.add(marker);
        }
    }

    public static void clear() {
        SLOT_DIAGNOSTICS.clear();
    }

    private static PreparedRoot prepare(GunRenderContext context, VisualAmmoState suppliedAmmo,
                                        boolean diagnoseMismatch) {
        if (context == null || context.definition() == null
                || context.definition().ammoSlotStates().isEmpty()
                || context.model() == null || context.renderObject() == null) return null;
        VisualAmmoState visualAmmo = suppliedAmmo == null ? VisualAmmoState.resolve(context.stack()) : suppliedAmmo;
        Identifier ammoId = visualAmmo.loadedAmmoId() == null
                ? visualAmmo.selectedAmmoId() : visualAmmo.loadedAmmoId();
        AmmoDefinition ammo = AmmoContentRegistry.get(ammoId);
        AmmoDefinition.ModelSettings cartridge = ammo == null || ammo.models() == null
                ? null : ammo.models().cartridge();
        if (cartridge == null || !cartridge.renderable()) return null;
        AmmoSlotSettings settings = context.renderObject().ammoSlotSettings();
        AmmoSlotLayout layout = context.renderObject().gunModel().ammoSlotLayout(settings);
        if (layout.empty()) return null;
        if (!layout.supportsExpectedSlots(AmmoSlotLayout.Scope.MAGAZINE_IN_GUN, settings)) {
            if (diagnoseMismatch) warnMismatch(context, settings, layout);
            return null;
        }
        return new PreparedRoot(cartridge, layout, visualAmmo);
    }

    private static void warnMismatch(GunRenderContext context, AmmoSlotSettings settings, AmmoSlotLayout layout) {
        String key = "root|" + context.definition().gltfModel() + "|" + settings.expectedSlots()
                + "|" + layout.size(AmmoSlotLayout.Scope.MAGAZINE_IN_GUN);
        if (SLOT_DIAGNOSTICS.add(key)) {
            LOGGER.warn("Skipping root cartridge instances for {}: expected {} visible ammo markers, found {}",
                    context.definition().gltfModel(), settings.expectedSlots(),
                    layout.size(AmmoSlotLayout.Scope.MAGAZINE_IN_GUN));
        }
    }

    private static Matrix4f marker(GunRenderContext context, String nodeName) {
        if(context.model().hasNativePose())return com.sgr792.gwo.client.render.context.NativeMarkerResolver.resolve(
                context.poseSampler()==null?com.sgr792.gwo.client.render.gpu.NativeModelDraw.get(context.model()).restPose():context.poseSampler().nativePose(),nodeName,true,false);
        return context.poseSampler() == null
                ? context.renderObject().gunModel().markerGlobal(nodeName)
                : context.poseSampler().markerGlobal(nodeName);
    }

    @FunctionalInterface
    public interface SlotFilterFactory {
        Predicate<AmmoSlotLayout.Slot> create(VisualAmmoState visualAmmo);
    }

    private record PreparedRoot(AmmoDefinition.ModelSettings cartridge, AmmoSlotLayout layout,
                                VisualAmmoState visualAmmo) {
    }
}

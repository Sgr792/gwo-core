package com.sgr792.gwo.client.render.fx.bulletshell;

import com.mojang.blaze3d.vertex.PoseStack;
import com.sgr792.gwo.client.jme.JmeBonePoseSampler;
import com.sgr792.gwo.client.render.context.FirstPersonGunRenderContext;
import com.sgr792.gwo.client.render.context.RenderGraphMarkerResolver;
import com.sgr792.gwo.content.AmmoContentRegistry;
import com.sgr792.gwo.content.AmmoDefinition;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.item.GunData;
import com.sgr792.gwo.modular.GunViews;
import com.sgr792.gwo.modular.IGunView;
import com.google.common.collect.MapMaker;
import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;

public final class BulletShellHandler {
    private static final Map<GunDefinition, Map<AmmoDefinition, BulletShellDisplay>> DISPLAY_CACHE =
            new MapMaker().weakKeys().makeMap();

    private BulletShellHandler() {}
    private static final Map<GunDefinition, BulletShellDisplay> LINK_CACHE = new MapMaker().weakKeys().makeMap();

    /** Called only by the deduplicated actual-shot FX event, never animation shell commands. */
    public static void throwLink(ItemStack stack, GunDefinition definition, JmeBonePoseSampler sampler,
                                  PoseStack firstPersonPose, FirstPersonGunRenderContext graphContext) {
        if (definition == null || definition.linkEffect() == null || sampler == null
                || firstPersonPose == null || !shouldThrowBulletShell(stack)) return;
        BulletShellDisplay display = LINK_CACHE.computeIfAbsent(definition, BulletShellDisplay::link);
        var marker = RenderGraphMarkerResolver.resolveIndexed(
                graphContext, sampler, display.bindBoneName, null, true);
        if (marker == null) return;
        BulletShellModel model = BulletShellModel.get(display.modelId, definition.linkEffect().sourceBone());
        if (model == null || !model.valid()) return;
        Matrix4f pose = new Matrix4f(firstPersonPose.last().pose()).mul(marker.modelMatrix());
        float[] offset = definition.linkEffect().translation();
        pose.translate(offset[0], offset[1], offset[2]);
        var directionMarker = RenderGraphMarkerResolver.resolveIndexed(
                graphContext, sampler, definition.linkEffect().directionAnchorBone(), null, true);
        if (directionMarker == null) return;
        Matrix4f directionPose = new Matrix4f(firstPersonPose.last().pose()).mul(directionMarker.modelMatrix());
        BulletShellRenderer.push(display, model, pose, directionPose, System.currentTimeMillis());
    }

    public static void throwShell(ItemStack stack, GunDefinition definition, JmeBonePoseSampler sampler, PoseStack firstPersonPose) {
        throwShell(stack, definition, sampler, firstPersonPose, null);
    }

    public static void throwShell(ItemStack stack, GunDefinition definition, JmeBonePoseSampler sampler,
                                  PoseStack firstPersonPose, FirstPersonGunRenderContext graphContext) {
        Matrix4f initialPose = resolveInitialPose(stack, definition, sampler, firstPersonPose, graphContext);
        throwShell(stack, definition, initialPose);
    }

    public static Matrix4f resolveInitialPose(ItemStack stack, GunDefinition definition,
                                              JmeBonePoseSampler sampler, PoseStack firstPersonPose,
                                              FirstPersonGunRenderContext graphContext) {
        if (definition == null || sampler == null || firstPersonPose == null) return null;
        BulletShellDisplay display = display(definition, GunData.loadedAmmoType(stack));
        Matrix4f offsetPose = getOffsetPose(stack, definition, display, sampler, graphContext);
        return new Matrix4f(firstPersonPose.last().pose()).mul(offsetPose);
    }

    public static boolean throwShell(ItemStack stack, GunDefinition definition, Matrix4f initialPose) {
        return throwShell(stack, definition, GunData.loadedAmmoType(stack), initialPose);
    }

    /** Uses the ammunition captured for this exact fire event, including the last round. */
    public static boolean throwShell(ItemStack stack, GunDefinition definition,
                                     Identifier firedAmmoId, Matrix4f initialPose) {
        if (definition == null || initialPose == null) return false;
        if (!shouldThrowBulletShell(stack)) return false;
        GunDefinition.ShellEffectSettings settings = definition.shellEffect();
        if (settings != null && !settings.enabled()) return false;
        BulletShellDisplay display = display(definition, firedAmmoId);
        if (display.modelId == null || display.texture == null) return false;
        BulletShellModel model = BulletShellModel.get(display.modelId);
        if (model == null || !model.valid()) return false;
        BulletShellRenderer.push(display, model, initialPose, System.currentTimeMillis());
        return true;
    }

    public static void clearCache() {
        DISPLAY_CACHE.clear();
        LINK_CACHE.clear();
    }

    private static BulletShellDisplay display(GunDefinition definition, Identifier ammoId) {
        if (definition == null) {
            return BulletShellDisplay.from(null, null);
        }
        AmmoDefinition ammunition = AmmoContentRegistry.get(ammoId);
        return DISPLAY_CACHE.computeIfAbsent(definition, ignored -> new IdentityHashMap<>())
                .computeIfAbsent(ammunition, key -> BulletShellDisplay.from(definition, key));
    }

    private static boolean shouldThrowBulletShell(ItemStack stack) {
        IGunView view = GunViews.view(stack);
        return view == null || !view.isStuck(stack);
    }

    private static Matrix4f getOffsetPose(ItemStack stack, GunDefinition definition,
                                          BulletShellDisplay display, JmeBonePoseSampler sampler,
                                          FirstPersonGunRenderContext graphContext) {
        if (display.bindBoneName != null && !display.bindBoneName.isBlank()) {
            RenderGraphMarkerResolver.ResolvedMarker resolved =
                    RenderGraphMarkerResolver.resolveIndexed(graphContext, sampler, display.bindBoneName,
                            null, true);
            if (resolved != null) return new Matrix4f(resolved.modelMatrix());
        }
        return new Matrix4f();
    }
}

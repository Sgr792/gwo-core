package com.sgr792.gwo.client.render.scope;

import com.google.common.reflect.TypeToken;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.renderpearl.api.GpuFormat;
import com.sgr792.gwo.client.GltfModelCache;
import com.sgr792.gwo.client.camera.GunWeaponStatus;
import com.sgr792.gwo.client.render.GwoRenderTypes;
import com.sgr792.gwo.client.render.HandProjection;
import com.sgr792.gwo.client.render.context.GunRenderContext;
import com.sgr792.gwo.client.render.fx.PostPipeline;
import com.sgr792.gwo.client.render.gpu.BoneUniforms;
import com.sgr792.gwo.compat.IrisCompat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.renderer.RenderPassLayouts;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.resources.Identifier;
import net.minecraft.util.context.ContextKey;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.renderstate.RegisterRenderStateModifiersEvent;
import org.joml.Matrix4f;

@EventBusSubscriber(modid = "gwo", value = Dist.CLIENT)
public final class ThermalSightRenderer {
    private static final ContextKey<Boolean> HEAT = new ContextKey<>(Identifier.fromNamespaceAndPath("gwo", "heat"));
    private static TextureTarget bodies, scene;
    private static final ThermalForegroundDepth foreground = new ThermalForegroundDepth();
    private static SubmitNodeStorage pendingBodies;
    private static boolean ready;
    private static ScopeStencilRenderer.Target pendingLens;
    private static float pendingOpacity;
    private ThermalSightRenderer() {}

    // NeoForge resets render data after vanilla extraction, immediately before invoking modifiers.
    public static void registerState(RegisterRenderStateModifiersEvent event) {
        event.registerEntityModifier(new TypeToken<LivingEntityRenderer<LivingEntity, LivingEntityRenderState, ?>>() {},
                (entity, state) -> {
                    if (entity.isAlive() && !entity.isInvisible() && !entity.isSpectator()
                            && !(entity instanceof ArmorStand) && entity != Minecraft.getInstance().getCameraEntity()) {
                        state.setRenderData(HEAT, true);
                    }
                });
    }

    public static boolean shouldCapture(LivingEntityRenderState state) {
        return collecting() && Boolean.TRUE.equals(state.getRenderData(HEAT));
    }

    // Entity submission now precedes AfterSky. Start collection before LevelRenderer.render.
    public static void beginLevel() {
        ready = false;
        pendingLens = null;
        foreground.resetFrame();
        var mc = Minecraft.getInstance();
        pendingBodies = mc.player != null && mc.gui.screen() == null && mc.options.getCameraType().isFirstPerson()
                && GunWeaponStatus.INSTANCE.thermalSightActive() ? new SubmitNodeStorage() : null;
    }

    public static boolean collecting() {
        return pendingBodies != null && RenderSystem.isRenderingLevel && !IrisCompat.isRenderingShadowPass();
    }

    public static <S extends LivingEntityRenderState> void captureBody(S state, EntityModel<? super S> model,
                                                                      Identifier texture, PoseStack pose) {
        pendingBodies.submitModel(model, state, pose, GwoRenderTypes.thermal(texture), state.lightCoords, 0, 0);
    }

    @SubscribeEvent
    public static void onStage(RenderLevelStageEvent.AfterLevel event) {
        if (pendingBodies == null || IrisCompat.isRenderingShadowPass()) return;
        var nodes = pendingBodies;
        pendingBodies = null;
        var game = Minecraft.getInstance().gameRenderer;
        var main = game.mainRenderTarget();
        if (main.width <= 0 || main.height <= 0) return;
        if (bodies == null || bodies.width != main.width || bodies.height != main.height) {
            releaseTargets();
            bodies = new TextureTarget("GWO heat", main.width, main.height, GpuFormat.RGBA8_UNORM, GpuFormat.D32_FLOAT);
            scene = new TextureTarget("GWO cold", main.width, main.height, GpuFormat.RGBA8_UNORM, GpuFormat.D32_FLOAT);
        }
        scene.copyDepthFrom(main);
        scene.copyColorFrom(main);
        var device = RenderSystem.getDevice();
        device.createCommandEncoder().clearColorAndDepthTextures(bodies.getColorTexture(), new org.joml.Vector4f(0.0F),
                bodies.getDepthTexture(), 0.0);
        var view = RenderSystem.getModelViewStack();
        view.pushMatrix().set(event.getModelViewMatrix());
        try (var frame = game.featureRenderDispatcher().prepareFrame(nodes);
             var pass = device.createCommandEncoder().createRenderPass(() -> "GWO heat mask",
                     RenderPassLayouts.COLOR_DEPTH, bodies.getColorTextureView(), bodies.getDepthTextureView())) {
            RenderSystem.bindDefaultUniforms(pass);
            FeatureRenderDispatcher.renderAllFeatures(pass, frame);
        } finally {
            view.popMatrix();
        }
        ready = true;
    }

    public static void renderLens(GltfModelCache.BakedGltfModel model, String stencilNode,
                                  GunRenderContext context, float opacity) {
        if (!ready || IrisCompat.isRenderingShadowPass()) return;
        var view = new Matrix4f(context.poseStack().last().pose());
        var projection = HandProjection.matrix();
        pendingLens = model.hasNativePose()
                ? ScopeStencilRenderer.nativeTarget(model, stencilNode, view, projection, false)
                : new ScopeStencilRenderer.Target(ScopeStencilRenderer.projectVertices(model, stencilNode, view, projection), false);
        pendingOpacity = opacity;
        foreground.begin(pendingLens);
    }

    public static void afterOpaqueWeapon() {
        if (pendingLens != null) foreground.finish();
    }

    public static void compositeAfterShaders() {
        var target = pendingLens;
        pendingLens = null;
        if (target == null || !ready) return;
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.gui.screen() != null || !mc.options.getCameraType().isFirstPerson()
                || !GunWeaponStatus.INSTANCE.thermalSightActive()) return;
        var main = mc.gameRenderer.mainRenderTarget();
        if (main.width != scene.width || main.height != scene.height) return;
        if (IrisCompat.isShaderPackInUse()) scene.copyColorFrom(main);
        var lens = ScopeStencilRenderer.begin(target, true);
        if (lens == null) return;
        try {
            var device = RenderSystem.getDevice();
            var params = BoneUniforms.write(device, device.createCommandEncoder(), 32, b -> {
                foreground.region(b);
                b.putFloat(16, 1).putFloat(20, 1).putFloat(24, 1).putFloat(28, pendingOpacity);
            });
            PostPipeline.THERMAL.draw(main.getColorTextureView(), params, scene.getColorTextureView(),
                    scene.getDepthTextureView(), bodies.getColorTextureView(), bodies.getDepthTextureView(),
                    foreground.depth(0, scene), foreground.depth(1, scene), lens.mask());
        } finally {
            ScopeStencilRenderer.end(lens);
        }
    }

    public static void releaseTargets() {
        foreground.close();
        if (bodies != null) bodies.destroyBuffers();
        if (scene != null) scene.destroyBuffers();
        bodies = scene = null;
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        ready = false;
        pendingBodies = null;
        pendingLens = null;
        releaseTargets();
    }
}

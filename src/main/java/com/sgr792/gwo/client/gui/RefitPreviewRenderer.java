package com.sgr792.gwo.client.gui;

import com.mojang.blaze3d.vertex.PoseStack;
import com.sgr792.gwo.client.GltfGunRenderer;
import com.sgr792.gwo.client.render.GwoGeometryBatch;
import com.sgr792.gwo.client.render.context.GunRenderObject;
import com.sgr792.gwo.client.render.preview.RefitPreviewCamera;
import com.sgr792.gwo.modular.ModuleTree;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.pip.PictureInPictureRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.gui.pip.PictureInPictureRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.event.RegisterPictureInPictureRenderersEvent;
import org.joml.Quaternionf;

/** Isolated color and depth attachments keep preview depth out of the rest of the menu. */
public final class RefitPreviewRenderer extends PictureInPictureRenderer<RefitPreviewRenderer.State> {
    private final GltfGunRenderer renderer = new GltfGunRenderer();

    public record State(int x1, int y1, float scale, float x, float y, ScreenRectangle scissorArea,
                        ItemStack stack, GunRenderObject model, RefitPreviewCamera camera, String slot,
                        List<ModuleTree.Unit> units, float partialTick) implements PictureInPictureRenderState {
        @Override public int x0() { return 0; }
        @Override public int y0() { return 0; }
        @Override public ScreenRectangle bounds() {
            return PictureInPictureRenderState.getBounds(0, 0, x1, y1, scissorArea);
        }
    }

    public static void register(RegisterPictureInPictureRenderersEvent event) {
        event.register(State.class, RefitPreviewRenderer::new);
    }

    static void extract(GuiGraphicsExtractor gui, ItemStack stack, GunRenderObject model, RefitPreviewCamera camera,
                        String slot, List<ModuleTree.Unit> units, float partialTick) {
        var pose = gui.pose();
        float scale = pose.m00();
        float x = (pose.m20() - gui.guiWidth() * .5F) / scale + RefitUiTransform.DESIGN_WIDTH * .46F;
        float y = (pose.m21() - gui.guiHeight() * .5F) / scale + RefitUiTransform.DESIGN_HEIGHT * .46F;
        gui.submitPictureInPictureRenderState(new State(gui.guiWidth(), gui.guiHeight(), scale, x, y,
                gui.peekScissorStack(), stack.copy(), model, camera, slot, List.copyOf(units), partialTick));
    }

    @Override public Class<State> getRenderStateClass() { return State.class; }
    @Override protected String getTextureLabel() { return "GWO refit preview"; }
    @Override protected float getTranslateY(int height, int guiScale) { return height * .5F; }

    @Override protected void renderToTexture(State state, PoseStack poses, SubmitNodeCollector collector) {
        poses.translate(state.x, state.y, 0);
        // The picture-in-picture projection already reverses the Z axis.
        poses.scale(8.0F, -8.0F, -8.0F);
        poses.rotate(new Quaternionf().rotationY((float) Math.PI));
        state.camera.begin(poses, state.slot, state.units);
        try (var buffers = new GwoGeometryBatch(collector)) {
            renderer.renderModifyScreen(state.stack, state.model, poses, buffers, 0x00F000F0,
                    OverlayTexture.NO_OVERLAY, state.partialTick, state.camera);
        }
    }
}

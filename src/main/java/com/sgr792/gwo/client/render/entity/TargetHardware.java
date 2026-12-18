package com.sgr792.gwo.client.render.entity;

import com.mojang.blaze3d.vertex.PoseStack;
import java.util.ArrayList;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.model.standalone.SimpleUnbakedStandaloneModel;
import net.neoforged.neoforge.client.model.standalone.StandaloneModelKey;

/** Standalone JSON parts have no world block state. Resolve the key again after model reload. */
final class TargetHardware {
    private static final int[] WHITE = {-1};
    private final Identifier id;
    private final StandaloneModelKey<BlockStateModel> key;

    TargetHardware(String name) {
        id = Identifier.fromNamespaceAndPath("gwo", "item/" + name);
        key = new StandaloneModelKey<>(id::toString);
    }

    void register(ModelEvent.RegisterStandalone event) {
        event.register(key, SimpleUnbakedStandaloneModel.blockStateModel(id));
    }

    @SuppressWarnings("deprecation")
    void submit(PoseStack poses, SubmitNodeCollector collector, boolean cutout, int light, int outline) {
        var model = Minecraft.getInstance().getModelManager().getStandaloneModel(key);
        var parts = new ArrayList<BlockStateModelPart>(1);
        model.collectParts(RandomSource.create(42L), parts);
        collector.submitBlockModel(poses, cutout ? RenderTypes.cutoutMovingBlock() : RenderTypes.solidMovingBlock(),
                parts, WHITE, light, OverlayTexture.NO_OVERLAY, outline);
    }
}

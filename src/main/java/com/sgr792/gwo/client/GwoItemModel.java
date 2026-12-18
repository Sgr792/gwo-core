package com.sgr792.gwo.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.serialization.MapCodec;
import com.sgr792.gwo.client.render.GwoGeometryBatch;
import com.sgr792.gwo.client.thirdperson.ThirdPersonRenderOwner;
import java.lang.ref.WeakReference;
import java.util.function.Consumer;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.item.ItemModel;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.special.SpecialModelRenderer;
import net.minecraft.client.resources.model.ResolvableModel;
import net.minecraft.world.entity.ItemOwner;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/** 26.4 replacement for the builtin/entity extension and renderStatic owner hook.
 * The resolver supplies the owner and display context before layer submission.
 */
final class GwoItemModel implements ItemModel, SpecialModelRenderer<GwoItemModel.Frame> {
    record Unbaked() implements ItemModel.Unbaked {
        static final MapCodec<Unbaked> CODEC = MapCodec.unit(new Unbaked());

        @Override public MapCodec<Unbaked> type() { return CODEC; }

        // The actual glTF and icon are selected by GWO after content-pack resolution.
        @Override public void resolveDependencies(ResolvableModel.Resolver resolver) {}

        @Override public ItemModel bake(ItemModel.BakingContext context, Matrix4fc transformation) {
            return new GwoItemModel(transformation);
        }
    }

    record Frame(ItemStack item, ItemDisplayContext context, WeakReference<LivingEntity> owner) {}

    private final Matrix4fc transform;
    private final Vector3fc[] extents = new Vector3fc[8];

    private GwoItemModel(Matrix4fc transform) {
        this.transform = new Matrix4f(transform);
        // Match the unit item space expected by GltfDisplayTransforms. Ground clearance
        // is subsequently refined using the actual model and attachment geometry.
        for (int i = 0; i < extents.length; ++i)
            extents[i] = new Vector3f(i & 1, (i >> 1) & 1, (i >> 2) & 1);
    }

    @Override public void update(ItemStackRenderState output, ItemStack stack, ItemModelResolver resolver,
                                 ItemDisplayContext display, ClientLevel level, ItemOwner owner, int seed) {
        ItemStack copy = stack.copy();
        LivingEntity entity = owner == null ? null : owner.asLivingEntity();
        output.appendModelIdentityElement(this);
        output.appendModelIdentityElement(display);
        output.appendModelIdentityElement(copy.getItem());
        output.appendModelIdentityElement(copy.getComponents());
        var layer = output.newLayer();
        layer.setLocalTransform(transform);
        layer.setExtents(() -> extents);
        layer.setUsesBlockLight(true);
        layer.setupSpecialModel(this, new Frame(copy, display, new WeakReference<>(entity)));
    }

    @Override public Frame extractArgument(ItemStack stack) {
        return new Frame(stack.copy(), ItemDisplayContext.NONE, new WeakReference<>(null));
    }

    @Override public void getExtents(Consumer<Vector3fc> output) {
        for (var corner : extents) output.accept(corner);
    }

    @Override public void submit(Frame frame, PoseStack poses, SubmitNodeCollector collector,
                                 int light, int overlay, boolean foil, int outline) {
        if (frame == null) return;
        try (var owner = ThirdPersonRenderOwner.pushEntity(frame.owner().get());
             var batch = new GwoGeometryBatch(collector)) {
            ClientEvents.GUN_RENDERER.renderByItem(frame.item(), frame.context(), poses, batch, light, overlay);
        }
    }
}

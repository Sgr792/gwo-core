package com.sgr792.gwo.client;

import net.minecraft.client.renderer.rendertype.RenderTypes;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import com.sgr792.gwo.GwoMod;
import com.sgr792.gwo.client.model.bone.ModelBounds;
import com.sgr792.gwo.client.animation.GunAnimationSetCache;
import com.sgr792.gwo.client.animation.GunAnimationCache;
import com.sgr792.gwo.client.runtime.ClientModuleTreeCache;
import com.sgr792.gwo.client.render.GwoRenderPass;
import com.sgr792.gwo.client.render.gpu.BufferedGltfModelRenderer;
import com.sgr792.gwo.client.render.gpu.GltfRenderMaterial;
import com.sgr792.gwo.client.render.context.GunRenderContext;
import com.sgr792.gwo.content.AmmoContentRegistry;
import com.sgr792.gwo.content.CreativeContentIndex;
import com.sgr792.gwo.content.WeaponContentRegistry;
import com.sgr792.gwo.item.ContentWeaponItem;
import com.sgr792.gwo.item.GunData;
import com.sgr792.gwo.workbench.WorkbenchEntity;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import com.sgr792.gwo.client.render.GwoGeometryBatch;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import java.util.List;
import java.util.WeakHashMap;

public final class WorkbenchTableModel {
    private final GltfGunRenderer guns = new GltfGunRenderer();
    private final WeakHashMap<WorkbenchEntity, Display> displays = new WeakHashMap<>();
    private static WorkbenchPreviewCamera placing;
    static void placeGun(GunRenderContext context) {
        if (placing != null) placing.applyTable(context);
    }

    public interface Snapshot {
        void submit(PoseStack poses, GwoGeometryBatch buffers, int light);
    }

    public Snapshot extract(WorkbenchEntity bench) {
        if (!(bench.getLevel() instanceof ClientLevel level)) return null;
        var view = WorkbenchView.at(level, bench.getBlockPos());
        var stack = bench.displayedStack();
        var pickup = view != null && view.beginOutput(stack) ? view : null;
        if (stack.isEmpty() && view != null) stack = view.selection();
        if (stack.isEmpty()) { displays.remove(bench); return null; }
        var display = displays.computeIfAbsent(bench, ignored -> new Display());
        var selected = stack.copy();
        float angle = view == null ? 0 : view.objectAngle();
        return (poses, buffers, light) -> display.render(level, angle, pickup, selected, poses, buffers, light);
    }

    private final class Display {
        private final WorkbenchPreviewCamera camera = new WorkbenchPreviewCamera();
        private GunAnimationCache.AnimationSet idle = GunAnimationCache.empty();
        private ItemStack lastPart;
        private Identifier mesh, texture;
        private float partLength;
        private GltfModelCache.BakedGltfModel baked;
        private ModelBounds bounds;
        private List<ModelBounds> partBounds = List.of();
        private static final List<ModelBounds> ICON_BOUNDS = List.of(new ModelBounds(-.5f,-.5f,-.05f,.5f,.5f,.05f));

        void render(ClientLevel level, float angle, WorkbenchView pickup, ItemStack stack,
                    PoseStack poses, GwoGeometryBatch buffers, int light) {
            poses.pushPose();
            try {
                poses.translate(0, 15.84/16, -.065);
                poses.rotate(Axis.YP.rotationDegrees(WorkbenchPreviewCamera.TABLE_YAW + angle));
                if (stack.getItem() instanceof ContentWeaponItem) {
                    if (!gunReady(stack)) {
                        if (pickup != null) {
                            poses.translate(0, .025, 0);
                            poses.rotate(Axis.XP.rotationDegrees(-90));
                            poses.scale(.36f, .36f, .36f);
                            pickup.recordOutput(poses.last().pose(), ICON_BOUNDS);
                            poses.translate(-.5f, -.5f, 0);
                            guns.renderByItem(stack, ItemDisplayContext.GUI, poses, buffers, light, OverlayTexture.NO_OVERLAY);
                        }
                        return;
                    }
                    camera.beginTable(poses);
                    var previous = placing;
                    placing = camera;
                    try {
                        guns.renderWorkbenchTable(stack, poses, buffers, light, OverlayTexture.NO_OVERLAY, idle);
                        if (pickup != null) camera.recordOutput(pickup);
                    } finally { placing = previous; }
                } else if (!renderPart(stack, poses, buffers, light, pickup)) {
                    poses.translate(0,.025,0);
                    poses.rotate(Axis.XP.rotationDegrees(90));
                    poses.scale(partLength,partLength,partLength*.45f);
                    if (pickup != null) pickup.recordOutput(poses.last().pose(), ICON_BOUNDS);
                    var item = new net.minecraft.client.renderer.item.ItemStackRenderState();
                    Minecraft.getInstance().getItemModelResolver()
                            .updateForTopItem(item, stack, ItemDisplayContext.FIXED, level, null, 0);
                    buffers.submitItem(item, poses, light, OverlayTexture.NO_OVERLAY);
                }
            } finally { poses.popPose(); }
        }

        private boolean gunReady(ItemStack stack) {
            var gun = WeaponContentRegistry.get(GunData.contentId(stack));
            if (gun == null || gun.gltfModel() == null) return true;
            var receiver = GltfModelCache.getGunIfReady(gun.gltfModel());
            if (receiver == null) return !GltfModelCache.failureReason(gun.gltfModel(), true).isEmpty();
            var frame = GunAnimationSetCache.workbenchIdle(receiver, gun);
            boolean ready = StaticGunDisplay.assembliesReady(receiver, gun, ClientModuleTreeCache.get(stack));
            if (!ready || !frame.isDone()) return false;
            idle = frame.isCompletedExceptionally() ? GunAnimationCache.empty() : frame.getNow(GunAnimationCache.empty());
            return true;
        }

        private void selectPart(ItemStack stack) {
            lastPart = stack;
            mesh = texture = null;
            baked = null;
            bounds = null;
            partLength = .22f;
            if (stack.is(GwoMod.AMMO.get())) {
                partLength = .10f;
                var ammo = AmmoContentRegistry.get(GunData.contentId(stack));
                if (ammo != null && ammo.models() != null && ammo.models().cartridge() != null) {
                    var cartridge = ammo.models().cartridge();
                    mesh = cartridge.model();
                    texture = cartridge.texture();
                }
            } else if (stack.is(GwoMod.ATTACHMENT.get())) {
                String id = GunData.attachmentId(stack);
                for (var entry : CreativeContentIndex.current().attachments()) {
                    if (entry.globalId().equals(id)) {
                        partLength = switch (entry.category()) {
                            case "cosmetic" -> .11f;
                            case "laser" -> .15f;
                            case "rear_grip", "underbarrel" -> .20f;
                            case "sight" -> .23f;
                            default -> .31f;
                        };
                        mesh = entry.module().model();
                        texture = entry.module().texture();
                        break;
                    }
                }
            }
        }

        private boolean renderPart(ItemStack stack, PoseStack poses, GwoGeometryBatch buffers, int light, WorkbenchView pickup) {
            if (stack != lastPart) selectPart(stack);
            if (mesh == null || texture == null) return false;
            var model = GltfModelCache.getIfReady(mesh);
            if (model == null || model.isEmpty()) return false;
            if (model != baked) {
                baked = model;
                bounds = ModelPreviewBounds.measure(model);
                partBounds = bounds == null ? List.of() : List.of(bounds);
            }
            if (bounds == null) return false;
            float sx=bounds.maxX()-bounds.minX(), sy=bounds.maxY()-bounds.minY(), sz=bounds.maxZ()-bounds.minZ();
            float longest = Math.max(sx,Math.max(sy,sz));
            if (!(longest > 0) || !Float.isFinite(longest)) return false;
            float thickness = Math.min(sx,Math.min(sy,sz));
            float scale = partLength / longest;
            if (thickness > 0) scale = Math.min(scale,.11f/thickness);
            poses.pushPose();
            try {
                poses.translate(0, thickness*scale*.5f, 0);
                if (thickness < sy) {
                    poses.rotate((sx <= sz ? Axis.ZP : Axis.XP).rotationDegrees(90));
                }
                poses.scale(scale,scale,scale);
                poses.translate(-(bounds.minX()+sx*.5f), -(bounds.minY()+sy*.5f), -(bounds.minZ()+sz*.5f));
                if (pickup != null) pickup.recordOutput(poses.last().pose(), partBounds);
                Minecraft.getInstance().getTextureManager().getTexture(texture);
                if (model.hasNativeDrawable()) {
                    var previous = BufferedGltfModelRenderer.renderPass();
                    BufferedGltfModelRenderer.setRenderPass(GwoRenderPass.WORLD_ITEM);
                    try { return BufferedGltfModelRenderer.renderNativeRest(model,GltfRenderMaterial.of(texture),poses.last().pose(),light); }
                    finally { BufferedGltfModelRenderer.setRenderPass(previous); }
                }
                var vertices=buffers.getBuffer(RenderTypes.entityCutout(texture));
                for(var triangle:model.triangles()){
                    vertex(vertices,poses.last(),triangle.a(),light);
                    vertex(vertices,poses.last(),triangle.b(),light);
                    vertex(vertices,poses.last(),triangle.c(),light);
                    vertex(vertices,poses.last(),triangle.c(),light);
                }
                return true;
            } finally { poses.popPose(); }
        }

    }

    private static void vertex(VertexConsumer out,PoseStack.Pose pose,GltfModelCache.Vertex v,int light) {
        var p=v.position();var n=v.normal();
        out.addVertex(pose,p.x,p.y,p.z).setColor(-1).setUv(v.uv().x,v.uv().y)
            .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose,n.x,n.y,n.z);
    }
}

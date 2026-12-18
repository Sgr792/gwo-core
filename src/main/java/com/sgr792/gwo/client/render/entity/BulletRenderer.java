package com.sgr792.gwo.client.render.entity;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.sgr792.gwo.GwoMod;
import com.sgr792.gwo.compat.IrisCompat;
import com.sgr792.gwo.config.GwoClientConfig;
import com.sgr792.gwo.entity.projectile.BulletEntity;
import com.sgr792.gwo.client.render.fx.FxBudget;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import com.sgr792.gwo.client.render.GwoGeometryBatch;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.SubmitNodeCollector;
import org.joml.Vector3f;

public final class BulletRenderer extends EntityRenderer<BulletEntity, BulletRenderer.State> {
    private static final Identifier TEXTURE = Identifier.fromNamespaceAndPath(
            GwoMod.MOD_ID, "textures/entity/basic_bullet.png");

    public BulletRenderer(EntityRendererProvider.Context context) {
        super(context);
    }

    public static final class State extends EntityRenderState {
        private boolean firstPerson, localFirstPerson, embedded, tracerVisible;
        private int tick, shooterId, color;
        private long eventId;
        private float size, length;
        private Identifier ammo;
        private Vec3 origin, offset, direction, thirdOrigin, thirdDirection, velocity, motion;
    }

    @Override public State createRenderState() { return new State(); }

    @Override public void extractRenderState(BulletEntity entity, State state, float partialTick) {
        super.extractRenderState(entity, state, partialTick);
        FirstPersonTracerSnapshotManager.claim(entity);
        Minecraft minecraft = Minecraft.getInstance();
        state.firstPerson = minecraft.options.getCameraType() == CameraType.FIRST_PERSON;
        state.shooterId = entity.getShooterId();
        state.localFirstPerson = state.firstPerson && minecraft.player != null
                && minecraft.player.getId() == state.shooterId;
        if (!state.localFirstPerson) ThirdPersonTracerPoseManager.claim(entity);
        state.embedded = entity.isEmbedded();
        state.tracerVisible = entity.isTracerVisible();
        state.tick = entity.tickCount;
        state.ammo = entity.getAmmoId();
        state.origin = entity.getFirstPersonShotOrigin();
        state.offset = entity.getFirstPersonRenderOffset();
        state.direction = entity.getFirstPersonGunDirection();
        state.thirdOrigin = entity.getThirdPersonMuzzleOrigin();
        state.thirdDirection = entity.getThirdPersonGunDirection();
        state.velocity = entity.renderDirection();
        state.motion = entity.getDeltaMovement();
        state.length = entity.getTracerLengthMultiplier();
        state.size = entity.getTracerSizeMultiplier();
        state.color = entity.getTracerColor();
        state.eventId = entity.getFireEventId();
    }

    @Override public void submit(State state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera) {
        if (IrisCompat.isRenderingShadowPass()) return;
        try (var buffers = new GwoGeometryBatch(collector)) {
            draw(state, poseStack, buffers, camera.pos);
        }
        super.submit(state, poseStack, collector, camera);
    }

    private void draw(State state, PoseStack poseStack, GwoGeometryBatch buffers, Vec3 cameraWorld) {
        int packedLight = state.lightCoords;
        boolean firstPerson = state.firstPerson;
        boolean localFirstPerson = state.localFirstPerson;
        Vector3f cameraRelative = poseStack.last().pose().getTranslation(new Vector3f());
        float cameraDistance = cameraRelative.length();
        boolean renderProjectile = ProjectileModelRenderer.hasRenderableModel(state.ammo)
                && ProjectileModelRenderer.shouldRender(firstPerson && !state.embedded, cameraDistance);
        Vec3 shotOrigin = state.origin;
        Vec3 muzzleOffset = state.offset;
        Vec3 firstPersonGunDirection = state.direction;
        Vec3 thirdPersonMuzzle = state.thirdOrigin;
        Vec3 thirdPersonDirection = state.thirdDirection;
        Vec3 ballisticWorld = cameraWorld.add(
                cameraRelative.x(), cameraRelative.y(), cameraRelative.z());
        Vec3 visualOrigin = localFirstPerson ? shotOrigin : thirdPersonMuzzle;
        double traveledDistance = TracerRenderHelper.traveledDistance(
                ballisticWorld, visualOrigin);
        boolean firstPersonTracerEnabled = !localFirstPerson
                || GwoClientConfig.FIRST_PERSON_BULLET_TRACER.get();
        boolean renderTracer = state.tracerVisible && firstPersonTracerEnabled
                && (!localFirstPerson || shotOrigin != null && muzzleOffset != null)
                && (localFirstPerson || thirdPersonMuzzle != null && thirdPersonDirection != null)
                && TracerRenderHelper.tracerVisible(state.tick, traveledDistance);
        if (!renderProjectile && !renderTracer) return;
        Vector3f velocity = state.velocity.toVector3f();
        if (velocity.lengthSquared() < 1.0E-6F) return;
        float yaw = (float) (Mth.atan2(velocity.x, velocity.z) * (180.0F / Math.PI));
        float horizontal = (float) Math.sqrt(velocity.x * velocity.x + velocity.z * velocity.z);
        float pitch = (float) (Mth.atan2(velocity.y, horizontal) * (180.0F / Math.PI));
        if (renderProjectile) {
            poseStack.pushPose();
            TracerRenderHelper.applyTracerRotation(poseStack, yaw, pitch);
            ProjectileModelRenderer.render(state.ammo, firstPerson && !state.embedded, cameraDistance, poseStack, buffers, packedLight);
            poseStack.popPose();
        }
        if (renderTracer) {
            double cameraDistanceSquared = cameraDistance * cameraDistance;
            FxBudget.Priority priority = FxBudget.priority(localFirstPerson, cameraDistanceSquared);
            if (!FxBudget.allow(FxBudget.Kind.TRACER, priority,
                    cameraDistanceSquared, true)) {
                renderTracer = false;
            }
        }
        if (renderTracer) {
                double visibleLength = TracerRenderHelper.visibleTrailLength(
                        state.motion.length(), traveledDistance,
                        state.length);
                TracerRenderHelper.TracerSegment segment = localFirstPerson
                        ? TracerRenderHelper.firstPersonSegment(
                        ballisticWorld, state.motion, shotOrigin, muzzleOffset,
                        firstPersonGunDirection,
                        visibleLength)
                        : TracerRenderHelper.thirdPersonGunSegment(
                        thirdPersonMuzzle, thirdPersonDirection, traveledDistance, visibleLength);
                if (segment == null || segment.length() <= 1.0E-6D) {
                    return;
                }
                double segmentX = segment.head().x - segment.tail().x;
                double segmentY = segment.head().y - segment.tail().y;
                double segmentZ = segment.head().z - segment.tail().z;
                float segmentYaw = (float) (Mth.atan2(
                        segmentX, segmentZ) * (180.0F / Math.PI));
                float segmentHorizontal = (float) Math.sqrt(
                        segmentX * segmentX + segmentZ * segmentZ);
                float segmentPitch = (float) (Mth.atan2(
                        segmentY, segmentHorizontal) * (180.0F / Math.PI));
                poseStack.pushPose();
                poseStack.translate(segment.head().x - ballisticWorld.x,
                        segment.head().y - ballisticWorld.y,
                        segment.head().z - ballisticWorld.z);
                TracerRenderHelper.applyTracerRotation(poseStack, segmentYaw, segmentPitch);
                VertexConsumer consumer = buffers.getBuffer(TracerRenderHelper.tracerRenderType());
                TracerRenderHelper.renderTracerModelWithLength(
                        poseStack, consumer, segment.length(), cameraDistance,
                        state.size, state.color);
                SniperSmokeRibbon.markTracerRendered(state.shooterId, state.eventId);
                poseStack.popPose();
        }
    }

}

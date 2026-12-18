package com.sgr792.gwo.client.render.fx;

import com.sgr792.gwo.client.render.GwoGeometryBatch;
import com.sgr792.gwo.client.render.GwoEffectBatch;
import com.sgr792.gwo.client.render.HandProjection;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.sgr792.gwo.client.animation.RuntimeGunState;
import com.sgr792.gwo.client.camera.GunWeaponStatus;
import com.sgr792.gwo.client.render.GwoRenderTypes;
import com.sgr792.gwo.client.render.delayed.Stage;
import com.sgr792.gwo.client.render.delayed.Task;
import com.sgr792.gwo.client.render.entity.TrainingDummyRenderer;
import com.sgr792.gwo.compat.IrisCompat;
import com.sgr792.gwo.entity.target.MovingTargetCart;
import com.sgr792.gwo.entity.target.StrawTargetCart;
import com.sgr792.gwo.entity.target.TargetCartRailPose;
import com.sgr792.gwo.entity.target.TrainingDummy;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

public final class LaserEffectRenderer {
    private static final int LASER_CAP_SEGMENTS = 12;
    private static final Identifier WHITE_TEXTURE =
            Identifier.withDefaultNamespace("textures/misc/white.png");
    private static final Matrix4f WORLD_PROJECTION = new Matrix4f();
    private static final LaserHitCache HIT_CACHE = new LaserHitCache();
    private static final Map<UUID, Entity> OWNER_CACHE = new HashMap<>();
    private static final ThreadLocal<RenderScratch> RENDER_SCRATCH =
            ThreadLocal.withInitial(RenderScratch::new);
    private static LevelAccessor cachedLevel;
    private static boolean worldProjectionReady;
    private static boolean initialized;

    private LaserEffectRenderer() {
    }

    public static void init() {
        if (initialized) return;
        initialized = true;
        Stage.HIGH.addTask(new Task(LaserEffectRenderer::captureWorldProjection).forever());
    }

    /**
     * Draws the local player's laser in the same hand pass that produced the emitter matrix.
     * AFTER_LEVEL runs before the hand pass, so deferring this pose to the world renderer would
     * make the beam use a previous-frame gun transform and visibly detach during animation.
     */
    public static void renderFirstPerson(String nodeId, Matrix4f emitterPose, GwoGeometryBatch buffers,
                                         int color, float range, float beamWidth, float beamAlpha,
                                         float dotSize, float dotAlpha, Vector3f forwardAxis) {
        renderAttached(nodeId, emitterPose, buffers, true, false, null, color, range, beamWidth, beamAlpha,
                dotSize, dotAlpha, forwardAxis);
    }

    /** Draws a second local-beam pass clipped by the active magnified-scope stencil. */
    public static void renderFirstPersonScopeOverlay(String nodeId, Matrix4f emitterPose, GwoGeometryBatch buffers,
                                                     int color, float range, float beamWidth, float beamAlpha,
                                                     float dotSize, float dotAlpha, Vector3f forwardAxis) {
        renderAttached(nodeId, emitterPose, buffers, true, true, null, color, range, beamWidth, beamAlpha,
                dotSize, dotAlpha, forwardAxis);
    }

    /** Draws a remote player's laser from the exact module/tag pose used by that entity render. */
    public static void renderThirdPerson(String nodeId, Matrix4f emitterPose, GwoGeometryBatch buffers,
                                         UUID ownerId, int color, float range, float beamWidth, float beamAlpha,
                                         float dotSize, float dotAlpha, Vector3f forwardAxis) {
        renderAttached(nodeId, emitterPose, buffers, false, false, ownerId, color, range, beamWidth, beamAlpha,
                dotSize, dotAlpha, forwardAxis);
    }

    private static void renderAttached(String nodeId, Matrix4f emitterPose, GwoGeometryBatch buffers,
                                       boolean firstPerson, boolean scopeOverlay, UUID ownerId,
                                       int color, float range, float beamWidth, float beamAlpha,
                                       float dotSize, float dotAlpha, Vector3f forwardAxis) {
        if (nodeId == null || nodeId.isBlank() || emitterPose == null || buffers == null
                || IrisCompat.isRenderingShadowPass()) return;
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || minecraft.player == null || firstPerson && !worldProjectionReady) return;
        if (cachedLevel != minecraft.level) resetLevelCache(minecraft.level);

        RenderScratch scratch = RENDER_SCRATCH.get();
        Matrix4f currentProjection = scratch.currentProjection.set(firstPerson ? HandProjection.matrix() : WORLD_PROJECTION);
        Vector3f handStart = emitterPose.transformPosition(scratch.handStart.zero());
        Vector3f axis = forwardAxis == null
                ? scratch.axis.set(1.0F, 0.0F, 0.0F) : scratch.axis.set(forwardAxis);
        Vector3f handDirection = emitterPose.transformDirection(scratch.handDirection.set(axis));
        if (handDirection.lengthSquared() < 1.0E-8F) return;
        handDirection.normalize();

        Camera camera = minecraft.gameRenderer.mainCamera();
        Vector3f worldStartOffset = firstPerson
                ? handToWorldView(handStart, currentProjection, scratch.worldStartOffset)
                : scratch.worldStartOffset.set(handStart);
        Vector3f worldDirection = firstPerson
                ? handToWorldView(handDirection, currentProjection, scratch.worldDirection).normalize()
                : scratch.worldDirection.set(handDirection);
        worldStartOffset.rotate(camera.rotation());
        worldDirection.rotate(camera.rotation()).normalize();
        Vec3 cameraPosition = camera.position();

        NodeState state = scratch.state.reset();
        state.ownerId = ownerId;
        state.start = cameraPosition.add(worldStartOffset.x, worldStartOffset.y, worldStartOffset.z);
        state.direction = new Vec3(worldDirection.x, worldDirection.y, worldDirection.z).normalize();
        state.color = color;
        state.range = Math.clamp(range, 0.5F, 256.0F);
        state.beamWidth = Math.clamp(beamWidth, 0.0005F, 0.1F);
        state.beamAlpha = Math.clamp(beamAlpha, 0.0F, 1.0F);
        state.dotSize = Math.clamp(dotSize, 0.002F, 0.25F);
        state.dotAlpha = Math.clamp(dotAlpha, 0.0F, 1.0F);
        if (!firstPerson) {
            double renderDistance = Math.max(2, minecraft.options.getEffectiveRenderDistance()) * 16.0D + 8.0D;
            if (cameraPosition.distanceToSqr(state.start) > renderDistance * renderDistance) return;
            updateHit(minecraft, nodeId, state);
        } else if (!updateFirstPersonHit(minecraft, nodeId, state, scratch, camera)) {
            return;
        }

        Vec3 handEnd = worldToView(state.end.subtract(cameraPosition), camera, currentProjection, firstPerson);
        Matrix4f inverseEmitter = scratch.inverseEmitter.set(emitterPose).invert();
        Vector3f localEnd = inverseEmitter.transformPosition(
                scratch.localEnd.set((float) handEnd.x, (float) handEnd.y, (float) handEnd.z));
        Vector3f localCamera = inverseEmitter.transformPosition(scratch.localCamera.zero());
        float emitterScale = Math.max(1.0E-6F,
                emitterPose.transformDirection(scratch.emitterAxis.set(axis).normalize()).length());
        NodeState drawState = scratch.drawState.reset();
        drawState.start = Vec3.ZERO;
        drawState.end = new Vec3(localEnd.x, localEnd.y, localEnd.z);
        drawState.color = state.color;
        float screenScale = firstPerson
                ? projectionScale(WORLD_PROJECTION.m00(), currentProjection.m00()) : 1.0F;
        // Both halves of a magnified-scope laser deliberately use the same geometry and width.
        // The stencil only decides which pass owns each pixel; it must not change the beam shape.
        drawState.beamWidth = state.beamWidth * screenScale / emitterScale;
        drawState.beamAlpha = state.beamAlpha;
        drawState.dotSize = state.dotSize * screenScale / emitterScale;
        drawState.dotAlpha = state.dotAlpha;
        drawState.hit = state.hit;
        if (state.hit && state.hitNormal != null) {
            SurfaceDot dot = surfaceDot(state.end, state.hitNormal, state.direction,
                    state.dotSize, state.start.distanceTo(state.end));
            drawState.dotCenter = toEmitterPoint(dot.center(), cameraPosition, camera, currentProjection,
                    firstPerson, inverseEmitter);
            drawState.dotRight = toEmitterPoint(dot.center().add(dot.right()), cameraPosition, camera,
                    currentProjection, firstPerson, inverseEmitter).subtract(drawState.dotCenter);
            drawState.dotUp = toEmitterPoint(dot.center().add(dot.up()), cameraPosition, camera,
                    currentProjection, firstPerson, inverseEmitter).subtract(drawState.dotCenter);
        }
        // Keep a small authored halo even with shaders. Relying on bloom alone makes a
        // sub-pixel near segment lose its glow inside a magnified scope, while retaining the
        // vanilla 2.4x halo makes the whole beam bloom twice and appear too wide.
        boolean shaderPackInUse = IrisCompat.isShaderPackInUse();
        drawState.haloWidthScale = haloWidthScale(shaderPackInUse);
        drawState.haloAlphaScale = haloAlphaScale(shaderPackInUse);

        if (scopeOverlay) {
            // The physical emitter can sit behind the ocular's near clipping region. Extend only
            // the stencil-clipped optical copy toward the eye so the visible line reaches the
            // gun-side edge of the lens. The real ray and ordinary pass still start at tag_laser.
            drawState.start = scopeOverlayOpticalStart(drawState.start, drawState.end,
                    new Vec3(localCamera.x, localCamera.y, localCamera.z));
        }

        // Ordinary first-person and remote beams keep scene depth. Only the second pass drawn
        // while the magnified-scope stencil is active ignores weapon depth, so folded sights
        // cannot cover the beam inside the ocular and nothing changes outside it.
        // Remote beams are submitted during entity rendering, before the complete scene depth
        // exists. Keep that path deferred; only the finished hand pass can capture final occlusion.
        try (var laserLayer = firstPerson ? IrisLaserLayer.begin() : null) {
            RenderType renderType = scopeOverlay
                    ? GwoRenderTypes.getScopeLaserOverlay(WHITE_TEXTURE)
                    : GwoRenderTypes.getLaser(WHITE_TEXTURE);
            RenderType capRenderType = scopeOverlay
                    ? GwoRenderTypes.getScopeLaserCapOverlay(WHITE_TEXTURE)
                    : GwoRenderTypes.getLaserCap(WHITE_TEXTURE);
            java.util.function.Consumer<GwoGeometryBatch> draw = targetBuffers -> {
                VertexConsumer consumer = targetBuffers.getBuffer(renderType);
                emitBeam(consumer, emitterPose, drawState,
                        new Vec3(localCamera.x, localCamera.y, localCamera.z));
                if (firstPerson) {
                    targetBuffers.endBatch(renderType);
                }
                VertexConsumer capConsumer = targetBuffers.getBuffer(capRenderType);
                Vector3f localRight = inverseEmitter.transformDirection(scratch.localRight.set(1.0F, 0.0F, 0.0F))
                        .normalize();
                Vector3f localUp = inverseEmitter.transformDirection(scratch.localUp.set(0.0F, 1.0F, 0.0F))
                        .normalize();
                emitBeamCaps(capConsumer, emitterPose, drawState, localRight, localUp);
                if (drawState.hit) {
                    emitDot(capConsumer, emitterPose, drawState,
                            localRight, localUp);
                }
                if (firstPerson) {
                    targetBuffers.endBatch(capRenderType);
                }
            };
            if (laserLayer != null) {
                GwoEffectBatch.render("GWO laser", null, laserLayer.color(), HandProjection.depth(), draw);
            } else {
                draw.accept(buffers);
            }
        }
    }

    private static Vector3f handToWorldView(Vector3f value, Matrix4f handProjection, Vector3f converted) {
        converted.set(value);
        converted.x *= projectionScale(handProjection.m00(), WORLD_PROJECTION.m00());
        converted.y *= projectionScale(handProjection.m11(), WORLD_PROJECTION.m11());
        return converted;
    }

    private static Vec3 worldToHandView(Vec3 worldOffset, Camera camera, Matrix4f handProjection) {
        RenderScratch scratch = RENDER_SCRATCH.get();
        Vector3f converted = scratch.viewVector
                .set((float) worldOffset.x, (float) worldOffset.y, (float) worldOffset.z)
                .rotate(scratch.inverseCameraRotation.set(camera.rotation()).conjugate());
        converted.x *= projectionScale(WORLD_PROJECTION.m00(), handProjection.m00());
        converted.y *= projectionScale(WORLD_PROJECTION.m11(), handProjection.m11());
        return new Vec3(converted.x, converted.y, converted.z);
    }

    private static Vec3 worldToView(Vec3 worldOffset, Camera camera, Matrix4f currentProjection,
                                    boolean firstPerson) {
        if (firstPerson) return worldToHandView(worldOffset, camera, currentProjection);
        RenderScratch scratch = RENDER_SCRATCH.get();
        Vector3f converted = scratch.viewVector
                .set((float) worldOffset.x, (float) worldOffset.y, (float) worldOffset.z)
                .rotate(scratch.inverseCameraRotation.set(camera.rotation()).conjugate());
        return new Vec3(converted.x, converted.y, converted.z);
    }

    static float projectionScale(float handProjectionAxis, float worldProjectionAxis) {
        if (!Float.isFinite(handProjectionAxis) || !Float.isFinite(worldProjectionAxis)
                || Math.abs(worldProjectionAxis) < 1.0E-6F) return 1.0F;
        return Math.clamp(handProjectionAxis / worldProjectionAxis, 0.1F, 10.0F);
    }

    static float haloWidthScale(boolean shaderPackInUse) {
        return shaderPackInUse ? 1.55F : 2.4F;
    }

    static float haloAlphaScale(boolean shaderPackInUse) {
        return shaderPackInUse ? 0.55F : 1.0F;
    }

    static Vec3 scopeOverlayOpticalStart(Vec3 start, Vec3 end, Vec3 camera) {
        if (start == null || end == null || camera == null) return start;
        Vec3 axis = end.subtract(start);
        if (axis.lengthSqr() < 1.0E-9D) return start;
        Vec3 forward = axis.normalize();
        double cameraBehindEmitter = start.subtract(camera).dot(forward);
        if (!Double.isFinite(cameraBehindEmitter) || cameraBehindEmitter <= 1.0E-4D) return start;
        double retainedDistance = Math.max(0.02D, cameraBehindEmitter * 0.05D);
        double extension = Math.max(0.0D, cameraBehindEmitter - retainedDistance);
        return start.subtract(forward.scale(extension));
    }

    private static void captureWorldProjection(RenderLevelStageEvent event) {
        if (!(event instanceof RenderLevelStageEvent.AfterLevel) || IrisCompat.isRenderingShadowPass()) return;
        WORLD_PROJECTION.set(event.getLevelRenderState().cameraRenderState.projectionMatrix);
        worldProjectionReady = true;
    }

    private static boolean updateFirstPersonHit(Minecraft minecraft, String nodeId, NodeState beam,
                                                RenderScratch scratch, Camera camera) {
        float partial = minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        GunWeaponStatus status = GunWeaponStatus.INSTANCE;
        float cant = RuntimeGunState.cantedAimProgress(partial);
        float weight = LaserReticle.blend(Math.max(status.aimingProgress(partial), cant));
        if (weight <= 0.0F) {
            updateHit(minecraft, nodeId, beam);
            return true;
        }

        // Both passes share the same reticle-relative surface sample for this frame.
        NodeState sight = scratch.sight.reset();
        sight.direction = LaserReticle.viewDirection(
                com.sgr792.gwo.client.runtime.RuntimeBonePoseCache.frameIndex(),
                status.opticAimProgress(partial), cant, WORLD_PROJECTION, scratch.currentProjection,
                camera.rotation(), scratch.viewVector);
        sight.start = LaserReticle.parallaxOrigin(camera.position(), beam.start, sight.direction,
                WORLD_PROJECTION, scratch.currentProjection);
        sight.range = beam.range;
        updateHit(minecraft, nodeId + ":view", sight);

        Vec3 direction = LaserReticle.follow(beam.start, beam.direction, sight.end, sight.direction, weight);
        if (direction == null) return false;
        beam.direction = direction;
        // Keep the model's emitter and check the segment for nearer cover, even at full ADS.
        double distance = beam.start.distanceTo(sight.end);
        boolean aligned = weight >= 1.0F && distance <= beam.range;
        if (aligned) beam.range = (float) distance;
        updateHit(minecraft, nodeId, beam);
        // A clip query ending exactly on a face can report a miss at its exclusive endpoint.
        if (aligned && !beam.hit) {
            beam.end = sight.end;
            beam.hit = sight.hit;
            beam.hitNormal = sight.hitNormal;
        }
        return true;
    }

    private static void updateHit(Minecraft minecraft, String nodeId, NodeState state) {
        long tick = minecraft.level.getGameTime();
        float partialTick = minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        long frame = com.sgr792.gwo.client.runtime.RuntimeBonePoseCache.frameIndex();
        LaserHitCache.Sample cached = HIT_CACHE.get(nodeId, tick, partialTick, frame,
                state.start, state.direction, state.range);
        if (cached == null) {
            HIT_CACHE.put(nodeId, tick, traceHit(minecraft, state, partialTick), frame,
                    state.start, state.direction, state.range);

            cached = HIT_CACHE.get(nodeId, tick, partialTick, frame,
                    state.start, state.direction, state.range);
        }
        if (cached == null) {
            state.end = state.start.add(state.direction.scale(state.range));
            state.hit = false;
            state.hitNormal = null;
            return;
        }
        // Share distance across render passes, while each pass keeps its own emitter pose.
        state.end = state.start.add(state.direction.scale(cached.distance()));
        state.hit = cached.hit();
        state.hitNormal = cached.normal();
    }

    private static LaserHitCache.Hit traceHit(Minecraft minecraft, NodeState state, float partialTick) {
        Vec3 intendedEnd = state.start.add(state.direction.scale(state.range));
        Entity source = sourceEntity(minecraft, state.ownerId);
        BlockHitResult blockHit = minecraft.level.clip(new ClipContext(
                state.start, intendedEnd, ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, source));
        Vec3 clippedEnd = blockHit.getType() == HitResult.Type.MISS ? intendedEnd : blockHit.getLocation();
        AABB search = new AABB(state.start, clippedEnd).inflate(1.0D);
        return exactEntityHit(minecraft, source, state, clippedEnd, search, partialTick, blockHit);
    }

    private static LaserHitCache.Hit exactEntityHit(Minecraft minecraft, Entity source, NodeState state,
                                                     Vec3 end, AABB search, float partialTick,
                                                     BlockHitResult blockHit) {
        Vec3 start = state.start;
        UUID ownerId = state.ownerId;
        boolean frameOnly = false;
        Entity nearestEntity = null;
        Vec3 nearestHit = null;
        Vec3 nearestNormal = null;
        double nearestDistanceSquared = Double.POSITIVE_INFINITY;
        for (Entity entity : minecraft.level.getEntities(source, search,
                candidate -> candidate != source
                        && (ownerId == null || !ownerId.equals(candidate.getUUID()))
                        && !candidate.isSpectator() && candidate.isPickable())) {
            Vec3 hit;
            Vec3 normal = null;
            if (entity instanceof TrainingDummy dummy) {
                if (dummy.folding()) continue;
                Vec3 origin;
                if (dummy.getVehicle() instanceof StrawTargetCart cart) {
                    // A moving board can cross a stationary ray between ticks, even after a miss.
                    frameOnly = true;
                    origin = TrainingDummyRenderer.mountedOrigin(cart, partialTick);
                } else {
                    origin = TargetCartRailPose.renderPosition(dummy, partialTick);
                }
                var surface = TrainingDummy.PlateHit.clip(start, end, origin, dummy.getYRot(), dummy.getScale());
                if (surface == null) continue;
                hit = surface.point();
                normal = surface.normal();
            } else {
                hit = entity instanceof MovingTargetCart cart ? cart.clipTarget(start, end).orElse(null)
                        : exactBoundsHit(entity.getBoundingBox(), start, end);
            }
            if (hit == null) continue;
            double distanceSquared = start.distanceToSqr(hit);
            if (distanceSquared >= nearestDistanceSquared) continue;
            nearestDistanceSquared = distanceSquared;
            nearestEntity = entity;
            nearestHit = hit;
            nearestNormal = normal;
        }
        if (nearestEntity == null) {
            if (blockHit.getType() == HitResult.Type.MISS) {
                return new LaserHitCache.Hit(state.range, null, false, frameOnly);
            }
            return new LaserHitCache.Hit(start.distanceTo(end),
                    blockHit.getDirection().getUnitVec3(), true, frameOnly);
        }
        if (nearestNormal == null) {
            AABB bounds = nearestEntity instanceof MovingTargetCart cart
                    ? cart.hitBoundsAt(nearestHit) : nearestEntity.getBoundingBox();
            nearestNormal = boundsNormal(bounds, nearestHit);
        }
        return new LaserHitCache.Hit(Math.sqrt(nearestDistanceSquared), nearestNormal, true, frameOnly);
    }

    static Vec3 exactBoundsHit(AABB bounds, Vec3 start, Vec3 end) {
        if (bounds == null || start == null || end == null) return null;
        return bounds.contains(start) ? start : bounds.clip(start, end).orElse(null);
    }

    private static Entity sourceEntity(Minecraft minecraft, UUID ownerId) {
        if (ownerId != null && minecraft.level != null) {
            Entity cached = OWNER_CACHE.get(ownerId);
            if (cached != null && !cached.isRemoved() && cached.level() == minecraft.level
                    && ownerId.equals(cached.getUUID())) {
                return cached;
            }
            Entity resolved = minecraft.level.getPlayerByUUID(ownerId);
            if (resolved != null) OWNER_CACHE.put(ownerId, resolved);
            if (resolved != null) return resolved;
        }
        return minecraft.player;
    }

    public static void onLevelUnload(LevelAccessor level) {
        if (cachedLevel != null && cachedLevel != level) return;
        resetLevelCache(null);
        LaserReticle.clear();
        worldProjectionReady = false;
    }

    public static void removeOwner(Entity owner) {
        UUID id = owner.getUUID();
        if (OWNER_CACHE.get(id) == owner) OWNER_CACHE.remove(id);
    }

    private static void resetLevelCache(LevelAccessor level) {
        cachedLevel = level;
        HIT_CACHE.clear();
        OWNER_CACHE.clear();
    }

    private static void emitBeam(VertexConsumer consumer, Matrix4f pose, NodeState state, Vec3 camera) {
        Vec3 axis = state.end.subtract(state.start);
        Vec3 forward = axis.normalize();
        Vec3 side = forward.cross(camera.subtract(state.start));
        if (side.lengthSqr() < 1.0E-7D) side = forward.cross(new Vec3(0.0D, 1.0D, 0.0D));
        if (side.lengthSqr() < 1.0E-7D) side = new Vec3(1.0D, 0.0D, 0.0D);
        side = side.normalize();
        Vec3 up = forward.cross(side).normalize();
        emitBeamPlane(consumer, pose, state, side.scale(state.beamWidth * state.haloWidthScale),
                state.beamAlpha * 0.22F * state.haloAlphaScale);
        emitBeamPlane(consumer, pose, state, up.scale(state.beamWidth * state.haloWidthScale),
                state.beamAlpha * 0.18F * state.haloAlphaScale);
        emitBeamPlane(consumer, pose, state, side.scale(state.beamWidth), state.beamAlpha);
        emitBeamPlane(consumer, pose, state, up.scale(state.beamWidth), state.beamAlpha * 0.82F);
    }

    private static void emitBeamPlane(VertexConsumer consumer, Matrix4f pose, NodeState state,
                                      Vec3 offset, float alpha) {
        emitVertex(consumer, pose, state.start.add(offset), state.color, alpha, 0.0F, 0.0F);
        emitVertex(consumer, pose, state.end.add(offset), state.color,
                alpha * state.beamEndAlphaScale, 1.0F, 0.0F);
        emitVertex(consumer, pose, state.end.subtract(offset), state.color,
                alpha * state.beamEndAlphaScale, 1.0F, 1.0F);
        emitVertex(consumer, pose, state.start.subtract(offset), state.color, alpha, 0.0F, 1.0F);
    }

    record SurfaceDot(Vec3 center, Vec3 right, Vec3 up) {}

    static SurfaceDot surfaceDot(Vec3 hit, Vec3 normal, Vec3 direction, float radius, double distance) {
        Vec3 n = normal.normalize();
        Vec3 ray = direction.normalize();
        Vec3 tangent = ray.subtract(n.scale(ray.dot(n)));
        if (tangent.lengthSqr() < 1.0E-10D) {
            tangent = n.cross(Math.abs(n.y) < 0.9D ? new Vec3(0, 1, 0) : new Vec3(1, 0, 0));
        }
        tangent = tangent.normalize();
        double stretch = Math.min(3.0D, 1.0D / Math.max(0.001D, Math.abs(ray.dot(n))));
        double size = radius * Math.clamp(Math.sqrt(Math.max(1.0D, distance) / 4.0D), 1.0D, 3.0D);
        return new SurfaceDot(hit.add(n.scale(0.002D)), tangent.scale(size * stretch),
                n.cross(tangent).normalize().scale(size));
    }

    private static Vec3 toEmitterPoint(Vec3 world, Vec3 cameraPosition, Camera camera,
                                      Matrix4f projection, boolean firstPerson, Matrix4f inverseEmitter) {
        Vec3 view = worldToView(world.subtract(cameraPosition), camera, projection, firstPerson);
        Vector3f local = inverseEmitter.transformPosition(new Vector3f((float) view.x, (float) view.y, (float) view.z));
        return new Vec3(local.x, local.y, local.z);
    }

    static Vec3 boundsNormal(AABB box, Vec3 point) {
        double[] distances = {Math.abs(point.x - box.minX), Math.abs(point.x - box.maxX),
                Math.abs(point.y - box.minY), Math.abs(point.y - box.maxY),
                Math.abs(point.z - box.minZ), Math.abs(point.z - box.maxZ)};
        Vec3[] normals = {new Vec3(-1,0,0), new Vec3(1,0,0), new Vec3(0,-1,0),
                new Vec3(0,1,0), new Vec3(0,0,-1), new Vec3(0,0,1)};
        int nearest = 0;
        for (int i = 1; i < distances.length; i++) if (distances[i] < distances[nearest]) nearest = i;
        return normals[nearest];
    }

    private static void emitDot(VertexConsumer consumer, Matrix4f pose, NodeState state,
                                Vector3f cameraRight, Vector3f cameraUp) {
        double distance = state.start.distanceTo(state.end);
        float size = state.dotSize * Math.clamp((float) Math.sqrt(Math.max(1.0D, distance) / 4.0D), 1.0F, 3.0F);
        Vec3 center = state.dotCenter == null ? state.end : state.dotCenter;
        Vec3 right = state.dotRight == null
                ? new Vec3(cameraRight.x, cameraRight.y, cameraRight.z).scale(size) : state.dotRight;
        Vec3 up = state.dotUp == null
                ? new Vec3(cameraUp.x, cameraUp.y, cameraUp.z).scale(size) : state.dotUp;
        double haloScale = Math.max(1.0F, state.haloWidthScale * (2.2F / 2.4F));
        emitRadialDisc(consumer, pose, center, right.scale(haloScale), up.scale(haloScale),
                state.color, state.dotAlpha * 0.22F * state.haloAlphaScale);
        emitRadialDisc(consumer, pose, center, right, up, state.color, state.dotAlpha);
    }

    private static void emitBeamCaps(VertexConsumer consumer, Matrix4f pose, NodeState state,
                                     Vector3f cameraRight, Vector3f cameraUp) {
        Vec3 right = new Vec3(cameraRight.x, cameraRight.y, cameraRight.z);
        Vec3 up = new Vec3(cameraUp.x, cameraUp.y, cameraUp.z);
        float startSize = state.beamWidth;
        emitRadialDisc(consumer, pose, state.start, right.scale(startSize * state.haloWidthScale),
                up.scale(startSize * state.haloWidthScale), state.color,
                state.beamAlpha * 0.22F * state.haloAlphaScale);
        emitRadialDisc(consumer, pose, state.start, right.scale(startSize), up.scale(startSize),
                state.color, state.beamAlpha);
        if (state.hit) return;
        float endSize = state.beamWidth;
        float endAlpha = state.beamAlpha * state.beamEndAlphaScale;
        emitRadialDisc(consumer, pose, state.end, right.scale(endSize * state.haloWidthScale),
                up.scale(endSize * state.haloWidthScale), state.color,
                endAlpha * 0.22F * state.haloAlphaScale);
        emitRadialDisc(consumer, pose, state.end, right.scale(endSize), up.scale(endSize),
                state.color, endAlpha);
    }

    private static void emitRadialDisc(VertexConsumer consumer, Matrix4f pose, Vec3 center,
                                       Vec3 right, Vec3 up, int color, float alpha) {
        for (int segment = 0; segment < LASER_CAP_SEGMENTS; segment++) {
            double angle0 = Math.PI * 2.0D * segment / LASER_CAP_SEGMENTS;
            double angle1 = Math.PI * 2.0D * (segment + 1) / LASER_CAP_SEGMENTS;
            Vec3 edge0 = center.add(right.scale(Math.cos(angle0))).add(up.scale(Math.sin(angle0)));
            Vec3 edge1 = center.add(right.scale(Math.cos(angle1))).add(up.scale(Math.sin(angle1)));
            emitVertex(consumer, pose, center, color, alpha, 0.5F, 0.5F);
            emitVertex(consumer, pose, edge0, color, 0.0F,
                    0.5F + 0.5F * (float) Math.cos(angle0),
                    0.5F + 0.5F * (float) Math.sin(angle0));
            emitVertex(consumer, pose, edge1, color, 0.0F,
                    0.5F + 0.5F * (float) Math.cos(angle1),
                    0.5F + 0.5F * (float) Math.sin(angle1));
        }
    }

    private static void emitVertex(VertexConsumer consumer, Matrix4f pose, Vec3 point,
                                   int color, float alpha, float u, float v) {
        int red = color >> 16 & 0xFF;
        int green = color >> 8 & 0xFF;
        int blue = color & 0xFF;
        float configuredAlpha = (color >>> 24 & 0xFF) / 255.0F;
        int finalAlpha = Math.round(Math.clamp(alpha * configuredAlpha, 0.0F, 1.0F) * 255.0F);
        consumer.addVertex(pose, (float) point.x, (float) point.y, (float) point.z)
                .setColor(red, green, blue, finalAlpha)
                .setUv(u, v)
                .setLight(LightCoordsUtil.FULL_BRIGHT);
    }

    private static final class NodeState {
        private UUID ownerId;
        private Vec3 start = Vec3.ZERO;
        private Vec3 direction = Vec3.ZERO;
        private Vec3 end;
        private Vec3 hitNormal;
        private Vec3 dotCenter, dotRight, dotUp;
        private int color = 0xFFFF2020;
        private float range = 64.0F;
        private float beamWidth = 0.006F;
        private float beamAlpha = 0.28F;
        private float dotSize = 0.018F;
        private float dotAlpha = 0.95F;
        private float haloWidthScale = 2.4F;
        private float haloAlphaScale = 1.0F;
        private float beamEndAlphaScale = 0.62F;
        private boolean hit;

        private NodeState reset() {
            ownerId = null;
            start = Vec3.ZERO;
            direction = Vec3.ZERO;
            end = null;
            hitNormal = null;
            dotCenter = dotRight = dotUp = null;
            color = 0xFFFF2020;
            range = 64.0F;
            beamWidth = 0.006F;
            beamAlpha = 0.28F;
            dotSize = 0.018F;
            dotAlpha = 0.95F;
            haloWidthScale = 2.4F;
            haloAlphaScale = 1.0F;
            beamEndAlphaScale = 0.62F;
            hit = false;
            return this;
        }
    }

    private static final class RenderScratch {
        private final Matrix4f currentProjection = new Matrix4f();
        private final Matrix4f inverseEmitter = new Matrix4f();
        private final Quaternionf inverseCameraRotation = new Quaternionf();
        private final Vector3f handStart = new Vector3f();
        private final Vector3f axis = new Vector3f();
        private final Vector3f handDirection = new Vector3f();
        private final Vector3f worldStartOffset = new Vector3f();
        private final Vector3f worldDirection = new Vector3f();
        private final Vector3f localEnd = new Vector3f();
        private final Vector3f localCamera = new Vector3f();
        private final Vector3f emitterAxis = new Vector3f();
        private final Vector3f localRight = new Vector3f();
        private final Vector3f localUp = new Vector3f();
        private final Vector3f viewVector = new Vector3f();
        private final NodeState sight = new NodeState();
        private final NodeState state = new NodeState();
        private final NodeState drawState = new NodeState();
    }
}

package com.sgr792.gwo.client.render.fx;

import com.sgr792.gwo.client.render.GwoGeometryBatch;
import com.sgr792.gwo.client.render.GwoEffectBatch;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.sgr792.gwo.GwoMod;
import com.sgr792.gwo.client.render.GwoRenderTypes;
import com.sgr792.gwo.client.render.delayed.Stage;
import com.sgr792.gwo.client.render.delayed.Task;
import com.sgr792.gwo.entity.projectile.BulletImpactMaterial;
import com.sgr792.gwo.network.ModPayloads;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;

/** Bounded, batched client storage for server-authoritative block impact decals. */
public final class BulletDecalManager {
    static final int MAX_GLOBAL = 512;
    static final int MAX_PER_CHUNK = 48;
    static final int MAX_PER_FACE = 6;
    static final double MAX_RENDER_DISTANCE = 96.0D;
    private static final int MIN_LIFETIME_TICKS = 600;
    private static final int LIFETIME_JITTER_TICKS = 600;
    private static final int VALIDATION_INTERVAL_TICKS = 10;
    private static final int LIGHT_INTERVAL_TICKS = 5;
    private static final int RENDER_CHUNK_RADIUS =
            (int) Math.ceil(MAX_RENDER_DISTANCE / 16.0D) + 1;
    private static final double FACE_EPSILON = 0.035D;
    private static final float MIN_HALF_SIZE = 0.018F;
    private static final float SURFACE_OFFSET = 0.0025F;
    private static final Identifier TEXTURE = Identifier.fromNamespaceAndPath(
            GwoMod.MOD_ID, "textures/effects/bullet_decals.png");
    private static final Deque<Decal> ALL = new ArrayDeque<>();
    private static final Long2ObjectOpenHashMap<ChunkBucket> BY_CHUNK = new Long2ObjectOpenHashMap<>();
    private static boolean initialized;

    private BulletDecalManager() {
    }

    public static void init() {
        if (initialized) return;
        initialized = true;
        Stage.NORMAL.addTask(new Task(BulletDecalManager::render).forever());
    }

    public static void accept(ModPayloads.BlockImpactPayload payload) {
        Minecraft minecraft = Minecraft.getInstance();
        if (payload == null || minecraft.level == null) return;
        BlockPos blockPos = payload.blockPos();
        BlockState state = minecraft.level.getBlockState(blockPos);
        if (state.isAir() || Block.getId(state) != payload.blockStateId()) return;
        Direction face = payload.direction();
        Vec3 hit = payload.hitLocation();
        Vec3 local = hit.subtract(blockPos.getX(), blockPos.getY(), blockPos.getZ());
        Surface surface = supportingSurface(state.getCollisionShape(minecraft.level, blockPos), face, local);
        if (surface == null) return;
        Vec3 snappedLocal = surface.snapToPlane(local, face);
        float halfSize = Math.min(payload.halfSizeBlocks(), surface.safeHalfSize(snappedLocal, face));
        if (halfSize < MIN_HALF_SIZE) return;

        int chunkX = blockPos.getX() >> 4;
        int chunkZ = blockPos.getZ() >> 4;
        long chunkKey = ChunkPos.pack(chunkX, chunkZ);
        ChunkBucket bucket = BY_CHUNK.get(chunkKey);
        if (bucket == null) {
            bucket = new ChunkBucket(chunkX, chunkZ,
                    minecraft.level.getMinY(), minecraft.level.getMaxY() + 1);
            BY_CHUNK.put(chunkKey, bucket);
        }
        while (countOnFace(bucket.decals, blockPos, face) >= MAX_PER_FACE) {
            Decal oldest = oldestOnFace(bucket.decals, blockPos, face);
            if (oldest == null) break;
            remove(oldest);
        }
        while (bucket.decals.size() >= MAX_PER_CHUNK) remove(bucket.decals.peekFirst());
        while (ALL.size() >= MAX_GLOBAL) remove(ALL.peekFirst());
        if (BY_CHUNK.get(chunkKey) != bucket) {
            BY_CHUNK.put(chunkKey, bucket);
        }

        long now = minecraft.level.getGameTime();
        int lifetime = MIN_LIFETIME_TICKS + Math.floorMod(payload.seed(), LIFETIME_JITTER_TICKS + 1);
        double centerX = blockPos.getX() + snappedLocal.x + face.getStepX() * SURFACE_OFFSET;
        double centerY = blockPos.getY() + snappedLocal.y + face.getStepY() * SURFACE_OFFSET;
        double centerZ = blockPos.getZ() + snappedLocal.z + face.getStepZ() * SURFACE_OFFSET;
        BulletImpactMaterial material = BulletImpactMaterial.byNetworkId(payload.material());
        int tint = material.usesBlockTint() ? state.getMapColor(minecraft.level, blockPos).col : 0xFFFFFF;
        Decal decal = new Decal(blockPos.immutable(), snappedLocal, centerX, centerY, centerZ, face,
                material, tint, halfSize, rotation(payload.seed()),
                payload.blockStateId(),
                now + lifetime, now + Math.floorMod(payload.seed(), VALIDATION_INTERVAL_TICKS), chunkKey);
        decal.refreshLight(minecraft.level, now);
        ALL.addLast(decal);
        bucket.decals.addLast(decal);
    }

    public static void tick() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || ALL.isEmpty()) return;
        tickProfiled(minecraft);
    }

    private static void tickProfiled(Minecraft minecraft) {
        long now = minecraft.level.getGameTime();
        for (Iterator<Decal> iterator = ALL.iterator(); iterator.hasNext();) {
            Decal decal = iterator.next();
            if (now >= decal.expiresAt) {
                iterator.remove();
                removeFromChunk(decal);
                continue;
            }
            if (now < decal.nextValidation) continue;
            decal.nextValidation = now + VALIDATION_INTERVAL_TICKS;
            BlockState current = minecraft.level.getBlockState(decal.blockPos);
            if (current.isAir() || Block.getId(current) != decal.blockStateId) {
                iterator.remove();
                removeFromChunk(decal);
                continue;
            }
            if (supportingSurface(current.getCollisionShape(minecraft.level, decal.blockPos),
                    decal.face, decal.surfaceLocal) == null) {
                iterator.remove();
                removeFromChunk(decal);
            }
        }
    }

    public static void clear() {
        ALL.clear();
        BY_CHUNK.clear();
        BulletImpactSmoke.clear();
    }

    static int size() {
        return ALL.size();
    }

    private static void render(RenderLevelStageEvent event) {
        if (!(event instanceof RenderLevelStageEvent.AfterLevel) || ALL.isEmpty()) return;
        var target = Minecraft.getInstance().gameRenderer.mainRenderTarget();
        GwoEffectBatch.render("GWO world decals", null, target.getColorTextureView(),
                target.getDepthTextureView(), buffers -> renderProfiled(event, buffers));
    }

    private static void renderProfiled(RenderLevelStageEvent event, GwoGeometryBatch buffers) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) return;
        Vec3 camera = event.getLevelRenderState().cameraRenderState.pos;
        double maxDistanceSqr = MAX_RENDER_DISTANCE * MAX_RENDER_DISTANCE;
        RenderType renderType = GwoRenderTypes.getBulletDecal(TEXTURE);
        VertexConsumer consumer = null;
        PoseStack poseStack = new PoseStack();
        // AFTER_LEVEL resets RenderSystem's live model-view matrix. The event retains the
        // world camera rotation; apply it explicitly before translating world coordinates.
        poseStack.mulPose(event.getModelViewMatrix());
        poseStack.translate(-camera.x, -camera.y, -camera.z);
        PoseStack.Pose pose = poseStack.last();
        Matrix4f matrix = pose.pose();
        long now = minecraft.level.getGameTime();
        int cameraChunkX = ((int) Math.floor(camera.x)) >> 4;
        int cameraChunkZ = ((int) Math.floor(camera.z)) >> 4;
        Frustum frustum = event.getLevelRenderState().cameraRenderState.cullFrustum;
        for (int chunkZ = cameraChunkZ - RENDER_CHUNK_RADIUS;
             chunkZ <= cameraChunkZ + RENDER_CHUNK_RADIUS; chunkZ++) {
            for (int chunkX = cameraChunkX - RENDER_CHUNK_RADIUS;
                 chunkX <= cameraChunkX + RENDER_CHUNK_RADIUS; chunkX++) {
                ChunkBucket bucket = BY_CHUNK.get(ChunkPos.pack(chunkX, chunkZ));
                if (bucket == null || (frustum != null && !frustum.isVisible(bucket.bounds))) continue;
                for (Decal decal : bucket.decals) {
                    double dx = decal.centerX - camera.x;
                    double dy = decal.centerY - camera.y;
                    double dz = decal.centerZ - camera.z;
                    double distanceSqr = dx * dx + dy * dy + dz * dz;
                    if (distanceSqr > maxDistanceSqr) continue;
                    float alpha = fadeAlpha(decal, now, distanceSqr);
                    if (alpha <= 0.01F) continue;
                    if (consumer == null) consumer = buffers.getBuffer(renderType);
                    if (now >= decal.nextLightUpdate) {
                        decal.refreshLight(minecraft.level, now);
                    }
                    emitDecal(consumer, pose, matrix, decal, alpha, decal.cachedLight);
                }
            }
        }
        if (consumer != null) {
            buffers.endBatch(renderType);
        }
    }

    private static void emitDecal(VertexConsumer consumer, PoseStack.Pose pose, Matrix4f matrix,
                                  Decal decal, float alpha, int light) {
        float[] v = decal.vertices;
        float normalX = decal.face.getStepX();
        float normalY = decal.face.getStepY();
        float normalZ = decal.face.getStepZ();
        emitVertex(consumer, pose, matrix, v[0], v[1], v[2], decal.u0, decal.v1,
                decal, alpha, light, normalX, normalY, normalZ);
        emitVertex(consumer, pose, matrix, v[3], v[4], v[5], decal.u1, decal.v1,
                decal, alpha, light, normalX, normalY, normalZ);
        emitVertex(consumer, pose, matrix, v[6], v[7], v[8], decal.u1, decal.v0,
                decal, alpha, light, normalX, normalY, normalZ);
        emitVertex(consumer, pose, matrix, v[9], v[10], v[11], decal.u0, decal.v0,
                decal, alpha, light, normalX, normalY, normalZ);
    }

    private static void emitVertex(VertexConsumer consumer, PoseStack.Pose pose, Matrix4f matrix,
                                   float x, float y, float z, float u, float v, Decal decal, float alpha, int light,
                                   float normalX, float normalY, float normalZ) {
        consumer.addVertex(matrix, x, y, z)
                .setColor(decal.red, decal.green, decal.blue, alpha)
                .setUv(u, v)
                .setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(light)
                .setNormal(pose, normalX, normalY, normalZ);
    }

    private static float fadeAlpha(Decal decal, long now, double distanceSqr) {
        float lifetimeFade = Math.clamp((decal.expiresAt - now) / 100.0F, 0.0F, 1.0F);
        double distance = Math.sqrt(distanceSqr);
        float distanceFade = distance <= 80.0D ? 1.0F
                : (float) Math.clamp((MAX_RENDER_DISTANCE - distance) / 16.0D, 0.0D, 1.0D);
        return lifetimeFade * distanceFade;
    }

    private static Surface supportingSurface(VoxelShape shape, Direction face, Vec3 local) {
        if (shape == null || shape.isEmpty()) return null;
        Surface best = null;
        double bestDistance = Double.MAX_VALUE;
        for (AABB box : shape.toAabbs()) {
            double plane = switch (face) {
                case WEST -> box.minX;
                case EAST -> box.maxX;
                case DOWN -> box.minY;
                case UP -> box.maxY;
                case NORTH -> box.minZ;
                case SOUTH -> box.maxZ;
            };
            double coordinate = switch (face.getAxis()) {
                case X -> local.x;
                case Y -> local.y;
                case Z -> local.z;
            };
            double distance = Math.abs(coordinate - plane);
            if (distance > FACE_EPSILON || distance >= bestDistance || !insideFace(box, face, local)) continue;
            best = new Surface(box);
            bestDistance = distance;
        }
        return best;
    }

    private static boolean insideFace(AABB box, Direction face, Vec3 point) {
        return switch (face.getAxis()) {
            case X -> between(point.y, box.minY, box.maxY) && between(point.z, box.minZ, box.maxZ);
            case Y -> between(point.x, box.minX, box.maxX) && between(point.z, box.minZ, box.maxZ);
            case Z -> between(point.x, box.minX, box.maxX) && between(point.y, box.minY, box.maxY);
        };
    }

    private static boolean between(double value, double min, double max) {
        return value >= min - FACE_EPSILON && value <= max + FACE_EPSILON;
    }

    static float[] precomputeVertices(double centerX, double centerY, double centerZ,
                                      Direction face, float halfSize, float rotation) {
        double tangentX;
        double tangentY;
        double tangentZ;
        double bitangentX;
        double bitangentY;
        double bitangentZ;
        switch (face.getAxis()) {
            case X -> {
                tangentX = 0.0D;
                tangentY = 1.0D;
                tangentZ = 0.0D;
                bitangentX = 0.0D;
                bitangentY = 0.0D;
                bitangentZ = 1.0D;
            }
            case Y -> {
                tangentX = 1.0D;
                tangentY = 0.0D;
                tangentZ = 0.0D;
                bitangentX = 0.0D;
                bitangentY = 0.0D;
                bitangentZ = 1.0D;
            }
            case Z -> {
                tangentX = 1.0D;
                tangentY = 0.0D;
                tangentZ = 0.0D;
                bitangentX = 0.0D;
                bitangentY = 1.0D;
                bitangentZ = 0.0D;
            }
            default -> throw new IllegalStateException("Unknown axis");
        }
        double cos = Math.cos(rotation);
        double sin = Math.sin(rotation);
        double tx = (tangentX * cos + bitangentX * sin) * halfSize;
        double ty = (tangentY * cos + bitangentY * sin) * halfSize;
        double tz = (tangentZ * cos + bitangentZ * sin) * halfSize;
        double bx = (bitangentX * cos - tangentX * sin) * halfSize;
        double by = (bitangentY * cos - tangentY * sin) * halfSize;
        double bz = (bitangentZ * cos - tangentZ * sin) * halfSize;
        return new float[] {
                (float) (centerX - tx - bx), (float) (centerY - ty - by), (float) (centerZ - tz - bz),
                (float) (centerX + tx - bx), (float) (centerY + ty - by), (float) (centerZ + tz - bz),
                (float) (centerX + tx + bx), (float) (centerY + ty + by), (float) (centerZ + tz + bz),
                (float) (centerX - tx + bx), (float) (centerY - ty + by), (float) (centerZ - tz + bz)
        };
    }

    private static float rotation(int seed) {
        // Quarter turns keep the decal's pixel grid aligned to the block face.
        return (float) (Math.floorMod(seed, 4) * Math.PI * 0.5D);
    }

    private static int countOnFace(Deque<Decal> decals, BlockPos pos, Direction face) {
        int count = 0;
        for (Decal decal : decals) if (decal.blockPos.equals(pos) && decal.face == face) count++;
        return count;
    }

    private static Decal oldestOnFace(Deque<Decal> decals, BlockPos pos, Direction face) {
        for (Decal decal : decals) if (decal.blockPos.equals(pos) && decal.face == face) return decal;
        return null;
    }

    private static void remove(Decal decal) {
        if (decal == null) return;
        ALL.remove(decal);
        removeFromChunk(decal);
    }

    private static void removeFromChunk(Decal decal) {
        ChunkBucket bucket = BY_CHUNK.get(decal.chunkKey);
        if (bucket == null) return;
        bucket.decals.remove(decal);
        if (bucket.decals.isEmpty()) BY_CHUNK.remove(decal.chunkKey);
    }

    private record Surface(AABB bounds) {
        private Vec3 snapToPlane(Vec3 local, Direction face) {
            return switch (face) {
                case WEST -> new Vec3(bounds.minX, local.y, local.z);
                case EAST -> new Vec3(bounds.maxX, local.y, local.z);
                case DOWN -> new Vec3(local.x, bounds.minY, local.z);
                case UP -> new Vec3(local.x, bounds.maxY, local.z);
                case NORTH -> new Vec3(local.x, local.y, bounds.minZ);
                case SOUTH -> new Vec3(local.x, local.y, bounds.maxZ);
            };
        }

        private float safeHalfSize(Vec3 local, Direction face) {
            double margin = switch (face.getAxis()) {
                case X -> Math.min(Math.min(local.y - bounds.minY, bounds.maxY - local.y),
                        Math.min(local.z - bounds.minZ, bounds.maxZ - local.z));
                case Y -> Math.min(Math.min(local.x - bounds.minX, bounds.maxX - local.x),
                        Math.min(local.z - bounds.minZ, bounds.maxZ - local.z));
                case Z -> Math.min(Math.min(local.x - bounds.minX, bounds.maxX - local.x),
                        Math.min(local.y - bounds.minY, bounds.maxY - local.y));
            };
            return (float) Math.max(0.0D, margin / Math.sqrt(2.0D));
        }
    }

    private static final class ChunkBucket {
        private final ArrayDeque<Decal> decals = new ArrayDeque<>();
        private final AABB bounds;

        private ChunkBucket(int chunkX, int chunkZ, int minY, int maxY) {
            double minX = chunkX << 4;
            double minZ = chunkZ << 4;
            this.bounds = new AABB(minX - 0.1D, minY - 0.1D, minZ - 0.1D,
                    minX + 16.1D, maxY + 0.1D, minZ + 16.1D);
        }
    }

    private static final class Decal {
        private final BlockPos blockPos;
        private final BlockPos lightPos;
        private final Vec3 surfaceLocal;
        private final double centerX;
        private final double centerY;
        private final double centerZ;
        private final Direction face;
        private final float[] vertices;
        private final float u0;
        private final float u1;
        private final float v0;
        private final float v1;
        private final float red;
        private final float green;
        private final float blue;
        private final int blockStateId;
        private final long expiresAt;
        private long nextValidation;
        private int cachedLight;
        private long nextLightUpdate;
        private final long chunkKey;

        private Decal(BlockPos blockPos, Vec3 surfaceLocal, double centerX, double centerY,
                      double centerZ, Direction face, BulletImpactMaterial material, int tint,
                      float halfSize, float rotation, int blockStateId, long expiresAt,
                      long nextValidation, long chunkKey) {
            this.blockPos = blockPos;
            this.lightPos = blockPos.relative(face);
            this.surfaceLocal = surfaceLocal;
            this.centerX = centerX;
            this.centerY = centerY;
            this.centerZ = centerZ;
            this.face = face;
            this.red = ((tint >> 16) & 255) / 255.0F;
            this.green = ((tint >> 8) & 255) / 255.0F;
            this.blue = (tint & 255) / 255.0F;
            this.vertices = precomputeVertices(centerX, centerY, centerZ, face, halfSize, rotation);
            int index = material.ordinal();
            int column = index % 4;
            int row = index / 4;
            float pixel = 1.0F / 512.0F;
            this.u0 = column / 4.0F + pixel;
            this.u1 = (column + 1) / 4.0F - pixel;
            this.v0 = row / 4.0F + pixel;
            this.v1 = (row + 1) / 4.0F - pixel;
            this.blockStateId = blockStateId;
            this.expiresAt = expiresAt;
            this.nextValidation = nextValidation;
            this.chunkKey = chunkKey;
        }

        private void refreshLight(net.minecraft.world.level.Level level, long now) {
            cachedLight = net.minecraft.util.LightCoordsUtil.getLightCoords(level, lightPos);
            nextLightUpdate = now + LIGHT_INTERVAL_TICKS;
        }
    }
}

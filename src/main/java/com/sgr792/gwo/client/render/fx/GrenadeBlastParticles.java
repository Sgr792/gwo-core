package com.sgr792.gwo.client.render.fx;

import com.sgr792.gwo.entity.projectile.GrenadeParticles;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleResources;
import net.minecraft.client.core.registries.ClientRegistries;
import net.minecraft.client.particle.SpriteSet;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.neoforged.neoforge.registries.RegisterEvent;

public final class GrenadeBlastParticles {
    private static final GrenadeBlastLayout.Budget BUDGET = new GrenadeBlastLayout.Budget();
    private GrenadeBlastParticles() {}

    public static void register(RegisterEvent event) {
        event.register(ClientRegistries.PARTICLE_PROVIDER, GrenadeParticles.BLAST.getId(), () ->
                ParticleResources.instantiateSpriteParticleRegistration(GrenadeParticles.BLAST.get(),
                        sprites -> (type, level, x, y, z, dx, dy, dz, random) -> {
            emit(level, new Vec3(x, y, z), sprites, type.power());
            // This provider expands one authoritative blast into bounded client particles.
            return null;
        }));
    }

    private static void emit(ClientLevel level, Vec3 center, SpriteSet sprites, float power) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level != level || mc.gameRenderer.mainCamera().position().distanceToSqr(center) > 64 * 64) return;
        boolean water = level.getFluidState(BlockPos.containing(center)).is(FluidTags.WATER);
        BlockHitResult surface = water ? null : nearestSurface(level, center);
        Vec3 normal = surface == null ? null : surface.getDirection().getUnitVec3();
        var state = surface == null ? null : level.getBlockState(surface.getBlockPos());
        int color = state == null ? 0x908579 : state.getMapColor(level, surface.getBlockPos()).col;
        int quality = mc.options.particles().get().ordinal();
        var pieces = GrenadeBlastLayout.create(quality, water, normal, level.getRandom().nextLong(), power);
        int count = BUDGET.claim(level.getGameTime(), pieces.size(), quality);
        for (int i = 0; i < count; i++) {
            var piece = pieces.get(i);
            Vec3 origin = center.add(piece.offset());
            if (piece.kind() == GrenadeBlastLayout.Kind.DUST || piece.kind() == GrenadeBlastLayout.Kind.DEBRIS)
                origin = surface.getLocation().add(piece.offset());
            // Peripheral clouds must not appear on the other side of a nearby wall.
            Vec3 start = surface == null ? center : surface.getLocation().add(normal.scale(.03));
            var obstruction = level.clip(new ClipContext(start, origin, ClipContext.Block.COLLIDER,
                    ClipContext.Fluid.NONE, CollisionContext.empty()));
            if (obstruction.getType() != HitResult.Type.MISS)
                origin = obstruction.getLocation().add(obstruction.getDirection().getUnitVec3().scale(.03));
            Vec3 speed = piece.velocity();
            if (piece.kind() == GrenadeBlastLayout.Kind.DEBRIS || piece.kind() == GrenadeBlastLayout.Kind.BUBBLE) {
                var options = piece.kind() == GrenadeBlastLayout.Kind.BUBBLE ? ParticleTypes.BUBBLE
                        : new BlockParticleOption(ParticleTypes.BLOCK, state, surface.getBlockPos());
                var particle = mc.particleEngine.createParticle(options, origin.x, origin.y, origin.z, speed.x, speed.y, speed.z);
                if (particle != null) {
                    particle.setParticleSpeed(speed.x, speed.y, speed.z);
                    particle.setLifetime(piece.lifetime());
                    particle.scale(piece.size());
                }
            } else {
                mc.particleEngine.add(new BurstSprite(level, origin, piece, color, sprites));
            }
        }
    }

    private static BlockHitResult nearestSurface(ClientLevel level, Vec3 center) {
        BlockHitResult closest = null;
        double distance = Double.POSITIVE_INFINITY;
        for (Direction direction : Direction.values()) {
            Vec3 end = center.add(direction.getUnitVec3().scale(.65));
            var hit = level.clip(new ClipContext(center, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()));
            double candidate = center.distanceToSqr(hit.getLocation());
            if (hit.getType() != HitResult.Type.MISS && candidate < distance) {
                distance = candidate;
                closest = hit;
            }
        }
        return closest;
    }

    private static final class BurstSprite extends SingleQuadParticle {
        private final SpriteSet sprites;
        private final GrenadeBlastLayout.Kind kind;
        private final float initialSize;
        private int delay;

        BurstSprite(ClientLevel level, Vec3 origin, GrenadeBlastLayout.Piece piece, int surfaceColor, SpriteSet sprites) {
            super(level, origin.x, origin.y, origin.z, sprites.get(0, 23));
            this.sprites = sprites;
            kind = piece.kind();
            initialSize = piece.size();
            quadSize = initialSize;
            lifetime = piece.lifetime();
            delay = piece.delay();
            setParticleSpeed(piece.velocity().x, piece.velocity().y, piece.velocity().z);
            hasPhysics = kind != GrenadeBlastLayout.Kind.FLASH;
            friction = .90F;
            gravity = kind == GrenadeBlastLayout.Kind.SMOKE ? -.015F : 0;
            if (kind == GrenadeBlastLayout.Kind.DUST) {
                setColor(.18F + ((surfaceColor >> 16) & 255) / 600F,
                        .18F + ((surfaceColor >> 8) & 255) / 600F, .18F + (surfaceColor & 255) / 600F);
            } else setColor(.24F, .24F, .23F);
            updateAppearance();
            if (delay > 0) alpha = 0;
        }

        private void updateAppearance() {
            float progress = (float) age / lifetime;
            alpha = GrenadeBlastLayout.opacity(kind, progress);
            quadSize = initialSize * (1 + progress * (kind == GrenadeBlastLayout.Kind.FLASH ? .4F : 1.25F));
            if (kind == GrenadeBlastLayout.Kind.FLASH) {
                setColor(1, .85F - .6F * progress, .4F * (1 - progress));
                setSprite(sprites.get(12 + Math.min(11, age * 12 / lifetime), 23));
            } else setSprite(sprites.get(Math.min(7, age * 8 / lifetime), 23));
        }
        @Override public void tick() {
            if (delay > 0) { delay--; return; }
            super.tick();
            updateAppearance();
        }
        @Override public int getLightCoords(float partialTick) {
            return kind == GrenadeBlastLayout.Kind.FLASH ? 0xF000F0 : super.getLightCoords(partialTick);
        }
        @Override protected Layer getLayer() { return Layer.TRANSLUCENT; }
    }
}

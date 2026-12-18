package com.sgr792.gwo.client.render.fx;

import com.sgr792.gwo.network.ModPayloads;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.Vec3;

/** A short dust puff using vanilla animated smoke and the existing authoritative impact packet. */
public final class BulletImpactSmoke {
    private static final Budget BUDGET = new Budget();

    private BulletImpactSmoke() {}

    public static void accept(ModPayloads.BlockImpactPayload payload) {
        Minecraft mc = Minecraft.getInstance();
        if (payload == null || mc.level == null || mc.player == null) return;
        Vec3 hit = payload.hitLocation();
        double distanceSquared = mc.player.distanceToSqr(hit);
        if (distanceSquared > 48 * 48) return;
        BlockPos pos = payload.blockPos();
        if (!mc.level.hasChunkAt(pos)) return;
        var state = mc.level.getBlockState(pos);
        if (state.isAir() || Block.getId(state) != payload.blockStateId()) return;

        int quality = mc.options.particles().get().ordinal();
        int requested = quality == 2 ? 1 : quality == 1 ? 3 : 4;
        if (distanceSquared > 24 * 24) requested = Math.min(requested, 2);
        long cell = BlockPos.asLong(pos.getX() >> 1, pos.getY() >> 1, pos.getZ() >> 1);
        int count = BUDGET.claim(mc.level.getGameTime(), cell, requested, quality);
        if (count == 0) return;

        RandomSource random = RandomSource.create(payload.seed());
        Vec3 normal = payload.direction().getUnitVec3();
        for (int i = 0; i < count; i++) {
            Vec3 spread = new Vec3(random.nextDouble() - 0.5, random.nextDouble() - 0.5,
                    random.nextDouble() - 0.5);
            spread = spread.subtract(normal.scale(spread.dot(normal)));
            Vec3 origin = hit.add(normal.scale(0.04)).add(spread.scale(0.045));
            Vec3 velocity = normal.scale(0.035 + random.nextDouble() * 0.025)
                    .add(spread.scale(0.04));
            var particle = mc.particleEngine.createParticle(ParticleTypes.SMOKE,
                    origin.x, origin.y, origin.z, velocity.x, velocity.y, velocity.z);
            if (particle == null) continue;
            // Override the provider's extra random velocity: never spray into the hit face.
            particle.setParticleSpeed(velocity.x, velocity.y, velocity.z);
            particle.setLifetime(10 + random.nextInt(5));
            particle.scale(1.7F + random.nextFloat() * 0.2F);
            float shade = 0.54F + random.nextFloat() * 0.08F;
            if (particle instanceof net.minecraft.client.particle.SingleQuadParticle quad) quad.setColor(shade, shade * 0.98F, shade * 0.94F);
        }
    }

    public static void clear() { BUDGET.clear(); }

    /** Bounds additional work per game tick, including shotgun pellets sharing a small area. */
    static final class Budget {
        private final LongOpenHashSet cells = new LongOpenHashSet();
        private long tick = Long.MIN_VALUE;
        private int used;

        int claim(long now, long cell, int requested, int quality) {
            if (now != tick) { tick = now; used = 0; cells.clear(); }
            int limit = quality == 2 ? 6 : quality == 1 ? 16 : 32;
            int granted = Math.max(0, Math.min(requested, limit - used));
            if (granted == 0 || !cells.add(cell)) return 0;
            used += granted;
            return granted;
        }

        void clear() { tick = Long.MIN_VALUE; used = 0; cells.clear(); }
    }
}

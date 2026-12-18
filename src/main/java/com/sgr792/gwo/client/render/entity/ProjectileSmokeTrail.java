package com.sgr792.gwo.client.render.entity;

import com.sgr792.gwo.GwoMod;
import com.sgr792.gwo.content.AmmoContentRegistry;
import com.sgr792.gwo.entity.projectile.BulletEntity;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

/** Client-only, bounded smoke independent of the luminous tracer and damage simulation. */
@EventBusSubscriber(modid = GwoMod.MOD_ID, value = Dist.CLIENT)
public final class ProjectileSmokeTrail {
    private static final Map<BulletEntity, Track> TRACKS = new WeakHashMap<>();
    private static final Budget BUDGET = new Budget();
    private static final Identifier[] SPRITES = new Identifier[8];
    static {
        for (int i = 0; i < SPRITES.length; i++) SPRITES[i] = Identifier.withDefaultNamespace("generic_" + (7 - i));
    }

    private ProjectileSmokeTrail() {}

    @SubscribeEvent
    public static void beforeTick(EntityTickEvent.Pre event) {
        if (!(event.getEntity() instanceof BulletEntity bullet) || !bullet.level().isClientSide()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level != bullet.level() || bullet.isRemoved() || bullet.isEmbedded()) {
            TRACKS.remove(bullet);
            return;
        }
        var ammo = AmmoContentRegistry.get(bullet.getAmmoId());
        if (ammo == null || !ammo.tracer().smokeTrail()) {
            TRACKS.remove(bullet);
            return;
        }
        Track track = TRACKS.computeIfAbsent(bullet, b -> new Track(b.position()));
        if (track.blocked) return;
        // Pre-tick uses the completed segment: smoke cannot run one tick ahead of the rendered grenade.
        Vec3 end = bullet.position();
        HitResult hit = mc.level.clip(new ClipContext(track.previous, end,
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, bullet));
        if (hit.getType() != HitResult.Type.MISS) {
            end = hit.getLocation();
            track.blocked = true;
        }
        track.previous = end;
        var points = track.path.advance(end);
        Vec3 camera = mc.gameRenderer.mainCamera().position();
        int quality = mc.options.particles().get().ordinal();
        if (!(mc.getTextureManager().getTexture(TextureAtlas.LOCATION_PARTICLES) instanceof TextureAtlas atlas)) return;
        for (int i = 0; i < points.size(); i++) {
            Vec3 point = points.get(i);
            double distance = camera.distanceToSqr(point);
            // Keep smoke away from the view and honor reduced/minimal particle settings.
            if (distance < 1.25 * 1.25 || distance > 96 * 96 || i % (1 << quality) != 0) continue;
            BlockPos pos = BlockPos.containing(point);
            if (!mc.level.hasChunkAt(pos) || !mc.level.getFluidState(pos).isEmpty()) continue;
            if (!BUDGET.claim(mc.level.getGameTime(), quality)) break;
            mc.particleEngine.add(new Puff(mc.level, point, atlas));
        }
    }

    @SubscribeEvent
    public static void unload(LevelEvent.Unload event) {
        if (event.getLevel().isClientSide()) {
            TRACKS.clear();
            BUDGET.clear();
        }
    }

    private static final class Track {
        final ProjectileSmokePath path;
        Vec3 previous;
        boolean blocked;
        Track(Vec3 origin) { previous = origin; path = new ProjectileSmokePath(origin); }
    }

    static final class Budget {
        private long tick = Long.MIN_VALUE;
        private int used;
        boolean claim(long now, int quality) {
            if (now != tick) { tick = now; used = 0; }
            int limit = quality == 2 ? 16 : quality == 1 ? 64 : 128;
            if (used >= limit) return false;
            used++;
            return true;
        }
        void clear() { tick = Long.MIN_VALUE; used = 0; }
    }

    static float opacity(float age) {
        float remaining = Math.clamp(1 - age / 10, 0, 1);
        return 0.48F * remaining * remaining;
    }

    private static final class Puff extends SingleQuadParticle {
        private final TextureAtlas atlas;
        Puff(ClientLevel level, Vec3 position, TextureAtlas atlas) {
            super(level, position.x, position.y, position.z, atlas.getSprite(SPRITES[0]));
            this.atlas = atlas;
            lifetime = 10;
            hasPhysics = false;
            quadSize = 0.12F;
            yd = 0.004;
            setColor(0.74F, 0.75F, 0.76F);
            alpha = opacity(0);
        }
        @Override public void tick() {
            super.tick();
            alpha = opacity(age);
            quadSize = 0.12F + 0.006F * age;
            setSprite(atlas.getSprite(SPRITES[Math.min(7, age * 8 / lifetime)]));
        }
        @Override protected Layer getLayer() { return Layer.TRANSLUCENT; }
    }
}

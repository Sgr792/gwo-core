package com.sgr792.gwo.client.render.scope;

import com.sgr792.gwo.client.MagnifiedScopeOptics;
import com.sgr792.gwo.client.camera.GunWeaponStatus;
import com.sgr792.gwo.client.render.context.GunRenderContext;
import com.sgr792.gwo.compat.IrisCompat;
import com.sgr792.gwo.content.AmmoContentRegistry;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.entity.projectile.ResolvedBallisticProfile;
import com.sgr792.gwo.item.ContentGunItem;
import com.sgr792.gwo.item.GunData;
import java.lang.ref.WeakReference;
import java.util.Objects;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;

/** Client-only prediction; world matrices are captured before the independent hand FOV is applied. */
@EventBusSubscriber(modid = "gwo", value = Dist.CLIENT)
public final class RangefinderImpactClient {
    private static final Matrix4f VIEW = new Matrix4f(), PROJECTION = new Matrix4f();
    private static WeakReference<ClientLevel> level = new WeakReference<>(null);
    private static Vec3 camera = Vec3.ZERO;
    private static boolean ready;
    private static String identity = "";
    private static int revision;
    private static Identifier ammo;
    private static GunDefinition definition;
    private static ResolvedBallisticProfile profile;
    private static boolean recoverable;
    private RangefinderImpactClient() {}

    @SubscribeEvent public static void capture(RenderLevelStageEvent.AfterLevel event) {
        if (IrisCompat.isRenderingShadowPass()) return;
        Minecraft mc = Minecraft.getInstance();
        ready = mc.level != null && mc.player != null && mc.options.getCameraType().isFirstPerson();
        level = new WeakReference<>(mc.level);
        if (!ready) return;
        VIEW.set(event.getModelViewMatrix()); PROJECTION.set(event.getLevelRenderState().cameraRenderState.projectionMatrix);
        camera = event.getLevelRenderState().cameraRenderState.pos;
    }

    public static Marker predict(GunDefinition.ModuleDefinition module, GunRenderContext context) {
        Minecraft mc = Minecraft.getInstance();
        if (!ready || mc.level != level.get() || mc.player == null || mc.gui.screen() != null
                || !context.firstPerson() || !GunWeaponStatus.INSTANCE.isOpticAiming()
                || !(context.stack().getItem() instanceof ContentGunItem item)) return null;
        var reading = RangefinderClient.measurement(module, context);
        if (!Double.isFinite(reading.distance()) || reading.alpha() <= 0) return null;
        String nextIdentity = GunData.identityId(context.stack());
        int nextRevision = GunData.modifyId(context.stack());
        Identifier nextAmmo = GunData.loadedAmmoType(context.stack());
        if (profile == null || !identity.equals(nextIdentity) || revision != nextRevision
                || definition != context.definition() || !Objects.equals(ammo, nextAmmo)) {
            identity = nextIdentity; revision = nextRevision; definition = context.definition(); ammo = nextAmmo;
            // Charge currently changes damage only; use the same module/property/ammunition resolution as firing.
            profile = item.getModule().resolveBallistics(context.stack(), definition, 0);
            var ammunition = AmmoContentRegistry.get(ammo);
            recoverable = ammunition != null && ammunition.ballistics().recoverable()
                    && ammunition.ballistics().blockStickTicks() > 0 && ammunition.roundsPerItem() == 1;
        }
        Vec3 eye = mc.player.getEyePosition(context.partialTick());
        Vec3 direction = Vec3.directionFromRotation(mc.player.getXRot(), mc.player.getYRot());
        Vec3 offset = RangefinderTrajectory.atRange(profile, direction, reading.distance(), recoverable, relative -> {
            BlockPos position = BlockPos.containing(eye.add(relative));
            if (!mc.level.getChunkSource().hasChunk(position.getX() >> 4, position.getZ() >> 4)) return -1;
            return mc.level.getFluidState(position).is(FluidTags.WATER) ? 1 : 0;
        });
        if (offset == null) return null;
        var point = RangefinderTrajectory.project(eye.add(offset).subtract(camera), VIEW, PROJECTION);
        return point == null ? null : new Marker(point, reading.alpha());
    }

    static void clear() {
        ready = false; level.clear(); profile = null; definition = null; identity = ""; ammo = null;
    }
    public record Marker(MagnifiedScopeOptics.Point point, float alpha) {}
}

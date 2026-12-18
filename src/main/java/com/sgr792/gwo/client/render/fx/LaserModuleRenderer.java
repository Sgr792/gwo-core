package com.sgr792.gwo.client.render.fx;
import static com.sgr792.gwo.content.ModuleStateValues.bool;
import static com.sgr792.gwo.content.ModuleStateValues.decimal;

import com.sgr792.gwo.client.animation.RuntimeGunState;
import com.sgr792.gwo.client.camera.GunWeaponStatus;
import com.sgr792.gwo.client.render.context.GunRenderContext;
import com.sgr792.gwo.client.render.context.GunRenderSession;
import com.sgr792.gwo.client.render.context.ModuleRenderInstance;
import com.sgr792.gwo.client.render.context.ModuleRenderPlan;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.content.AxisDirection;
import com.sgr792.gwo.item.GunData;
import com.sgr792.gwo.modular.ModuleTree;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import net.minecraft.client.Minecraft;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import net.minecraft.world.item.ItemStack;

/** Bridges installed laser modules to the world-space laser effect renderer. */
public final class LaserModuleRenderer {
    private static final ThreadLocal<Boolean> SUPPRESS_ORDINARY_FIRST_PERSON =
            ThreadLocal.withInitial(() -> false);
    private static final CantedLaserSession CANTED_LASER_SESSION = new CantedLaserSession();
    private static final Map<ModuleRenderPlan, Map<String, CalibratedLaser>> CALIBRATIONS =
            new java.util.WeakHashMap<>();

    private LaserModuleRenderer() {
    }

    public static void renderFirstPerson(GunRenderSession session) {
        if (SUPPRESS_ORDINARY_FIRST_PERSON.get()) return;
        render(session, true, false, null, null);
    }

    public static void suppressOrdinaryFirstPerson(boolean suppress) {
        SUPPRESS_ORDINARY_FIRST_PERSON.set(suppress);
    }

    public static void renderFirstPersonScopeOverlay(GunRenderSession session, Matrix4f firstPersonGunPose) {
        render(session, true, true, null, firstPersonGunPose);
    }

    public static void captureThirdPerson(GunRenderSession session, UUID ownerId) {
        render(session, false, false, ownerId, null);
    }

    private static void render(GunRenderSession session, boolean firstPerson, boolean scopeOverlay,
                               UUID ownerId, Matrix4f gunPoseOverride) {
        if (session == null || session.renderContext() == null || session.moduleRenderPlan() == null) return;
        // Entering side aim may temporarily illuminate an installed laser, but that override is
        // owned by one canted session. A manual K-toggle during the session must take precedence.
        if (session.stack() == null || !CANTED_LASER_SESSION.active(
                GunData.identityId(session.stack()), firstPerson,
                GunData.laserEnabled(session.stack()), RuntimeGunState.cantedAimTarget())) return;
        GunRenderContext context = session.renderContext();
        Map<String, CalibratedLaser> calibrated = CALIBRATIONS.computeIfAbsent(
                session.moduleRenderPlan(), ignored -> calibrate(session));
        if (firstPerson && !scopeOverlay && !calibrated.isEmpty()) captureIronSight(session);
        Function<String, Matrix4f> rootResolver = anchor -> {
            Matrix4f pose = context.statusCache().marker(anchor);
            return pose == null ? null : new Matrix4f(pose);
        };
        for (ModuleRenderInstance instance : session.moduleRenderPlan().instances()) {
            CalibratedLaser laser = calibrated.get(instance.unit().nodeId());
            LaserSettings settings = laser == null ? null : laser.settings();
            if (settings == null || firstPerson && !settings.firstPerson()
                    || !firstPerson && !settings.thirdPerson()) continue;
            ModuleRenderPlan.ResolvedNodePose modulePose = session.moduleRenderPlan()
                    .resolveNodePose(instance.unit().nodeId(), rootResolver);
            Matrix4f localEmitter = instance.modularModel().compiledModel()
                    .nodeGlobal(settings.emitterNode());
            if (modulePose == null || localEmitter == null) continue;
            // Use the exact graph pose that rendered the module, then the authored tag_laser
            // transform from that module. A separately corrected marker pose can diverge from
            // the skinned module during motion and makes the beam appear detached.
            Matrix4f emitterPose = new Matrix4f(gunPoseOverride == null
                    ? context.poseStack().last().pose() : gunPoseOverride)
                    .mul(modulePose.matrix()).mul(localEmitter);
            UUID physicalOwnerId = ownerId;
            if (physicalOwnerId == null && Minecraft.getInstance().player != null) {
                physicalOwnerId = Minecraft.getInstance().player.getUUID();
            }
            String owner = physicalOwnerId == null ? "local" : physicalOwnerId.toString();
            String identity = session.stack() == null ? "" : GunData.identityId(session.stack());
            // Presentation mode is deliberately absent: first person, scope overlay, and third
            // person share one physical world hit while each pass keeps its own exact emitter.
            String effectId = owner + ':' + identity + ':' + instance.unit().nodeId()
                    + ':' + instance.unit().moduleId();
            if (firstPerson) {
                if (scopeOverlay) {
                    LaserEffectRenderer.renderFirstPersonScopeOverlay(effectId, emitterPose, context.buffers(),
                            settings.color(), settings.range(), settings.beamWidth(), settings.beamAlpha(),
                            settings.dotSize(), settings.dotAlpha(), laser.direction());
                } else {
                    LaserEffectRenderer.renderFirstPerson(effectId, emitterPose, context.buffers(),
                            settings.color(), settings.range(), settings.beamWidth(), settings.beamAlpha(),
                            settings.dotSize(), settings.dotAlpha(), laser.direction());
                }
            } else {
                LaserEffectRenderer.renderThirdPerson(effectId, emitterPose, context.buffers(), ownerId,
                        settings.color(), settings.range(), settings.beamWidth(), settings.beamAlpha(),
                        settings.dotSize(), settings.dotAlpha(), laser.direction());
            }
        }
    }

    private static void captureIronSight(GunRenderSession session) {
        GunWeaponStatus status = GunWeaponStatus.INSTANCE;
        var context = session.renderContext();
        String sight = status.activeSightId();
        if (sight != null && !sight.isBlank() && !"none".equalsIgnoreCase(sight)) return;
        if (status.opticAimProgress(context.partialTick()) <= 0.0F) return;
        var reference = session.definition().aimReference();
        if (reference == null || !reference.enabled()) return;
        String focus = reference.focusNode();
        String preferred = session.moduleRenderPlan().preferredMarkerNode(focus, "barrel", "muzzle");
        var marker = session.resolveIndexedMarker(focus, preferred, true);
        if (marker == null) return;
        Vector3f view = marker.modelMatrix().getTranslation(new Vector3f());
        context.poseStack().last().pose().transformPosition(view);
        if (view.z >= -1.0E-5F) return;
        com.sgr792.gwo.client.render.HandProjection.matrix().transformProject(view);
        LaserReticle.capture(view.x, view.y);
    }

    private static Map<String, CalibratedLaser> calibrate(GunRenderSession session) {
        Map<String, CalibratedLaser> result = new java.util.HashMap<>();
        // Bind-pose markers only: never bake sway, recoil or a reload pose into calibration.
        var nativeBindings = session.model().hasNativePose()
                ? com.sgr792.gwo.client.render.context.CompiledGltfRenderModel.of(session.model()) : null;
        Function<String, Matrix4f> bindResolver = name -> {
            if (nativeBindings != null) return nativeBindings.nodeGlobal(name);
            var info = session.model().nodeInfo(name);
            return info == null ? null : new Matrix4f(info.globalTransform());
        };
        ModuleRenderPlan plan = session.moduleRenderPlan();
        for (ModuleRenderInstance instance : plan.instances()) {
            LaserSettings settings = LaserSettings.from(instance.module());
            if (settings == null) continue;
            Matrix4f emitter = instance.modularModel().compiledModel().nodeGlobal(settings.emitterNode());
            var pose = plan.resolveNodePose(instance.unit().nodeId(), bindResolver);
            var states = instance.module().states();
            var reference = plan.resolveMarkerModuleFirst(
                    states.getOrDefault("laser_zero_reference_node", "tag_flash"), "", false, bindResolver);
            Vector3f direction = LaserZeroing.direction(
                    pose == null || emitter == null ? null : new Matrix4f(pose.matrix()).mul(emitter),
                    reference == null ? null : reference.matrix(), settings.forwardAxis(),
                    LaserSettings.axis(states.getOrDefault("laser_zero_reference_axis", "+x")),
                    decimal(states, "laser_zero_distance", 25.0F), session.definition().gltfScale());
            result.put(instance.unit().nodeId(), new CalibratedLaser(settings, direction));
        }
        return result;
    }

    private record CalibratedLaser(LaserSettings settings, Vector3f direction) { }

    public static boolean nextLaserEnabled(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        return CANTED_LASER_SESSION.nextPersistentState(GunData.identityId(stack),
                GunData.laserEnabled(stack), RuntimeGunState.cantedAimTarget());
    }

    public static boolean hasInstalledLaser(ItemStack stack, GunDefinition definition) {
        if (stack == null || stack.isEmpty() || definition == null) return false;
        for (ModuleTree.Unit unit : ModuleTree.read(GunData.modulesTag(stack))) {
            if (LaserSettings.from(definition.moduleTree().modules().get(unit.moduleId())) != null) return true;
        }
        return false;
    }

    record LaserSettings(String emitterNode, int color, float range, float beamWidth, float beamAlpha,
                         float dotSize, float dotAlpha, boolean firstPerson, boolean thirdPerson,
                         Vector3f forwardAxis) {
        static LaserSettings from(GunDefinition.ModuleDefinition module) {
            if (module == null || !"laser".equalsIgnoreCase(module.type())) return null;
            Map<String, String> states = module.states();
            if (!bool(states, "laser_enabled", false)) return null;
            return new LaserSettings(
                    states.getOrDefault("laser_emitter_node", "tag_laser"),
                    color(states.get("laser_color"), 0xFFFF2020),
                    decimal(states, "laser_range", 64.0F),
                    decimal(states, "laser_beam_width", 0.006F),
                    decimal(states, "laser_beam_alpha", 0.28F),
                    decimal(states, "laser_dot_size", 0.018F),
                    decimal(states, "laser_dot_alpha", 0.95F),
                    bool(states, "laser_first_person", true),
                    bool(states, "laser_third_person", true),
                    axis(states.get("laser_forward_axis")));
        }

        static Vector3f axis(String configured) {
            AxisDirection axis = AxisDirection.parse(
                    configured == null ? "+x" : configured, "laser.forward_axis");
            return new Vector3f(axis.x(), axis.y(), axis.z());
        }

        static int color(String configured, int fallback) {
            if (configured == null || configured.isBlank()) return fallback;
            String value = configured.trim();
            try {
                if (value.startsWith("#")) value = value.substring(1);
                if (value.startsWith("0x") || value.startsWith("0X")) value = value.substring(2);
                long parsed = Long.parseLong(value, 16);
                return value.length() <= 6 ? (int) (0xFF000000L | parsed) : (int) parsed;
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }


    }
}

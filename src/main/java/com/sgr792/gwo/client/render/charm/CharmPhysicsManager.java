package com.sgr792.gwo.client.render.charm;

import com.mojang.logging.LogUtils;
import com.sgr792.gwo.client.GltfModelCache;
import com.sgr792.gwo.client.jme.JmeBonePoseSampler;
import com.sgr792.gwo.client.render.context.GunRenderContext;
import com.sgr792.gwo.client.runtime.RuntimeBonePoseCache;
import com.sgr792.gwo.client.thirdperson.StowedGunRenderContext;
import com.sgr792.gwo.client.thirdperson.ThirdPersonRenderOwner;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.item.GunData;
import com.sgr792.gwo.modular.ModuleTree;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.slf4j.Logger;

/** Client-only state, fixed-step scheduling and view isolation for physical weapon charms. */
public final class CharmPhysicsManager {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final float FIXED_STEP = 1.0F / 120.0F;
    private static final int MAX_SUBSTEPS = 8;
    private static final long RETAIN_FRAMES = 300L;
    private static final Map<Key, State> STATES = new HashMap<>();
    private static final CharmPhysicsSettingsCache SETTINGS = new CharmPhysicsSettingsCache();
    private static final Set<String> INVALID_CONFIG_WARNINGS = new HashSet<>();
    private static Object cachedLevel;
    private static long lastPruneFrame = Long.MIN_VALUE;

    private CharmPhysicsManager() {
    }

    public record Sample(Map<String,Matrix4f> globals,com.sgr792.gwo.media.RuntimePose nativePose) {
        private static final Sample EMPTY=new Sample(Map.of(),null);
    }
    public static Sample sample(ModuleTree.Unit unit,
                                                GunDefinition.ModuleDefinition module,
                                                GltfModelCache.BakedGltfModel model,
                                                Matrix4f graphPose,
                                                GunRenderContext context,
                                                boolean refitPreview) {

        if (refitPreview || unit == null || module == null || model == null
                || graphPose == null || context == null) return Sample.EMPTY;
        CharmPhysicsSettings settings = SETTINGS.resolve(module.states(), context.definition() == null
                ? Map.of() : context.definition().charmCollisionStates());
        if (!settings.enabled()) return Sample.EMPTY;
        Channel channel = channel(context.displayContext());
        if (channel == null || !enabledFor(settings, channel)) return Sample.EMPTY;
        if (!settings.validFor(model)) {
            warnInvalid(module, settings, model);
            return Sample.EMPTY;
        }

        Minecraft minecraft = Minecraft.getInstance();
        syncLevel(minecraft.level);
        LivingEntity owner = channel == Channel.FIRST_PERSON ? minecraft.player
                : ThirdPersonRenderOwner.currentEntity();
        if (channel != Channel.FIRST_PERSON && owner == null) return Sample.EMPTY;
        if (owner != null && channel != Channel.FIRST_PERSON) {
            double maximum = settings.maxRenderDistance();
            if (minecraft.gameRenderer.mainCamera().position().distanceToSqr(owner.position())
                    > maximum * maximum) return Sample.EMPTY;
        }

        UUID ownerId = owner == null ? null : owner.getUUID();
        String identity = GunData.identityId(context.stack());
        Key key = new Key(ownerId, identity == null ? "" : identity,
                unit.nodeId() == null ? module.id() : unit.nodeId(), channel);
        State state = STATES.get(key);
        if (state == null || state.model != model || !state.settings.equals(settings)) {
            if(state!=null){state.close();STATES.remove(key);}
            state = createState(model, settings);
            if (state == null) return Sample.EMPTY;
            STATES.put(key, state);
        }

        long frame = RuntimeBonePoseCache.frameIndex();
        Matrix4f driver = driver(channel, owner, graphPose, context);
        Matrix4f collisionMotion = collisionMotion(unit, module, settings, graphPose, context);
        if (driver == null || Math.abs(driver.determinant()) <= 1.0E-8F) return Sample.EMPTY;
        if (state.lastFrame != frame) {
            update(state, driver, collisionMotion, owner, frame, minecraft.isPaused());
        }
        state.lastUsedFrame = frame;
        prune(frame);
        return state.nativePose!=null?new Sample(Map.of(),state.nativePose)
                :new Sample(state.chain.globals(driver, state.interpolationAlpha),null);

}

    /** Physics owners must expire after their view disappears, not on the next charm draw. */
    public static void endFrame(long frame) {
        syncLevel(Minecraft.getInstance().level);
        prune(frame);
    }

    public static void clear() {
        SETTINGS.clear();
        releaseStates();
        INVALID_CONFIG_WARNINGS.clear();
        cachedLevel = null;
        lastPruneFrame = Long.MIN_VALUE;
    }

    private static State createState(GltfModelCache.BakedGltfModel model, CharmPhysicsSettings settings) {
        if(model.hasNativePose()) {
            var pose=model.openNativeRestPose();
            try {pose.configureCharm(NativeCharmSettings.encode(settings));return new State(model,settings,null,pose);}
            catch(java.io.IOException|RuntimeException|Error failure) {
                try{pose.close();}catch(java.io.IOException close){failure.addSuppressed(close);}
                if(failure instanceof java.io.IOException io)throw new java.io.UncheckedIOException(io);
                if(failure instanceof Error error)throw error;
                throw (RuntimeException)failure;
            }
        }
        try {
            List<Matrix4f> binds = new ArrayList<>();
            binds.add(new Matrix4f(model.nodeInfo(settings.rootBone()).globalTransform()));
            for (String bone : settings.bones()) {
                binds.add(new Matrix4f(model.nodeInfo(bone).globalTransform()));
            }
            return new State(model, settings, new CharmPhysicsChain(settings, settings.bones(), binds),null);
        } catch (IllegalArgumentException exception) {
            LOGGER.warn("Disabling invalid charm physics chain: {}", exception.getMessage());
            return null;
        }
    }

    private static void update(State state, Matrix4f driver, Matrix4f collisionMotion,
                               LivingEntity owner, long frame, boolean paused) {
        long now = System.nanoTime();
        if(state.nativePose!=null) {
            try{state.nativePose.advanceCharm(driver.get(new float[16]),collisionMotion.get(new float[16]),frame,now,paused,constraintIterations(state.settings,owner));}
            catch(java.io.IOException failure){throw new java.io.UncheckedIOException(failure);}
            state.lastFrame=frame;return;
        }
        boolean resumed = state.lastFrame != Long.MIN_VALUE && (frame < state.lastFrame || frame - state.lastFrame > 4L);
        float elapsed = state.lastNanos == 0L ? 0.0F : (now - state.lastNanos) / 1_000_000_000.0F;
        boolean invalidTime = !Float.isFinite(elapsed) || elapsed < 0.0F || elapsed > 0.25F;
        if (paused || resumed || invalidTime || state.chain.requiresReset(driver)) {
            state.chain.reset(driver, collisionMotion);
            state.accumulator = 0.0F;
            state.interpolationAlpha = 1.0F;
        } else {
            state.chain.beginDriverFrame(driver, collisionMotion);
            state.accumulator = Math.min(state.accumulator + elapsed, FIXED_STEP * MAX_SUBSTEPS);
            int iterations = constraintIterations(state.settings, owner);
            int substeps = 0;
            while (state.accumulator >= FIXED_STEP && substeps < MAX_SUBSTEPS) {
                state.chain.step(FIXED_STEP, iterations);
                state.accumulator -= FIXED_STEP;
                substeps++;
            }
            state.interpolationAlpha = Math.min(1.0F, state.accumulator / FIXED_STEP);
        }
        state.lastFrame = frame;
        state.lastNanos = now;
    }

    private static int constraintIterations(CharmPhysicsSettings settings, LivingEntity owner) {
        if (owner == null) return settings.constraintIterations();
        Minecraft minecraft = Minecraft.getInstance();
        double distanceSquared = minecraft.gameRenderer.mainCamera().position().distanceToSqr(owner.position());
        return distanceSquared > 16.0D * 16.0D
                ? Math.min(2, settings.constraintIterations()) : settings.constraintIterations();
    }

    private static Matrix4f driver(Channel channel, LivingEntity owner, Matrix4f graphPose,
                                   GunRenderContext context) {
        if (channel == Channel.FIRST_PERSON) {
            return new Matrix4f(context.poseStack().last().pose()).mul(graphPose);
        }
        if (owner == null) return null;
        float partial = Math.clamp(context.partialTick(), 0.0F, 1.0F);
        float x = (float) Mth.lerp(partial, owner.xo, owner.getX());
        float y = (float) Mth.lerp(partial, owner.yo, owner.getY());
        float z = (float) Mth.lerp(partial, owner.zo, owner.getZ());
        float bodyYaw = Mth.rotLerp(partial, owner.yBodyRotO, owner.yBodyRot);
        return new Matrix4f().translation(x, y, z)
                .rotate(new Quaternionf().rotationY((float) Math.toRadians(-bodyYaw)))
                .mul(graphPose);
    }

    private static Matrix4f collisionMotion(ModuleTree.Unit unit,
                                             GunDefinition.ModuleDefinition module,
                                             CharmPhysicsSettings settings,
                                             Matrix4f graphPose,
                                             GunRenderContext context) {
        String boneName = settings.collisionAnchorBone();
        if (boneName == null || boneName.isBlank()) return new Matrix4f();
        String anchorName = unit.anchorNode() == null || unit.anchorNode().isBlank()
                ? module.anchorNode() : unit.anchorNode();
        Matrix4f bindBone,bindAnchor,currentBone,currentAnchor;
        if(context.model().hasNativePose()) {
            var nativePose=context.statusCache().nativePose();
            bindBone=com.sgr792.gwo.client.render.context.NativeMarkerResolver.resolve(nativePose,boneName,true,true);
            bindAnchor=com.sgr792.gwo.client.render.context.NativeMarkerResolver.resolve(nativePose,anchorName,true,true);
            currentBone=context.statusCache().marker(boneName);currentAnchor=context.statusCache().marker(anchorName);
        } else {
            var bindBoneInfo=context.model().nodeInfo(boneName);var bindAnchorInfo=context.model().nodeInfo(anchorName);
            bindBone=bindBoneInfo==null?null:JmeBonePoseSampler.correctMarkerMatrix(bindBoneInfo.globalTransform());
            bindAnchor=bindAnchorInfo==null?null:JmeBonePoseSampler.correctMarkerMatrix(bindAnchorInfo.globalTransform());
            currentBone=context.statusCache().get(boneName);currentAnchor=context.statusCache().get(anchorName);
        }
        if (bindBone == null || bindAnchor == null || currentBone == null || currentAnchor == null
                || Math.abs(graphPose.determinant()) <= 1.0E-8F
                || Math.abs(currentAnchor.determinant()) <= 1.0E-8F
                || Math.abs(bindBone.determinant()) <= 1.0E-8F) {
            return new Matrix4f();
        }
        Matrix4f moduleTransform = new Matrix4f(currentAnchor).invert().mul(graphPose);
        Matrix4f bindGraphPose = new Matrix4f(bindAnchor).mul(moduleTransform);
        return new Matrix4f(graphPose).invert()
                .mul(currentBone)
                .mul(new Matrix4f(bindBone).invert())
                .mul(bindGraphPose);
    }

    private static Channel channel(ItemDisplayContext context) {
        if (context == ItemDisplayContext.FIRST_PERSON_RIGHT_HAND
                || context == ItemDisplayContext.FIRST_PERSON_LEFT_HAND) return Channel.FIRST_PERSON;
        if (context == ItemDisplayContext.THIRD_PERSON_RIGHT_HAND
                || context == ItemDisplayContext.THIRD_PERSON_LEFT_HAND) {
            return StowedGunRenderContext.active() ? Channel.THIRD_PERSON_STOWED : Channel.THIRD_PERSON_HAND;
        }
        return null;
    }

    private static boolean enabledFor(CharmPhysicsSettings settings, Channel channel) {
        return switch (channel) {
            case FIRST_PERSON -> settings.firstPerson();
            case THIRD_PERSON_HAND -> settings.thirdPerson();
            case THIRD_PERSON_STOWED -> settings.stowed();
        };
    }

    private static void warnInvalid(GunDefinition.ModuleDefinition module, CharmPhysicsSettings settings,
                                    GltfModelCache.BakedGltfModel model) {
        String key = module.id() + "|" + settings.rootBone() + "|" + settings.bones();
        if (!INVALID_CONFIG_WARNINGS.add(key)) return;
        String parent = settings.rootBone();
        for (String bone : settings.bones()) {
            GltfModelCache.NodeInfo info = model.nodeInfo(bone);
            if (model.nodeInfo(parent) == null || info == null || !parent.equals(info.parent())) {
                LOGGER.warn("Disabling charm physics for {}: expected direct bone chain {} -> {}, actual parent is {}",
                        module.id(), parent, bone, info == null ? "<missing>" : info.parent());
                return;
            }
            parent = bone;
        }
    }

    private static void syncLevel(Object level) {
        if (cachedLevel == level) return;
        releaseStates();
        cachedLevel = level;
        lastPruneFrame = Long.MIN_VALUE;
    }

    private static void prune(long frame) {
        if (lastPruneFrame != Long.MIN_VALUE && frame >= lastPruneFrame
                && frame - lastPruneFrame < 60L) return;
        lastPruneFrame = frame;
        var iterator=STATES.values().iterator();
        while(iterator.hasNext()){var state=iterator.next();if(frame<state.lastUsedFrame||frame-state.lastUsedFrame>RETAIN_FRAMES){state.close();iterator.remove();}}
    }
    private static void releaseStates(){
        RuntimeException failure=null;var iterator=STATES.values().iterator();
        while(iterator.hasNext()){var state=iterator.next();try{state.close();iterator.remove();}
            catch(RuntimeException next){if(failure==null)failure=next;else failure.addSuppressed(next);}}
        if(failure!=null)throw failure;
    }

    private enum Channel {
        FIRST_PERSON,
        THIRD_PERSON_HAND,
        THIRD_PERSON_STOWED
    }

    private record Key(UUID ownerId, String gunIdentity, String nodeId, Channel channel) {
    }

    private static final class State {
        private final GltfModelCache.BakedGltfModel model;
        private final CharmPhysicsSettings settings;
        private final CharmPhysicsChain chain;
        private final com.sgr792.gwo.media.RuntimePose nativePose;
        private long lastFrame = Long.MIN_VALUE;
        private long lastUsedFrame = Long.MIN_VALUE;
        private long lastNanos;
        private float accumulator;
        private float interpolationAlpha = 1.0F;

        private State(GltfModelCache.BakedGltfModel model, CharmPhysicsSettings settings,
                      CharmPhysicsChain chain,com.sgr792.gwo.media.RuntimePose nativePose) {
            this.model = model;
            this.settings = settings;
            this.chain = chain;
            this.nativePose = nativePose;
        }
        private void close(){if(nativePose!=null)try{nativePose.close();}catch(java.io.IOException failure){throw new java.io.UncheckedIOException(failure);}}
    }
}

package com.sgr792.gwo.client.arm;

import com.sgr792.gwo.client.GltfModelCache;
import com.sgr792.gwo.client.render.context.ModularRenderModel;
import com.sgr792.gwo.client.render.gpu.GltfRenderMaterial;
import com.sgr792.gwo.client.runtime.RuntimeBoneRenderStatus;
import net.minecraft.resources.Identifier;
import org.joml.Matrix4f;

public final class FirstPersonArmRenderState {
    private final ArmState left = new ArmState();
    private final ArmState right = new ArmState();
    private Identifier texture;
    private BufferedPlayerArmModel armModel;
    private GltfModelCache.BakedGltfModel nativeModel;
    private ModularRenderModel modularModel = ModularRenderModel.EMPTY;
    private boolean slim;
    private com.sgr792.gwo.media.RuntimePose nativeOwner;
    public com.sgr792.gwo.media.RuntimePose nativeOwner() { return nativeOwner; }
    public boolean slim() { return slim; }
    public void beginNative(Identifier texture, GltfModelCache.BakedGltfModel model, boolean slim,
                            com.sgr792.gwo.media.RuntimePose owner) {
        java.util.Objects.requireNonNull(model);
        if (!model.hasNativePose()) throw new IllegalArgumentException("Native arms require a native model");
        if (nativeModel != model || !java.util.Objects.equals(this.texture, texture)) {
            modularModel = ModularRenderModel.ofArms(model, GltfRenderMaterial.of(texture));
        }
        this.texture = texture;
        this.nativeModel = model;
        this.armModel = null;
        this.slim = slim;
        left.clear();
        right.clear();
        nativeOwner = java.util.Objects.requireNonNull(owner);
    }

    public FirstPersonArmRenderState() {
    }

    public void begin(Identifier texture, BufferedPlayerArmModel armModel, boolean slim) {
        nativeOwner = null;
        if (nativeModel != null || this.armModel != armModel || !java.util.Objects.equals(this.texture, texture)) {
            this.texture = texture;
            this.armModel = armModel;
            this.modularModel = armModel == null ? ModularRenderModel.EMPTY
                    : ModularRenderModel.ofArms(armModel.model(), GltfRenderMaterial.of(texture));
        }
        nativeModel = null;
        this.slim = slim;
        left.clear();
        right.clear();
    }

    public void record(boolean rightArm, Matrix4f pose, Matrix4f layerPose) {
        ArmState state = rightArm ? right : left;
        state.visible = true;
        state.pose.set(pose);
        state.layerPose.set(layerPose);
        state.jointName = armModel.jointName(rightArm, slim);
        state.layerJointName = armModel.layerJointName(rightArm, slim);
        state.normalizedJointName = armModel.normalizedJointName(rightArm, slim, false);
        state.normalizedLayerJointName = armModel.normalizedJointName(rightArm, slim, true);
        state.jointIndex = armModel.jointIndex(rightArm, slim);
        state.layerJointIndex = armModel.layerJointIndex(rightArm, slim);
        state.status.update(state.pose, state.pose, true);
        state.layerStatus.update(state.layerPose, state.layerPose, state.layerJointIndex >= 0);
        state.rigidParts.configure(armModel.model(), state.jointName, state.layerJointName);
        state.rigidParts.update(state.pose, state.layerPose, state.layerJointIndex >= 0);
    }

    public Identifier texture() {
        return texture;
    }

    public GltfModelCache.BakedGltfModel model() {
        return nativeModel != null ? nativeModel : armModel == null ? null : armModel.model();
    }

    public BufferedPlayerArmModel armModel() {
        return armModel;
    }

    public ModularRenderModel modularModel() {
        return modularModel;
    }

    public ArmState left() {
        return left;
    }

    public ArmState right() {
        return right;
    }

    public void clear() {
        nativeOwner = null;
        nativeModel = null;
        texture = null;
        armModel = null;
        modularModel = ModularRenderModel.EMPTY;
        left.clear();
        right.clear();
        left.rigidParts.clear();
        right.rigidParts.clear();
    }

    public static final class ArmState {
        private final RigidArmParts rigidParts = new RigidArmParts();
        private final Matrix4f pose = new Matrix4f();
        private final Matrix4f layerPose = new Matrix4f();
        private final RuntimeBoneRenderStatus status = new RuntimeBoneRenderStatus("arm");
        private final RuntimeBoneRenderStatus layerStatus = new RuntimeBoneRenderStatus("arm_layer");
        private String jointName = "";
        private String layerJointName = "";
        private String normalizedJointName = "";
        private String normalizedLayerJointName = "";
        private int jointIndex = -1;
        private int layerJointIndex = -1;
        private boolean visible;

        public Matrix4f pose() {
            return pose;
        }

        public Matrix4f layerPose() {
            return layerPose;
        }

        public String jointName() {
            return jointName;
        }

        public String layerJointName() {
            return layerJointName;
        }

        public int jointIndex() {
            return jointIndex;
        }

        public int layerJointIndex() {
            return layerJointIndex;
        }

        public boolean visible() {
            return visible;
        }

        public boolean matches(String boneName) {
            return visible && (rigidParts.status(boneName) != null
                    || matchesName(jointName, normalizedJointName, boneName)
                    || (layerJointIndex >= 0 && matchesName(layerJointName, normalizedLayerJointName, boneName)));
        }

        public RuntimeBoneRenderStatus statusFor(String boneName) {
            RuntimeBoneRenderStatus rigid = rigidParts.status(boneName);
            if (rigid != null) return rigid;
            return layerJointIndex >= 0 && matchesName(layerJointName, normalizedLayerJointName, boneName)
                    ? layerStatus : status;
        }

        private void clear() {
            pose.identity();
            layerPose.identity();
            status.update(pose, pose, false);
            layerStatus.update(layerPose, layerPose, false);
            jointName = "";
            layerJointName = "";
            normalizedJointName = "";
            normalizedLayerJointName = "";
            jointIndex = -1;
            layerJointIndex = -1;
            visible = false;
        }

        private static boolean matchesName(String expected, String normalizedExpected, String actual) {
            if (expected == null || expected.isBlank() || actual == null || actual.isBlank()) {
                return false;
            }
            if (expected.equals(actual)) {
                return true;
            }
            int matched = 0;
            for (int i = 0; i < actual.length(); i++) {
                char c = Character.toLowerCase(actual.charAt(i));
                boolean digit = c >= '0' && c <= '9';
                if (!digit && (c < 'a' || c > 'z')) continue;
                if (matched < normalizedExpected.length()) {
                    if (normalizedExpected.charAt(matched) != c) return false;
                    matched++;
                } else if (!digit) {
                    return false;
                }
            }
            return matched == normalizedExpected.length();
        }
    }
}

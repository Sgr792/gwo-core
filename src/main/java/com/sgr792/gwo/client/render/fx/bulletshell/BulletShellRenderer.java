package com.sgr792.gwo.client.render.fx.bulletshell;

import com.mojang.blaze3d.vertex.PoseStack;
import com.sgr792.gwo.compat.IrisCompat;
import com.sgr792.gwo.client.render.fx.FxBudget;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.Set;
import com.sgr792.gwo.client.render.GwoGeometryBatch;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

public final class BulletShellRenderer {
    private static final int MAX_SIZE = 20;
    private static final PoseStack SHELL_POSE = new PoseStack();
    private static final Vector3f TEMP_OFFSET = new Vector3f();
    private static final Quaternionf TEMP_ROTATION = new Quaternionf();
    private static final Set<BulletShellModel> MODELS = new HashSet<>();
    private static final Deque<Task> TASKS = new ArrayDeque<>();
    private static final Deque<Task> TASK_POOL = new ArrayDeque<>(MAX_SIZE);

    private BulletShellRenderer() {}

    public static void push(BulletShellDisplay display, BulletShellModel model, Matrix4f initialPose, long timeStamp) {
        push(display, model, initialPose, initialPose, timeStamp);
    }

    public static void push(BulletShellDisplay display, BulletShellModel model, Matrix4f initialPose,
                            Matrix4f directionPose, long timeStamp) {
        if (display == null || model == null || initialPose == null || directionPose == null || !model.valid()) {
            return;
        }
        if (TASKS.size() >= MAX_SIZE) {
            recycle(TASKS.removeLast());
        }
        Task task = TASK_POOL.pollFirst();
        if (task == null) task = new Task();
        task.reset(display, model, initialPose, directionPose, timeStamp);
        TASKS.addFirst(task);
    }

    public static void renderInFirstPerson(PoseStack poseStack, GwoGeometryBatch buffers, int packedLight) {
        if (IrisCompat.isRenderingShadowPass()) return;

            renderInFirstPersonProfiled(buffers, packedLight);

    }

    private static void renderInFirstPersonProfiled(GwoGeometryBatch buffers, int packedLight) {
        long now = System.currentTimeMillis();
        for (var iterator = TASKS.iterator(); iterator.hasNext();) {
            Task task = iterator.next();
            if (task.isAlive(now)) continue;
            iterator.remove();
            recycle(task);
        }
        if (TASKS.isEmpty()) return;
        for (Task task : TASKS) {
            if (!FxBudget.allow(FxBudget.Kind.SHELL,
                    FxBudget.Priority.LOCAL_FIRST_PERSON, 0.0D, true)) {
                continue;
            }
            float dt = task.age(now) * 0.001F;
            float drop = task.display.drop * dt * dt * 0.5F;
            TEMP_OFFSET.set(task.direction).mul(task.velocity * dt);
            TEMP_OFFSET.y -= drop;

            SHELL_POSE.pushPose();
            Matrix4f shellPose = SHELL_POSE.last().pose();
            shellPose.identity().mul(task.initialPose);
            shellPose.m30(shellPose.m30() + TEMP_OFFSET.x);
            shellPose.m31(shellPose.m31() + TEMP_OFFSET.y);
            shellPose.m32(shellPose.m32() + TEMP_OFFSET.z);
            TEMP_ROTATION.identity().rotateXYZ(
                    task.rotatePitchSpeed * dt + task.rotXOffset,
                    task.rotateYawSpeed * dt + task.rotYOffset,
                    0.0F);
            SHELL_POSE.rotate(TEMP_ROTATION);
            if (task.display.scale != 1.0F) {
                SHELL_POSE.scale(task.display.scale, task.display.scale, task.display.scale);
            }
            task.model.addInstance(shellPose, task.display.material());
            MODELS.add(task.model);
            SHELL_POSE.popPose();
        }
        for (BulletShellModel model : MODELS) {
            model.renderInstances(buffers, packedLight);
        }
        MODELS.clear();
    }

    public static void clear() {
        while (!TASKS.isEmpty()) {
            recycle(TASKS.removeFirst());
        }
        MODELS.clear();
    }

    private static void recycle(Task task) {
        if (task == null) return;
        task.clear();
        if (TASK_POOL.size() < MAX_SIZE) {
            TASK_POOL.addFirst(task);
        }
    }

    private static final class Task {
        private BulletShellDisplay display;
        private BulletShellModel model;
        private final Matrix4f initialPose = new Matrix4f();
        private long timeStamp;
        private float velocity;
        private final Vector3f direction = new Vector3f();
        private float rotXOffset;
        private float rotYOffset;
        private float rotateYawSpeed;
        private float rotatePitchSpeed;

        private void reset(BulletShellDisplay display, BulletShellModel model,
                           Matrix4f initialPose, Matrix4f directionPose, long timeStamp) {
            this.display = display;
            this.model = model;
            this.initialPose.set(initialPose);
            this.timeStamp = timeStamp;

            float dirY = (float) Math.toRadians(display.front + display.frontRandomDeg * (float) Math.random());
            float dirZ = (float) Math.toRadians(display.up + display.upRandomDeg * ((float) Math.random() - 0.5F));
            direction.set(display.localVelocity);
            if (direction.lengthSquared() < 1.0E-6F) {
                direction.set(1.0F, 0.0F, 0.0F);
            }
            direction.normalize().rotateY(dirY).rotateZ(dirZ).normalize();
            worldDirection(directionPose, direction);

            this.rotXOffset = display.rotatePitchRandomOffset * ((float) Math.random() - 0.5F);
            this.rotYOffset = display.rotateYawRandomOffset * ((float) Math.random() - 0.5F);

            float randomVelocity = 1.0F + ((float) Math.random() * 2.0F - 1.0F) * display.velocityRandom;
            this.velocity = display.velocity * randomVelocity;

            this.rotateYawSpeed =
                    display.rotateYawSpeed * (1.0F + (float) Math.random() * display.rotateYawSpeedRandom);
            this.rotatePitchSpeed =
                    display.rotatePitchSpeed * (1.0F + ((float) Math.random() - 0.5F)
                            * display.rotatePitchSpeedRandom);
        }

        private boolean isAlive(long now) {
            return now - timeStamp < display.lifeTime;
        }

        private float age(long now) {
            return now - timeStamp;
        }

        private static void worldDirection(Matrix4f initialPose, Vector3f direction) {
            if (initialPose == null || direction == null) {
                if (direction != null) direction.set(1.0F, 0.0F, 0.0F);
                return;
            }
            initialPose.transformDirection(direction);
            if (direction.lengthSquared() < 1.0E-6F) {
                direction.set(1.0F, 0.0F, 0.0F);
            }
            direction.normalize();
        }

        private void clear() {
            display = null;
            model = null;
        }
    }
}

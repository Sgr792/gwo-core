package com.sgr792.gwo.compat;

import com.sgr792.gwo.client.render.GwoGeometryBatch;
import org.joml.Matrix4f;

public final class IrisCompat {
    private static Class<?> irisApiClass;
    private static Object irisApiInstance;
    private static java.lang.reflect.Method isShaderPackInUseMethod;
    private static java.lang.reflect.Method isRenderingShadowPassMethod;
    private static java.lang.reflect.Field shadowProjectionField;
    static {
        try {
            irisApiClass = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
            java.lang.reflect.Method getInstanceMethod = irisApiClass.getMethod("getInstance");
            irisApiInstance = getInstanceMethod.invoke(null);
            isShaderPackInUseMethod = irisApiClass.getMethod("isShaderPackInUse");
            isRenderingShadowPassMethod = irisApiClass.getMethod("isRenderingShadowPass");
            try {
                Class<?> shadow = Class.forName("net.irisshaders.iris.shadows.ShadowRenderer");
                shadowProjectionField = shadow.getDeclaredField("PROJECTION");
                shadowProjectionField.setAccessible(true);
            } catch (ReflectiveOperationException | LinkageError optional) {
                IrisCompatLog.warnOnce("shadow projection lookup", optional);
            }
        } catch (Throwable failure) {
            if (!isIrisApiAbsent(failure)) {
                IrisCompatLog.warnOnce("initialization", failure);
            }
            irisApiClass = null;
            irisApiInstance = null;
            isShaderPackInUseMethod = null;
            isRenderingShadowPassMethod = null;
            shadowProjectionField = null;
        }
    }

    private IrisCompat() {
    }

    private static EntityCapture entityCapture;

    private record EntityCapture(Object state, java.lang.reflect.Method entity,
                                 java.lang.reflect.Method blockEntity, java.lang.reflect.Method item) {}

    private static synchronized EntityCapture entityCapture() throws ReflectiveOperationException {
        if (entityCapture == null) {
            Class<?> type = Class.forName("net.irisshaders.iris.uniforms.CapturedRenderingState");
            entityCapture = new EntityCapture(type.getField("INSTANCE").get(null),
                    type.getMethod("getCurrentRenderedEntity"),
                    type.getMethod("getCurrentRenderedBlockEntity"),
                    type.getMethod("getCurrentRenderedItem"));
        }
        return entityCapture;
    }

    /** Read live IDs for each draw, matching Iris's unsigned-short vertex encoding. */
    public static void drawNative(com.sgr792.gwo.media.RuntimeDrawable drawable, int segment,
                                  byte[] visibility) throws java.io.IOException {
        if (!isShaderPackInUse()) {
            if (visibility == null) drawable.draw(segment);
            else drawable.drawWeighted(segment, visibility);
            return;
        }
        try {
            EntityCapture capture = entityCapture();
            int entity = ((Integer) capture.entity().invoke(capture.state())) & 0xffff;
            int block = ((Integer) capture.blockEntity().invoke(capture.state())) & 0xffff;
            int item = ((Integer) capture.item().invoke(capture.state())) & 0xffff;
            if (visibility == null) drawable.draw(segment, entity, block, item);
            else drawable.drawWeighted(segment, visibility, entity, block, item);
        } catch (ReflectiveOperationException | LinkageError | ClassCastException failure) {
            throw new java.io.IOException("Cannot capture Iris native entity IDs", failure);
        }
    }

    /** Native palettes keep bone transforms inside the DLL; only the model root crosses JNI. */
    public static void drawNativePosed(com.sgr792.gwo.media.RuntimeDrawable drawable,
            com.sgr792.gwo.media.RuntimePose pose, int segment, float[] root, int light,
            byte[] visibility) throws java.io.IOException {
        drawNativePosed(drawable,pose,segment,root,light,visibility,false);
    }
    public static void drawNativePosed(com.sgr792.gwo.media.RuntimeDrawable drawable,
            com.sgr792.gwo.media.RuntimePose pose, int segment, float[] root, int light,
            byte[] visibility, boolean localRigid) throws java.io.IOException {
        int entity = 0, block = 0, item = 0;
        if (isShaderPackInUse()) {
            try {
                EntityCapture capture = entityCapture();
                entity = ((Integer) capture.entity().invoke(capture.state())) & 0xffff;
                block = ((Integer) capture.blockEntity().invoke(capture.state())) & 0xffff;
                item = ((Integer) capture.item().invoke(capture.state())) & 0xffff;
            } catch (ReflectiveOperationException | LinkageError | ClassCastException failure) {
                throw new java.io.IOException("Cannot capture Iris native entity IDs", failure);
            }
        }
        if (localRigid) drawable.drawLocalRigid(pose, segment, root, light, visibility, entity, block, item);
        else drawable.drawPosed(pose, segment, root, light, visibility, entity, block, item);
    }

    public static void drawNativeArms(com.sgr792.gwo.media.RuntimeDrawable drawable,
            com.sgr792.gwo.media.RuntimePose target, com.sgr792.gwo.media.RuntimePose owner,
            int segment, float[] root, int light, byte[] visibility, boolean slim) throws java.io.IOException {
        int entity = 0, block = 0, item = 0;
        if (isShaderPackInUse()) {
            try {
                EntityCapture capture = entityCapture();
                entity = ((Integer) capture.entity().invoke(capture.state())) & 0xffff;
                block = ((Integer) capture.blockEntity().invoke(capture.state())) & 0xffff;
                item = ((Integer) capture.item().invoke(capture.state())) & 0xffff;
            } catch (ReflectiveOperationException | LinkageError | ClassCastException failure) {
                throw new java.io.IOException("Cannot capture Iris arm entity IDs", failure);
            }
        }
        drawable.drawArms(target, owner, segment, root, light, visibility, slim, entity, block, item);
    }

    public static boolean isShaderPackInUse() {
        if (irisApiClass == null || irisApiInstance == null || isShaderPackInUseMethod == null) {
            return false;
        }
        try {
            return (boolean) isShaderPackInUseMethod.invoke(irisApiInstance);
        } catch (Throwable failure) {
            IrisCompatLog.warnOnce("shader-pack query", failure);
            return false;
        }
    }

    public static boolean isRenderingShadowPass() {
        if (irisApiClass == null || irisApiInstance == null || isRenderingShadowPassMethod == null) {
            return false;
        }
        try {
            return (boolean) isRenderingShadowPassMethod.invoke(irisApiInstance);
        } catch (Throwable failure) {
            IrisCompatLog.warnOnce("shadow-pass query", failure);
            return false;
        }
    }

    /** Flush extracted geometry before the following material changes; no global texture units. */
    public static void flush(GwoGeometryBatch buffers) {
        if (buffers != null) buffers.endBatch();
    }

    public static Matrix4f shadowProjectionMatrix(Matrix4f fallback) {
        return shadowMatrix(shadowProjectionField, fallback);
    }

    private static Matrix4f shadowMatrix(java.lang.reflect.Field field, Matrix4f fallback) {
        if (field == null) {
            return fallback;
        }
        try {
            Object value = field.get(null);
            if (value instanceof Matrix4f matrix) {
                return matrix;
            }
        } catch (Throwable failure) {
            IrisCompatLog.warnOnce("shadow projection lookup", failure);
        }
        return fallback;
    }

    private static boolean isIrisApiAbsent(Throwable failure) {
        return failure instanceof ClassNotFoundException
                && "net.irisshaders.iris.api.v0.IrisApi".equals(failure.getMessage());
    }
}

package com.sgr792.gwo.client.render.gpu;

import com.mojang.blaze3d.systems.RenderSystem;
import com.sgr792.gwo.client.GltfModelCache;
import com.sgr792.gwo.compat.IrisCompat;
import com.sgr792.gwo.media.RuntimeDrawable;
import com.sgr792.gwo.media.RuntimePose;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.*;
import org.joml.Matrix4f;

/** Render-thread cache of opaque drawables and bind poses, bounded below the native session limit. */
public final class NativeModelDraw implements AutoCloseable {
    // A modular rifle can draw more than eight parts plus arms and ammunition in one frame.
    private static final int CACHE_LIMIT = 16;
    private static final Map<GltfModelCache.BakedGltfModel, NativeModelDraw> CACHE = new LinkedHashMap<>(16,.75f,true);
    private final RuntimeDrawable rigid;
    private final RuntimeDrawable weighted;
    private final RuntimePose restPose;
    private final List<Draw> draws;
    private final java.util.function.BiFunction<Integer,Integer,String> jointName;
    private final float[] rootValues = new float[16];
    private record Draw(RuntimeDrawable drawable, int segment, byte[] visible) {}

    private NativeModelDraw(GltfModelCache.BakedGltfModel model) {
        this(model::openNativeDrawable, model.hasNativeWeightedDrawable() ? model::openNativeWeightedDrawable : null,
                model::openNativeRestPose, (skinId, joint) -> {
                    var skin = model.skin(skinId);
                    if (skin == null || joint < 0 || joint >= skin.joints().size())
                        throw new IllegalArgumentException("Native skin joint mismatch");
                    return skin.joints().get(joint);
                });
    }

    NativeModelDraw(java.util.function.Supplier<RuntimeDrawable> rigidFactory,
                    java.util.function.Supplier<RuntimeDrawable> weightedFactory,
                    java.util.function.Supplier<RuntimePose> poseFactory) {
        this(rigidFactory, weightedFactory, poseFactory, null);
    }

    NativeModelDraw(java.util.function.Supplier<RuntimeDrawable> rigidFactory,
                    java.util.function.Supplier<RuntimeDrawable> weightedFactory,
                    java.util.function.Supplier<RuntimePose> poseFactory,
                    java.util.function.BiFunction<Integer,Integer,String> jointName) {
        this.jointName = jointName;
        RuntimeDrawable rigid = null, weighted = null;
        RuntimePose pose = null;
        try {
            rigid = Objects.requireNonNull(rigidFactory.get());
            if (weightedFactory != null) weighted = Objects.requireNonNull(weightedFactory.get());
            pose = Objects.requireNonNull(poseFactory.get());
            Set<String> deforming = new HashSet<>();
            if (weighted != null) for (var segment : weighted.segments()) deforming.add(segment.meshName());
            List<Draw> draws = new ArrayList<>();
            byte[] rigidVisible=new byte[rigid.segments().size()];
            Arrays.fill(rigidVisible,(byte)1);
            for (int i=0;i<rigid.segments().size();i++) {
                if (!deforming.contains(rigid.segments().get(i).meshName())) draws.add(new Draw(rigid,i,rigidVisible));
            }
            if (weighted != null) for (int i=0;i<weighted.segments().size();i++) {
                byte[] visible = new byte[weighted.segments().get(i).joints().size()];
                Arrays.fill(visible,(byte)1);draws.add(new Draw(weighted,i,visible));
            }
            this.rigid=rigid;this.weighted=weighted;this.restPose=pose;this.draws=List.copyOf(draws);
        } catch (RuntimeException | Error failure) {
            for (AutoCloseable resource : new AutoCloseable[]{pose,weighted,rigid}) if(resource!=null) {
                try { resource.close(); } catch(Exception cleanup) { failure.addSuppressed(cleanup); }
            }
            throw failure;
        }
    }

    public float[] previewBounds(RuntimePose pose,Matrix4f root,java.util.function.BiPredicate<String,String> visible) {
        byte[][] rigidMasks=new byte[rigid.segments().size()][1];
        byte[][] skinMasks=weighted==null?null:new byte[weighted.segments().size()][];
        if(weighted!=null)for(int i=0;i<skinMasks.length;i++)skinMasks[i]=new byte[weighted.segments().get(i).joints().size()];
        try(var movement=new NativeMovementVisibility()){
            for(var draw:draws){var segment=draw.drawable().segments().get(draw.segment());
                if(draw.drawable()==rigid)rigidMasks[draw.segment()][0]=(byte)(visible.test(segment.boneName(),segment.meshName())?1:0);
                else if(visible.test(segment.meshName(),segment.meshName())){
                    if(jointName==null)throw new IllegalStateException("Preview requires signed skin routing");
                    for(int i=0;i<segment.joints().size();i++)skinMasks[draw.segment()][i]=(byte)(visible.test(jointName.apply(segment.boneId(),segment.joints().get(i)),segment.meshName())?1:0);
                }
            }
            pose.movementVisibility(movement.rules());
            float[] result=rigid.previewBounds(pose,root.get(new float[16]),rigidMasks);
            if(weighted!=null){float[] skin=weighted.previewBounds(pose,root.get(new float[16]),skinMasks);
                if(skin[0]!=0){if(result[0]==0)return skin;for(int i=1;i<4;i++){result[i]=Math.min(result[i],skin[i]);result[i+3]=Math.max(result[i+3],skin[i+3]);}}}
            return result;
        }catch(IOException failure){throw new UncheckedIOException("Cannot measure native display envelope",failure);}
    }

    public float[] opticalStats(String front,String rear,Matrix4f view,Matrix4f projection,float pupilScale,float x,float y) {
        java.util.function.Function<String,int[]> select=name->java.util.stream.IntStream.range(0,rigid.segments().size())
                .filter(i->com.sgr792.gwo.client.render.TransparentNodeMatcher.matchesPathSegment(rigid.segments().get(i).meshName(),name)).toArray();
        try {return rigid.opticalStats(select.apply(front),select.apply(rear),view.get(new float[16]),projection.get(new float[16]),pupilScale,x,y);}
        catch(IOException failure){throw new UncheckedIOException("Cannot query signed optical surfaces",failure);}
    }

    public boolean drawNameGlyphs(RuntimePose pose, Matrix4f root, int light,
            java.util.function.BiPredicate<String,String> surface, float[] glyphs,
            float fontWidth, float fontHeight, float scale) {
        root.get(rootValues);
        for (Draw draw : draws) {
            var segment = draw.drawable.segments().get(draw.segment);
            if (!surface.test(segment.boneName(), segment.meshName())) continue;
            if (!segment.joints().isEmpty()) throw new IllegalStateException("Weighted nameplate requires a signed rigid text surface");
            try { draw.drawable.drawNameGlyphs(pose, draw.segment, rootValues, light, glyphs,
                    fontWidth, fontHeight, .90F, .78F, scale, .006F); }
            catch (IOException failure) { throw new UncheckedIOException(failure); }
            return true;
        }
        return false;
    }

    public boolean drawScreenGlyphs(RuntimePose pose, Matrix4f root, int light,
            java.util.function.BiPredicate<String,String> surface, float[] glyphs,
            float fontWidth, float fontHeight, int rightAxis, int downAxis) {
        root.get(rootValues);
        int[] selected=java.util.stream.IntStream.range(0,rigid.segments().size()).filter(i->{
            var segment=rigid.segments().get(i);return surface.test(segment.boneName(),segment.meshName());
        }).toArray();
        if(selected.length==0)return false;
        try { rigid.drawScreenGlyphs(pose,selected,rootValues,light,glyphs,fontWidth,fontHeight,rightAxis,downAxis); }
        catch(IOException failure){throw new UncheckedIOException(failure);}
        return true;
    }

    public static synchronized NativeModelDraw get(GltfModelCache.BakedGltfModel model) {
        RenderSystem.assertOnRenderThread();
        if (model == null || !model.hasNativePose()) throw new IllegalArgumentException("Native model required");
        NativeModelDraw cached=CACHE.get(model);
        if(cached!=null)return cached;
        if(CACHE.size()>=CACHE_LIMIT) {
            var iterator=CACHE.entrySet().iterator();var oldest=iterator.next();
            oldest.getValue().close();iterator.remove();
        }
        var created=new NativeModelDraw(model);CACHE.put(model,created);return created;
    }

    /** Borrowed from this cache entry; callers must not close it. */
    public RuntimePose restPose() {
        try { restPose.hybridFlip(0, 0); }
        catch (IOException failure) { throw new UncheckedIOException(failure); }
        return restPose;
    }

    public boolean hasGeometry() {return !draws.isEmpty();}
    public boolean hasSurface(java.util.function.BiPredicate<String,String> surfaces) {
        return draws.stream().anyMatch(draw -> {
            var segment = draw.drawable().segments().get(draw.segment());
            return surfaces.test(segment.boneName(), segment.meshName());
        });
    }
    public void drawRest(Matrix4f root,int packedLight) {
        draw(restPose(),root,packedLight);
    }
    public boolean hasPart(String bone) {
        return draws.stream().anyMatch(d->d.drawable()==rigid&&rigid.segments().get(d.segment()).boneName().equals(bone));
    }
    public void drawRestPart(Matrix4f root,int packedLight,String bone) {
        root.get(rootValues);
        for (var draw : draws) Arrays.fill(draw.visible(), (byte) 1);
        try { for(var draw:draws) {
            if(draw.drawable()==rigid&&rigid.segments().get(draw.segment()).boneName().equals(bone))
                IrisCompat.drawNativePosed(rigid,restPose,draw.segment(),rootValues,packedLight,draw.visible(),true);
        }} catch(IOException failure) {throw new UncheckedIOException(failure);}
    }
    public void draw(RuntimePose pose,Matrix4f root,int packedLight) {
        draw(pose, root, packedLight, null);
    }

    /** Filters authored surfaces and skin joints without requesting their animated transforms. */
    public void draw(RuntimePose pose, Matrix4f root, int packedLight,
                     java.util.function.BiPredicate<String,String> visible) {
        drawSurfaces(pose, root, packedLight, (bone, mesh) -> true, visible);
    }
    public void drawArms(RuntimePose owner, Matrix4f root, int packedLight, boolean slim) {
        Objects.requireNonNull(owner);
        root.get(rootValues);
        try {
            restPose.movementVisibility(List.of());
            for (var draw : draws) {
                Arrays.fill(draw.visible(), (byte) 1);
                IrisCompat.drawNativeArms(draw.drawable(), restPose, owner, draw.segment(),
                        rootValues, packedLight, draw.visible(), slim);
            }
        } catch (IOException failure) { throw new UncheckedIOException(failure); }
    }

    /** Surface selection is separate from weighted-joint visibility. */
    public void drawSurfaces(RuntimePose pose, Matrix4f root, int packedLight,
                             java.util.function.BiPredicate<String,String> surfaces,
                             java.util.function.BiPredicate<String,String> visible) {
        Objects.requireNonNull(pose);
        root.get(rootValues);
        // Resolve every visibility decision before submitting any geometry. A failed policy
        // must not leave a partially rendered gun or stale masks from the preceding pass.
        try (var movement = new NativeMovementVisibility()) {
        for (var draw : draws) {
            var segment = draw.drawable().segments().get(draw.segment());
            boolean surface = surfaces.test(segment.boneName(), segment.meshName());
            if (draw.drawable() == rigid) {
                draw.visible()[draw.segment()] = (byte) (surface && (visible == null
                        || visible.test(segment.boneName(), segment.meshName())) ? 1 : 0);
            } else {
                boolean meshVisible = surface && (visible == null || visible.test(segment.meshName(), segment.meshName()));
                for (int i = 0; i < draw.visible().length; i++) {
                    if (visible != null && meshVisible && jointName == null)
                        throw new IllegalStateException("Native weighted visibility requires signed skin mapping");
                    draw.visible()[i] = (byte) (meshVisible && (visible == null
                            || visible.test(jointName.apply(segment.boneId(), segment.joints().get(i)), segment.meshName())) ? 1 : 0);
                }
            }
        }
        try {
            pose.movementVisibility(movement.rules());
            for (var draw : draws) {
                boolean selected = draw.drawable() == rigid ? draw.visible()[draw.segment()] != 0 : false;
                if (draw.drawable() != rigid) for (byte value : draw.visible()) selected |= value != 0;
                if (selected) IrisCompat.drawNativePosed(draw.drawable(), pose, draw.segment(), rootValues, packedLight, draw.visible());
            }
        } catch(IOException failure) {throw new UncheckedIOException(failure);}
        }
    }
    public static synchronized void clear() {
        List<NativeModelDraw> retired=List.copyOf(CACHE.values());CACHE.clear();
        Runnable release=()-> {
            RuntimeException failure=null;
            for(var draw:retired) {
                try {draw.close();}
                catch(RuntimeException caught) {if(failure==null)failure=caught;else failure.addSuppressed(caught);}
            }
            if(failure!=null)throw failure;
        };
        if(RenderSystem.isOnRenderThread())release.run();else net.minecraft.client.Minecraft.getInstance().execute(release::run);
    }
    @Override public void close() {
        RuntimeException failure=null;
        for(AutoCloseable resource:new AutoCloseable[]{restPose,weighted,rigid})if(resource!=null) {
            try {resource.close();}catch(Exception caught) {
                RuntimeException next=caught instanceof RuntimeException r?r:new RuntimeException(caught);
                if(failure==null)failure=next;else failure.addSuppressed(next);
            }
        }
        if(failure!=null)throw failure;
    }
}

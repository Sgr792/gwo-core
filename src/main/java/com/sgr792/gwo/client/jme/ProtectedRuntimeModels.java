package com.sgr792.gwo.client.jme;

import com.google.gson.*;
import com.jme3.anim.*;
import com.jme3.math.*;
import com.jme3.scene.*;
import com.sgr792.gwo.client.animation.GunAnimationCache;
import com.sgr792.gwo.media.MediaArchive;
import com.sgr792.gwo.media.RuntimeModel;
import java.io.*;
import java.nio.file.Path;
import java.util.*;
import net.minecraft.resources.Identifier;

/** Builds render geometry from a native runtime model; animation keys stay in the native session. */
public final class ProtectedRuntimeModels {
    private static final Map<Path,MediaArchive> ARCHIVES=new HashMap<>();
    private static final Map<String,Model> MODELS=new HashMap<>();
    private static final Map<MediaArchive,Map<String,RuntimeModel>> ANIMATION_MODELS=new IdentityHashMap<>();
    private ProtectedRuntimeModels() {}
    public record Model(RuntimeModel nativeModel, JsonObject description, MediaArchive archive, String path) {
        public Model(RuntimeModel nativeModel, JsonObject description) { this(nativeModel, description, null, null); }
    }
    private static String renderPath(Model model, boolean filterArms) {
        return model.path() + (filterArms ? ".no-arms.gwrg" : ".gwrg");
    }
    public static boolean hasDrawable(Model model, boolean filterArms) {
        return model.archive()!=null && model.archive().contains(renderPath(model,filterArms));
    }
    private static String weightedPath(Model model,boolean filterArms) {
        return model.path()+(filterArms?".no-arms.weighted.gwrg":".weighted.gwrg");
    }
    public static boolean hasWeightedDrawable(Model model,boolean filterArms) {
        return model.archive()!=null&&model.archive().contains(weightedPath(model,filterArms));
    }
    public static com.sgr792.gwo.media.RuntimeDrawable weightedDrawable(Model model,boolean filterArms) {
        try{return model.archive().openDrawable(weightedPath(model,filterArms));}
        catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    public static com.sgr792.gwo.media.RuntimeDrawable drawable(Model model, boolean filterArms) {
        try {
            var drawable=model.archive().openDrawable(renderPath(model,filterArms));
            try {
                if(model.description().has("nativeRigid")) {
                    var expected=model.description().getAsJsonObject("nativeRigid")
                            .getAsJsonObject(filterArms?"noArms":"all").getAsJsonArray("segments");
                    if(expected.size()!=drawable.segments().size())throw new IOException("Native render description mismatch");
                    int first=0;
                    for(int i=0;i<expected.size();i++) {
                        var item=expected.get(i).getAsJsonObject();var actual=drawable.segments().get(i);
                        int count=item.get("count").getAsInt();
                        if(actual.boneId()!=item.get("bone").getAsInt()||actual.vertexStart()!=first||actual.vertexCount()!=count
                                ||!actual.boneName().equals(item.get("name").getAsString())||!actual.meshName().equals(item.get("mesh").getAsString()))
                            throw new IOException("Native render segment mismatch");
                        first+=count;
                    }
                }
                return drawable;
            } catch(IOException|RuntimeException|Error failure) {
                try {drawable.close();}catch(IOException cleanup){failure.addSuppressed(cleanup);}
                throw failure;
            }
        }
        catch(IOException failure) { throw new UncheckedIOException(failure); }
    }

    /** Protected resource loading was removed; ordinary models use the Java importer. */
    public static synchronized Model find(Identifier id)throws IOException { return null; }
    public static synchronized void clear(){
        MODELS.clear();ANIMATION_MODELS.clear();var archives=List.copyOf(ARCHIVES.values());ARCHIVES.clear();
        Runnable release=()->archives.forEach(archive->{try{archive.close();}catch(IOException e){com.mojang.logging.LogUtils.getLogger().error("Runtime model close failed",e);}});
        if(com.mojang.blaze3d.systems.RenderSystem.isOnRenderThread())release.run();
        else net.minecraft.client.Minecraft.getInstance().execute(release::run);
    }
    static String text(JsonObject value,String key){var v=value.get(key);return v==null||v.isJsonNull()?"":v.getAsString();}
    static float[] floats(JsonArray value,int size){if(value.size()!=size)throw new IllegalArgumentException("Invalid runtime vector size");float[] result=new float[size];for(int i=0;i<size;i++){result[i]=value.get(i).getAsFloat();if(!Float.isFinite(result[i]))throw new IllegalArgumentException("Invalid runtime vector");}return result;}
    static Transform transform(JsonArray value){float[] v=floats(value,10);return new Transform(new Vector3f(v[0],v[1],v[2]),new Quaternion(v[3],v[4],v[5],v[6]),new Vector3f(v[7],v[8],v[9]));}
    public static Spatial spatial(Model model)throws IOException {
        if(model.description().has("privateSkeleton")&&model.description().get("privateSkeleton").getAsBoolean())
            return new Node("native-model");
        if(model.description().has("nativeRigid")) {
            for(var item:model.description().getAsJsonArray("nodes"))
                if(item.getAsJsonObject().has("mesh"))throw new IOException("Native-only model contains Java geometry");
        }
        var descriptions=model.description().getAsJsonArray("nodes");if(descriptions.isEmpty()||descriptions.size()>100000)throw new IOException("Invalid runtime scene");
        Spatial[] nodes=new Spatial[descriptions.size()];
        for(int i=0;i<nodes.length;i++) {
            var data=descriptions.get(i).getAsJsonObject();String name=text(data,"name");
            if(data.has("mesh"))throw new IOException("Legacy protected Java geometry is unsupported; rebuild the content pack");
            nodes[i]=new Node(name);
            nodes[i].setLocalTransform(transform(data.getAsJsonArray("transform")));
            int parent=data.get("parent").getAsInt();
            if(i==0){if(parent!=-1)throw new IOException("Runtime root has a parent");}
            else {if(parent<0||parent>=i||!(nodes[parent] instanceof Node))throw new IOException("Invalid runtime scene hierarchy");((Node)nodes[parent]).attachChild(nodes[i]);}
        }
        for(var element:model.description().getAsJsonArray("armatures")) {
            var data=element.getAsJsonObject();var descriptionsJ=data.getAsJsonArray("joints");Joint[] joints=new Joint[descriptionsJ.size()];
            if(joints.length==0||joints.length>10000)throw new IOException("Invalid runtime armature");
            for(int i=0;i<joints.length;i++) {
                var joint=descriptionsJ.get(i).getAsJsonObject();joints[i]=new Joint(text(joint,"name"));joints[i].setLocalTransform(transform(joint.getAsJsonArray("transform")));
                joints[i].getInitialTransform().set(transform(joint.getAsJsonArray("initial")));
                joints[i].setInverseModelBindMatrix(new Matrix4f(floats(joint.getAsJsonArray("inverseBind"),16)).transposeLocal());
            }
            int[] parents=new int[joints.length];for(int i=0;i<joints.length;i++)parents[i]=descriptionsJ.get(i).getAsJsonObject().get("parent").getAsInt();
            for(int i=0;i<joints.length;i++) {
                int ancestor=i;for(int steps=0;ancestor!=-1;steps++){if(ancestor<0||ancestor>=joints.length||steps>=joints.length)throw new IOException("Invalid runtime joint hierarchy");ancestor=parents[ancestor];}
                if(parents[i]>=0)joints[parents[i]].addChild(joints[i]);
            }
            Armature armature=new Armature(joints);armature.update();int node=data.get("node").getAsInt();if(node<0||node>=nodes.length)throw new IOException("Invalid armature owner");nodes[node].addControl(new SkinningControl(armature));
        }
        nodes[0].updateGeometricState();return nodes[0];
    }
    public static GunAnimationCache.AnimationSet animations(Model model,boolean external) {
        if(!model.description().has("nativeAnimation")||!model.description().get("nativeAnimation").getAsBoolean())
            throw new IllegalArgumentException("Legacy protected animation sampling is unsupported; rebuild the content pack");
        Map<String,GunAnimationCache.Clip> clips=new LinkedHashMap<>();
        for(var element:model.description().getAsJsonArray(external?"external":"embedded")) {
            var data=element.getAsJsonObject();
            clips.put(text(data,"name"),new GunAnimationCache.Clip(data.get("length").getAsFloat(),data.get("loop").getAsBoolean(),Map.of(),true,new GunAnimationCache.NativeClipSource(model.archive(),model.path(),external?"external":"embedded",text(data,"name"))));
        }
        return new GunAnimationCache.AnimationSet(Map.copyOf(clips));
    }
    public static boolean compatible(Model target,boolean noArms,GunAnimationCache.Clip clip) {
        var source=clip.nativeSource();
        if(!clip.nativeOnly()&&source==null) {
            var nodes=target.description().getAsJsonObject("nativeRigid").getAsJsonObject(noArms?"noArms":"all").getAsJsonArray("nodes");
            for(var node:nodes)if(clip.bones().containsKey(text(node.getAsJsonObject(),"name")))return true;
            return false;
        }
        if(source==null||source.archive()==null)throw new IllegalArgumentException("Native animation requires an authenticated source");
        try {return target.nativeModel().matchesBoundClip((noArms?"noArms":"all")+"/embedded",animationModel(source.archive(),source.path()),
                (noArms?"noArms":"all")+"/"+source.bank(),source.clip());}
        catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    public static com.sgr792.gwo.media.RuntimePose openPose(Model target,boolean noArms,GunAnimationCache.AnimationSet animations) {
        var clips=new ArrayList<com.sgr792.gwo.media.RuntimeModel.BoundClipSource>();
        try {
            var authored=new LinkedHashMap<String,GunAnimationCache.Clip>();
            for(var entry:animations.clips().entrySet()) {
                var source=entry.getValue().nativeSource();
                if(!entry.getValue().nativeOnly()&&source==null){authored.put(entry.getKey(),entry.getValue());continue;}
                if(source==null||source.archive()==null)throw new IllegalArgumentException("Protected animation has no authenticated source");
                var model=animationModel(source.archive(),source.path());
                clips.add(new RuntimeModel.BoundClipSource(entry.getKey(),model,
                        (noArms?"noArms":"all")+"/"+source.bank(),source.clip()));
            }
            byte[] plain=com.sgr792.gwo.client.animation.NativeAuthoredAnimations.encode(authored);
            return plain==null?target.nativeModel().openBoundPose((noArms?"noArms":"all")+"/embedded",clips)
                    :target.nativeModel().openMixedPose((noArms?"noArms":"all")+"/embedded",clips,plain);
        }
        catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    // Immutable authenticated animation descriptions belong to the archive, not each pose.
    // Reopening them for every attachment/pose reparses the same large metadata repeatedly.
    // Identity keys isolate equal resource paths in different packs; clear retires all handles
    // before their owning archives are closed during resource reload.
    private static synchronized RuntimeModel animationModel(MediaArchive archive,String path)throws IOException {
        var models=ANIMATION_MODELS.computeIfAbsent(archive,ignored->new HashMap<>());
        var model=models.get(path);
        if(model==null){model=archive.openRuntimeModel(path);models.put(path,model);}
        return model;
    }
}

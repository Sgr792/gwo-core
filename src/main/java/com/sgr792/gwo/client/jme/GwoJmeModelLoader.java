package com.sgr792.gwo.client.jme;

import com.jme3.anim.SkinningControl;
import com.jme3.asset.AssetManager;
import com.jme3.asset.DesktopAssetManager;
import com.jme3.scene.Spatial;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import net.minecraft.resources.Identifier;

public final class GwoJmeModelLoader {
    private static AssetManager assetManager;

    private GwoJmeModelLoader() {}

    public static synchronized LoadedModel loadModel(Identifier location) {
        String path = location.getPath().toLowerCase(java.util.Locale.ROOT);
        if (!path.endsWith(".glb") && !path.endsWith(".gltf"))
            throw new IllegalArgumentException("Gun models must use GLB/glTF: " + location);
        try {
            var protectedModel=ProtectedRuntimeModels.find(location);
            if(protectedModel!=null){
                Spatial spatial=ProtectedRuntimeModels.spatial(protectedModel);
                var controls=findSkinningControls(spatial);
                return new LoadedModel(spatial,controls.isEmpty()?null:controls.getFirst(),controls.size(),ProtectedRuntimeModels.animations(protectedModel,false));
            }
        } catch(java.io.IOException e){throw new java.io.UncheckedIOException(e);}
        Spatial spatial = assetManager().loadModel(location.toString());
        List<SkinningControl> controls = findSkinningControls(spatial);
        SkinningControl control = controls.isEmpty() ? null : controls.getFirst();
        return new LoadedModel(spatial, control, controls.size());
    }

    private static List<SkinningControl> findSkinningControls(Spatial spatial) {
        if (spatial == null) return List.of();
        List<SkinningControl> found = new ArrayList<>();
        Set<SkinningControl> unique = Collections.newSetFromMap(new IdentityHashMap<>());
        SkinningControl direct = spatial.getControl(SkinningControl.class);
        if (direct != null && unique.add(direct)) found.add(direct);
        spatial.depthFirstTraversal(child -> {
            SkinningControl control = child.getControl(SkinningControl.class);
            if (control != null && unique.add(control)) found.add(control);
        });
        return List.copyOf(found);
    }

    public static synchronized void clear() {
        assetManager = null;
        ProtectedRuntimeModels.clear();
    }

    private static AssetManager assetManager() {
        if (assetManager == null) {
            DesktopAssetManager manager = new DesktopAssetManager();
            manager.registerLoader(GwoJmeGltfLoaderProxy.class, "gltf", "glb");
            manager.registerLocator("", GwoJmeAssetLocator.class);
            assetManager = manager;
        }
        return assetManager;
    }

    public record LoadedModel(Spatial spatial, SkinningControl control, int skinningControlCount,
                              com.sgr792.gwo.client.animation.GunAnimationCache.AnimationSet runtimeAnimations) {
        public LoadedModel(Spatial spatial,SkinningControl control,int count){this(spatial,control,count,null);}
    }
}

package com.sgr792.gwo.client.render.context;

import com.sgr792.gwo.client.render.gpu.GltfRenderMaterial;
import com.sgr792.gwo.content.GunDefinition;
import net.minecraft.resources.Identifier;

/** Resolves the receiver material without owning shader or draw-call policy. */
public final class GunRenderMaterialResolver {
    private GunRenderMaterialResolver() {
    }

    public static GltfRenderMaterial resolve(GunRenderContext context, boolean shaderPackInUse) {
        FirstPersonGunRenderContext firstPerson = context.firstPersonGunContext();
        ModularRenderModel renderModel = firstPerson == null
                ? ModularRenderModel.EMPTY : firstPerson.modularModel();
        if (renderModel.material() != null) {
            return renderModel.material(shaderPackInUse);
        }
        return fromDefinition(context.definition(), context.texture());
    }

    public static GltfRenderMaterial fromDefinition(GunDefinition definition, Identifier texture) {
        return new GltfRenderMaterial(texture,
                definition.gltfNormalTexture(), definition.gltfSpecularTexture(),
                definition.gltfRoughnessTexture(), definition.gltfMetallicTexture(),
                definition.gltfEmissiveTexture(),
                definition.gltfSpecularStrength(), definition.gltfRoughnessValue(),
                definition.gltfMetallicValue(), definition.gltfEmissiveStrength())
                .withAnimatedSurface(definition.animatedSurface());
    }
}

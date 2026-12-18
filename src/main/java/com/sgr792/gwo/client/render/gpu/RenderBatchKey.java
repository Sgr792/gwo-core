package com.sgr792.gwo.client.render.gpu;

import com.sgr792.gwo.client.render.GwoRenderPass;
import net.minecraft.resources.Identifier;

record RenderBatchKey(GwoRenderPass pass, Object renderTypeKey, int shaderId, Object bufferKey,
                      DrawState drawState, MaterialKey material, boolean transparent,
                      SourceClass sourceClass, String source, boolean shadow, Object uboKey, long uboGeneration) {
    static RenderBatchKey of(GwoRenderPass pass, Object renderTypeKey, int shaderId, Object bufferKey,
                             DrawState drawState, GltfRenderMaterial material, boolean transparent,
                             String drawSource, boolean shadow, Object uboKey, long uboGeneration) {
        SourceClass sourceClass = SourceClass.of(drawSource);
        if (pass == null || renderTypeKey == null || shaderId == 0 || bufferKey == null
                || drawState == null || !drawState.complete()
                || material == null || uboKey == null || sourceClass == SourceClass.UNKNOWN) {
            return null;
        }
        return new RenderBatchKey(pass, renderTypeKey, shaderId, bufferKey, drawState,
                MaterialKey.of(material), transparent, sourceClass, drawSource, shadow, uboKey, uboGeneration);
    }

    enum SourceClass {
        GUN,
        MODULE,
        ARMS,
        RETICLE,
        FX,
        GUI,
        UNKNOWN;

        static SourceClass of(String source) {
            if (source == null || source.isBlank() || "unknown".equals(source)) return UNKNOWN;
            if (source.startsWith("fx") || source.startsWith("shell")
                    || source.startsWith("tracer") || source.startsWith("muzzle")) return FX;
            if (source.startsWith("module")) return MODULE;
            if (source.startsWith("arms")) return ARMS;
            if (source.startsWith("reticle")) return RETICLE;
            if (source.startsWith("gui") || source.startsWith("modify")
                    || source.startsWith("item_icon") || source.startsWith("icon")) return GUI;
            if (source.startsWith("main") || source.startsWith("transparent") || source.startsWith("gun")) {
                return GUN;
            }
            return UNKNOWN;
        }
    }

    record DrawState(Object topologyKey, Object indexTypeKey, int vertexCount, long rangeSignature) {
        boolean complete() {
            return topologyKey != null && indexTypeKey != null && vertexCount >= 0;
        }
    }

    record MaterialKey(Identifier diffuse, Identifier normal, Identifier specular,
                       Identifier roughness, Identifier metallic, Identifier emissive,
                       float specularStrength, float roughnessValue, float metallicValue, float emissiveStrength,
                       float alpha, boolean depthWrite, boolean depthTest, boolean doubleSided) {
        static MaterialKey of(GltfRenderMaterial material) {
            return new MaterialKey(material.diffuse(), material.normal(), material.specular(), material.roughness(),
                    material.metallic(), material.emissive(), material.specularStrength(), material.roughnessValue(),
                    material.metallicValue(), material.emissiveStrength(), material.alpha(),
                    material.depthWrite(), material.depthTest(), material.doubleSided());
        }
    }
}

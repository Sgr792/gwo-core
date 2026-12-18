package com.sgr792.gwo.mixin;

import com.sgr792.gwo.compat.IrisCompatLog;
import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.pipeline.transform.TransformPatcher", remap = false)
public abstract class GwoIrisShaderCompatMixin {
    private static final String UBO_DECLARATION = """
            out vec2 gwoEmissiveUv;
            out vec3 gwoSurfaceViewPosition;
            uniform mat4 GwoSurfaceViewMatrix;
            uniform int GwoDoTransformOverride;
            uniform int GwoUseWeaponRoot;
            uniform mat4 GwoWeaponRoot;
            uniform int GwoBoneBase;
            uniform int GwoUseInstanceBoneSlot;
            struct GwoBoneData {mat4 Transform;mat4 NormalLightVisible;};
            layout (std140) uniform GwoBoneUBO {GwoBoneData bones[256];};
            uniform int GwoUseSkinning;
            in vec4 GwoSkinJoints;
            in vec4 GwoSkinWeights;
            GwoBoneData gwoWeightedBone() {
                GwoBoneData result;
                result.Transform = mat4(0.0);
                result.NormalLightVisible = mat4(0.0);
                float total = 0.0;
                float visible = 1.0;
                for (int i = 0; i < 4; ++i) {
                    float weight = GwoSkinWeights[i];
                    if (weight <= 0.0) continue;
                    GwoBoneData joint = bones[int(GwoSkinJoints[i])];
                    result.Transform += joint.Transform * weight;
                    result.NormalLightVisible += joint.NormalLightVisible * weight;
                    visible *= step(0.5, joint.NormalLightVisible[3][2]);
                    total += weight;
                }
                result.Transform /= max(total, 0.000001);
                result.NormalLightVisible /= max(total, 0.000001);
                result.NormalLightVisible[3][2] = visible;
                return result;
            }
            ivec2 gwoMixedLightmap;
            ivec2 gwoOverrideOverlay;
            vec4 gwoTransformedColor;
            vec3 gwoTransformedNormal;
            vec4 gwoTransformedTangent;
            vec4 gwoTransformedPos;
            """;
    private static final Pattern TANGENT_INPUT =
            Pattern.compile("\\b(?:in|attribute)\\s+(?:(?:highp|mediump|lowp)\\s+)?vec4\\s+at_tangent\\s*;");
    private static final Pattern SHADER_INPUT_DECLARATION =
            Pattern.compile("^(?:layout\\s*\\([^)]*\\)\\s*)?(?:in|attribute)\\b");
    private static final Pattern TERRAIN_ENTITY_INPUT = Pattern.compile(
            "(?m)^[ \\t]*(?:layout\\s*\\([^)]*\\)\\s*)?(?:in|attribute)\\s+"
                    + "(?:(?:highp|mediump|lowp)\\s+)?(vec[234])\\s+mc_Entity\\s*;");

    @Inject(method = "transform", at = @At("RETURN"), cancellable = true, require = 0)
    private static void gwo$patchIrisShaders(String name, String vertex, String geometry, String tessControl,
                                                   String tessEval, String fragment, @Coerce Object parameters,
                                                   CallbackInfoReturnable<Map<Object, String>> cir) {
        if (!isVanillaPatch(parameters) || !isGwoRenderShader(name)) {
            return;
        }
        Map<Object, String> shaders = cir.getReturnValue();
        if (shaders == null || shaders.isEmpty()) {
            return;
        }
        Object vertexKey = shaderKey(shaders, "VERTEX");
        if (vertexKey == null) {
            return;
        }
        boolean firstPerson = "hand_cutout_diffuse".equals(name);
        String vertexSource = shaders.get(vertexKey);
        String patchedVertex = patchVertexShader(vertexSource, firstPerson);
        Map<Object, String> mutableShaders = new HashMap<>(shaders);
        mutableShaders.put(vertexKey, patchedVertex);
        Object fragmentKey = shaderKey(shaders, "FRAGMENT");
        if (fragmentKey != null) {
            String patchedFragment = shaders.get(fragmentKey);
            if (firstPerson) {
                // The direct hand pipeline now owns the emission attachment.
                patchedFragment = patchOpticalMaterialFragmentShader(patchedFragment);
            }
            patchedFragment = patchEmissiveFragmentShader(patchedFragment);
            mutableShaders.put(fragmentKey, patchMaterialAlphaFragmentShader(patchedFragment));
        }
        if (patchedVertex.equals(vertexSource)
                && (fragmentKey == null || mutableShaders.get(fragmentKey).equals(shaders.get(fragmentKey)))) {
            return;
        }
        cir.setReturnValue(mutableShaders);
    }

    private static boolean isGwoRenderShader(String name) {
        return name != null && (name.contains("entities_cutout_diffuse")
                || name.contains("hand_cutout_diffuse")
                || name.contains("shadow_entities_cutout"));
    }

    private static boolean isVanillaPatch(Object parameters) {
        if (parameters == null) {
            return false;
        }
        try {
            Field patchField = parameters.getClass().getField("patch");
            Object patch = patchField.get(parameters);
            return "VANILLA".equals(String.valueOf(patch));
        } catch (Throwable failure) {
            IrisCompatLog.warnOnce("shader patch inspection", failure);
            return true;
        }
    }

    private static Object shaderKey(Map<Object, String> shaders, String name) {
        for (Object key : shaders.keySet()) {
            if (name.equals(String.valueOf(key))) {
                return key;
            }
        }
        return null;
    }

    private static String patchVertexShader(String source, boolean firstPerson) {
        if (source == null || source.contains("GwoBoneUBO")) {
            return source == null ? "" : source;
        }
        int versionIndex = source.indexOf("#version");
        if (versionIndex < 0) {
            return source;
        }
        int versionLineEnd = source.indexOf('\n', versionIndex);
        if (versionLineEnd < 0) {
            return source;
        }
        // Shared shadow sources may retain the terrain block-ID input in entity passes.
        // NEW_ENTITY has no such stream: use its default generic-attribute value, not
        // captured entity/item IDs (which have separate Iris inputs/uniforms). This
        // patch is restricted by isGwoRenderShader; terrain shaders keep their IDs.
        source = TERRAIN_ENTITY_INPUT.matcher(source).replaceAll(
                "const $1 mc_Entity = $1(vec4(0.0, 0.0, 0.0, 1.0));");
        String patched = source.substring(0, versionLineEnd + 1)
                + UBO_DECLARATION
                + (firstPerson ? firstPersonExtraUniforms(source) : "")
                + source.substring(versionLineEnd + 1);
        boolean hasTangent = TANGENT_INPUT.matcher(patched).find();

        int mainIndex = patched.indexOf("void main");
        if (mainIndex < 0) {
            return source;
        }
        int mainBodyIndex = patched.indexOf('{', mainIndex);
        if (mainBodyIndex < 0) {
            return source;
        }
        String program = patched.substring(0, mainBodyIndex + 1)
                + "\n    gwoEmissiveUv = iris_UV0;\n"
                + mainPatch(firstPerson, hasTangent)
                + "\n    gwoSurfaceViewPosition = (GwoSurfaceViewMatrix * gwoTransformedPos).xyz;\n"
                + patched.substring(mainBodyIndex + 1);
        String[] lines = program.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String trimmed = lines[i].trim();
            if (!(isShaderInputDeclaration(trimmed)
                    || trimmed.equals("gwoTransformedNormal = mat3(gwoBone.NormalLightVisible) * iris_Normal;")
                    || trimmed.equals("gwoTransformedNormal = iris_Normal;"))) {
                lines[i] = lines[i].replaceAll("\\biris_Normal\\b(?!\\w)", "gwoTransformedNormal");
            }
            if (hasTangent && !keepsOriginalTangent(trimmed)) {
                lines[i] = lines[i].replaceAll("\\bat_tangent\\b(?!\\w)", "gwoTransformedTangent");
            }
            if (!trimmed.equals("gwoTransformedPos = vec4(iris_Position, 1.0);")) {
                lines[i] = lines[i].replaceAll("vec4\\s*\\(\\s*iris_Position\\s*,\\s*1\\.0\\s*f?\\s*\\)", "gwoTransformedPos");
            }
            if (!(isShaderInputDeclaration(trimmed) || trimmed.equals("gwoMixedLightmap = iris_UV2;"))) {
                lines[i] = lines[i].replaceAll("\\biris_UV2\\b(?!\\w)", "gwoMixedLightmap");
            }
            if (!(isShaderInputDeclaration(trimmed) || trimmed.equals("gwoOverrideOverlay = iris_UV1;"))) {
                lines[i] = lines[i].replaceAll("\\biris_UV1\\b(?!\\w)", "gwoOverrideOverlay");
            }
            if (!(isShaderInputDeclaration(trimmed) || trimmed.equals("gwoTransformedColor = iris_Color;"))) {
                lines[i] = lines[i].replaceAll("\\biris_Color\\b(?!\\w)", "gwoTransformedColor");
            }
        }
        return String.join("\n", lines);
    }

    private static boolean keepsOriginalTangent(String trimmed) {
        return isShaderInputDeclaration(trimmed)
                || trimmed.equals("gwoTransformedTangent = at_tangent;")
                || trimmed.equals("vec3 gwoLinearTangent = mat3(gwoWeaponRoot) * mat3(gwoBone.Transform) * at_tangent.xyz;")
                || trimmed.equals("float gwoTangentHandedness = at_tangent.w * gwoTransformOrientation;");
    }

    private static boolean isShaderInputDeclaration(String trimmed) {
        return SHADER_INPUT_DECLARATION.matcher(trimmed).find();
    }

    private static String firstPersonExtraUniforms(String source) {
        StringBuilder uniforms = new StringBuilder();
        if (!source.contains("uniform vec3 MuzzleFlashPosition;")) {
            uniforms.append("uniform vec3 MuzzleFlashPosition;\n");
        }
        if (!source.contains("uniform float MuzzleFlashIntensity;")) {
            uniforms.append("uniform float MuzzleFlashIntensity;\n");
        }
        if (!source.contains("uniform float MuzzleFlashRadius;")) {
            uniforms.append("uniform float MuzzleFlashRadius;\n");
        }
        if (!source.contains("out float gwoMuzzleLightContribution;")) {
            uniforms.append("out float gwoMuzzleLightContribution;\n");
        }
        return uniforms.toString();
    }

    private static String patchMaterialAlphaFragmentShader(String source) {
        if (source == null) {
            return "";
        }
        if (source.contains("GWO_MATERIAL_ALPHA")) {
            return source;
        }
        String output = primaryFragmentOutput(source);
        if (output == null) {
            return source;
        }
        int mainIndex = source.indexOf("void main");
        if (mainIndex < 0) {
            return source;
        }
        StringBuilder uniforms = new StringBuilder();
        if (!source.contains("uniform int GwoDoTransformOverride;")) {
            uniforms.append("uniform int GwoDoTransformOverride;\n");
        }
        if (!source.contains("uniform float GwoAlpha;")) {
            uniforms.append("uniform float GwoAlpha;\n");
        }
        String patched = source.substring(0, mainIndex) + uniforms + source.substring(mainIndex);
        int patchedMainIndex = mainIndex + uniforms.length();
        int openingBrace = patched.indexOf('{', patchedMainIndex);
        int closingBrace = findClosingBrace(patched, openingBrace);
        if (openingBrace < 0 || closingBrace < 0) {
            return source;
        }
        String textureAlpha = primaryTextureAlpha(source, output);
        String alphaOperation = textureAlpha == null
                ? output + ".a *= GwoAlpha;"
                : output + ".a = " + textureAlpha + " * GwoAlpha;";
        String alphaPatch = "\n    if (GwoDoTransformOverride == 1) {\n"
                + "        " + alphaOperation + " // GWO_MATERIAL_ALPHA\n"
                + "    }\n";
        return patched.substring(0, closingBrace) + alphaPatch + patched.substring(closingBrace);
    }

    /**
     * Iris owns the hand PBR outputs, so GWO's ordinary material uniforms are otherwise ignored.
     * Re-encode the configured optical smoothness/F0 into the shader pack's existing packed
     * specular output only for a GWO lens draw. The original packing statement is reused so this
     * remains compatible with the active pack's buffer layout.
     */
    private static String patchOpticalMaterialFragmentShader(String source) {
        if (source == null) return "";
        if (source.contains("GWO_OPTICAL_MATERIAL")) return source;
        int mainIndex = source.indexOf("void main");
        if (mainIndex < 0 || !source.contains("specularTex")) return source;
        Pattern packedOutput = Pattern.compile(
                "(?m)^\\s*([A-Za-z_]\\w*(?:\\s*\\[[^]]+])?\\s*=\\s*[^;]*"
                        + "\\bspecularTex\\b[^;]*;)");
        Matcher matcher = packedOutput.matcher(source);
        String outputStatement = null;
        while (matcher.find()) outputStatement = matcher.group(1).trim();
        if (outputStatement == null) return source;

        StringBuilder uniforms = new StringBuilder();
        if (!source.contains("uniform int GwoOpticalSurface;")) {
            uniforms.append("uniform int GwoOpticalSurface;\n");
        }
        if (!source.contains("uniform float GwoSpecularStrength;")) {
            uniforms.append("uniform float GwoSpecularStrength;\n");
        }
        if (!source.contains("uniform float GwoRoughnessValue;")) {
            uniforms.append("uniform float GwoRoughnessValue;\n");
        }
        String patched = source.substring(0, mainIndex) + uniforms + source.substring(mainIndex);
        int openingBrace = patched.indexOf('{', mainIndex + uniforms.length());
        int closingBrace = findClosingBrace(patched, openingBrace);
        if (openingBrace < 0 || closingBrace < 0) return source;
        String opticalPatch = "\n    if (GwoDoTransformOverride == 1 && GwoOpticalSurface == 1) {\n"
                + "        specularTex.r = max(specularTex.r, clamp(1.0 - GwoRoughnessValue, 0.0, 1.0));\n"
                + "        specularTex.g = max(specularTex.g, clamp(0.04 + GwoSpecularStrength * 0.08, 0.04, 0.25));\n"
                + "        " + outputStatement + " // GWO_OPTICAL_MATERIAL\n"
                + "    }\n";
        return patched.substring(0, closingBrace) + opticalPatch + patched.substring(closingBrace);
    }

    /** Keep emission in the pack's deferred material encoding when that contract is present. */
    private static String patchEmissiveFragmentShader(String source) {
        if (source == null) return "";
        if (source.contains("GWO_EMISSIVE_MATERIAL")) return source;
        String output = primaryFragmentOutput(source);
        int main = source.indexOf("void main");
        if (output == null || main < 0) return source;
        String declarations = "uniform sampler2D GwoEmissiveSampler;\nuniform float GwoEmissionSweep;\nuniform float GwoHeatRedShift;\nin vec2 gwoEmissiveUv;\nin vec3 gwoSurfaceViewPosition;\n"
                + com.sgr792.gwo.client.render.gpu.AnimatedSurfaceShader.source();
        if (!source.contains("uniform int GwoDoTransformOverride;")) declarations += "uniform int GwoDoTransformOverride;\n";
        if (!source.contains("uniform int GwoHasEmissiveMap;")) declarations += "uniform int GwoHasEmissiveMap;\n";
        if (!source.contains("uniform float GwoEmissiveStrength;")) declarations += "uniform float GwoEmissiveStrength;\n";
        if (!source.contains("uniform float GwoAlpha;")) declarations += "uniform float GwoAlpha;\n";
        // Reuse the existing pack's packing expression rather than assuming attachment numbers.
        Matcher packing = Pattern.compile("(?m)^\\s*([A-Za-z_]\\w*(?:\\s*\\[[^]]+])?\\s*=\\s*[^;]*\\bspecularTex\\b[^;]*;)").matcher(source);
        String packed = null;
        while (packing.find()) packed = packing.group(1).trim();
        String deferred = packed == null ? "" : "        specularTex.a = max(specularTex.a >= 1.0 ? 0.0 : specularTex.a, min(gwoEmissionLevel, 254.0 / 255.0));\n        " + packed + "\n";
        String transparentEmission = "";
        if (source.contains("out vec4 gwoMuzzleLightContributions;")) {
            String coverage = primaryTextureAlpha(source, output);
            if (coverage == null) coverage = output + ".a";
            // Split vanilla's mix(base, glow, level) into attenuated base and one
            // premultiplied emission contribution. Do not also feed deferred emission here.
            // Packs without the deferred emission contract (e.g. iterationT specTex)
            // must also route opaque emission through the independent unlit contribution.
            String splitCondition = packed == null ? "true" : "GwoAlpha < 0.999";
            transparentEmission = "        if (" + splitCondition + ") {\n"
                    + "            " + output + ".rgb *= 1.0 - min(gwoEmissionLevel, 1.0);\n"
                    + "            gwoMuzzleLightContributions.gba = gwoGlow.rgb * gwoEmissionLevel * clamp(" + coverage + " * GwoAlpha, 0.0, 1.0);\n"
                    + "        } else {\n";
        }
        String patched = source.substring(0, main) + declarations + source.substring(main);
        int close = findClosingBrace(patched, patched.indexOf('{', main + declarations.length()));
        if (close < 0) return source;
        String code = "\n    if (GwoDoTransformOverride == 1 && ((GwoHasEmissiveMap != 0 && GwoEmissiveStrength > 0.0) || GwoSurfaceMode != 0)) { // GWO_EMISSIVE_MATERIAL\n"
                + "        vec4 gwoGlow = GwoSurfaceMode != 0 ? gwoAnimatedSurface(gwoEmissiveUv, gwoSurfaceViewPosition) : texture(GwoEmissiveSampler, gwoEmissiveUv);\n"
                + "        if (GwoSurfaceMode == 0 && gwoGlow.r > gwoGlow.g && gwoGlow.r > gwoGlow.b) gwoGlow.rgb *= mix(vec3(1.0), vec3(1.0, 0.12, 0.22), clamp(GwoHeatRedShift, 0.0, 1.0));\n"
                + "        float gwoEmissionLevel = max(GwoSurfaceMode != 0 ? gwoGlow.a : gwoGlow.a * GwoEmissiveStrength, 0.0);\n"
                + "        if (GwoSurfaceMode == 0 && GwoEmissionSweep >= 0.0) {\n"
                + "            float band = 1.0 - smoothstep(0.0, 0.06, abs(gwoEmissiveUv.y - mix(0.48, 1.02, GwoEmissionSweep)));\n"
                + "            gwoEmissionLevel *= 1.0 + 1.1 * band;\n"
                + "        }\n"
                + "        if (gwoEmissionLevel > 0.0) {\n"
                + transparentEmission
                + "        " + output + ".rgb = mix(" + output + ".rgb, gwoGlow.rgb, min(gwoEmissionLevel, 1.0));\n"
                + "        " + output + ".rgb += gwoGlow.rgb * max(gwoEmissionLevel - 1.0, 0.0);\n"
                + deferred + (transparentEmission.isEmpty() ? "" : "        }\n")
                + "        }\n    }\n";
        return patched.substring(0, close) + code + patched.substring(close);
    }

    private static String primaryTextureAlpha(String source, String output) {
        Matcher color = Pattern.compile(
                "\\bvec4\\s+([A-Za-z_]\\w*)\\s*=\\s*vec4\\s*\\([^;]*\\.a\\s*\\)\\s*;")
                .matcher(source);
        while (color.find()) {
            String variable = color.group(1);
            Pattern outputAssignment = Pattern.compile(
                    "\\b" + Pattern.quote(output) + "\\s*=\\s*(?:"
                            + Pattern.quote(variable) + "\\b|vec4\\s*\\(\\s*"
                            + Pattern.quote(variable) + "\\.rgb\\b)");
            if (outputAssignment.matcher(source).find()) {
                return variable + ".a";
            }
        }
        return null;
    }

    private static String primaryFragmentOutput(String source) {
        Matcher explicit = Pattern.compile(
                "layout\\s*\\(\\s*location\\s*=\\s*0\\s*\\)\\s*out\\s+vec4\\s+([A-Za-z_]\\w*)\\s*;")
                .matcher(source);
        if (explicit.find()) {
            return explicit.group(1);
        }
        if (source.contains("gl_FragData[0]")) {
            return "gl_FragData[0]";
        }
        if (source.contains("gl_FragColor")) {
            return "gl_FragColor";
        }
        Matcher output = Pattern.compile("(?m)^\\s*out\\s+vec4\\s+([A-Za-z_]\\w*)\\s*;").matcher(source);
        if (!output.find()) {
            return null;
        }
        String onlyOutput = output.group(1);
        return output.find() ? null : onlyOutput;
    }

    private static int findClosingBrace(String source, int openingBrace) {
        if (openingBrace < 0) {
            return -1;
        }
        int depth = 0;
        boolean lineComment = false;
        boolean blockComment = false;
        for (int i = openingBrace; i < source.length(); i++) {
            char current = source.charAt(i);
            char next = i + 1 < source.length() ? source.charAt(i + 1) : '\0';
            if (lineComment) {
                if (current == '\n') lineComment = false;
                continue;
            }
            if (blockComment) {
                if (current == '*' && next == '/') {
                    blockComment = false;
                    i++;
                }
                continue;
            }
            if (current == '/' && next == '/') {
                lineComment = true;
                i++;
                continue;
            }
            if (current == '/' && next == '*') {
                blockComment = true;
                i++;
                continue;
            }
            if (current == '{') {
                depth++;
            } else if (current == '}' && --depth == 0) {
                return i;
            }
        }
        return -1;
    }

    private static String mainPatch(boolean firstPerson, boolean hasTangent) {
        String muzzleInit = firstPerson ? "                float gwoMuzzleLightContributionRes = 0.0;\n" : "";
        String tangentInit = hasTangent
                ? "                gwoTransformedTangent = at_tangent;\n"
                : "";
        String tangentTransform = hasTangent ? """
                    vec3 gwoLinearTangent = mat3(gwoWeaponRoot) * mat3(gwoBone.Transform) * at_tangent.xyz;
                    gwoLinearTangent -= gwoTransformedNormal
                            * dot(gwoTransformedNormal, gwoLinearTangent);
                    float gwoTangentLengthSquared = dot(gwoLinearTangent, gwoLinearTangent);
                    if (gwoTangentLengthSquared > 1.0e-10) {
                        gwoLinearTangent *= inversesqrt(gwoTangentLengthSquared);
                    } else {
                        vec3 gwoTangentAxis = abs(gwoTransformedNormal.y) < 0.999
                                ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0);
                        gwoLinearTangent = normalize(cross(gwoTangentAxis, gwoTransformedNormal));
                    }
                    float gwoTransformOrientation =
                            determinant(mat3(gwoWeaponRoot) * mat3(gwoBone.Transform)) < 0.0 ? -1.0 : 1.0;
                    float gwoTangentHandedness = at_tangent.w * gwoTransformOrientation;
                    gwoTransformedTangent = vec4(gwoLinearTangent, gwoTangentHandedness);
                """ : "";
        String muzzleCompute = firstPerson ? """

                    if (MuzzleFlashIntensity > 0.0) {
                        vec3 gwoLightVector = MuzzleFlashPosition - gwoTransformedPos.xyz;
                        float gwoLightDistance = length(gwoLightVector);
                        vec3 gwoLightDir = normalize(gwoLightVector);
                        float gwoAttenuation = 1.0 - smoothstep(0.0, MuzzleFlashRadius, gwoLightDistance);
                        gwoAttenuation *= MuzzleFlashIntensity;
                        float gwoDiffuse = max(0.0, dot(gwoTransformedNormal, gwoLightDir));
                        gwoMuzzleLightContributionRes = gwoDiffuse * gwoAttenuation;
                    }
                }
                gwoMuzzleLightContribution = gwoMuzzleLightContributionRes;
                """ : "                }\n";
        return """

                gwoOverrideOverlay = iris_UV1;
                gwoTransformedColor = iris_Color;
                gwoTransformedNormal = iris_Normal;
                gwoTransformedPos = vec4(iris_Position, 1.0);
                gwoMixedLightmap = iris_UV2;
""" + tangentInit + muzzleInit + """

                if (GwoDoTransformOverride == 1) {
                    int gwoBoneId = (GwoUseInstanceBoneSlot == 1 ? gl_InstanceID : iris_UV1.x)
                            + GwoBoneBase;
                    GwoBoneData gwoBone = bones[gwoBoneId];
                    if (GwoUseSkinning == 1) gwoBone = gwoWeightedBone();
                    bool gwoVisible = gwoBone.NormalLightVisible[3][2] > 0.5;

                    if (!gwoVisible) {
                        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
                        return;
                    }

                    mat4 gwoWeaponRoot = GwoUseWeaponRoot == 1 ? GwoWeaponRoot : mat4(1.0);
                    gwoTransformedNormal = mat3(gwoWeaponRoot) * mat3(gwoBone.NormalLightVisible) * iris_Normal;
                    gwoTransformedNormal = normalize(gwoTransformedNormal);
""" + tangentTransform + """
                    gwoTransformedPos = gwoWeaponRoot * gwoBone.Transform * gwoTransformedPos;
                    gwoMixedLightmap = ivec2(gwoBone.NormalLightVisible[3][0], gwoBone.NormalLightVisible[3][1]);
                    gwoOverrideOverlay = ivec2(0, 10);
""" + muzzleCompute;
    }
}

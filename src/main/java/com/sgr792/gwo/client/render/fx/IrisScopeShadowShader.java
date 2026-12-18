package com.sgr792.gwo.client.render.fx;

import com.sgr792.gwo.client.render.scope.OpticPipeline;

public final class IrisScopeShadowShader {
    private IrisScopeShadowShader() {}

    public static boolean render(float[] vertices, Params params) {
        if (vertices == null || vertices.length < 15 || params == null) return false;
        OpticPipeline.OVER.overlay(vertices, null, 1, 1, 1, 1, null, new float[] {
                params.pupilX(), params.pupilY(), params.pupilRadiusX(), params.pupilRadiusY(), params.blackout()});
        return true;
    }

    public record Params(float pupilX, float pupilY, float pupilRadiusX, float pupilRadiusY, float blackout) {}
}

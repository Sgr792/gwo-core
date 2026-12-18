package com.sgr792.gwo.client.render.gpu;

/** Shader programs are owned by the device and refreshed by Minecraft on resource reload. */
public final class GwoShaders {
    private GwoShaders() {}
    public static boolean ready() { return BonePipeline.ready(); }
}

package com.sgr792.gwo.client.render.fx.muzzleSmoke;

import com.sgr792.gwo.GwoMod;
import net.minecraft.resources.Identifier;
import org.joml.Vector2f;

public final class CommonMuzzleSmokeEffects {
    public static final FastMuzzleSmoke COMMON = new FastMuzzleSmoke(150, 3.5F, 3.0F,
            new Vector2f(0.9F, 0.6F),
            Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "textures/fx/muzzle_smoke/common_0.png"),
            4).randomRotate();

    private CommonMuzzleSmokeEffects() {
    }
}

package com.sgr792.gwo.client.render.fx.muzzleFlash;

import com.sgr792.gwo.GwoMod;
import java.util.List;
import net.minecraft.resources.Identifier;

public final class CommonMuzzleFlashes {
    public static final MuzzleFlash COMMON = new MuzzleFlash("COMMON",
            List.of(new MuzzleFlashTexture(id("common.png"), 4)), true, 4);

    private CommonMuzzleFlashes() {
    }

    private static Identifier id(String file) {
        return Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "textures/fx/muzzle_flash/" + file);
    }
}

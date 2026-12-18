package com.sgr792.gwo.mixin;

import java.util.Map;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Check registration identity without getTexture's synchronous load or placeholder creation. */
@Mixin(TextureManager.class)
public interface TextureManagerAccessor {
    @Accessor("byPath") Map<Identifier, ?> gwo$entries();
}

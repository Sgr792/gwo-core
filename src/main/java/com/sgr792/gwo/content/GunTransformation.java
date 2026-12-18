package com.sgr792.gwo.content;

import com.sgr792.gwo.item.GunData;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import java.util.Objects;
import java.util.function.Function;

/** A pair of content-defined forms sharing one physical item and magazine. */
public final class GunTransformation {
    private GunTransformation() {}

    public static GunDefinition target(Identifier sourceId, GunDefinition source,
                                       Function<Identifier, GunDefinition> lookup) {
        if (source == null || source.transformation() == null || source.isMeleeWeapon()) return null;
        Identifier targetId = source.transformation().target();
        if (targetId.equals(sourceId)) return null;
        GunDefinition target = lookup.apply(targetId);
        if (target == null || target.isMeleeWeapon() || target.transformation() == null
                || !sourceId.equals(target.transformation().target())
                || source.magazineSize() != target.magazineSize()
                || !Objects.equals(source.ammoSettings(), target.ammoSettings())
                || !Objects.equals(source.moduleTree(), target.moduleTree())
                || !Objects.equals(source.gltfModel(), target.gltfModel())) return null;
        return target;
    }

    public static boolean locked(ItemStack stack) {
        return System.currentTimeMillis() < GunData.transformationReadyAtMs(stack);
    }

    public static boolean transform(ItemStack stack, long nowMs) {
        Identifier id = GunData.contentId(stack);
        GunDefinition source = WeaponContentRegistry.get(id);
        GunDefinition target = target(id, source, WeaponContentRegistry::get);
        if (target == null || nowMs < GunData.transformationReadyAtMs(stack)) return false;
        GunData.applyTransformation(stack, source.transformation().target(), target,
                nowMs + source.transformation().durationMs());
        return true;
    }

    public static boolean samePhysicalWeapon(ItemStack before, ItemStack after) {
        String identity = GunData.identityId(before);
        if (identity.isBlank() || !identity.equals(GunData.identityId(after))
                || before.getItem() != after.getItem()) return false;
        Identifier sourceId = GunData.contentId(before);
        GunDefinition source = WeaponContentRegistry.get(sourceId);
        return source != null && source.transformation() != null
                && source.transformation().target().equals(GunData.contentId(after))
                && target(sourceId, source, WeaponContentRegistry::get) != null;
    }
}

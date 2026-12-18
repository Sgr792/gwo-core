package com.sgr792.gwo.modular;

import com.sgr792.gwo.content.AmmoContentRegistry;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.content.ExternalContentPacks;
import com.sgr792.gwo.item.GunData;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import java.util.List;
import java.util.Locale;

/** Shared, live equipment card for every content-pack weapon. */
final class WeaponLore {
    private WeaponLore() {}

    static void append(ContentGunModule gun, ItemStack stack, Identifier id,
                       GunDefinition definition, List<Component> lines, TooltipFlag flag) {
        if (definition == null) {
            lines.add(Component.translatable("tooltip.gwo.unconfigured").withStyle(ChatFormatting.RED));
            return;
        }
        String category = definition.isMeleeWeapon() ? "melee" : definition.creativeCategory();
        var heading = Component.translatableWithFallback("tooltip.gwo.card.type." + category,
                definition.isMeleeWeapon() ? "Melee weapon" : "Firearm");
        var ammo = AmmoContentRegistry.get(GunData.loadedAmmoType(stack));
        if (ammo == null && !definition.isMeleeWeapon()) {
            ammo = AmmoContentRegistry.get(GunAmmoResolver.policy(stack, definition).defaultAmmo());
        }
        if (!definition.isMeleeWeapon() && ammo != null) heading.append(" · ").append(ammo.displayName());
        lines.add(heading.withStyle(style -> style.withColor(0xC6AC78).withItalic(false)));
        lines.add(Component.empty());
        // Translation keys also allow external packs to supply their own introductions.
        lines.add(Component.translatableWithFallback("tooltip." + id.getNamespace() + ".weapon."
                + id.getPath().replace('/', '.') + ".description", "")
                .withStyle(ChatFormatting.GRAY));
        lines.add(Component.empty());
        if (definition.isMeleeWeapon()) {
            stat(lines, "melee_damage", number(definition.melee().damage()));
            stat(lines, "reach", number(definition.melee().range()) + " m");
        } else {
            var profile = gun.resolveBallistics(stack, definition, 0);
            stat(lines, definition.projectilesPerShot() > 1 ? "pellet_damage" : "damage",
                    number(profile.damage()));
            if (definition.projectilesPerShot() > 1) stat(lines, "pellets", Integer.toString(definition.projectilesPerShot()));
            if (definition.rpm() > 0) stat(lines, "rpm", definition.rpm() + " RPM");
            stat(lines, "velocity", number(profile.muzzleVelocityPerTick() * 20) + " m/s");
            stat(lines, "ammo", gun.getAmmoLeft(stack) + " / " + gun.getAmmoCapacity(stack));
            lines.add(Component.translatable("tooltip.gwo.card.mode").withStyle(ChatFormatting.GRAY)
                    .append(Component.literal("  ").append(gun.getFireMode(stack).displayName())
                            .withStyle(ChatFormatting.WHITE)));
        }
        String sourcePack = ExternalContentPacks.weaponSource(id);
        if (sourcePack != null && !sourcePack.isBlank()) {
            lines.add(Component.empty());
            lines.add(Component.translatable("tooltip.gwo.card.content_pack", sourcePack)
                    .withStyle(ChatFormatting.DARK_GRAY));
        }
        if (flag.isAdvanced()) {
            lines.add(Component.empty());
            lines.add(Component.literal(id.toString()).withStyle(ChatFormatting.DARK_GRAY));
        }
    }

    private static void stat(List<Component> lines, String key, String value) {
        lines.add(Component.translatable("tooltip.gwo.card." + key).withStyle(ChatFormatting.GRAY)
                .append(Component.literal("  " + value).withStyle(ChatFormatting.WHITE)));
    }

    private static String number(double value) {
        return String.format(Locale.ROOT, "%.2f", value).replaceAll("0+$", "").replaceAll("\\.$", "");
    }
}

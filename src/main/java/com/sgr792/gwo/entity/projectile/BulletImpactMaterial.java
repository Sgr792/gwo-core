package com.sgr792.gwo.entity.projectile;

import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;

/** Compact material classes shared by the server impact packet and decal atlas. */
public enum BulletImpactMaterial {
    STONE,
    WOOD,
    METAL,
    GLASS,
    DIRT,
    GENERIC,
    SAND,
    BRICK,
    DEEPSLATE,
    CONCRETE,
    TERRACOTTA,
    ICE,
    WOOL,
    OBSIDIAN,
    SANDSTONE,
    PACKED_ICE;

    public boolean usesBlockTint() {
        return this == CONCRETE || this == TERRACOTTA || this == WOOL;
    }

    // Append materials above: the original six ordinals are packet IDs.
    static BulletImpactMaterial classifyVanillaPath(String path) {
        if (path.equals("packed_ice") || path.equals("blue_ice")) return PACKED_ICE;
        if (path.equals("ice") || path.equals("frosted_ice")) return ICE;
        if (path.equals("obsidian") || path.equals("crying_obsidian")) return OBSIDIAN;
        if (path.contains("sandstone")) return SANDSTONE;
        if (path.equals("sand") || path.equals("red_sand") || path.endsWith("_concrete_powder")) return SAND;
        if (path.endsWith("_wool") || path.endsWith("_carpet")) return WOOL;
        if (path.endsWith("_concrete")) return CONCRETE;
        if (path.equals("terracotta") || path.endsWith("_terracotta")) return TERRACOTTA;
        if (path.contains("deepslate") || path.contains("blackstone")) return DEEPSLATE;
        if (path.equals("bricks") || path.startsWith("brick_")) return BRICK;
        return null;
    }

    public static BulletImpactMaterial classify(BlockState state) {
        if (state == null || state.isAir()) return GENERIC;
        Identifier id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        if (id.getNamespace().equals("minecraft")) {
            BulletImpactMaterial specific = classifyVanillaPath(id.getPath());
            if (specific != null) return specific;
        }
        var sound = state.getSounds().orElse(null);
        if (sound == BlockSoundSets.WOOL) return WOOL;
        if (sound == BlockSoundSets.SAND) return SAND;
        if (sound == BlockSoundSets.DEEPSLATE) return DEEPSLATE;
        if (sound == BlockSoundSets.WOOD || sound == BlockSoundSets.NETHER_WOOD
                || sound == BlockSoundSets.BAMBOO_WOOD || sound == BlockSoundSets.CHERRY_WOOD
                || sound == BlockSoundSets.LADDER || sound == BlockSoundSets.BAMBOO) {
            return WOOD;
        }
        if (sound == BlockSoundSets.METAL || sound == BlockSoundSets.NETHERITE_BLOCK
                || sound == BlockSoundSets.ANVIL || sound == BlockSoundSets.COPPER
                || sound == BlockSoundSets.CHAIN || sound == BlockSoundSets.LANTERN) {
            return METAL;
        }
        if (sound == BlockSoundSets.GLASS || sound == BlockSoundSets.AMETHYST_BLOCK
                || sound == BlockSoundSets.AMETHYST_CLUSTER) {
            return GLASS;
        }
        if (sound == BlockSoundSets.GRAVEL || sound == BlockSoundSets.GRASS
                || sound == BlockSoundSets.SAND || sound == BlockSoundSets.SOUL_SAND
                || sound == BlockSoundSets.SOUL_SOIL || sound == BlockSoundSets.ROOTED_DIRT
                || sound == BlockSoundSets.MUD) {
            return DIRT;
        }
        if (sound == BlockSoundSets.STONE || sound == BlockSoundSets.DEEPSLATE
                || sound == BlockSoundSets.TUFF || sound == BlockSoundSets.CALCITE
                || sound == BlockSoundSets.BASALT || sound == BlockSoundSets.NETHERRACK
                || sound == BlockSoundSets.NETHER_BRICKS) {
            return STONE;
        }
        return GENERIC;
    }

    public static BulletImpactMaterial byNetworkId(int id) {
        BulletImpactMaterial[] values = values();
        return id >= 0 && id < values.length ? values[id] : GENERIC;
    }
}

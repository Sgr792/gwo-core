package com.sgr792.gwo.client.render.fx;

import com.sgr792.gwo.client.render.context.GunRenderContext;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.item.GunData;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import java.util.LinkedHashMap;
import java.util.UUID;

/** Client-only, bounded, owner-and-weapon qualified cosmetic state. */
public final class WeaponHeatEffects {
    private record Key(UUID owner, String gun) {}
    private static final LinkedHashMap<Key, WeaponHeatState> STATES = new LinkedHashMap<>(16, .75F, true);
    private static Object level;
    private static Identifier texture;
    private static float multiplier = 1F;
    private static float redShift;
    private static java.util.Set<Identifier> surfaceTextures = java.util.Set.of();
    private WeaponHeatEffects() {}
    private static double time(float partial) {
        var mc = Minecraft.getInstance();
        if (level != mc.level) { STATES.clear(); level = mc.level; }
        return mc.level == null ? 0 : (mc.level.getGameTime() + partial) / 20.0;
    }
    public static void clear() { STATES.clear(); level = null; WeaponHeatRenderer.clear(); }
    public static void shot(UUID owner, ItemStack stack, GunDefinition definition, long event) {
        double now = time(0);
        if (owner == null || definition == null || !definition.energyEffects().heat().enabled()) return;
        String id = GunData.identityId(stack);
        if (id.isBlank()) return;
        var config = definition.energyEffects().heat();
        var state = STATES.computeIfAbsent(new Key(owner, id), ignored -> new WeaponHeatState());
        state.shot(event, now, config.perShot(), config.coolPerSecond());
        while (STATES.size() > 128) STATES.remove(STATES.keySet().iterator().next());
    }
    public static float heat(GunRenderContext context, UUID owner) {
        double now = time(context.partialTick());
        if (owner == null || !context.definition().energyEffects().heat().enabled()) return 0;
        var state = STATES.get(new Key(owner, GunData.identityId(context.stack())));
        return state == null ? 0 : state.sample(now, context.definition().energyEffects().heat().coolPerSecond());
    }
    public static UUID localOwner() {
        var player = Minecraft.getInstance().player;
        return player == null ? null : player.getUUID();
    }
    public static Scope begin(GunRenderContext context, UUID owner) {
        var previousTexture = texture; float previousMultiplier = multiplier;
        float previousShift = redShift; redShift = 0F;
        var previousSurfaces = surfaceTextures; surfaceTextures = java.util.Set.of();
        texture = null; multiplier = 1F;
        var config = context.definition().energyEffects().heat();
        if (owner != null && config.enabled()) {
            texture = context.definition().gltfEmissiveTexture();
            surfaceTextures = context.definition().transparentNodes().values().stream()
                    .filter(node -> node.texture() != null && node.emissive() != null)
                    .map(node -> node.emissive()).collect(java.util.stream.Collectors.toUnmodifiableSet());
            float heat = heat(context, owner);
            redShift = config.redShift() ? heat : 0F;
            multiplier = config.coldEmission() + (config.hotEmission() - config.coldEmission()) * heat;
        }
        return () -> { texture = previousTexture; multiplier = previousMultiplier; surfaceTextures = previousSurfaces; redShift = previousShift; };
    }
    public static float redShift(Identifier emissive) {
        return emissive != null && (emissive.equals(texture) || surfaceTextures.contains(emissive)) ? redShift : 0F;
    }
    public static float emission(Identifier emissive) {
        return emissive != null && (emissive.equals(texture) || surfaceTextures.contains(emissive)) ? multiplier : 1F;
    }
    public interface Scope extends AutoCloseable { @Override void close(); }
}

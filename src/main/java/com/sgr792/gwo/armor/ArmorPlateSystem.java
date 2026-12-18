package com.sgr792.gwo.armor;

import com.sgr792.gwo.GwoMod;
import com.sgr792.gwo.network.ModPayloads;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

/** Server-authoritative three-segment armor-plate reserve. */
@EventBusSubscriber(modid = GwoMod.MOD_ID)
public final class ArmorPlateSystem {
    public static final int MAX_PLATES = 3;
    public static final float POINTS_PER_PLATE = 10.0F;
    public static final float MAX_POINTS = MAX_PLATES * POINTS_PER_PLATE;
    private static final String POINTS_KEY = "gwo_armor_plate_points";

    private ArmorPlateSystem() {
    }

    public static float points(Player player) {
        if (player == null) return 0.0F;
        float value = player.getPersistentData().getFloatOr(POINTS_KEY, 0F);
        return Float.isFinite(value) ? Math.clamp(value, 0.0F, MAX_POINTS) : 0.0F;
    }

    public static int visiblePlateCount(Player player) {
        float points = points(player);
        return points <= 0.0F ? 0 : Math.min(MAX_PLATES,
                (int) Math.ceil(points / POINTS_PER_PLATE));
    }

    public static boolean canInsert(Player player) {
        return player != null && points(player) < MAX_POINTS - 0.001F
                && (player.getAbilities().instabuild || findPlate(player) >= 0);
    }

    /** Consumes one inventory item and fills the currently damaged segment or adds one segment. */
    public static boolean insertOne(ServerPlayer player) {
        if (!canInsert(player)) return false;
        if (!player.getAbilities().instabuild) {
            int slot = findPlate(player);
            if (slot < 0) return false;
            ItemStack stack = player.getInventory().getItem(slot);
            stack.shrink(1);
            if (stack.isEmpty()) player.getInventory().setItem(slot, ItemStack.EMPTY);
        }
        float current = points(player);
        float nextBoundary = ((float) Math.floor(current / POINTS_PER_PLATE) + 1.0F)
                * POINTS_PER_PLATE;
        setPoints(player, Math.min(MAX_POINTS, nextBoundary));
        return true;
    }

    /** Removes the outermost plate segment and returns one physical plate item. */
    public static boolean removeOne(ServerPlayer player) {
        float current = points(player);
        if (current <= 0.001F) return false;
        float previousBoundary = Math.max(0.0F,
                ((float) Math.ceil(current / POINTS_PER_PLATE) - 1.0F) * POINTS_PER_PLATE);
        setPoints(player, previousBoundary);
        ItemStack returned = new ItemStack(GwoMod.ARMOR_PLATE.get());
        if (!player.getInventory().add(returned) && !returned.isEmpty()) {
            player.drop(returned, false, net.minecraft.util.Prediction.SERVER_ONLY);
        }
        return true;
    }

    /**
     * Armor penetration bypasses the same fraction of the plate and reaches health directly.
     * The caller supplies damage remaining after the vanilla mitigation steps.
     */
    public static Absorption absorb(ServerPlayer player, float incomingDamage, float armorPenetration) {
        float damage = Math.max(0.0F, incomingDamage);
        float before = points(player);
        if (damage <= 0.0F || before <= 0.0F) {
            return new Absorption(damage, 0.0F, false);
        }
        float penetration = Math.clamp(armorPenetration, 0.0F, 1.0F);
        float bypass = damage * penetration;
        float blockable = damage - bypass;
        float absorbed = Math.min(before, blockable);
        float after = before - absorbed;
        setPoints(player, after);
        boolean fullyDepleted = fullyDepleted(before, after);
        return new Absorption(bypass + blockable - absorbed, absorbed, fullyDepleted);
    }

    public static void sync(ServerPlayer player) {
        ModPayloads.sendArmorPlateState(player);
    }

    static boolean fullyDepleted(float before, float after) {
        return before > 0.001F && after <= 0.001F;
    }

    private static void setPoints(Player player, float value) {
        player.getPersistentData().putFloat(POINTS_KEY, Math.clamp(value, 0.0F, MAX_POINTS));
    }

    private static int findPlate(Player player) {
        for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) {
            if (player.getInventory().getItem(slot).is(GwoMod.ARMOR_PLATE.get())) return slot;
        }
        return -1;
    }

    @SubscribeEvent
    public static void clonePlayer(PlayerEvent.Clone event) {
        setPoints(event.getEntity(), points(event.getOriginal()));
    }

    @SubscribeEvent
    public static void playerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) sync(player);
    }

    @SubscribeEvent
    public static void playerRespawned(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) sync(player);
    }

    public record Absorption(float healthDamage, float absorbedDamage, boolean fullyDepleted) {
        public boolean hitPlate() {
            return absorbedDamage > 0.0F;
        }
    }
}

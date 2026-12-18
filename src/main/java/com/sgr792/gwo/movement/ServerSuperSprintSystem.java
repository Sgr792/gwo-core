package com.sgr792.gwo.movement;

import com.sgr792.gwo.GwoMod;
import com.sgr792.gwo.animation.GunSprintStates;
import com.sgr792.gwo.content.WeaponContentRegistry;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.item.ContentWeaponItem;
import com.sgr792.gwo.item.GunData;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Server-authoritative validation and movement bonus for held-key super sprint. */
@EventBusSubscriber(modid = GwoMod.MOD_ID)
public final class ServerSuperSprintSystem {
    static final Identifier SPEED_MODIFIER_ID =
            Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "super_sprint_speed");
    static final double SPEED_BONUS = 0.02D;
    private static final Map<UUID, String> ACTIVE = new HashMap<>();

    private ServerSuperSprintSystem() {
    }

    public static void request(ServerPlayer player, String identityId, boolean active) {
        if (player == null) return;
        if (!active) {
            removePlayer(player);
            return;
        }
        if (valid(player, identityId)) {
            ACTIVE.put(player.getUUID(), identityId);
            applyModifier(player);
        } else {
            removePlayer(player);
        }
    }

    @SubscribeEvent
    public static void serverTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        Iterator<Map.Entry<UUID, String>> iterator = ACTIVE.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, String> entry = iterator.next();
            ServerPlayer player = server.getPlayerList().getPlayer(entry.getKey());
            if (player == null) {
                iterator.remove();
                continue;
            }
            if (!valid(player, entry.getValue())) {
                removeModifier(player);
                iterator.remove();
                continue;
            }
            applyModifier(player);
        }
    }

    public static void removePlayer(ServerPlayer player) {
        if (player == null) return;
        ACTIVE.remove(player.getUUID());
        removeModifier(player);
    }

    public static void clear(MinecraftServer server) {
        if (server != null) {
            for (UUID playerId : ACTIVE.keySet()) {
                ServerPlayer player = server.getPlayerList().getPlayer(playerId);
                if (player != null) removeModifier(player);
            }
        }
        ACTIVE.clear();
    }

    static boolean valid(ServerPlayer player, String identityId) {
        if (player == null || identityId == null || identityId.isBlank()
                || !player.isAlive() || player.isSpectator() || !player.isSprinting()
                || player.getAbilities().flying || player.isCrouching()
                || player.isInWater() || player.isFallFlying() || player.isPassenger()) {
            return false;
        }
        ItemStack gun = player.getMainHandItem();
        if (!(gun.getItem() instanceof ContentWeaponItem)
                || !identityId.equals(GunData.identityId(gun))) {
            return false;
        }
        GunDefinition definition = WeaponContentRegistry.get(GunData.contentId(gun));
        return GunSprintStates.supportsSuperSprint(definition);
    }

    private static void applyModifier(ServerPlayer player) {
        AttributeInstance movement = player.getAttribute(Attributes.MOVEMENT_SPEED);
        if (movement == null || movement.getModifier(SPEED_MODIFIER_ID) != null) return;
        movement.addTransientModifier(new AttributeModifier(
                SPEED_MODIFIER_ID, SPEED_BONUS, AttributeModifier.Operation.ADD_VALUE));
    }

    private static void removeModifier(ServerPlayer player) {
        AttributeInstance movement = player.getAttribute(Attributes.MOVEMENT_SPEED);
        if (movement != null) movement.removeModifier(SPEED_MODIFIER_ID);
    }
}

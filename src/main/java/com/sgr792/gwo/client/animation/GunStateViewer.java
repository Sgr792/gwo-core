package com.sgr792.gwo.client.animation;

import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.client.runtime.RuntimeModuleAnimationContext;
import com.sgr792.gwo.client.runtime.PoseStateMap;
import com.sgr792.gwo.modular.IGunModule;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.component.CustomData;
import java.util.List;
import com.sgr792.gwo.client.runtime.RuntimeGunClient;
import com.sgr792.gwo.client.runtime.VisualAmmoState;
import com.sgr792.gwo.modular.GunViews;
import com.sgr792.gwo.modular.IGunView;
import com.sgr792.gwo.item.GunData;
import com.sgr792.gwo.modular.ModuleTree;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;

public final class GunStateViewer {
    private record ModuleContext(Map<String, String> states, List<String> debug) {}
    private static final ModuleContext EMPTY = new ModuleContext(Map.of(), List.of("module.graph: none"));
    private static CustomData lastData;
    private static GunDefinition lastDefinition;
    private static String lastRoot;
    private static ListTag lastModules;
    private static ModuleContext lastContext = EMPTY;

    private static ModuleContext moduleContext(ItemStack stack, GunDefinition definition) {
        if (definition == null) return EMPTY;
        CustomData data = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY);
        if (data == lastData && definition == lastDefinition) return lastContext;
        // Ammo acknowledgements replace CustomData without changing the installed module tree.
        var tag = data.copyTag();
        String root = tag.getStringOr(IGunModule.ROOT_NODE_ID_KEY, "");
        ListTag modules = tag.getListOrEmpty(IGunModule.MODULES_KEY);
        if (definition != lastDefinition || !root.equals(lastRoot) || !modules.equals(lastModules)) {
            // Use the regular accessor so older item stacks receive default-module repairs.
            ListTag saved = GunData.modulesTag(stack);
            var units = ModuleTree.read(saved);
            var definitions = definition.moduleTree().modules();
            lastContext = new ModuleContext(RuntimeModuleAnimationContext.statesFromTree(units, definitions),
                    RuntimeModuleAnimationContext.debugLinesFromTree(units, definitions));
            lastModules = saved;
            lastDefinition = definition;
            data = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY);
            lastRoot = data.copyTag().getStringOr(IGunModule.ROOT_NODE_ID_KEY, "");
        }
        lastData = data;
        return lastContext;
    }

    private GunStateViewer() {
    }

    public static View view(ItemStack stack, GunDefinition definition) {
        Minecraft minecraft = Minecraft.getInstance();
        boolean aiming = minecraft.player != null
                && com.sgr792.gwo.client.input.ClientInputEventHandler.aimRequested()
                && ItemStack.matches(minecraft.player.getMainHandItem(), stack);
        var moduleContext = moduleContext(stack, definition);
        RuntimeGunClient.INSTANCE.setLastModuleDebugLines(moduleContext.debug());
        IGunView view = GunViews.view(stack);
        VisualAmmoState visualAmmo = VisualAmmoState.resolve(stack);
        boolean perRound = definition != null && definition.perRoundReload() != null
                && definition.perRoundReload().enabled();
        int ammoPoseAmmo = perRound
                ? Math.max(0, visualAmmo.ammo() - (GunData.chamberLoaded(stack) ? 1 : 0))
                : visualAmmo.ammo();
        int ammoPoseCapacity = perRound ? definition.perRoundReload().tubeCapacity() : visualAmmo.capacity();
        Map<String, String> overrides = new HashMap<>();
        if (definition != null && definition.dualWield()) {
            int perHandCapacity = GunData.capacity(stack) / 2;
            boolean changingAmmo = com.sgr792.gwo.modular.GunAmmoResolver.ammoChangePending(stack, definition);
            for (var hand : java.util.List.of(com.sgr792.gwo.item.WeaponHand.LEFT,
                    com.sgr792.gwo.item.WeaponHand.RIGHT)) {
                int rounds = com.sgr792.gwo.client.runtime.ClientDualAmmoPrediction.ammo(stack, hand);
                String prefix = "module.dual." + hand.suffix();
                overrides.put(prefix + "_empty", Boolean.toString(rounds == 0));
                overrides.put(prefix + "_needs_reload", Boolean.toString(changingAmmo || rounds < perHandCapacity));
            }
        }
        overrides.putAll(RuntimeGunClient.INSTANCE.memory().values(GunData.identityId(stack), definition));
        var magazine = com.sgr792.gwo.client.runtime.ReloadMagazineVisual.resolve(stack, true);
        overrides.put("reload_magazine_pose_root", magazine.root());
        overrides.put("reload_magazine_pose_rounds", Integer.toString(magazine.rounds()));
        return new View(
                visualAmmo.ammo(),
                visualAmmo.capacity(),
                ammoPoseAmmo,
                ammoPoseCapacity,
                (view == null ? GunData.mode(stack) : view.getFireMode(stack)).name().toLowerCase(Locale.ROOT),
                aiming && !RuntimeGunState.forceExitAds(),
                RuntimeGunState.adsPoseLimit(),
                PoseStateMap.overlay(moduleContext.states(), overrides));
    }

    public record View(int ammo, int capacity, int ammoPoseAmmo, int ammoPoseCapacity,
                       String fireMode, boolean aiming,
                       float adsPoseLimit, Map<String, String> moduleStates) {
        public String value(String key) {
            return switch (key) {
                case "ammo" -> Integer.toString(ammo);
                case "capacity" -> Integer.toString(capacity);
                case "ammo_pose_ammo" -> Integer.toString(ammoPoseAmmo);
                case "ammo_pose_capacity" -> Integer.toString(ammoPoseCapacity);
                case "fire_mode" -> fireMode;
                case "aiming" -> Boolean.toString(aiming);
                case "ads_pose_limit" -> Float.toString(adsPoseLimit);
                default -> moduleStates.get(key);
            };
        }

        public Map<String, String> asMap() {
            Map<String, String> values = new HashMap<>();
            values.put("ammo", Integer.toString(ammo));
            values.put("capacity", Integer.toString(capacity));
            values.put("ammo_pose_ammo", Integer.toString(ammoPoseAmmo));
            values.put("ammo_pose_capacity", Integer.toString(ammoPoseCapacity));
            values.put("fire_mode", fireMode);
            values.put("aiming", Boolean.toString(aiming));
            values.put("ads_pose_limit", Float.toString(adsPoseLimit));
            return PoseStateMap.overlay(moduleStates, values);
        }
    }
}

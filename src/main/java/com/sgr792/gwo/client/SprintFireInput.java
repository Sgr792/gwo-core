package com.sgr792.gwo.client;

import com.sgr792.gwo.client.animation.GunDrawHolsterHandler;
import com.sgr792.gwo.client.animation.GunSprintingHandler;
import com.sgr792.gwo.client.runtime.PerRoundActionController;
import com.sgr792.gwo.client.runtime.RuntimeGunClient;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.item.ContentWeaponItem;
import com.sgr792.gwo.item.FireMode;
import com.sgr792.gwo.item.GunData;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;

/** Retains one trigger press per hand while the weapon returns from its sprint pose. */
public final class SprintFireInput {
    public static final SprintFireInput INSTANCE = new SprintFireInput();
    public static final int PRIMARY = 1;
    public static final int SECONDARY = 2;

    private String owner = "";
    private int previousDown;
    private int pending;
    private int ready;

    public void clear() {
        owner = "";
        previousDown = pending = ready = 0;
    }

    public void capturePress(int buttons) {
        if (buttons == 0 || !ClientFireReadiness.sprintBlocksFire(GunSprintingHandler.INSTANCE.progress(1))) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.gui.screen() != null || !mc.isWindowActive()) return;
        ItemStack gun = mc.player.getMainHandItem();
        if (gun.getItem() instanceof ContentWeaponItem) press(GunData.identityId(gun), buttons);
    }

    void press(String identity, int buttons) {
        bind(identity);
        pending |= buttons;
    }

    private void bind(String identity) {
        if (!owner.equals(identity)) {
            clear();
            owner = identity;
        }
    }

    int update(ItemStack gun, GunDefinition definition, int down, int allowed) {
        if (definition == null) {
            clear();
            return down;
        }
        boolean sprintBlocksFire = ClientFireReadiness.sprintBlocksFire(GunSprintingHandler.INSTANCE.progress(1));
        if ((sprintBlocksFire || waiting()) && (definition.isMeleeWeapon() || GunData.mode(gun) == FireMode.CHARGE
                || RuntimeGunClient.INSTANCE.tasks().blockShoot() || PerRoundActionController.INSTANCE.reloadActive()
                || PerRoundActionController.INSTANCE.cycleActive() || GunData.cycleRequired(gun)
                || GunDrawHolsterHandler.INSTANCE.equipProgress(1) < 0.999F)) allowed = 0;
        int buttons = sample(GunData.identityId(gun), down, allowed, sprintBlocksFire);
        if (waiting()) GunSprintingHandler.INSTANCE.onFireInput();
        return buttons;
    }

    int sample(String identity, int down, int eligible, boolean sprintBlocksFire) {
        bind(identity);
        pending &= eligible;
        if (sprintBlocksFire) pending |= down & ~previousDown & eligible;
        previousDown = down;
        ready = sprintBlocksFire ? 0 : pending;
        pending &= ~ready;
        return (down & ~pending) | ready;
    }

    boolean waiting() { return pending != 0; }
    boolean primaryReady() { return (ready & PRIMARY) != 0; }
}

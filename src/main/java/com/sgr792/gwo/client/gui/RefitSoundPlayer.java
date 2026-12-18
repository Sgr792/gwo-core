package com.sgr792.gwo.client.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;

/** Non-positional UI audio. Missing definitions deliberately remain silent. */
final class RefitSoundPlayer {
    private RefitSoundPlayer() {}

    static void play(RefitSoundEvent event) {
        if (event == null) return;
        var manager = Minecraft.getInstance().getSoundManager();
        Identifier id = Identifier.fromNamespaceAndPath("gwo", event.path());
        var definition = manager.getSoundEvent(id);
        if (definition == null && event == RefitSoundEvent.REMOVE) {
            id = Identifier.fromNamespaceAndPath("gwo", RefitSoundEvent.CONFIRM.path());
            definition = manager.getSoundEvent(id);
        }
        if (definition == null || definition.getWeight() == 0) return;
        manager.play(SimpleSoundInstance.forUI(net.minecraft.core.Holder.direct(SoundEvent.createVariableRangeEvent(id))));
    }
}

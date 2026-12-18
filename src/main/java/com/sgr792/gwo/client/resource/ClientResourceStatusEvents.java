package com.sgr792.gwo.client.resource;

import com.sgr792.gwo.GwoMod;
import com.sgr792.gwo.client.gui.GwoResourceStatusScreen;
import com.sgr792.gwo.client.render.warmup.GwoRenderWarmup;
import com.sgr792.gwo.client.render.warmup.WarmupLoadTracker;
import com.sgr792.gwo.content.ContentPackDiagnostics;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;

/** Announces terminal failures once; normal asynchronous loading remains unobtrusive. */
@EventBusSubscriber(modid = GwoMod.MOD_ID, value = Dist.CLIENT)
public final class ClientResourceStatusEvents {
    private static boolean packNoticeSent;
    private static String weaponFailure = "";
    private static int ticks;

    private ClientResourceStatusEvents() {}

    @SubscribeEvent public static void registerCommands(RegisterClientCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("gwo_resources").executes(context -> {
            Minecraft minecraft = Minecraft.getInstance();
            minecraft.gui.setScreen(new GwoResourceStatusScreen(minecraft.gui.screen()));
            return 1;
        }));
    }

    public static void resetNotices() { packNoticeSent = false; weaponFailure = ""; ticks = 0; }

    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null) { resetNotices(); return; }
        if (++ticks % 20 != 0) return;
        var packs = ContentPackDiagnostics.snapshot();
        if (!packNoticeSent && !packs.failures().isEmpty()) {
            packNoticeSent = true;
            notifyFailure(minecraft);
        }
        var current = GwoRenderWarmup.currentStatus();
        if (current != null && current.state() == WarmupLoadTracker.Phase.FAILED) {
            String key = current.key();
            if (!key.equals(weaponFailure)) { weaponFailure = key; notifyFailure(minecraft); }
        } else weaponFailure = "";
    }

    private static void notifyFailure(Minecraft minecraft) {
        minecraft.player.sendSystemMessage(Component.translatable("resources.gwo.failure_notice")
                .withStyle(style -> style.withClickEvent(new ClickEvent.RunCommand("/gwo_resources"))));
    }
}

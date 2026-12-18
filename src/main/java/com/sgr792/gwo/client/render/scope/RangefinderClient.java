package com.sgr792.gwo.client.render.scope;

import com.sgr792.gwo.client.runtime.ClientModuleTreeCache;
import net.minecraft.util.Util;
import net.minecraft.network.chat.Component;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import com.sgr792.gwo.client.render.context.GunRenderContext;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.content.ModuleStateValues;
import com.sgr792.gwo.item.GunData;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.ClipContext;
import com.sgr792.gwo.entity.target.MovingTargetCart;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import java.lang.ref.WeakReference;
import com.sgr792.gwo.modular.ModuleTree;
import net.minecraft.world.item.ItemStack;

/** One cached measurement per two client ticks, shared by all render passes. */
@net.neoforged.fml.common.EventBusSubscriber(modid = com.sgr792.gwo.GwoMod.MOD_ID, value = net.neoforged.api.distmarker.Dist.CLIENT)
public final class RangefinderClient {
    private static String heldSelection = "";
    private static WeakReference<ClientLevel> level = new WeakReference<>(null);
    private static String key = "";
    private static long sampledTick = Long.MIN_VALUE;
    private static double distance = Double.NaN;
    private static final RangefinderLockState LOCK = new RangefinderLockState();
    private static final RangefinderReadout READOUT = new RangefinderReadout();
    private record Surface(BlockPos position, Direction face) {}
    private RangefinderClient() {}

    @net.neoforged.bus.api.SubscribeEvent
    public static void onTick(net.neoforged.neoforge.client.event.ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level != level.get()
                || !heldSelection.equals(selection(mc.player.getMainHandItem()))) {
            clear();
        }
    }

    public static void clear() {
        RangefinderImpactClient.clear();
        LOCK.clear(); READOUT.clear(); level.clear(); heldSelection = "";
        key = ""; distance = Double.NaN; sampledTick = Long.MIN_VALUE;
    }

    private static String selection(ItemStack stack) {
        return GunData.identityId(stack) + "|" + GunData.usingSightId(stack);
    }

    static Measurement measurement(GunDefinition.ModuleDefinition module, GunRenderContext context) {
        if (module.states().getOrDefault("rangefinder_screen_node", "").isBlank()
                || !context.firstPerson() || Minecraft.getInstance().player == null
                || !selection(context.stack()).equals(selection(Minecraft.getInstance().player.getMainHandItem())))
            return new Measurement(Double.NaN, 0);
        refresh(module, context.stack(), context.partialTick(), false);
        long now = Util.getMillis();
        return new Measurement(LOCK.locked() ? LOCK.distance() : READOUT.displayed(now),
                LOCK.locked() ? 1 : READOUT.alpha(now));
    }
    record Measurement(double distance, float alpha) {}

    public static String displayText(GunDefinition.ModuleDefinition module, GunRenderContext context) {
        if (module.states().getOrDefault("rangefinder_screen_node", "").isBlank()) return "";
        // Other players, inventory previews and world frames must not change the held instrument.
        if (!context.firstPerson() || Minecraft.getInstance().player == null
                || !selection(context.stack()).equals(selection(Minecraft.getInstance().player.getMainHandItem()))) return "  ---- m";
        refresh(module, context.stack(), context.partialTick(), false);
        long now = Util.getMillis();
        String value = RangefinderReading.text(LOCK.locked() ? LOCK.distance() : READOUT.displayed(now), maximum(module));
        return (LOCK.locked() ? "L " : READOUT.held(now) ? "~ " : "  ") + value;
    }

    public static boolean handleLockInput(ItemStack gun, GunDefinition definition, boolean aiming) {
        if (!aiming || definition == null) return false;
        String active = GunData.usingSightId(gun);
        ModuleTree.Unit unit = ClientModuleTreeCache.get(gun).sight(active);
        var selected = unit == null ? null : definition.moduleTree().modules().get(unit.moduleId());
        if (selected == null || selected.states().getOrDefault("rangefinder_screen_node", "").isBlank()) return false;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.gui.screen() != null) return true;
        refresh(selected, gun, 1.0F, true);
        var result = LOCK.toggle(aiming, Double.isFinite(distance) ? READOUT.displayed(Util.getMillis()) : Double.NaN, maximum(selected));
        switch (result) {
            case LOCKED -> {
                mc.player.sendOverlayMessage(Component.translatable("message.gwo.rangefinder_locked",
                        RangefinderReading.text(LOCK.distance(), maximum(selected))));
                mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.4F, 0.25F));
            }
            case UNLOCKED -> {
                READOUT.clear(); sampledTick = Long.MIN_VALUE;
                refresh(selected, gun, 1.0F, true);
                mc.player.sendOverlayMessage(Component.translatable("message.gwo.rangefinder_live"));
                mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 0.9F, 0.2F));
            }
            case NO_TARGET -> {
                mc.player.sendOverlayMessage(Component.translatable("message.gwo.rangefinder_no_target"));
                mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 0.5F, 0.15F));
            }
            default -> {}
        }
        return true;
    }

    private static double maximum(GunDefinition.ModuleDefinition module) {
        return Math.clamp(ModuleStateValues.decimal(module.states(), "rangefinder_max_distance", 320), 1, 1024);
    }

    private static void refresh(GunDefinition.ModuleDefinition module, ItemStack stack, float partialTick,
                                boolean force) {
        Minecraft mc = Minecraft.getInstance();
        double maximum = maximum(module);
        if (mc.level == null || mc.player == null) {
            clear();
            return;
        }
        long tick = mc.level.getGameTime();
        String nextSelection = selection(stack);
        String nextKey = nextSelection + "|" + module.id();
        heldSelection = nextSelection;
        if (level.get() != mc.level || !key.equals(nextKey) || tick < sampledTick) {
            level = new WeakReference<>(mc.level);
            key = nextKey;
            sampledTick = Long.MIN_VALUE;
            distance = Double.NaN;
            LOCK.clear();
            READOUT.clear();
        }
        if (LOCK.locked()) return;
        if (mc.gui.screen() != null) {
            distance = Double.NaN;
            READOUT.clear();
            sampledTick = Long.MIN_VALUE;
            return;
        }
        if (force || sampledTick == Long.MIN_VALUE || tick - sampledTick >= 2) {
            sampledTick = tick;
            Vec3 start = mc.player.getEyePosition(partialTick);
            Vec3 direction = mc.player.getViewVector(partialTick).normalize();
            double range = RangefinderReading.loadedRange(start, direction, maximum,
                    (x, z) -> mc.level.getChunkSource().hasChunk(x, z));
            Vec3 end = start.add(direction.scale(range));
            HitResult block = mc.level.clip(new ClipContext(start, end,
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, mc.player));
            double blockDistance = block.getType() == HitResult.Type.MISS ? Double.NaN
                    : start.distanceTo(block.getLocation());
            Vec3 visibleEnd = Double.isFinite(blockDistance) ? block.getLocation() : end;
            var targets = mc.level.getEntities(mc.player, new AABB(start, visibleEnd).inflate(0.05),
                    entity -> entity.isPickable() && !entity.isSpectator() && entity.isAlive()
                            && entity.getRootVehicle() != mc.player.getRootVehicle());
            distance = blockDistance;
            Object targetId = block instanceof BlockHitResult hit && block.getType() != HitResult.Type.MISS
                    ? new Surface(hit.getBlockPos().immutable(), hit.getDirection()) : null;
            for (var entity : targets) {
                var box = entity.getBoundingBox();
                var hit = entity instanceof MovingTargetCart cart ? cart.clipTarget(start, visibleEnd)
                        : box.contains(start) ? java.util.Optional.of(start) : box.clip(start, visibleEnd);
                if (hit.isPresent()) {
                    double meters = start.distanceTo(hit.get());
                    if (!Double.isFinite(distance) || meters < distance) {
                        distance = meters; targetId = entity.getUUID();
                    }
                }
            }
            READOUT.sample(distance, targetId, maximum, Util.getMillis());
        }
    }
}

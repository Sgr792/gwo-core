package com.sgr792.gwo.client.hud;

import com.sgr792.gwo.GwoMod;
import com.sgr792.gwo.client.camera.GunWeaponStatus;
import com.sgr792.gwo.client.runtime.RuntimeGunClient;
import com.sgr792.gwo.runtime.ActionCatalog;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.item.FireMode;
import com.sgr792.gwo.item.GunData;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.item.ItemStack;

/** Draws the hip-fire crosshair from the gun's authoritative spread settings. */
public final class DynamicCrosshairHud {
    private static final Identifier LINE = sprite("spread_line");
    private static final Identifier TIC = sprite("spread_tick");
    private static final Identifier DOT = sprite("center_dot");
    private static final Identifier SEMI_CIRCLE = sprite("spread_arc");
    private static final int DOT_RENDER_SIZE = 3;

    private static float displayedGap = 3.0F;
    private static float shotBloom;
    private static long lastFrameNanos;

    private DynamicCrosshairHud() {
    }

    public static void render(GuiGraphicsExtractor graphics, Minecraft minecraft, ItemStack gun,
                              GunDefinition definition, float partialTick) {

        if (graphics == null || minecraft == null || minecraft.player == null
                || gun == null || gun.isEmpty() || definition == null) {
            clear();
            return;
        }
        // Query the live task each frame: completion, interruption and switching weapons
        // restore the normal ADS visibility rule without a separate sticky HUD flag.
        if (RuntimeGunClient.INSTANCE.tasks().hasActiveFamily(ActionCatalog.Family.INSPECT)) {
            clear();
            return;
        }
        if (definition.isMeleeWeapon()) {
            // Melee has no spread or optic. Do not inherit a previous gun's ADS/bloom.
            clear();
            drawCrosshair(graphics, 1.0F, null, 0);
            return;
        }
        float ads = GunWeaponStatus.INSTANCE.aimingProgress(partialTick);
        // Tactical stance retains the complete ADS weapon pose, so aimingProgress remains at
        // full weight even after the optic itself has been released. Crosshair visibility must
        // follow the independent optic channel or a normal-ADS -> canted handoff leaves both
        // the projected optic reticle and the dynamic tactical reticle hidden.
        float opticAds = GunWeaponStatus.INSTANCE.opticAimProgress(partialTick);
        float alpha = crosshairAlpha(opticAds);
        if (alpha <= 0.01F) return;

        long now = System.nanoTime();
        float dt = lastFrameNanos == 0L ? 1.0F / 60.0F
                : Math.clamp((now - lastFrameNanos) / 1_000_000_000.0F, 0.0F, 0.1F);
        lastFrameNanos = now;
        shotBloom *= (float) Math.exp(-9.5F * dt);

        CrosshairType type = selectType(definition, GunData.mode(gun));
        float spread = resolveSpread(minecraft.player, gun, definition, ads);
        float baseGap = type == CrosshairType.SINGLE_SMALL ? 2.0F
                : type == CrosshairType.SPREAD ? 4.5F : 2.75F;
        float targetGap = Math.clamp(baseGap + spread * 0.48F + shotBloom, baseGap, 15.0F);
        float response = targetGap > displayedGap ? 24.0F : 12.0F;
        displayedGap += (targetGap - displayedGap) * (1.0F - (float) Math.exp(-response * dt));

        drawCrosshair(graphics, alpha, type, displayedGap);

    }

    public static void onShot(GunDefinition definition) {
        float impulse = definition != null && definition.projectilesPerShot() > 1 ? 2.75F : 1.4F;
        shotBloom = Math.min(7.5F, shotBloom + impulse);
    }

    public static void clear() {
        displayedGap = 3.0F;
        shotBloom = 0.0F;
        lastFrameNanos = 0L;
    }

    static float crosshairAlpha(float opticAimProgress) {
        return 1.0F - smoothstep(0.03F, 0.42F,
                Math.clamp(opticAimProgress, 0.0F, 1.0F));
    }

    static CrosshairType selectType(GunDefinition definition, FireMode mode) {
        return selectType(definition == null ? 1 : definition.projectilesPerShot(),
                definition == null ? "" : definition.creativeCategory(), mode);
    }

    static CrosshairType selectType(int projectilesPerShot, String creativeCategory, FireMode mode) {
        if (projectilesPerShot > 1) return CrosshairType.SPREAD;
        String category = (creativeCategory == null ? "" : creativeCategory).toLowerCase(Locale.ROOT);
        if ("pistol".equals(category) || "sniper_rifle".equals(category)) {
            return CrosshairType.SINGLE_SMALL;
        }
        if (mode == FireMode.AUTO) return CrosshairType.AUTO;
        if (mode == FireMode.BURST) return CrosshairType.BURST;
        return CrosshairType.SINGLE;
    }

    static float resolveSpread(LocalPlayer player, ItemStack gun, GunDefinition definition, float aimingProgress) {
        if (player == null || definition == null || definition.inaccuracy() == null) return 0.0F;
        String key;
        float fallback;
        GunDefinition.InaccuracySettings settings = definition.inaccuracy();
        if (aimingProgress >= 0.999F) {
            key = "inaccuracy_aim";
            fallback = settings.aim();
        } else if (!player.isSwimming() && player.getPose() == Pose.SWIMMING) {
            key = "inaccuracy_lie";
            fallback = settings.lie();
        } else if (player.getPose() == Pose.CROUCHING) {
            key = "inaccuracy_sneak";
            fallback = settings.sneak();
        } else if (player.getDeltaMovement().length() > 0.05D) {
            key = "inaccuracy_move";
            fallback = settings.move();
        } else {
            key = "inaccuracy_stand";
            fallback = settings.stand();
        }
        return Math.max(0.0F, GunData.floatProperty(gun, key, fallback));
    }

    private static void drawCrosshair(GuiGraphicsExtractor graphics, float alpha, CrosshairType type, float gap) {
        var batch = new CrosshairQuadBatch(graphics, alpha);
        int x = graphics.guiWidth() / 2;
        int y = graphics.guiHeight() / 2;
        int offset = Math.round(gap);
        if (type != null) {
            switch (type) {
                case AUTO, BURST -> {
                    arms(batch, LINE, x, y, offset, 1, 6, false);
                    if (type == CrosshairType.BURST) {
                        arms(batch, TIC, x, y, Math.round(gap + 2), 1, 3, false);
                    }
                }
                case SINGLE -> arms(batch, TIC, x, y, offset, 1, 5, false);
                case SINGLE_SMALL -> arms(batch, TIC, x, y, offset, 1, 4, true);
                case SPREAD -> {
                    int width = Math.clamp(Math.round(7.0F + gap * 0.22F), 7, 10);
                    int height = Math.max(2, width / 3);
                    arms(batch, SEMI_CIRCLE, x, y,
                            -Math.round(gap + 1) - height, width, height, false);
                }
            }
        }
        batch.rotated(DOT, x, y, 0, -(DOT_RENDER_SIZE / 2), -(DOT_RENDER_SIZE / 2),
                DOT_RENDER_SIZE, DOT_RENDER_SIZE);
    }

    private static void arms(CrosshairQuadBatch batch, Identifier sprite, int x, int y,
                             int offset, int width, int height, boolean omitTop) {
        for (int turn = 0; turn < 4; turn++) {
            if (omitTop && turn == 2) continue;
            batch.rotated(sprite, x + 0.5F, y + 0.5F, turn, -width * 0.5F, offset,
                    width, height);
        }
    }

    private static float smoothstep(float edge0, float edge1, float value) {
        float t = Math.clamp((value - edge0) / (edge1 - edge0), 0.0F, 1.0F);
        return t * t * (3.0F - 2.0F * t);
    }

    private static Identifier sprite(String name) {
        return Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "gui/crosshair/" + name);
    }

    enum CrosshairType {
        AUTO,
        BURST,
        SINGLE,
        SINGLE_SMALL,
        SPREAD
    }
}

package com.sgr792.gwo.client.gui;

import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.modular.GunProperties;
import com.sgr792.gwo.modular.ModuleTree;
import java.util.List;
import java.util.Locale;
import net.minecraft.nbt.CompoundTag;

/** Compares the complete proposed build, including automatically removed dependencies. */
final class RefitStatComparison {
    private RefitStatComparison() {}

    static List<Row> compare(GunDefinition definition, List<ModuleTree.Unit> current,
                             List<ModuleTree.Unit> proposed) {
        CompoundTag before = GunProperties.recalculate(definition, ModuleTree.write(current));
        CompoundTag after = GunProperties.recalculate(definition, ModuleTree.write(proposed));
        return List.of(
                row("damage", before, after, false, ""),
                new Row("rpm", definition.rpm(), definition.rpm(), false, ""),
                row("range", before, after, false, " m"),
                row("muzzle_velocity", before, after, false, " m/s"),
                row("capacity", before, after, false, ""),
                row("inaccuracy_aim", before, after, true, ""),
                row("inaccuracy_stand", before, after, true, ""),
                row("weight", before, after, true, "x"),
                row("recoil_control", before, after, false, "x"),
                row("aiming_speed", before, after, false, "x"),
                row("stability", before, after, false, "x"),
                new Row("mobility", RefitStatDelta.mobility(before), RefitStatDelta.mobility(after), false, "x"),
                row("inaccuracy_move", before, after, true, ""));
    }

    private static Row row(String key, CompoundTag before, CompoundTag after, boolean lowerBetter, String unit) {
        return new Row(key, before.getFloatOr(key, 0.0F), after.getFloatOr(key, 0.0F), lowerBetter, unit);
    }

    static final class Row {
        private final String key, beforeText, afterText, deltaText;
        private final float before, after;
        private final boolean lowerBetter, changed;
        Row(String key, float before, float after, boolean lowerBetter, String unit) {
            this.key = key;
            this.before = before;
            this.after = after;
            this.lowerBetter = lowerBetter;
            this.beforeText = format(before) + unit;
            this.afterText = format(after) + unit;
            this.changed = !this.beforeText.equals(this.afterText);
            this.deltaText = changed ? String.format(Locale.ROOT, "%+.2f", after - before) : "";
        }
        String key() { return key; }
        float before() { return before; }
        float after() { return after; }
        boolean lowerBetter() { return lowerBetter; }
        String deltaText() { return deltaText; }
        float maximum() {
            return switch (key) {
                case "damage" -> 20;
                case "rpm" -> 1200;
                case "range" -> 160;
                case "muzzle_velocity" -> 1200;
                case "capacity" -> 100;
                case "inaccuracy_aim", "inaccuracy_stand", "inaccuracy_move" -> 10;
                default -> 2;
            };
        }
        boolean changed() { return changed; }
        int color() {
            if (!changed()) return 0xFFAAAAAA;
            return (lowerBetter ? after < before : after > before) ? 0xFF91BF96 : 0xFFD6948C;
        }
        String beforeText() { return beforeText; }
        String afterText() { return afterText; }
        private static String format(float value) {
            if (!Float.isFinite(value)) return "?";
            return String.format(Locale.ROOT, "%.2f", value).replaceAll("\\.?0+$", "");
        }
    }
}

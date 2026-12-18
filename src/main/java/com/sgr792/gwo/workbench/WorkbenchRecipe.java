package com.sgr792.gwo.workbench;

import com.google.gson.*;
import com.sgr792.gwo.GwoMod;
import com.sgr792.gwo.content.*;
import com.sgr792.gwo.item.GunData;

import net.minecraft.core.registries.*;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.*;

import java.util.*;

public record WorkbenchRecipe(
        Identifier id,
        String category,
        List<Input> inputs,
        String resultType,
        Identifier resultId,
        int count,
        int ticks,
        String json,
        String sourcePack) {
    public WorkbenchRecipe(
            Identifier id,
            String category,
            List<Input> inputs,
            String resultType,
            Identifier resultId,
            int count,
            int ticks,
            String json) {
        this(id, category, inputs, resultType, resultId, count, ticks, json, id.getNamespace());
    }

    public record Input(String kind, Identifier id, int count) {
        public boolean matches(ItemStack stack) {
            if (stack.isEmpty()) return false;
            return switch (kind) {
                case "item" -> stack.is(BuiltInRegistries.ITEM.getValue(id));
                case "tag" -> stack.is(TagKey.create(Registries.ITEM, id));
                case "ammo" -> stack.is(GwoMod.AMMO.get()) && id.equals(GunData.contentId(stack));
                case "attachment" ->
                        stack.is(GwoMod.ATTACHMENT.get())
                                && id.toString().equals(GunData.attachmentId(stack));
                default -> false;
            };
        }

        public ItemStack display() {
            if (kind.equals("item")) return new ItemStack(BuiltInRegistries.ITEM.getValue(id));
            if (kind.equals("tag"))
                return BuiltInRegistries.ITEM
                        .get(TagKey.create(Registries.ITEM, id))
                        .flatMap(set -> set.stream().findFirst())
                        .map(h -> new ItemStack(h))
                        .orElse(ItemStack.EMPTY);
            return make(kind, id, 1);
        }
    }

    public static WorkbenchRecipe parse(JsonObject o) {
        return parse(o, "");
    }

    static WorkbenchRecipe parse(JsonObject o, String sourcePack) {
        if (o.toString().length() > 8192)
            throw new IllegalArgumentException("recipe JSON too large");
        var id = Identifier.parse(o.get("id").getAsString());
        String kind = o.getAsJsonObject("result").get("type").getAsString();
        if (!Set.of("firearm", "ammo", "attachment").contains(kind))
            throw new IllegalArgumentException("result.type");
        String category = o.has("category") ? o.get("category").getAsString() : kind;
        if (!category.equals(kind))
            throw new IllegalArgumentException("category must match result.type");
        var a = o.getAsJsonArray("ingredients");
        if (a == null || a.isEmpty() || a.size() > 8)
            throw new IllegalArgumentException("ingredients: 1..8 required");
        List<Input> list = new ArrayList<>();
        for (var e : a) {
            var i = e.getAsJsonObject();
            List<String> keys =
                    List.of("item", "tag", "ammo", "attachment").stream().filter(i::has).toList();
            if (keys.size() != 1)
                throw new IllegalArgumentException("one ingredient selector required");
            String k = keys.getFirst();
            list.add(
                    new Input(
                            k,
                            Identifier.parse(i.get(k).getAsString()),
                            integer(i, "count", 1, 512)));
        }
        var out = o.getAsJsonObject("result");
        int count = integer(out, "count", 1, 64);
        if (!kind.equals("ammo") && count != 1)
            throw new IllegalArgumentException("non-ammo output count must be 1");
        return new WorkbenchRecipe(
                id,
                category,
                List.copyOf(list),
                kind,
                Identifier.parse(out.get("id").getAsString()),
                count,
                integer(o, "craft_time_ticks", 1, 32000),
                o.toString(),
                sourcePack.isEmpty() ? id.getNamespace() : sourcePack);
    }

    private static int integer(JsonObject o, String key, int min, int max) {
        double d = o.has(key) ? o.get(key).getAsDouble() : min;
        if (!Double.isFinite(d) || d != Math.rint(d) || d < min || d > max)
            throw new IllegalArgumentException(key + " out of range");
        return (int) d;
    }

    public ItemStack result() {
        return make(resultType, resultId, count);
    }

    public static ItemStack make(String kind, Identifier id, int count) {
        ItemStack stack;
        switch (kind) {
            case "firearm" -> {
                var d = WeaponContentRegistry.firearm(id);
                if (d == null) throw new IllegalArgumentException("Unknown firearm " + id);
                stack = GwoMod.firearmStack(d.runtime());
                GunData.initialize(stack, id, d.runtime());
            }
            case "ammo" -> {
                var d = AmmoContentRegistry.get(id);
                if (d == null || count > d.maxStackSize())
                    throw new IllegalArgumentException("Unknown ammo/count " + id);
                stack = new ItemStack(GwoMod.AMMO.get(), count);
                GunData.initializeContentItem(
                        stack, id, d.displayName().getString(), d.modelData());
            }
            case "attachment" -> {
                var entry =
                        CreativeContentIndex.current().attachments().stream()
                                .filter(a -> a.globalId().equals(id.toString()))
                                .findFirst()
                                .orElseThrow(
                                        () ->
                                                new IllegalArgumentException(
                                                        "Unknown attachment " + id));
                stack = new ItemStack(GwoMod.ATTACHMENT.get());
                GunData.initializeAttachmentItem(stack, entry.contentId(), entry.module());
            }
            default -> throw new IllegalArgumentException(kind);
        }
        return stack;
    }

    public int[] allocation(Inventory inventory) {
        return allocation(inventory, 1);
    }

    public int[] allocation(Inventory inventory, int batches) {
        return allocation(inventory, batches, null);
    }

    public int[] allocation(Inventory inventory, int batches, int[] available) {
        int[] stock = new int[36];
        int[] need = inputs.stream().mapToInt(input -> input.count() * batches).toArray();
        boolean[][] matches = new boolean[36][inputs.size()];
        for (int slot = 0; slot < stock.length; slot++) {
            var stack = inventory.getItem(slot);
            stock[slot] = stack.getCount();
            if (stack.isEmpty()) continue;
            for (int j = 0; j < inputs.size(); j++) {
                matches[slot][j] = inputs.get(j).matches(stack);
                if (available != null && matches[slot][j]) available[j] += stock[slot];
            }
        }
        return MaterialAllocation.plan(stock, need, matches);
    }
}

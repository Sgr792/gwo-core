package com.sgr792.gwo.workbench;

import com.google.gson.JsonParser;

import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.*;
import net.minecraft.world.entity.player.*;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.ItemStack;

import java.util.*;

public final class WorkbenchMenu extends AbstractContainerMenu {
    public final List<WorkbenchRecipe> recipes;
    public final List<ItemStack> results;
    private final WorkbenchEntity entity;
    private final BlockPos pos;
    public final ContainerData data;

    public WorkbenchMenu(int id, Inventory inv, WorkbenchEntity be, List<WorkbenchRecipe> recipes) {
        this(id, inv, be, recipes, recipes.stream().map(WorkbenchRecipe::result).toList());
    }

    WorkbenchMenu(
            int id,
            Inventory inv,
            WorkbenchEntity be,
            List<WorkbenchRecipe> recipes,
            List<ItemStack> previews) {
        this(
                id,
                inv,
                be.getBlockPos(),
                be,
                be,
                recipes,
                previews,
                new ContainerData() {
                    public int get(int i) {
                        return i == 0 ? be.progress : i == 1 ? be.total : be.active ? 1 : 0;
                    }

                    public void set(int i, int v) {}

                    public int getCount() {
                        return 3;
                    }
                });
    }

    private WorkbenchMenu(
            int id,
            Inventory inv,
            BlockPos pos,
            Container output,
            WorkbenchEntity be,
            List<WorkbenchRecipe> recipes,
            List<ItemStack> results,
            ContainerData data) {
        super(WorkbenchRegistration.MENU.get(), id);
        this.pos = pos;
        this.entity = be;
        this.recipes = recipes;
        this.results = results;
        this.data = data;
        addSlot(
                new Slot(output, 0, 252, 125, Slot.Section.RESULT) {
                    @Override
                    public boolean mayPlace(ItemStack s) {
                        return false;
                    }
                });
        for (int row = 0; row < 3; row++)
            for (int col = 0; col < 9; col++)
                addSlot(new Slot(inv, col + row * 9 + 9, 70 + col * 18, 150 + row * 18, Slot.Section.INVENTORY));
        for (int col = 0; col < 9; col++) addSlot(new Slot(inv, col, 70 + col * 18, 208, Slot.Section.HOTBAR));
        addDataSlots(data);
    }

    public void layout(int inventoryX, int inventoryY, int outputX, int outputY) {
        for (int i = 0; i < slots.size(); i++) {
            Slot old = slots.get(i);
            int x = i == 0 ? outputX : inventoryX + (i <= 27 ? (i - 1) % 9 : i - 28) * 18;
            int y = i == 0 ? outputY : inventoryY + (i <= 27 ? (i - 1) / 9 * 18 : 58);
            Slot next =
                    i == 0
                            ? new Slot(old.container, old.getContainerSlot(), x, y, old.getSection()) {
                                @Override
                                public boolean mayPlace(ItemStack s) {
                                    return false;
                                }
                            }
                            : new Slot(old.container, old.getContainerSlot(), x, y, old.getSection());
            next.index = i;
            slots.set(i, next);
        }
    }

    private static java.lang.ref.WeakReference<net.minecraft.world.level.Level> clientLevel;
    private static WorkbenchCatalog decoded;

    public static WorkbenchMenu client(int id, Inventory inv, RegistryFriendlyByteBuf buf) {
        BlockPos pos = buf.readBlockPos();
        int length = buf.readableBytes();
        if (length > WorkbenchCatalog.MAX_PAYLOAD_BYTES)
            throw new IllegalArgumentException("Workbench menu exceeds 1 MB");
        if (decoded != null
                && clientLevel.get() == inv.player.level()
                && length == decoded.payload().length
                && buf.nioBuffer().mismatch(java.nio.ByteBuffer.wrap(decoded.payload())) == -1) {
            buf.skipBytes(length);
            return new WorkbenchMenu(
                    id,
                    inv,
                    pos,
                    new SimpleContainer(1),
                    null,
                    decoded.recipes(),
                    decoded.copyPreviews(),
                    new SimpleContainerData(3));
        }
        byte[] payload = new byte[length];
        buf.getBytes(buf.readerIndex(), payload);
        int n = buf.readVarInt();
        if (n < 0 || n > 512) throw new IllegalArgumentException("recipe count");
        List<com.google.gson.JsonObject> definitions = new ArrayList<>(n);
        List<ItemStack> results = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            definitions.add(JsonParser.parseString(buf.readUtf(8192)).getAsJsonObject());
            results.add(ItemStack.STREAM_CODEC.decode(buf));
        }
        // Older servers end their menu payload immediately after the recipe/stack pairs.
        boolean hasSources = buf.isReadable();
        List<WorkbenchRecipe> recipes = new ArrayList<>(n);
        for (var definition : definitions)
            recipes.add(WorkbenchRecipe.parse(definition, hasSources ? buf.readUtf(255) : ""));
        decoded = new WorkbenchCatalog(List.copyOf(recipes), List.copyOf(results), payload);
        clientLevel = new java.lang.ref.WeakReference<>(inv.player.level());
        return new WorkbenchMenu(
                id,
                inv,
                pos,
                new SimpleContainer(1),
                null,
                decoded.recipes(),
                decoded.copyPreviews(),
                new SimpleContainerData(3));
    }

    @Override
    public boolean stillValid(Player p) {
        return entity == null
                ? p.level().getBlockState(pos).is(WorkbenchRegistration.BLOCK.get())
                : entity.stillValid(p);
    }

    public BlockPos workbenchPos() {
        return pos;
    }

    // Crafting is only requested through the verified WorkbenchCraftPayload handler.
    public boolean craft(Player p, int index, int batches) {
        return entity != null
                && index >= 0
                && index < recipes.size()
                && entity.start(p, recipes.get(index), batches);
    }

    @Override
    public ItemStack quickMoveStack(Player p, int index) {
        if (index != 0) return ItemStack.EMPTY;
        Slot slot = slots.getFirst();
        if (!slot.hasItem()) return ItemStack.EMPTY;
        ItemStack stack = slot.getItem(), copy = stack.copy();
        if (!moveItemStackTo(stack, 1, 37, true)) return ItemStack.EMPTY;
        if (stack.isEmpty()) slot.setByPlayer(ItemStack.EMPTY);
        else slot.setChanged();
        slot.onTake(p, stack);
        return copy;
    }
}

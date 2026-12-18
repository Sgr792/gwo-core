package com.sgr792.gwo.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.sgr792.gwo.content.AmmoContentRegistry;
import com.sgr792.gwo.content.CreativeContentIndex;
import com.sgr792.gwo.mixin.FontAccessor;
import com.sgr792.gwo.network.ModPayloads.WorkbenchCraftPayload;
import com.sgr792.gwo.workbench.WorkbenchLayout;
import com.sgr792.gwo.workbench.WorkbenchMenu;
import com.sgr792.gwo.workbench.WorkbenchRecipe;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.client.gui.components.inventory.SlotWidget;
import net.minecraft.world.item.ItemStack;
import com.mojang.blaze3d.platform.InputConstants;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static com.sgr792.gwo.client.WorkbenchTypography.Face.*;
import static com.sgr792.gwo.workbench.WorkbenchLayout.*;

@net.neoforged.fml.common.EventBusSubscriber(modid = "gwo", value = net.neoforged.api.distmarker.Dist.CLIENT)
public final class WorkbenchScreen extends AbstractContainerScreen<WorkbenchMenu> {
    private static final Identifier SHADE = Identifier.parse("gwo:textures/gui/workbench/worktop_shade.png");
    private static final String[] CATEGORIES = {"firearm", "attachment", "ammo"};
    private static final int CATALOG_BAR = 151, PAGER = RIGHT - 126, ARROW = 24;
    private static final int TEXT = 0xffebede7, MUTED = 0xffc0c9c6, RULE = 0x5083918a, ACCENT = 0xffdbb472;
    private WorkbenchView view;
    private final List<Button> tabs = new ArrayList<>(), rows = new ArrayList<>();
    private final Map<String, String> slots = new HashMap<>();
    private final Map<Identifier, CreativeContentIndex.GunEntry> guns = new HashMap<>();
    private WorkbenchLayout layout;
    private WorkbenchTypography type;
    private Button filter, find, closeSearch, previous, next, minus, plus, craft, back;
    private EditBox search;
    private Button packFilter;
    private List<String> packs = List.of();
    private String selectedPack = "";
    private boolean choosingPack;
    private int recipeScroll;
    private List<Integer> filtered = List.of();
    private List<String> types = List.of("");
    private int category, selected = -1, scroll, batches = 1, subtype;
    private boolean searching, inventoryOpen, outputVisible;
    private boolean skipSearchSlash, previewPressed, pickupPressed;
    private long previewClick;
    private double clickX, clickY;

    public WorkbenchScreen(WorkbenchMenu menu, Inventory inv, Component title) { super(menu, inv, title); }
    private Component tr(String key, Object... args) { return Component.translatable("screen.gwo.workbench." + key, args); }
    private int px(int design) { return layout.gui(design); }

    // Vanilla widgets handle focus, narration and activation. Their painted bounds share the design coordinates.
    private Button control(int x, int y, int w, int h, Component label, Button.OnPress action) {
        return addRenderableWidget(new Button(px(x), px(y), px(x+w)-px(x), px(y+h)-px(y), label, action, n -> n.get()) {
            @Override protected void extractContents(GuiGraphicsExtractor g) {}
        });
    }

    @Override protected void init() {
        String query = search == null ? "" : search.getValue();
        layout = WorkbenchLayout.fit(width, height);
        super.init();
        if (view == null && minecraft.level != null) view = WorkbenchView.open(this, minecraft.level, menu.workbenchPos());
        if (type != null) type.close();
        minecraft.getTextureManager().getTexture(SHADE);
        type = new WorkbenchTypography(layout.scale() * minecraft.getWindow().getGuiScale());
        tabs.clear(); rows.clear(); slots.clear(); guns.clear();
        var packNames = new ArrayList<String>();
        packNames.add("");
        menu.recipes.stream().map(WorkbenchRecipe::sourcePack).distinct().sorted(String.CASE_INSENSITIVE_ORDER)
                .forEach(packNames::add);
        packs = List.copyOf(packNames);
        packFilter = control(LEFT, 17, RIGHT-LEFT, 28, packLabel(selectedPack), b -> showPacks(!choosingPack));
        var content = CreativeContentIndex.current();
        for (var entry : content.guns()) guns.put(entry.contentId(), entry);
        for (var entry : content.attachments()) slots.put(entry.globalId(), entry.module().slot());
        int x = LEFT;
        for (int i = 0; i < CATEGORIES.length; i++) {
            int index = i;
            var name = tr(CATEGORIES[i]);
            int w = type.width(TAB, name.getString());
            tabs.add(control(x, 108, w, 40, name, b -> {
                choosingPack = false;
                category = index; subtype = scroll = 0;
                rebuildTypes(); refresh();
            }));
            x += w + 30;
        }
        filter = control(RIGHT-130, 108, 130, 35, Component.empty(), b -> {
            subtype = (subtype + 1) % types.size(); scroll = 0; refresh();
        });
        find = control(LEFT, CATALOG_BAR, PAGER-LEFT-8, 30, tr("search"), b -> showSearch(true));
        closeSearch = control(PAGER-30, CATALOG_BAR, 22, 30, Component.translatable("gui.cancel"), b -> showSearch(false));
        previous = control(PAGER, CATALOG_BAR, ARROW, 30, Component.translatable("spectatorMenu.previous_page"), b -> movePage(-1));
        next = control(RIGHT-ARROW, CATALOG_BAR, ARROW, 30, Component.translatable("spectatorMenu.next_page"), b -> movePage(1));
        Font inputFont = font instanceof FontAccessor accessor
                ? new Font(new Font.Provider() {
                    @Override public net.minecraft.client.gui.GlyphSource glyphs(net.minecraft.network.chat.FontDescription id) {
                        return accessor.gwo$provider().glyphs(id.equals(net.minecraft.network.chat.FontDescription.DEFAULT)
                                ? new net.minecraft.network.chat.FontDescription.Resource(Identifier.parse("gwo:workbench/body")) : id);
                    }
                    @Override public net.minecraft.client.gui.font.glyphs.EffectGlyph effect() {
                        return accessor.gwo$provider().effect();
                    }
                }) : font;
        search = new EditBox(inputFont, px(LEFT+4), px(CATALOG_BAR+7), px(PAGER-LEFT-38), Math.max(10,px(20)), tr("search"));
        search.setBordered(false); search.setTextShadow(false); search.setHint(tr("search")); search.setValue(query);
        search.setVisible(searching); addRenderableWidget(search);
        search.setResponder(v -> { scroll = 0; refresh(); });
        for (int i = 0; i < layout.rows(0); i++) {
            int row = i;
            rows.add(control(LEFT, LIST_Y + i * ROW, RIGHT-LEFT, ROW, Component.empty(), b -> {
                if (choosingPack) {
                    String pack = packs.get(scroll + row);
                    if (!selectedPack.equals(pack)) {
                        selectedPack = pack;
                        recipeScroll = subtype = 0;
                        rebuildTypes();
                    }
                    showPacks(false);
                } else {
                    select(filtered.get(scroll+row));
                    scrollTo(Math.max(scroll, scroll+row-pageSize()+1));
                    updateCraft();
                }
            }));
        }
        minus = control(LEFT, 0, 28, 24, Component.literal("−"), b -> changeBatches(-1));
        plus = control(LEFT+91, 0, 28, 24, Component.literal("+"), b -> changeBatches(1));
        craft = control(LEFT, layout.footerY()-3, 73, 28, tr("make"), b -> activate());
        back = control(140, layout.footerY()-3, 68, 28, Component.translatable("gui.back"), b -> {
            if (choosingPack) showPacks(false);
            else onClose();
        });
        rebuildTypes(); refresh(); layoutSlots();
        if (search.isVisible()) setFocused(search);
    }

    private Component packLabel(String pack) {
        return pack.isEmpty() ? Component.translatable("creative.gwo.all_packs") : Component.literal(pack);
    }

    private void showPacks(boolean open) {
        if (choosingPack == open) return;
        choosingPack = open;
        if (open) {
            recipeScroll = scroll;
            scroll = Math.max(0, packs.indexOf(selectedPack));
        } else {
            scroll = recipeScroll;
        }
        refresh();
        setFocused(open ? rows.get(packs.indexOf(selectedPack) - scroll) : packFilter);
    }

    private void showSearch(boolean open) {
        searching = open;
        search.setVisible(open); closeSearch.setVisible(search.isVisible());
        find.setVisible(!open);
        if (open) setFocused(search);
        else { search.setValue(""); setFocused(null); }
    }

    private void rebuildTypes() {
        var group = new ArrayList<String>();
        group.add("");
        if (category == 1) for (var r : menu.recipes) {
            String slot = slots.get(r.resultId().toString());
            if (inPack(r) && r.category().equals("attachment") && slot != null && !group.contains(slot)) group.add(slot);
        }
        types = List.copyOf(group); subtype = Math.min(subtype, types.size()-1);
    }

    private boolean inPack(WorkbenchRecipe recipe) {
        return selectedPack.isEmpty() || selectedPack.equals(recipe.sourcePack());
    }

    private void select(int index) {
        if (selected == index) return;
        selected = index; batches = 1;
        if (view != null) view.reset();
    }

    private void refresh() {
        String query = search.getValue().strip().toLowerCase(Locale.ROOT);
        var matches = new ArrayList<Integer>();
        for (int i=0; i<menu.recipes.size(); i++) {
            var r = menu.recipes.get(i); String id = r.resultId().toString();
            if (!inPack(r) || !r.category().equals(CATEGORIES[category])) continue;
            if (subtype > 0 && !types.get(subtype).equals(slots.get(id))) continue;
            if (id.contains(query) || menu.results.get(i).getHoverName().getString().toLowerCase(Locale.ROOT).contains(query)) matches.add(i);
        }
        if (category == 0) matches.sort(Comparator.<Integer, Boolean>comparing(
                i -> !menu.recipes.get(i).resultId().getNamespace().equals("gwo_weapon")).thenComparingInt(i -> {
            var gun = guns.get(menu.recipes.get(i).resultId());
            return gun == null ? Integer.MAX_VALUE : gun.sort();
        }).thenComparing(i -> menu.recipes.get(i).resultId().toString(), Comparator.reverseOrder()));
        filtered = List.copyOf(matches);
        if (!matches.contains(selected)) select(matches.isEmpty() ? -1 : matches.getFirst());
        scrollTo(scroll);
        packFilter.setMessage(packLabel(selectedPack));
        filter.setVisible(!choosingPack && category == 1 && types.size() > 1);
        if (filter.isVisible()) filter.setMessage(subtype == 0 ? tr("all") : tr("type." + types.get(subtype)));
        find.setVisible(!choosingPack && !searching);
        search.setVisible(!choosingPack && searching); closeSearch.setVisible(search.isVisible());
        updateCraft();
    }

    private void scrollTo(int offset) {
        int size = catalogSize();
        int capacity = pageSize();
        int max = Math.max(0, size-capacity);
        scroll = Math.clamp(offset, 0, max);
        for (int i=0; i<rows.size(); i++) {
            var b=rows.get(i); b.setVisible(i<capacity && i+scroll<size);
            if (b.isVisible()) b.setMessage(choosingPack ? packLabel(packs.get(scroll+i))
                    : menu.results.get(filtered.get(scroll+i)).getHoverName());
        }
        previous.setVisible(max > 0); next.setVisible(previous.isVisible());
        previous.active = scroll > 0;
        next.active = scroll < max;
    }

    private int catalogSize() { return choosingPack ? packs.size() : filtered.size(); }

    private int materialCount() {
        return choosingPack || selected < 0 ? 0 : menu.recipes.get(selected).inputs().size();
    }

    private int pageSize() { return layout.rows(materialCount()); }

    private void movePage(int direction) { scrollTo(scroll + direction * pageSize()); }

    private int maxBatches() {
        if (selected < 0) return 1;
        var r=menu.recipes.get(selected);
        if (!r.resultType().equals("ammo")) return 1;
        var ammo=AmmoContentRegistry.get(r.resultId());
        int limit=Math.min(menu.results.get(selected).getMaxStackSize(), ammo == null ? 64 : ammo.maxStackSize());
        return Math.max(1, Math.min(limit/r.count(), 32000/r.ticks()));
    }

    private void changeBatches(int delta) { batches = Math.clamp(batches+delta, 1, maxBatches()); updateCraft(); }

    private WorkbenchRecipe materialRecipe;
    private int materialBatches;
    private final ItemStack[] observedInventory = new ItemStack[36];
    private int inventoryChanges;
    private int inventoryStateId;
    private boolean inventoryDirty;
    private int inventoryRecheck;
    private int[] availableMaterials;
    private List<ItemStack> materialIcons = List.of();
    private boolean canMake;
    private long materialTagVersion;

    private void refreshMaterials(WorkbenchRecipe recipe) {
        var inventory = minecraft.player.getInventory();
        int changes = inventory.getTimesChanged();
        int state = menu.getStateId();
        boolean changed = recipe != materialRecipe || materialBatches != batches || materialTagVersion != tagVersion;
        if (inventoryDirty || changes != inventoryChanges || state != inventoryStateId || inventoryRecheck == 0) {
            inventoryChanges = changes;
            inventoryStateId = state;
            inventoryDirty = false;
            // Some client inventory updates bypass setChanged and the menu state ID.
            inventoryRecheck = 10;
            for (int slot = 0; slot < observedInventory.length; slot++) {
                var stack = inventory.getItem(slot);
                if (observedInventory[slot] == null || !ItemStack.matches(observedInventory[slot], stack)) {
                    observedInventory[slot] = stack.copy();
                    changed = true;
                }
            }
        }
        if (!changed) return;
        if (recipe != materialRecipe || materialTagVersion != tagVersion) {
            materialIcons = recipe.inputs().stream().map(WorkbenchRecipe.Input::display).toList();
        }
        materialTagVersion = tagVersion;
        materialRecipe = recipe;
        materialBatches = batches;
        availableMaterials = new int[recipe.inputs().size()];
        canMake = recipe.allocation(inventory, batches, availableMaterials) != null;
    }

    private static volatile long tagVersion;
    @net.neoforged.bus.api.SubscribeEvent
    public static void invalidateIngredientTags(net.neoforged.neoforge.event.TagsUpdatedEvent event) {
        if (event instanceof net.neoforged.neoforge.event.TagsUpdatedEvent.ClientPacketReceived) tagVersion++;
    }

    private void updateCraft() {
        batches = Math.min(batches, maxBatches());
        boolean idle=menu.data.get(2)==0, output=menu.getSlot(0).hasItem();
        if (selected >= 0) refreshMaterials(menu.recipes.get(selected));
        craft.setVisible(!output);
        craft.active=!output && !choosingPack && idle && selected>=0 && (minecraft.player.isCreative()
                || canMake);
        craft.setMessage(tr(idle ? "make" : "working"));
        int cw = 45+type.width(FOOT, craft.getMessage().getString());
        craft.setWidth(px(cw));
        back.setX(px(output ? LEFT : LEFT+cw+24));
        back.setWidth(px(38+type.width(FOOT,back.getMessage().getString())));
        minus.setVisible(!choosingPack && selected>=0 && category==2); plus.setVisible(minus.isVisible());
        if (minus.isVisible()) {
            int y=layout.timeRule(filtered.size(),menu.recipes.get(selected).inputs().size())+34;
            minus.setY(px(y)); plus.setY(px(y));
        }
        minus.active=idle && batches>1; plus.active=idle && batches<maxBatches();
        if (outputVisible!=output) layoutSlots();
    }

    private void activate() {
        if (menu.getSlot(0).hasItem()) {
            collectOutput();
        } else if (craft.active && selected>=0 && minecraft.gameMode!=null) {
            net.neoforged.neoforge.client.network.ClientPacketDistributor.sendToServer(new WorkbenchCraftPayload(menu.containerId,selected,batches));
        }
    }

    private void collectOutput() {
        if (minecraft.gameMode!=null && menu.data.get(2)==0 && menu.getSlot(0).hasItem())
            slotClicked(outputWidget, 0, 0, ContainerInput.QUICK_MOVE);
    }

    private SlotWidget outputWidget;

    @Override protected boolean hasClickedOutside(double x, double y) {
        return x < 0 || y < 0 || x >= width || y >= height;
    }

    @Override protected void updateSlotWidgets() {
        leftPos = topPos = 0;
        var widgets = new java.util.ArrayList<SlotWidget>();
        for (var slot : menu.slots) {
            widgets.add(new SlotWidget(slot, minecraft, width, 0, 0, SlotWidget.defaultTooltip(minecraft)));
        }
        outputWidget = widgets.getFirst();
        setSlotWidgets(widgets);
    }

    @Override protected void slotClicked(SlotWidget widget, int slotId, int mouseButton, ContainerInput type) {
        Slot slot = widget == null ? null : widget.slot();
        boolean revealInventory = !inventoryOpen && slot != null && slot.index == 0 && slot.hasItem()
                && (type == ContainerInput.PICKUP || type == ContainerInput.QUICK_MOVE || type == ContainerInput.SWAP);
        super.slotClicked(widget, slotId, mouseButton, type);
        inventoryDirty = true;
        if (slot != null && slot.index == 0) {
            if (revealInventory) inventoryOpen = true;
            layoutSlots();
            updateCraft();
        }
    }

    private int inventoryX() { return Math.max(4, width-170-px(20)); }
    private int inventoryY() { return height-83; }
    private void layoutSlots() {
        outputVisible=menu.getSlot(0).hasItem();
        menu.layout(inventoryX(),inventoryOpen?inventoryY():height+32,0,height+32);
        updateSlotWidgets();
    }
    @Override protected void containerTick() {
        super.containerTick();
        if (inventoryRecheck > 0) inventoryRecheck--;
        // The open-menu packet can arrive a tick before the table's chunk/block update.
        if (minecraft.level != null && (view == null || WorkbenchView.active() != view)) {
            view = WorkbenchView.open(this, minecraft.level, menu.workbenchPos());
        }
        updateCraft();
    }

    private void background(GuiGraphicsExtractor g, Identifier id) {
        float scale=Math.max(width/1280f,height/720f);
        int w=Math.round(1280*scale), h=Math.round(720*scale);
        g.blit(net.minecraft.client.gui.GuiPipeline.TEXTURED, id, (width-w)/2, (height-h)/2, 0, 0, w, h, 1280, 720, 1280, 720);
    }

    private int previewRight() { return width-px(60); }
    private int previewTop() { return px(130); }

    ItemStack selectedStack() {
        return selected < 0 ? ItemStack.EMPTY : menu.results.get(selected);
    }

    @Override public void extractBackground(GuiGraphicsExtractor g) {
        renderBg(g, g.partialTicks(), g.mouseX(), g.mouseY());
    }

    private void renderBg(GuiGraphicsExtractor g,float dt,int mx,int my) {
        background(g,SHADE);
        g.pose().pushMatrix(); g.pose().scale(layout.scale(),layout.scale());
        drawPage(g,layout.at(mx),layout.at(my));
        g.pose().popMatrix();
        if (inventoryOpen) {
            int x=inventoryX(), y=inventoryY();
            g.fill(x-5,y-17,x+165,y+78,0xf2192124);
            g.text(font,playerInventoryTitle,x,y-13,TEXT,false);
            for (int i=1;i<menu.slots.size();i++) { var b=menu.getSlot(i); g.outline(b.x-1,b.y-1,18,18,RULE); }
        }
    }


    private void drawPage(GuiGraphicsExtractor g,int mx,int my) {
        String packCaption = packFilter.getMessage().getString();
        if (!selectedPack.isEmpty()) packCaption = Component.translatable("creative.gwo.packs").getString() + "  ·  " + packCaption;
        g.enableScissor(px(LEFT),px(17),px(RIGHT-20),px(45));
        type.draw(g,TAB,packCaption,LEFT,37,choosingPack || (packFilter.isHovered() || packFilter.isFocused()) ? TEXT : MUTED);
        g.disableScissor();
        type.draw(g,TAB,choosingPack ? "▴" : "▾",RIGHT-14,37,ACCENT);
        g.fill(LEFT,44,RIGHT,45,RULE);
        type.draw(g,TITLE,tr("title").getString(),LEFT,87,TEXT);
        int x=LEFT;
        g.fill(LEFT,145,RIGHT,146,0x69879392);
        for (int i=0;i<tabs.size();i++) {
            String name=tabs.get(i).getMessage().getString();int w=type.width(TAB,name);
            type.draw(g,i==category?ACTIVE_TAB:TAB,name,x,130,i==category?0xffedf0e9:0xffb6bdbb);
            if (i==category) g.fill(x,144,x+w,146,ACCENT);
            x+=w+30;
        }
        int size=catalogSize();
        if (filter.isVisible()) {
            String group = filter.getMessage().getString() + " ›";
            type.draw(g,LABEL,group,RIGHT-type.width(LABEL,group),130,MUTED);
        }
        if (choosingPack) type.draw(g,LABEL,Component.translatable("creative.gwo.packs").getString(),LEFT,CATALOG_BAR+20,ACCENT);
        else if (!searching) type.draw(g,LABEL,find.getMessage().getString(),LEFT,CATALOG_BAR+20,MUTED);
        else type.draw(g,TAB,"×",PAGER-24,CATALOG_BAR+20,TEXT);
        g.fill(LEFT,CATALOG_BAR+27,PAGER-8,CATALOG_BAR+28,searching?ACCENT:RULE);
        if (next.isVisible()) {
            String range = (scroll+1)+"–"+(scroll+pageSize())+" / "+size;
            type.draw(g,COUNT,"‹",PAGER+8,CATALOG_BAR+21,previous.active?TEXT:RULE);
            type.draw(g,TIME,range,(PAGER+RIGHT-type.width(TIME,range))/2,CATALOG_BAR+20,MUTED);
            type.draw(g,COUNT,"›",RIGHT-15,CATALOG_BAR+21,next.active?TEXT:RULE);
        }
        for (int i=0;i<Math.min(pageSize(),size-scroll);i++) {
            int y=LIST_Y+i*ROW;
            boolean active=choosingPack ? selectedPack.equals(packs.get(scroll+i)) : filtered.get(scroll+i)==selected;
            if (active) { g.fill(LEFT,y,RIGHT,y+ROW,0xffd9dfda);g.fill(LEFT,y,LEFT+4,y+ROW,0xffe5b46e); }
            else if (mx>=LEFT && mx<RIGHT && my>=y && my<y+ROW) g.fill(LEFT,y,RIGHT,y+ROW,0x37465655);
            g.enableScissor(px(LEFT),px(y),px(RIGHT),px(y+ROW));
            type.draw(g,choosingPack?MATERIAL:ITEM,rows.get(i).getMessage().getString(),LEFT+10,y+23,active?0xff192428:0xffc0c9c9);
            if (choosingPack && rows.get(i).isFocused()) g.outline(LEFT,y,RIGHT-LEFT,ROW,ACCENT);
            g.disableScissor();
        }
        int bottom = layout.listBottom(size,materialCount());
        if (size>0) g.fill(LEFT,bottom,RIGHT,bottom+1,RULE);
        else type.draw(g,LABEL,tr("empty").getString(),LEFT,LIST_Y+20,MUTED);
        scrollBar(g, LIST_Y, bottom-LIST_Y, pageSize(), size, scroll);
        if (!choosingPack && selected>=0) drawMaterials(g,menu.recipes.get(selected));
        if (!choosingPack && (selected>=0 || menu.data.get(2)!=0)) drawTime(g);
        if (plus.isVisible()) {
            int y=layout.timeRule(size,menu.recipes.get(selected).inputs().size())+51;
            type.draw(g,COUNT,"−",LEFT+5,y,minus.active?TEXT:MUTED);
            type.draw(g,MATERIAL,tr("quantity",menu.recipes.get(selected).count()*batches).getString(),LEFT+31,y,TEXT);
            type.draw(g,COUNT,"+",LEFT+96,y,plus.active?TEXT:MUTED);
        }
        int y=layout.footerY();
        int bx=LEFT;
        if (!outputVisible) {
            keycap(g,"Enter",LEFT,y,39);
            type.draw(g,FOOT,craft.getMessage().getString(),LEFT+45,y+16,craft.active?0xffe3e8e4:0xff909896);
            bx+=45+type.width(FOOT,craft.getMessage().getString())+24;
        }
        keycap(g,"Esc",bx,y,30);
        type.draw(g,FOOT,back.getMessage().getString(),bx+36,y+16,0xffe3e8e4);
    }

    private void keycap(GuiGraphicsExtractor g,String key,int x,int y,int w) {
        if (type.drawAuthored(g, KEY, key, x, y, TEXT)) return;
        g.outline(x,y,w,21,0xff9eaba9);
        g.fill(x,y+19,x+w,y+20,0xff9eaba9);
        type.draw(g,KEY,key,x+(w-type.width(KEY,key))/2,y+15,TEXT);
    }

    private void drawMaterials(GuiGraphicsExtractor g,WorkbenchRecipe recipe) {
        var inputs=recipe.inputs();
        int count=filtered.size(), first=layout.materialTop(count,inputs.size());
        int heading=layout.materialHeader(count,inputs.size());
        String materials=tr("materials").getString(), name=selectedStack().getHoverName().getString();
        type.draw(g,LABEL,materials,LEFT,heading,MUTED);
        int detailX=LEFT+type.width(LABEL,materials)+14;
        g.enableScissor(px(detailX),px(heading-20),px(RIGHT),px(heading+5));
        type.draw(g,LABEL,name,Math.max(detailX,RIGHT-type.width(LABEL,name)),heading,TEXT);
        g.disableScissor();
        for(int row=0;row<inputs.size();row++){
            var input=inputs.get(row);var icon=materialIcons.get(row);int y=first+row*MATERIAL_ROW;
            g.pose().pushMatrix();g.pose().translate(LEFT,y+5);g.pose().scale(1.25f,1.25f);g.item(icon,0,0);g.pose().popMatrix();
            int have=availableMaterials[row];
            int need=input.count()*batches;
            String owned=minecraft.player.isCreative()?"∞":Integer.toString(have), required=" / "+need;
            int rx=RIGHT-type.width(COUNT,required), cx=rx-type.width(COUNT,owned);
            g.enableScissor(px(LEFT+30),px(y),px(Math.max(LEFT+31,cx-8)),px(y+MATERIAL_ROW));
            type.draw(g,MATERIAL,icon.isEmpty()?input.id().getPath():icon.getHoverName().getString(),LEFT+30,y+21,0xffe6eae3);
            g.disableScissor();
            type.draw(g,COUNT,owned,cx,y+20,!minecraft.player.isCreative()&&have<need?0xfff1a18c:TEXT);
            type.draw(g,COUNT,required,rx,y+20,0xffaab6b6);
        }
    }

    private void drawTime(GuiGraphicsExtractor g) {
        var r=selected<0?null:menu.recipes.get(selected);
        int y=layout.timeRule(filtered.size(),r==null?0:r.inputs().size());
        g.fill(LEFT,y,RIGHT,y+1,RULE);
        int total=menu.data.get(1), done=menu.data.get(0);
        boolean working=menu.data.get(2)!=0;
        int ticks=working?Math.max(0,total-done):r.ticks()*batches;
        String seconds=ticks%20==0?Integer.toString(ticks/20):String.format(Locale.ROOT,"%.1f",ticks/20f);
        String duration=tr("seconds",seconds).getString();
        type.draw(g,TIME,tr("duration").getString(),LEFT,y+23,0xffbec7c4);
        type.draw(g,TIME,duration,RIGHT-type.width(TIME,duration),y+23,0xffbec7c4);
        if(working&&total>0)g.fill(LEFT,y,LEFT+(RIGHT-LEFT)*done/total,y+2,ACCENT);
    }

    private static void scrollBar(GuiGraphicsExtractor g,int y,int h,int visible,int total,int offset){
        if(total<=visible)return;
        int thumb=Math.max(6,h*visible/total), top=y+(h-thumb)*offset/(total-visible);
        g.fill(RIGHT-2,top,RIGHT,top+thumb,ACCENT);
    }

    @Override protected void extractLabels(GuiGraphicsExtractor g) {}
    @Override public void extractRenderState(GuiGraphicsExtractor g) {
        int mx = g.mouseX(), my = g.mouseY();
        float dt = g.partialTicks();
        if (view == null || !view.ready()) return;
        super.extractRenderState(g);
        if (!previewPressed && overOutput(mx,my)) {
            g.setTooltipForNextFrame(tr("take"),mx,my);
            return;
        }
        int x=layout.at(mx),y=layout.at(my);
        if(x<LEFT||x>=RIGHT)return;
        int row=(y-LIST_Y)/ROW;
        if(y>=LIST_Y && row<pageSize() && row+scroll<catalogSize()){
            if (choosingPack) g.setTooltipForNextFrame(rows.get(row).getMessage(),mx,my);
            else g.setTooltipForNextFrame(font,menu.results.get(filtered.get(row+scroll)),mx,my);
        }else if(packFilter.isMouseOver(mx,my)){
            g.setTooltipForNextFrame(packFilter.getMessage(),mx,my);
        }else if(find.isVisible() && find.isMouseOver(mx,my)){
            g.setTooltipForNextFrame(tr("search_hint"),mx,my);
        }else if(filter.isVisible() && filter.isMouseOver(mx,my)){
            g.setTooltipForNextFrame(tr("filter_hint"),mx,my);
        }else{
            int count=materialCount();
            int top=layout.materialTop(filtered.size(),count);
            if(y>=top && y<top+count*MATERIAL_ROW)
                g.setTooltipForNextFrame(font,menu.recipes.get(selected).inputs().get((y-top)/MATERIAL_ROW).display(),mx,my);
        }
    }

    private boolean overInventory(double x,double y) {
        return inventoryOpen && x>=inventoryX()-5 && x<inventoryX()+165 && y>=inventoryY()-17 && y<inventoryY()+78;
    }
    private boolean overOutput(double x,double y) {
        return outputVisible && x>=px(RIGHT+6) && !overInventory(x,y) && menu.getCarried().isEmpty()
                && view != null && view.overOutput(x,y);
    }
    private boolean inPreview(double x,double y){
        return (selected>=0 || outputVisible) && x>=px(RIGHT+6) && x<previewRight() && y>=previewTop()
                && y<height-px(58) && !overInventory(x,y);
    }
    @Override public boolean mouseScrolled(double x,double y,double dx,double dy){
        if (view == null || !view.ready()) return true;
        int mx=layout.at(x),my=layout.at(y),dir=(int)Math.signum(dy);
        if(mx>=LEFT&&mx<RIGHT&&my>=LIST_Y&&my<layout.listBottom(catalogSize(),materialCount())){scrollTo(scroll-dir);return true;}
        if(inPreview(x,y)){view.zoom(dy);return true;}
        return super.mouseScrolled(x,y,dx,dy);
    }
    @Override public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent event, boolean doubleClick) {
        double x = event.x(), y = event.y();
        int b = event.button();
        if (view == null || !view.ready()) return true;
        if (event.isLeftMouse() && find.isVisible() && find.isMouseOver(x,y)) { showSearch(true); return true; }
        if (event.isLeftMouse() && closeSearch.isVisible() && closeSearch.isMouseOver(x,y)) { showSearch(false); return true; }
        if (event.isRightMouse() && overOutput(x,y)) {
            slotClicked(outputWidget,0,1,ContainerInput.PICKUP);
            return true;
        }
        if(event.isLeftMouse() && (overOutput(x,y) || inPreview(x,y)) && menu.getCarried().isEmpty()){
            previewPressed=true;
            pickupPressed=overOutput(x,y);
            long now=net.minecraft.util.Util.getMillis();
            if(!pickupPressed&&now-previewClick<250&&Math.hypot(x-clickX,y-clickY)<5){view.reset();previewClick=0;}
            else{previewClick=now;clickX=x;clickY=y;}
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }
    @Override public boolean mouseDragged(net.minecraft.client.input.MouseButtonEvent event, double dx, double dy) {
        double x = event.x(), y = event.y();
        int b = event.button();
        if (view == null || !view.ready()) return true;
        if (event.isLeftMouse() && previewPressed) {
            if (pickupPressed && Math.hypot(x-clickX,y-clickY)<=Math.max(2,px(5))) return true;
            pickupPressed=false;
            previewClick=0;
            view.drag(dx/layout.scale(),dy/layout.scale()*.5);
            return true;
        }
        return super.mouseDragged(event,dx,dy);
    }
    @Override public boolean mouseReleased(net.minecraft.client.input.MouseButtonEvent event) {
        double x = event.x(), y = event.y();
        int b = event.button();
        if (event.isLeftMouse() && previewPressed) {
            boolean take=pickupPressed && Math.hypot(x-clickX,y-clickY)<=Math.max(2,px(5)) && overOutput(x,y);
            previewPressed=pickupPressed=false;
            if (take) collectOutput();
            return true;
        }
        return super.mouseReleased(event);
    }
    @Override public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
        int key = event.key();
        if ((view == null || !view.ready()) && key != InputConstants.KEY_ESCAPE) return true;
        if(key==InputConstants.KEY_ESCAPE){
            if(choosingPack){showPacks(false);return true;}
            if(searching){showSearch(false);return true;}
            if(inventoryOpen){inventoryOpen=false;layoutSlots();return true;}
        }
        if(key==InputConstants.KEY_PAGEUP || key==InputConstants.KEY_PAGEDOWN){
            movePage(key==InputConstants.KEY_PAGEUP?-1:1);return true;
        }
        if (choosingPack) return super.keyPressed(event);
        if (key == InputConstants.KEY_F && event.hasControlDown()) { showSearch(true);return true; }
        if(searching&&search.isFocused())return search.keyPressed(event)||search.canConsumeInput();
        if (key == InputConstants.KEY_SLASH) {
            skipSearchSlash = true;
            showSearch(true);
            return true;
        }
        if(minecraft.options.keyInventory.matches(event)){inventoryOpen=!inventoryOpen;layoutSlots();return true;}
        if((key==InputConstants.KEY_RETURN||key==InputConstants.KEY_NUMPADENTER)
                &&(outputVisible||getFocused()==null||getFocused()==craft||rows.contains(getFocused()))){activate();return true;}
        return super.keyPressed(event);
    }
    @Override public boolean charTyped(net.minecraft.client.input.CharacterEvent event) {
        boolean openingSlash = skipSearchSlash && event.codepoint() == '/';
        skipSearchSlash = false;
        return openingSlash || super.charTyped(event);
    }
    @Override public boolean keyReleased(net.minecraft.client.input.KeyEvent event) {
        int key = event.key();
        if (key == InputConstants.KEY_SLASH) skipSearchSlash = false;
        return super.keyReleased(event);
    }
    @Override public void removed(){
        if (view != null) view.leave();
        if(type!=null){type.close();type=null;}
        super.removed();
    }
}

package com.sgr792.gwo.client.gui;

import com.mojang.blaze3d.platform.InputConstants;
import com.sgr792.gwo.client.input.ClientInputEventHandler;
import com.sgr792.gwo.config.GwoClientConfig;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Options;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.OptionsSubScreen;
import net.minecraft.client.gui.screens.options.MouseSettingsScreen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.client.settings.KeyModifier;
import java.util.ArrayList;
import java.util.List;

/** Edits the existing KeyMapping objects, never a second set of bindings. */
public final class GwoControlsScreen extends OptionsSubScreen {
    private final List<BindingRow> rows = new ArrayList<>();
    private KeyMapping selected;
    private InputConstants.Key modifier = InputConstants.UNKNOWN;
    private Button mode;
    private ControlList controls;

    @Override protected void addContents() {
        controls = layout.addToContents(new ControlList());
        addOptions();
    }

    @Override protected void repositionElements() {
        layout.arrangeElements();
        if (controls != null) controls.updateSize(width, layout);
    }

    public GwoControlsScreen(Screen parent, Options options) {
        super(parent, options, Component.translatable("controls.gwo.title"));
    }

    @Override protected void addOptions() {
        // ADS temporarily scales the vanilla option; edit the saved base sensitivity.
        com.sgr792.gwo.client.camera.GunCameraSystem.restoreSensitivity();
        rows.clear();
        selected = null;
        modifier = InputConstants.UNKNOWN;
        heading("shooting");
        binding(options.keyAttack);
        binding("key.gwo.aim");
        binding("key.gwo.reload");
        binding("key.gwo.cycle_mode");
        heading("tactical");
        binding("key.gwo.melee");
        binding("key.gwo.toggle_laser");
        binding("key.gwo.armor_plate");
        heading("weapon");
        binding("key.gwo.interact");
        binding("key.gwo.inspect");
        binding("key.gwo.refit");
        heading("aiming");
        mode = Button.builder(modeLabel(), b -> {
            GwoClientConfig.TOGGLE_AIM.set(!GwoClientConfig.TOGGLE_AIM.get());
            GwoClientConfig.SPEC.save();
            ClientInputEventHandler.clearAim();
            refresh();
        }).width(150).build();
        controls.addRow(new StringWidget(150, 20,
                Component.translatable("controls.gwo.aim_mode_name"), font), mode);
        var mouse = Button.builder(Component.translatable("options.mouse_settings"),
                b -> minecraft.gui.setScreen(new MouseSettingsScreen(this, options))).width(310).build();
        mouse.setTooltip(Tooltip.create(Component.translatable("controls.gwo.mouse_shared")));
        controls.addRow(mouse);
        var reset = Button.builder(Component.translatable("controls.gwo.reset_page"), b -> {
            for (var row : rows) row.key().setToDefault();
            GwoClientConfig.TOGGLE_AIM.set(false);
            GwoClientConfig.SPEC.save();
            saveBindings();
        }).width(310).build();
        controls.addRow(reset);
        refresh();
    }

    private void heading(String group) {
        controls.addRow(new StringWidget(310, 20,
                Component.translatable("controls.gwo.group." + group), font));
    }

    private void binding(String name) {
        for (var key : options.keyMappings) {
            if (name.equals(key.getName())) { binding(key); return; }
        }
    }

    private void binding(KeyMapping key) {
        var change = Button.builder(Component.empty(), b -> {
            selected = key;
            modifier = InputConstants.UNKNOWN;
            refresh();
        }).width(90).createNarration(supplier -> Component.translatable(
                "controls.gwo.binding", key.getDisplayName(), supplier.get())).build();
        var reset = Button.builder(Component.translatable("controls.reset"), b -> {
            key.setToDefault(); saveBindings();
        }).width(50).createNarration(supplier -> Component.translatable(
                "narrator.controls.reset", key.getDisplayName())).build();
        rows.add(new BindingRow(key, change, reset));
        controls.addRow(new StringWidget(150, 20, key.getDisplayName(), font), change, reset);
    }

    private Component modeLabel() {
        return Component.translatable(GwoClientConfig.TOGGLE_AIM.get()
                ? "controls.gwo.aim_toggle" : "controls.gwo.aim_hold");
    }

    private void refresh() {
        if (mode != null) mode.setMessage(modeLabel());
        for (var row : rows) {
            var key = row.key();
            var conflicts = Component.empty();
            boolean conflict = false;
            if (!key.isUnbound()) for (var other : options.keyMappings) {
                if (other != key && (key.same(other) || other.hasKeyModifierConflict(key))) {
                    if (conflict) conflicts.append(", ");
                    conflicts.append(other.getDisplayName());
                    conflict = true;
                }
            }
            var label = key.getTranslatedKeyMessage().copy();
            if (selected == key) label = Component.literal("> ").append(label).append(" <").withStyle(ChatFormatting.YELLOW);
            else if (conflict) label.withStyle(ChatFormatting.RED);
            row.change().setMessage(label);
            row.change().setTooltip(Tooltip.create(selected == key
                    ? Component.translatable("controls.gwo.capture")
                    : conflict ? Component.translatable("controls.keybinds.duplicateKeybinds", conflicts)
                    : key == options.keyAttack ? Component.translatable("controls.gwo.attack_shared") : label));
            row.reset().active = !key.isDefault();
        }
    }

    private void assign(InputConstants.Key key, KeyModifier keyModifier) {
        selected.setKeyModifierAndCode(keyModifier, key);
        selected = null;
        modifier = InputConstants.UNKNOWN;
        saveBindings();
    }

    private void saveBindings() {
        KeyMapping.resetMapping();
        options.save();
        ClientInputEventHandler.clearAim();
        refresh();
    }

    @Override public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent event, boolean doubleClick) {
        double x = event.x(), y = event.y();
        int button = event.button();
        if (selected != null) {
            assign(InputConstants.Type.MOUSE.getOrCreate(button), KeyModifier.getKeyModifier(modifier));
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
        int code = event.key();
        if (selected == null) return super.keyPressed(event);
        var key = InputConstants.getKey(event);
        if (code == InputConstants.KEY_ESCAPE) assign(InputConstants.UNKNOWN, KeyModifier.NONE);
        else if (KeyModifier.isKeyCodeModifier(key)) modifier = key;
        else assign(key, KeyModifier.getKeyModifier(modifier));
        return true;
    }

    @Override public boolean keyReleased(net.minecraft.client.input.KeyEvent event) {
        int code = event.key();
        if (selected != null) {
            var key = InputConstants.getKey(event);
            if (key.equals(modifier)) assign(key, KeyModifier.NONE);
            return true;
        }
        return super.keyReleased(event);
    }

    private final class ControlList extends net.minecraft.client.gui.components.ContainerObjectSelectionList<ControlRow> {
        ControlList() {
            super(GwoControlsScreen.this.minecraft, GwoControlsScreen.this.width,
                    layout.getContentHeight(), layout.getHeaderHeight(), 25);
            centerListVertically = false;
        }
        void addRow(net.minecraft.client.gui.components.AbstractWidget... widgets) {
            addEntry(new ControlRow(List.of(widgets)));
        }
        @Override public int getRowWidth() { return 310; }
    }

    private final class ControlRow extends net.minecraft.client.gui.components.ContainerObjectSelectionList.Entry<ControlRow> {
        private final List<net.minecraft.client.gui.components.AbstractWidget> widgets;
        ControlRow(List<net.minecraft.client.gui.components.AbstractWidget> widgets) { this.widgets = widgets; }
        @Override public void extractContent(net.minecraft.client.gui.GuiGraphicsExtractor graphics, boolean hovering) {
            int x = GwoControlsScreen.this.width / 2 - 155;
            for (var widget : widgets) {
                widget.setPosition(x, getContentY());
                widget.extractRenderState(graphics);
                x += widget.getWidth() + 10;
            }
        }
        @Override public List<? extends net.minecraft.client.gui.components.events.GuiEventListener> children() { return widgets; }
        @Override public List<? extends net.minecraft.client.gui.narration.NarratableEntry> narratables() { return widgets; }
    }

    private record BindingRow(KeyMapping key, Button change, Button reset) {}
}

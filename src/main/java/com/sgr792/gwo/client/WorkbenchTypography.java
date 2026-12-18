package com.sgr792.gwo.client;

import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Util;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.texture.TextureProvider2d;
import net.minecraft.client.renderer.texture.TextureContents;
import net.minecraft.client.renderer.texture.MipmapStrategy;
import net.minecraft.client.resources.metadata.texture.TextureMetadataSection;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.neoforged.neoforge.client.event.AddClientReloadListenersEvent;

import java.awt.Color;
import java.awt.Font;
import java.awt.RenderingHints;
import java.awt.font.FontRenderContext;
import java.awt.font.TextAttribute;
import java.awt.font.TextLayout;
import java.awt.image.BufferedImage;
import java.text.AttributedString;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** The workbench uses the type families and CSS pixel sizes of the approved 1280 × 720 design. */
final class WorkbenchTypography implements AutoCloseable {
    enum Face {
        TITLE(32), TAB(15), ACTIVE_TAB(15), LABEL(13), ITEM(24), MATERIAL(16), COUNT(17), TIME(13), FOOT(14), KEY(12);
        final int size;
        Face(int size) { this.size = size; }
    }

    private record Key(Face face, String text) {}
    private record Word(int color, int u, int v, int width, int height, int dx, int dy, int advance) {}
    private static final Identifier LETTERING = Identifier.parse("gwo:textures/gui/workbench/lettering.png");
    private record Prepared(Map<Key, Word> words, Map<Face, Font> faces, Font fallback) {}
    private static Prepared prepared;
    private Prepared active;
    private record Line(int width, Identifier image, int dx, int dy, int w, int h) {}
    private final Map<Key, Line> lines = new LinkedHashMap<>(64, 0.75f, true);
    private final int rasterScale;
    private static final FontRenderContext FONT_CONTEXT = new FontRenderContext(null, true, true);
    private int nextId;

    WorkbenchTypography(double physicalScale) {
        rasterScale = Math.clamp((int)Math.ceil(physicalScale - 0.01), 1, 3);
        Minecraft.getInstance().getTextureManager().getTexture(LETTERING);
    }

    static void registerResources(AddClientReloadListenersEvent event) {
        event.addListener(net.minecraft.resources.Identifier.fromNamespaceAndPath("gwo", "workbench_fonts"), new SimplePreparableReloadListener<Prepared>() {
            @Override protected Prepared prepare(ResourceManager resources, ProfilerFiller profiler) {
                return load(resources);
            }

            @Override protected void apply(Prepared fonts, ResourceManager resources, ProfilerFiller profiler) {
                prepared = fonts;
            }
        });
    }

    private static Prepared load(ResourceManager resources) {
        Map<Key, Word> words = new HashMap<>();
        Map<Face, Font> faces = new EnumMap<>(Face.class);
        var metrics = Identifier.parse("gwo:textures/gui/workbench/lettering.json");
        if (resources.getResource(LETTERING).isPresent()) {
            try (var reader = resources.openAsReader(metrics)) {
                for (var element : JsonParser.parseReader(reader).getAsJsonArray()) {
                    var o = element.getAsJsonObject();
                    var key = new Key(Face.valueOf(o.get("face").getAsString()), o.get("text").getAsString());
                    words.put(key, new Word(Integer.parseInt(o.get("color").getAsString(), 16), o.get("u").getAsInt(),
                            o.get("v").getAsInt(), o.get("w").getAsInt(), o.get("h").getAsInt(), o.get("dx").getAsInt(),
                            o.get("dy").getAsInt(), o.get("advance").getAsInt()));
                }
            } catch (java.io.IOException | RuntimeException ignored) {
                words.clear();
            }
        }
        Font ui = local(resources, "Microsoft YaHei UI", "sans");
        Font bold = ui.getFamily(Locale.ROOT).equalsIgnoreCase("Microsoft YaHei UI")
                ? ui.deriveFont(Font.BOLD) : bundled(resources, "heading");
        Font din = local(resources, "Bahnschrift", "condensed");
        Font fallback = new Font(Font.DIALOG, Font.PLAIN, 16);
        for (Face f : Face.values()) {
            Font base = switch (f) {
                case TITLE, ACTIVE_TAB -> bold;
                case ITEM, COUNT, KEY -> din;
                default -> ui;
            };
            Font font = base.deriveFont((float)f.size);
            if (f == Face.ITEM) font = font.deriveFont(Font.BOLD)
                    .deriveFont(Map.of(TextAttribute.WIDTH, 0.8f));
            if (f == Face.TITLE || f == Face.LABEL) font = font.deriveFont(Map.of(TextAttribute.TRACKING, f == Face.TITLE ? .04f : .08f));
            faces.put(f, font);
        }
        // Initialize Java2D's text layout and rasterizer on the resource preparation worker.
        var graphics = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB).createGraphics();
        try {
            new TextLayout("Ag09", faces.get(Face.ITEM), FONT_CONTEXT).draw(graphics, 0, 0);
            new TextLayout("制作", faces.get(Face.MATERIAL), FONT_CONTEXT).draw(graphics, 0, 0);
        } finally {
            graphics.dispose();
        }
        return new Prepared(Map.copyOf(words), Map.copyOf(faces), fallback);
    }

    private static Font local(ResourceManager resources, String family, String portable) {
        Font f = new Font(family, Font.PLAIN, 16);
        return f.getFamily(Locale.ROOT).equalsIgnoreCase(family) ? f : bundled(resources, portable);
    }

    private static Font bundled(ResourceManager resources, String face) {
        var id = Identifier.parse("gwo:font/workbench/" + face + ".ttf");
        try (var stream = resources.open(id)) {
            return Font.createFont(Font.TRUETYPE_FONT, stream);
        } catch (java.io.IOException | java.awt.FontFormatException e) {
            return new Font(Font.SANS_SERIF, Font.PLAIN, 16);
        }
    }

    int width(Face face, String value) {
        if (value.isEmpty()) return 0;
        var authored = fonts().words.get(new Key(face, value));
        return authored == null ? line(face, value).width : authored.advance;
    }

    boolean drawAuthored(GuiGraphicsExtractor g, Face face, String value, int x, int y, int color) {
        Word word = fonts().words.get(new Key(face, value));
        if (word == null || word.color != (color & 0xffffff)) return false;
        g.blit(net.minecraft.client.gui.GuiPipeline.TEXTURED, LETTERING, x + word.dx, y + word.dy, word.u, word.v, word.width, word.height, 256, 128);
        return true;
    }

    private Prepared fonts() {
        if (active != prepared) {
            close();
            active = prepared;
        }
        return active;
    }

    private Line line(Face face, String value) {
        var key = new Key(face, value);
        Line cached = lines.get(key);
        if (cached != null) return cached;
        Font font = active.faces.get(face);
        TextLayout layout;
        if (font.canDisplayUpTo(value) < 0) {
            layout = new TextLayout(value, font, FONT_CONTEXT);
        } else {
            var text = new AttributedString(value);
            text.addAttribute(TextAttribute.FONT, font);
            Font ui = active.faces.get(Face.MATERIAL).deriveFont((float)face.size);
            for (int i = 0; i < value.length();) {
                int cp = value.codePointAt(i), end = i + Character.charCount(cp);
                if (!font.canDisplay(cp)) text.addAttribute(TextAttribute.FONT,
                        ui.canDisplay(cp) ? ui : active.fallback.deriveFont((float)face.size), i, end);
                i = end;
            }
            layout = new TextLayout(text.getIterator(), FONT_CONTEXT);
        }
        var box = layout.getBounds();
        int dx = (int)Math.floor(box.getMinX()) - 1, dy = (int)Math.floor(box.getMinY()) - 1;
        int w = Math.clamp((int)Math.ceil(box.getMaxX()) - dx + 1, 1, 512);
        int h = Math.max(1, (int)Math.ceil(box.getMaxY()) - dy + 1);
        var bitmap = new BufferedImage(w*rasterScale, h*rasterScale, BufferedImage.TYPE_INT_ARGB);
        var graphics = bitmap.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
            graphics.scale(rasterScale, rasterScale);
            graphics.setColor(Color.WHITE);
            layout.draw(graphics, -dx, -dy);
        } finally {
            graphics.dispose();
        }
        var manager = Minecraft.getInstance().getTextureManager();
        Identifier id;
        if (lines.size() >= 192) {
            var it = lines.entrySet().iterator();
            id = it.next().getValue().image;
            it.remove();
            manager.release(id);
        } else {
            id = Identifier.parse("gwo:dynamic/workbench/type_" + nextId++);
        }
        // TextureManager closes each upload image and releases the previous GPU handle on reload.
        manager.registerProvider(id, new TextureProvider2d() {
            @Override public TextureContents prepareState(ResourceManager resources, Identifier location) {
                var pixels = new NativeImage(bitmap.getWidth(), bitmap.getHeight(), false);
                for (int y = 0; y < bitmap.getHeight(); y++) for (int x = 0; x < bitmap.getWidth(); x++) {
                    pixels.setPixel(x, y, bitmap.getRGB(x, y) | 0x00ffffff);
                }
                return new TextureContents(pixels, new TextureMetadataSection(true, false, MipmapStrategy.AUTO, 0));
            }
        });
        var made = new Line(Math.round(layout.getAdvance()), id, dx, dy, w, h);
        lines.put(key, made);
        return made;
    }

    /** x is the left edge of the line box; y is its alphabetic baseline. */
    void draw(GuiGraphicsExtractor g, Face face, String value, int x, int y, int color) {
        if (value.isEmpty() || drawAuthored(g, face, value, x, y, color)) return;
        Line line = line(face, value);
        g.blit(net.minecraft.client.gui.GuiPipeline.TEXTURED, line.image, x + line.dx, y + line.dy, 0, 0, line.w, line.h, line.w*rasterScale, line.h*rasterScale, line.w*rasterScale, line.h*rasterScale, color | 0xff000000);
    }

    @Override public void close() {
        var manager = Minecraft.getInstance().getTextureManager();
        for (var line : lines.values()) manager.release(line.image);
        lines.clear();
    }
}

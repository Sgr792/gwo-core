package com.sgr792.gwo.client.hud;

import com.sgr792.gwo.network.ModPayloads;
import net.minecraft.util.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import java.util.Locale;

public final class TargetReadingHud {
    private static final TargetReadingState STATE=new TargetReadingState();
    private static java.lang.ref.WeakReference<ClientLevel> level = new java.lang.ref.WeakReference<>(null);
    private TargetReadingHud() {}
    public static void onLevelUnload(net.minecraft.world.level.LevelAccessor unloaded) {
        if (level.get() == unloaded) {
            level.clear();
            STATE.clear();
        }
    }
    public static void accept(ModPayloads.TargetReadingPayload payload) {
        accept(payload.fireEventId(), payload.targetEntityId(), payload.damage(), -1, payload.distance());
    }
    public static void accept(ModPayloads.DummyReadingPayload payload) {
        accept(payload.fireEventId(), payload.targetEntityId(), payload.damage(), payload.healthLost(), payload.distance());
    }
    private static void accept(long shot, int target, float damage, float healthLost, double distance) {
        var mc=Minecraft.getInstance();
        if(mc.level==null || mc.player==null)return;
        if (level.get() != mc.level) {
            STATE.clear();
            level = new java.lang.ref.WeakReference<>(mc.level);
        }
        STATE.accept(shot, target, damage, healthLost, distance, Util.getMillis());
    }
    public static void render(GuiGraphicsExtractor graphics) {
        var mc=Minecraft.getInstance();
        if (mc.level == null || level.get() != mc.level || mc.player == null) {
            STATE.clear();
            return;
        }
        if(mc.gui.hud.isHidden() || mc.gui.screen()!=null)return;
        int alpha=(int)(255*STATE.opacity(Util.getMillis()));
        if(alpha<5)return;
        String initial = String.format(Locale.ROOT, "%.1f", STATE.damage());
        var damage = STATE.healthLost() < 0 ? Component.translatable("hud.gwo.target.damage", initial)
                : Component.translatable("hud.gwo.target.damage_comparison", initial, String.format(Locale.ROOT, "%.1f", STATE.healthLost()));
        var distance=Component.translatable("hud.gwo.target.distance",String.format(Locale.ROOT,"%.1f",STATE.distance()));
        var divider=Component.literal("  ·  ");
        int first=mc.font.width(damage),gap=mc.font.width(divider),width=first+gap+mc.font.width(distance);
        var window=mc.getWindow();
        float viewportScale=HudViewport.forWindow(window.getWidth(),window.getHeight(),window.getGuiScale()).scale();
        float scale=Math.min(viewportScale,Math.max(1,graphics.guiWidth()-8)/(float)Math.max(1,width));
        float x=(graphics.guiWidth()-width*scale)*.5F;
        // Keep the vanilla hotbar clearance in GUI units; scale the text and its extra gap together.
        float y=Math.max(4,graphics.guiHeight()-48-32*scale);
        graphics.pose().pushMatrix();
        graphics.pose().translate(x,y);
        graphics.pose().scale(scale,scale);
        try {
            drawOutlined(graphics,damage,0,0,(alpha<<24)|0xFFBE63,alpha);
            drawOutlined(graphics,divider,first,0,(alpha<<24)|0xC7CDD1,alpha);
            drawOutlined(graphics,distance,first+gap,0,(alpha<<24)|0xC7CDD1,alpha);
        } finally {
            graphics.pose().popMatrix();
        }
    }
    private static void drawOutlined(GuiGraphicsExtractor graphics,Component text,int x,int y,int color,int alpha) {
        var font=Minecraft.getInstance().font;int outline=alpha<<24;
        graphics.text(font,text,x-1,y,outline,false);graphics.text(font,text,x+1,y,outline,false);
        graphics.text(font,text,x,y-1,outline,false);graphics.text(font,text,x,y+1,outline,false);
        graphics.text(font,text,x,y,color,false);
    }
}

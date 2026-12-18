package com.sgr792.gwo.client.hud;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Font;

/** Render-thread scratch commands: solid backgrounds first, then text, with no per-widget flush. */
final class HudPanelBatch {
    private final int[] rectangles=new int[32*5];
    private final String[] texts=new String[16];
    private final int[] textData=new int[16*4];
    private final float[] scales=new float[16];
    private int rectCount,textCount;
    void begin(){rectCount=0;textCount=0;}
    void fill(GuiGraphicsExtractor ignored,int x0,int y0,int x1,int y1,int color){
        if(rectCount>=32)throw new IllegalStateException("HUD rectangle capacity exceeded");
        int i=rectCount++*5;rectangles[i]=x0;rectangles[i+1]=y0;rectangles[i+2]=x1;rectangles[i+3]=y1;rectangles[i+4]=color;
    }
    void text(String text,int x,int y,float scale,int color,boolean shadow){
        if(textCount>=16)throw new IllegalStateException("HUD text capacity exceeded");
        int i=textCount*4;texts[textCount]=text;scales[textCount++]=scale;
        textData[i]=x;textData[i+1]=y;textData[i+2]=color;textData[i+3]=shadow?1:0;
    }
    static void managed(GuiGraphicsExtractor graphics, Runnable body) {
        // GuiGraphicsExtractor already queues these commands for the GUI renderer.
        body.run();
    }

    void draw(GuiGraphicsExtractor graphics, Font font) {
        try {
            for(int n=0;n<rectCount;n++){int i=n*5;graphics.fill(rectangles[i],rectangles[i+1],rectangles[i+2],rectangles[i+3],rectangles[i+4]);}
            for(int n=0;n<textCount;n++) {
                int i=n*4;graphics.pose().pushMatrix();
                try {
                    graphics.pose().translate(textData[i],textData[i+1]);
                    graphics.pose().scale(scales[n],scales[n]);
                    graphics.text(font,texts[n],0,0,textData[i+2],textData[i+3]!=0);
                } finally {graphics.pose().popMatrix();}
            }
        } finally {
            java.util.Arrays.fill(texts, 0, textCount, null);
            begin();
        }
    }
}

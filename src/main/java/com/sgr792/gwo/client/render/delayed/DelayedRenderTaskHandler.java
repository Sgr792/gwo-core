package com.sgr792.gwo.client.render.delayed;

import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

public final class DelayedRenderTaskHandler {
    private DelayedRenderTaskHandler() {}

    public static void onRenderLevel(RenderLevelStageEvent event) {
        if (!(event instanceof RenderLevelStageEvent.AfterLevel)) {
            return;
        }
        Stage.HIGHEST.handleTasks(event);
        Stage.HIGH.handleTasks(event);
        Stage.NORMAL.handleTasks(event);
        Stage.LOW.handleTasks(event);
        Stage.LOWEST.handleTasks(event);
    }
}

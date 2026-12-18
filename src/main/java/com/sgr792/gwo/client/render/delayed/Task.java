package com.sgr792.gwo.client.render.delayed;

import java.util.function.Consumer;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

public final class Task {
    private int continueFrameCount;
    private final Consumer<RenderLevelStageEvent> task;

    public Task(Consumer<RenderLevelStageEvent> task, int continueFrameCount) {
        this.task = task;
        this.continueFrameCount = Math.max(1, continueFrameCount);
    }

    public Task(Consumer<RenderLevelStageEvent> task) {
        this(task, 1);
    }

    public Task forever() {
        continueFrameCount = -1;
        return this;
    }

    void run(RenderLevelStageEvent event) {
        task.accept(event);
        if (continueFrameCount != -1) {
            continueFrameCount--;
        }
    }

    boolean done() {
        return continueFrameCount == 0;
    }
}

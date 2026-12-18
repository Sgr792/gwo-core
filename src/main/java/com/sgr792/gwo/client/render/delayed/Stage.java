package com.sgr792.gwo.client.render.delayed;

import java.util.ArrayList;
import java.util.List;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

public enum Stage {
    HIGHEST,
    HIGH,
    NORMAL,
    LOW,
    LOWEST;

    private final List<Task> tasks = new ArrayList<>();

    public void addTask(Task task) {
        tasks.add(task);
    }

    public boolean remove(Task task) {
        return tasks.remove(task);
    }

    void handleTasks(RenderLevelStageEvent event) {
        for (int i = 0; i < tasks.size();) {
            Task task = tasks.get(i);
            task.run(event);
            if (task.done()) {
                tasks.remove(i);
            } else {
                i++;
            }
        }
    }
}

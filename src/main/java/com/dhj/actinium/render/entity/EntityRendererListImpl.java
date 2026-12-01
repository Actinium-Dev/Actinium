package com.dhj.actinium.render.entity;

import net.minecraft.client.renderer.entity.Render;
import net.minecraft.entity.Entity;

import java.util.Arrays;
import java.util.List;

/** Retains only the parallel renderer array and a reference to the caller's entity list. */
final class EntityRendererListImpl implements EntityRendererList {
    /** Uses the original list to preserve outline and multipass draw ordering. */
    private List<Entity> entities;
    /** Reuses array capacity across world render passes. */
    private Render<?>[] renderers = new Render<?>[16];
    /** Tracks the range whose references must be cleared when the invocation ends. */
    private int size;
    /** Identifies the next renderer consumed by the original draw loop. */
    private int cursor;

    @Override
    public void begin(List<Entity> entities) {
        clear();
        this.entities = entities;
    }

    @Override
    public void add(Render<Entity> renderer) {
        final int index = entities.size() - 1;
        if (index >= renderers.length) renderers = Arrays.copyOf(renderers, Math.max(index + 1, renderers.length * 2));
        renderers[index] = renderer;
        size = index + 1;
    }

    @Override
    @SuppressWarnings("unchecked")
    public Render<Entity> next(Entity entity) {
        if (entities.get(cursor) != entity) throw new IllegalStateException("Entity renderer list draw order changed");
        final Render<Entity> renderer = cursor < size ? (Render<Entity>) renderers[cursor] : null;
        if (cursor < size) renderers[cursor] = null;
        cursor++;
        return renderer;
    }

    @Override
    public void clear() {
        Arrays.fill(renderers, 0, size, null);
        entities = null;
        size = 0;
        cursor = 0;
    }
}

package com.dhj.actinium.render.entity;

import net.minecraft.client.renderer.entity.Render;
import net.minecraft.entity.Entity;

import java.util.List;

/** Keeps renderer references parallel to an existing outline or multipass entity list. */
public interface EntityRendererList {
    /** Creates a reusable renderer array without another entity collection. */
    static EntityRendererList create() {
        return new EntityRendererListImpl();
    }

    /** Associates the array with the current invocation's existing entity list. */
    void begin(List<Entity> entities);

    /** Records the renderer for the entity most recently appended to the existing list. */
    void add(Render<Entity> renderer);

    /** Returns the next recorded renderer, or null for an entry added by another caller. */
    Render<Entity> next(Entity entity);

    /** Releases completed invocation references while preserving allocated capacity. */
    void clear();
}

package com.dhj.actinium.render.entity;

import net.minecraft.client.renderer.entity.Render;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.entity.Entity;

/** Reuses one entity visit's renderer while retaining the manager's original render methods. */
public interface EntityRendererSelection {
    /** Creates reusable nesting storage for one render manager. */
    static EntityRendererSelection create() {
        return new EntityRendererSelectionImpl();
    }

    /** Selects an already resolved renderer until the matching scope ends. */
    int begin(Entity entity, Render<Entity> renderer);

    /** Restores the enclosing selection and releases this invocation's references. */
    void end(int scope);

    /** Uses the selected entity identity or invokes the manager's normal virtual lookup. */
    Render<Entity> resolve(RenderManager manager, Entity entity);
}

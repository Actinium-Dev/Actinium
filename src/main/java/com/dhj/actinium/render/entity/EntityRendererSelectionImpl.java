package com.dhj.actinium.render.entity;

import net.minecraft.client.renderer.entity.Render;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.entity.Entity;

import java.util.Arrays;

/** Keeps nested renderer selections separate without allocating an object per entity. */
final class EntityRendererSelectionImpl implements EntityRendererSelection {
    /** Lets the ordinary visit resolve directly without indexing the nesting arrays. */
    private Entity selectedEntity;
    /** Holds the renderer shared by the visibility, model and multipass predicate calls. */
    private Render<Entity> selectedRenderer;
    /** Saves enclosing entity identities only when rendering actually nests. */
    private Entity[] parentEntities = new Entity[4];
    /** Preserves enclosing renderers until a nested invocation completes or fails. */
    private Render<?>[] parentRenderers = new Render<?>[4];
    /** Identifies the next unused nesting position. */
    private int depth;

    @Override
    public int begin(Entity entity, Render<Entity> renderer) {
        if (depth != 0) {
            final int parent = depth - 1;
            if (parent == parentEntities.length) {
                parentEntities = Arrays.copyOf(parentEntities, depth * 2);
                parentRenderers = Arrays.copyOf(parentRenderers, depth * 2);
            }
            parentEntities[parent] = selectedEntity;
            parentRenderers[parent] = selectedRenderer;
        }
        selectedEntity = entity;
        selectedRenderer = renderer;
        return depth++;
    }

    @Override
    @SuppressWarnings("unchecked")
    public void end(int scope) {
        if (scope != depth - 1) throw new IllegalStateException("Entity renderer selections ended out of order");
        if (scope == 0) {
            selectedEntity = null;
            selectedRenderer = null;
        } else {
            final int parent = scope - 1;
            selectedEntity = parentEntities[parent];
            selectedRenderer = (Render<Entity>) parentRenderers[parent];
            parentEntities[parent] = null;
            parentRenderers[parent] = null;
        }
        depth = scope;
    }

    @Override
    public Render<Entity> resolve(RenderManager manager, Entity entity) {
        if (depth != 0 && selectedEntity == entity) return selectedRenderer;
        return manager.getEntityRenderObject(entity);
    }
}

package com.dhj.actinium.render.entity;

import net.minecraft.entity.Entity;

/** Shares vanilla entity light samples within one typed render invocation. */
public interface EntityLighting {
    /** Returns the calling thread's reusable light scopes and positions. */
    static EntityLighting current() {
        return EntityLightingImpl.current();
    }

    /** Opens an independent entity invocation and returns its nesting position. */
    int begin(Entity entity);

    /** Keeps an enclosing invocation's sample when its main renderer is entered. */
    int beginRenderer(Entity entity);

    /** Releases a completed or failed invocation and restores its parent. */
    void end(int scope);

    /** Returns packed world light with the current dynamic entity light applied once. */
    int packedLight(Entity entity);

    /** Returns vanilla floating brightness without repeating a scoped world lookup. */
    float brightness(Entity entity);
}

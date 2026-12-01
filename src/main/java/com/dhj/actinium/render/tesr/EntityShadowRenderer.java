package com.dhj.actinium.render.tesr;

import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.entity.Entity;

/** Projects vanilla entity shadows through the available instance or vertex submission path. */
public interface EntityShadowRenderer {
    /** Samples receiver blocks and draws the entity's projected ground shadow. */
    void render(RenderManager manager, float shadowSize, Entity entity, double x, double y, double z,
                float shadowAlpha, float partialTicks);
}

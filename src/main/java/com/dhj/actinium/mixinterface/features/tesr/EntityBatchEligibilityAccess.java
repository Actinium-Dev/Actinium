package com.dhj.actinium.mixinterface.features.tesr;

import net.minecraft.client.renderer.entity.Render;

/** Stores the batching verdict for an entity and the renderer that was observed. */
public interface EntityBatchEligibilityAccess {
    /** Returns the current verdict, or unknown when the renderer changes. */
    byte actinium$batchState(Render<?> renderer);

    /** Saves the verdict reached after observing this entity's draws. */
    void actinium$setBatchState(Render<?> renderer, byte state);
}

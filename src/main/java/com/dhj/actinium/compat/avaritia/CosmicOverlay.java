package com.dhj.actinium.compat.avaritia;

import net.coderbot.iris.Iris;
import net.coderbot.iris.pipeline.DeferredWorldRenderingPipeline;

/** Draws Avaritia's atlas mask over the color already written by the pack. */
public final class CosmicOverlay {
    private CosmicOverlay() {}

    public static void draw(int program, boolean coplanar, Runnable geometry) {
        if (program != 0 && Iris.getPipelineManager().getPipelineNullable() instanceof DeferredWorldRenderingPipeline pipeline
            && pipeline.shouldOverrideShaders() && pipeline.drawColorOverlay(program, coplanar, geometry)) {
            return;
        }
        geometry.run();
    }
}

package net.coderbot.iris.gui.option;

import net.coderbot.iris.Iris;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import org.jetbrains.annotations.Nullable;

public class IrisVideoSettings {
    public static int shadowDistance = 32;

    // TODO: Tell the user to check in the shader options once that's supported.

    public static int getOverriddenShadowDistance(int base) {
        @Nullable WorldRenderingPipeline pipeline = Iris.getPipelineManager().getPipelineNullable();
        return pipeline == null ? base : pipeline.getForcedShadowRenderDistanceChunksForDisplay().orElse(base);
    }

    public static boolean isShadowDistanceSliderEnabled() {
        @Nullable WorldRenderingPipeline pipeline = Iris.getPipelineManager().getPipelineNullable();
        return pipeline == null || pipeline.getForcedShadowRenderDistanceChunksForDisplay().isEmpty();
    }

}

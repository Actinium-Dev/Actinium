package net.coderbot.iris.gui.option;

import net.coderbot.iris.Iris;
import net.coderbot.iris.debug.IrisDebugOptions;
import net.coderbot.iris.pipeline.DeferredWorldRenderingPipeline;
import net.coderbot.iris.pipeline.ShadowRenderer;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import org.jetbrains.annotations.Nullable;

public class IrisVideoSettings {
    public static final int DEFAULT_SHADOW_GRAPH_ANGLE_MILLI_DEGREES = 30;
    public static final int DEFAULT_SHADOW_GRAPH_HORIZON_PERCENT = 50;

    public static DisplayColorSpace colorSpace = DisplayColorSpace.SRGB;
    public static int shadowDistance = 32;
    public static int shadowGraphAngleMilliDegrees = DEFAULT_SHADOW_GRAPH_ANGLE_MILLI_DEGREES;
    public static int shadowGraphHorizonPercent = DEFAULT_SHADOW_GRAPH_HORIZON_PERCENT;

    public static boolean isShadowGraphTuningEnabled() {
        if (!Iris.enabled || !IrisDebugOptions.enableCeleritas()) {
            return false;
        }
        if (Iris.getPipelineManager().getPipelineNullable() instanceof DeferredWorldRenderingPipeline pipeline) {
            ShadowRenderer renderer = pipeline.getShadowRenderer();
            return renderer != null && renderer.canReuseShadowGraph();
        }
        return true;
    }

    public static int getOverriddenShadowDistance(int base) {
        @Nullable WorldRenderingPipeline pipeline = Iris.getPipelineManager().getPipelineNullable();
        return pipeline == null ? base : pipeline.getForcedShadowRenderDistanceChunksForDisplay().orElse(base);
    }

    public static boolean isShadowDistanceSliderEnabled() {
        @Nullable WorldRenderingPipeline pipeline = Iris.getPipelineManager().getPipelineNullable();
        return pipeline == null || pipeline.getForcedShadowRenderDistanceChunksForDisplay().isEmpty();
    }

}

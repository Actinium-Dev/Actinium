package com.gtnewhorizons.angelica.glsm.profiling;

/** Stable stage names keep GPU statistics independent of resource and shader names. */
public enum GpuStage {
    FRAME_RENDER, FRAME_OUTPUT, SHADOW_RENDER, WORLD_FINALIZE, COMPOSITE, FINAL_PASS,
    TERRAIN_SOLID, TERRAIN_CUTOUT, TERRAIN_TRANSLUCENT, TERRAIN_WATER
}

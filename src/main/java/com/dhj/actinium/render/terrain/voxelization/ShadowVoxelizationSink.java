package com.dhj.actinium.render.terrain.voxelization;

import dhj.embeddedt.embeddium.impl.render.chunk.region.RenderRegion;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.ChunkFadeUniform;

/** Receives the vertex ranges of one complete terrain pass before compute dispatch. */
interface ShadowVoxelizationSink {
    /** Selects a geometry page and the region's camera-relative offset. */
    void region(RenderRegion region, RenderRegion.GeometryPage page, float offsetX, float offsetY, float offsetZ);

    /** Appends a contiguous vertex span from the selected region. */
    void range(int vertexOffset, int vertexCount);

    /** Uploads the collected ranges and completes their compute encoder. */
    void flush(ChunkFadeUniform fade, long timestamp, long durationNanos);

    /** Clears the pass while retaining reusable storage. */
    void discard();

    /** Frees the GPU and native storage owned by this sink. */
    void delete();
}

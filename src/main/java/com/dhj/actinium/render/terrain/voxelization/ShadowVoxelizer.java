package com.dhj.actinium.render.terrain.voxelization;

import dhj.embeddedt.embeddium.api.render.chunk.ChunkAnimationProvider;
import dhj.embeddedt.embeddium.impl.gl.attribute.GlVertexFormat;
import dhj.embeddedt.embeddium.impl.render.chunk.ChunkRenderMatrices;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.ChunkRenderListIterable;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.viewport.CameraTransform;
import org.jetbrains.annotations.Nullable;

/** Replays vertex storage writes before the terrain graphics pass. */
public interface ShadowVoxelizer {
    /** Creates the render-thread owner of the reusable range and compute resources. */
    static ShadowVoxelizer create() {
        return new ShadowVoxelizerImpl();
    }

    /** Replays visible terrain and returns the animation samples to use for its draw. */
    @Nullable ChunkAnimationProvider voxelize(ChunkRenderMatrices matrices, ChunkRenderListIterable renderLists,
        TerrainRenderPass renderPass, GlVertexFormat format, CameraTransform occlusionCamera, CameraTransform camera,
        boolean useBlockFaceCulling, long timestamp, @Nullable ChunkAnimationProvider animations);

    /** Releases the buffers when the owning chunk renderer is deleted. */
    void delete();
}

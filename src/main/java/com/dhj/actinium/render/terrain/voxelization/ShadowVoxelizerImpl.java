package com.dhj.actinium.render.terrain.voxelization;

import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureScope;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderCaptures;
import dhj.embeddedt.embeddium.api.render.chunk.ChunkAnimationProvider;
import dhj.embeddedt.embeddium.api.shader.ShaderProviderHolder;
import dhj.embeddedt.embeddium.impl.gl.attribute.GlVertexFormat;
import dhj.embeddedt.embeddium.impl.render.chunk.ChunkRenderMatrices;
import dhj.embeddedt.embeddium.impl.render.chunk.RenderSection;
import dhj.embeddedt.embeddium.impl.render.chunk.data.SectionRenderDataStorage;
import dhj.embeddedt.embeddium.impl.render.chunk.data.SectionRenderDataUnsafe;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.ChunkRenderList;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.ChunkRenderListIterable;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.SortedRenderLists;
import dhj.embeddedt.embeddium.impl.render.chunk.multidraw.BatchAssembler;
import dhj.embeddedt.embeddium.impl.render.chunk.region.RenderRegion;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.viewport.CameraTransform;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import net.coderbot.iris.Iris;
import net.coderbot.iris.celeritas.IrisCeleritasChunkShaderInterface;
import net.coderbot.iris.celeritas.IrisTerrainPass;
import net.coderbot.iris.gl.blending.AlphaTestOverride;
import net.coderbot.iris.debug.ShaderRenderCaptures;
import net.coderbot.iris.gl.program.ProgramSamplers;
import net.coderbot.iris.gl.program.ProgramUniforms;
import net.coderbot.iris.pipeline.DeferredWorldRenderingPipeline;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;

import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Replays the same section face ranges the terrain renderer uses, before rasterization starts. */
final class ShadowVoxelizerImpl implements ShadowVoxelizer {
    private final ShadowVoxelizationSink sink = new SdlShadowVoxelizationSinkImpl();

    @Override
    public @Nullable ChunkAnimationProvider voxelize(ChunkRenderMatrices matrices, ChunkRenderListIterable renderLists,
        TerrainRenderPass renderPass, GlVertexFormat format, CameraTransform occlusionCamera, CameraTransform camera,
        boolean useBlockFaceCulling, long timestamp, @Nullable ChunkAnimationProvider animations) {
        if (RenderSystem.supportsGraphicsStageStorageWrites()) {
            return animations;
        }
        if (!(Iris.getPipelineManager().getPipelineNullable() instanceof DeferredWorldRenderingPipeline pipeline)) {
            return animations;
        }
        var pass = IrisTerrainPass.fromTerrainPass(renderPass, ShaderProviderHolder.isShadowPass());
        var compute = pipeline.getTerrainReplay(pass);
        if (compute == null) {
            return animations;
        }
        int previousProgram = GLSMQueries.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        int previousTexture = GL13.GL_TEXTURE0 + GLSMTextures.getActiveTextureUnitForServerState();
        try {
            IrisCeleritasChunkShaderInterface.bindTerrainTextures();
            pipeline.getCeleritasTerrainPipeline().getPassInfo(pass).alphaTestOverride().apply();
            int programId = compute.bind(matrices, format);
            VoxelizationCapture capture = RenderCaptures.isActive() ? new VoxelizationCapture() : null;
            var samples = walkPass(renderLists, renderPass, occlusionCamera, camera, useBlockFaceCulling, this.sink, capture, animations);
            try (CaptureScope ignored = capture == null ? CaptureScope.INACTIVE : capture.open(renderPass.name(), pass.isShadow())) {
                ShaderRenderCaptures.program("compute", programId);
                this.sink.flush(compute.chunkFade(), timestamp, TimeUnit.MILLISECONDS.toNanos(renderPass.chunkFadeInDurationMs()));
            }
            return samples;
        } finally {
            this.sink.discard();
            ProgramUniforms.clearActiveUniforms();
            ProgramSamplers.clearActiveSamplers();
            AlphaTestOverride.restore();
            GLSMTextures.glActiveTexture(previousTexture);
            GLSMPrograms.glUseProgram(previousProgram);
        }
    }

    static void walkPass(ChunkRenderListIterable lists, TerrainRenderPass pass, CameraTransform occlusionCamera,
                         CameraTransform camera, boolean useBlockFaceCulling, ShadowVoxelizationSink sink) {
        walkPass(lists, pass, occlusionCamera, camera, useBlockFaceCulling, sink, null, null);
    }

    static @Nullable ChunkAnimationProvider walkPass(ChunkRenderListIterable lists, TerrainRenderPass pass,
        CameraTransform occlusionCamera, CameraTransform camera, boolean useBlockFaceCulling, ShadowVoxelizationSink sink,
        @Nullable VoxelizationCapture capture, @Nullable ChunkAnimationProvider animations) {
        var samples = animations == null ? null : new AnimationOffsets(animations);
        int regions = lists.getNumRegions();
        for (int index = 0; index < regions; index++) {
            ChunkRenderList list = lists.getRegion(pass.isReverseOrder() ? regions - index - 1 : index);
            walkRegion(lists, list, pass, occlusionCamera, camera,
                useBlockFaceCulling && pass.allowsBlockFaceCulling() && !pass.isSorted(), sink, capture, samples);
        }
        return samples;
    }

    private static void walkRegion(ChunkRenderListIterable lists, ChunkRenderList list, TerrainRenderPass pass, CameraTransform occlusionCamera,
                                   CameraTransform camera, boolean useBlockFaceCulling, ShadowVoxelizationSink sink,
                                   @Nullable VoxelizationCapture capture, @Nullable AnimationOffsets animations) {
        RenderRegion region = list.getRegion();
        SectionRenderDataStorage storage = region.getStorage(pass);
        var resources = region.getResources();
        if (storage == null || resources == null) {
            return;
        }
        SectionRenderDataUnsafe.Strategy strategy = storage.getStrategy();
        RenderRegion.GeometryPage bound = null;
        int count = list.getSectionsWithGeometryCount();
        float baseX = (region.getOriginX() - camera.intX) - camera.fracX;
        float baseY = (region.getOriginY() - camera.intY) - camera.fracY;
        float baseZ = (region.getOriginZ() - camera.intZ) - camera.fracZ;
        float boundX = 0, boundY = 0, boundZ = 0;
        for (int index = 0; index < count; index++) {
            int section = list.geometrySectionIndex(pass.isReverseOrder() ? count - index - 1 : index);
            int slices = BatchAssembler.facingMask(region, occlusionCamera, section, useBlockFaceCulling)
                    & storage.getSliceMask(section);
            if (slices == 0) continue;
            float[] offset;
            if (storage.tracksTerrain()) {
                if (!(lists instanceof SortedRenderLists sorted) || sorted.terrainPipeline() == null
                    || sorted.terrainView() == null || !sorted.terrainCurrent()) return;
                var owner = list.terrainSection(section);
                if (owner == null) continue;
                var range = storage.terrainRange(owner);
                if (range == null) continue;
                boolean allowed = sorted.terrainPipeline().allowDraw(sorted.terrainView(), owner, pass, range);
                offset = allowed && animations != null ? animations.sample(owner) : null;
                if (!sorted.terrainCurrent() || region.getStorage(pass) != storage || region.getResources() != resources) return;
                if (!allowed || list.terrainSection(section) != owner || !range.equals(storage.terrainRange(owner))) continue;
            } else {
                offset = animations == null ? null : animations.sample(region.getSection(section));
            }
            float x = offset == null ? baseX : baseX + offset[0];
            float y = offset == null ? baseY : baseY + offset[1];
            float z = offset == null ? baseZ : baseZ + offset[2];
            var page = resources.getGeometryPage(storage.getGeometryArena(section));
            long row = storage.getDataPointer(section);
            long runs = BatchAssembler.packRuns(slices);
            for (int run = 0; run < BatchAssembler.runCount(runs); run++) {
                int start = strategy.getVertexOffset(row, BatchAssembler.runFirst(runs, run));
                int end = strategy.getRunVertexEnd(row, BatchAssembler.runLast(runs, run), storage.getPrimitiveType());
                if (end <= start) {
                    continue;
                }
                if (page != bound || x != boundX || y != boundY || z != boundZ) {
                    sink.region(region, page, x, y, z);
                    bound = page;
                    boundX = x;
                    boundY = y;
                    boundZ = z;
                    if (capture != null) capture.region();
                }
                sink.range(start, end - start);
                if (capture != null) capture.range(region, storage, section, start, end - start);
            }
        }
    }

    /** Chunk Animator derives offsets from a live clock. The draw must use the sample taken for compute. */
    private static final class AnimationOffsets implements ChunkAnimationProvider {
        private final ChunkAnimationProvider provider;
        private final Map<RenderSection, float[]> offsets = new Reference2ObjectOpenHashMap<>();
        private float[] scratch = new float[3];

        AnimationOffsets(ChunkAnimationProvider provider) {
            this.provider = provider;
        }

        @Nullable float[] sample(@Nullable RenderSection section) {
            if (section == null || !provider.getSectionOffset(section, scratch)) return null;
            float[] value = scratch;
            offsets.put(section, value);
            scratch = new float[3];
            return value;
        }

        @Override
        public boolean getSectionOffset(RenderSection section, float[] out) {
            float[] offset = offsets.get(section);
            if (offset == null) return false;
            System.arraycopy(offset, 0, out, 0, 3);
            return true;
        }
    }

    @Override
    public void delete() {
        this.sink.delete();
    }
}

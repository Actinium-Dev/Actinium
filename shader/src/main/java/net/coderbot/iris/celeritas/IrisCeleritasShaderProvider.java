package net.coderbot.iris.celeritas;

import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebug;
import com.gtnewhorizons.angelica.glsm.shader.ProgramBinaryCache;
import dhj.embeddedt.embeddium.api.shader.BlockRenderLayer;
import dhj.embeddedt.embeddium.api.shader.ShaderProvider;
import dhj.embeddedt.embeddium.impl.gl.shader.GlProgram;
import dhj.embeddedt.embeddium.impl.render.chunk.RenderPassConfiguration;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderInterface;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexType;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchMode;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import net.coderbot.iris.Iris;
import net.coderbot.iris.block_rendering.BlockRenderingSettings;
import net.coderbot.iris.celeritas.vertices.ExtendedChunkVertexType;
import net.coderbot.iris.celeritas.vertices.QuadRelativeIrisVertexType;
import net.coderbot.iris.celeritas.vertices.TerrainVertexFormatRequirements;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.coderbot.iris.shadows.ShadowRenderingState;
import net.minecraft.block.Block;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.Objects;

public class IrisCeleritasShaderProvider implements ShaderProvider {
    private final IrisCeleritasChunkProgramOverrides overrides = new IrisCeleritasChunkProgramOverrides();
    // TerrainPrograms compares vertex types by identity. Each attribute mask must reuse its original pair.
    private final Map<TerrainVertexFormatRequirements, VertexTypes> vertexTypes = new Object2ObjectOpenHashMap<>();
    private VertexTypes activeTypes = typesFor(TerrainVertexFormatRequirements.all());
    private RenderPassConfiguration<?> renderPassConfiguration;

    private record VertexTypes(ChunkVertexType attributes, ChunkVertexType pulled) {
        VertexTypes(TerrainVertexFormatRequirements requirements) {
            this(new ExtendedChunkVertexType(requirements), new QuadRelativeIrisVertexType(requirements));
        }

        ChunkVertexType current() {
            return VertexFetchMode.usePulling() ? pulled : attributes;
        }
    }

    private VertexTypes typesFor(TerrainVertexFormatRequirements requirements) {
        Objects.requireNonNull(requirements, "Vertex format requirements must not be null");
        return vertexTypes.computeIfAbsent(requirements, VertexTypes::new);
    }

    /** Reports the global terrain filtering policy using the standard solid atlas pass. */
    public int getTerrainQualityAnisotropy() {
        return this.renderPassConfiguration == null ? 1
                : this.renderPassConfiguration.defaultSolidMaterial().pass.atlasAnisotropy();
    }

    /** Matches the duration used by the active terrain program when updating section fades. */
    public int getChunkFadeInDurationMs() {
        return this.renderPassConfiguration == null ? 0
                : this.renderPassConfiguration.defaultSolidMaterial().pass.chunkFadeInDurationMs();
    }

    @Override
    public boolean isShadersEnabled() {
        return Iris.getCurrentPack().isPresent();
    }

    @Override
    public boolean isShadowPass() {
        return ShadowRenderingState.areShadowsCurrentlyBeingRendered();
    }

    @Override
    public boolean shouldUseFaceCulling() {
        return !ShadowRenderingState.areShadowsCurrentlyBeingRendered();
    }

    @Override
    @Nullable
    public GlProgram<? extends ChunkShaderInterface> getShaderOverride(TerrainRenderPass pass) {
        if (!isShadersEnabled() || renderPassConfiguration == null) {
            return null;
        }
        return overrides.getProgramOverride(pass, renderPassConfiguration);
    }

    @Override
    public ChunkVertexType getVertexType(ChunkVertexType defaultType) {
        if (isShadersEnabled() && BlockRenderingSettings.INSTANCE.shouldUseExtendedVertexFormat()) {
            return activeTypes.current();
        }
        return defaultType;
    }

    @Override
    public void setRenderPassConfiguration(RenderPassConfiguration<?> configuration) {
        this.renderPassConfiguration = configuration;
    }

    @Override
    public int getBlockStateId(Block block, int metadata) {
        return BlockRenderingSettings.INSTANCE.getBlockStateId(block, metadata);
    }

    @Override
    public boolean requiresBlockMetadata(Block block) {
        var matches = BlockRenderingSettings.INSTANCE.getBlockMetaMatches();
        return matches != null && matches.containsKey(block);
    }

    @Override
    @Nullable
    public Map<Block, BlockRenderLayer> getBlockTypeIds() {
        return BlockRenderingSettings.INSTANCE.getBlockTypeIds();
    }

    public void deleteShaders() {
        overrides.deleteShaders();
    }

    public void prepareTerrainPrograms(WorldRenderingPipeline worldPipeline) {
        final CeleritasTerrainPipeline terrain = worldPipeline.getCeleritasTerrainPipeline();
        if (terrain == null) return;

        try {
            overrides.prepareShaders(worldPipeline, terrain, terrainWarmupPass(terrain));
        } catch (RuntimeException failure) {
            ProgramBinaryCache.abortFolderCompile();
            Iris.logger.warn("Terrain program precompilation failed. Compilation will be retried at first draw", failure);
        }
    }

    public void deleteTerrainPrograms(WorldRenderingPipeline worldPipeline) {
        overrides.deleteShaders(worldPipeline);
    }

    TerrainRenderPass terrainWarmupPass(CeleritasTerrainPipeline terrain) {
        var types = typesFor(terrain.getVertexFormatRequirements());
        return TerrainRenderPass.builder().name("iris_terrain_warmup")
                .vertexType(types.current()).primitiveType(QuadPrimitiveType.TRIANGULATED).build();
    }

    /**
     * Compiles every terrain program of {@code pipeline} and throws the results away. A separate overrides instance
     * keeps the programs the renderer is actually using untouched.
     */
    public void compileTerrainPrograms(CeleritasTerrainPipeline pipeline) {
        if (pipeline == null) return;
        final IrisCeleritasChunkProgramOverrides scratch = new IrisCeleritasChunkProgramOverrides();
        IrisCeleritasChunkProgramOverrides.deletePrograms(scratch.createShaders(pipeline, terrainWarmupPass(pipeline)));
    }

    public IrisCeleritasChunkProgramOverrides getOverrides() {
        return overrides;
    }

    /** Changes the shared section layout only when the selected dimension needs different attributes. */
    public void setVertexFormatRequirements(TerrainVertexFormatRequirements requirements) {
        var next = typesFor(requirements);
        if (activeTypes == next) {
            return;
        }

        activeTypes = next;
        BlockRenderingSettings.INSTANCE.requestRendererReload();
        if (GLSMPerfDebug.isEnabled()) {
            Iris.logger.info("[IrisTerrainLayout] attributeBytesPerQuad={} pulledBytesPerQuad={}",
                next.attributes().getLayout().bytesPerPrimitive(QuadPrimitiveType.TRIANGULATED),
                next.pulled().getLayout().bytesPerPrimitive(QuadPrimitiveType.TRIANGULATED));
        }
    }
}

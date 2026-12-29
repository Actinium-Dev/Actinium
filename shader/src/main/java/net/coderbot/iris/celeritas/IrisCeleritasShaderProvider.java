package net.coderbot.iris.celeritas;

import com.gtnewhorizons.angelica.glsm.shader.ProgramBinaryCache;
import dhj.embeddedt.embeddium.api.shader.BlockRenderLayer;
import dhj.embeddedt.embeddium.api.shader.ShaderProvider;
import net.coderbot.iris.Iris;
import net.coderbot.iris.block_rendering.BlockRenderingSettings;
import net.coderbot.iris.celeritas.vertices.ExtendedChunkVertexType;
import net.coderbot.iris.celeritas.vertices.QuadRelativeIrisVertexType;
import net.coderbot.iris.celeritas.vertices.TerrainVertexFormatRequirements;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.coderbot.iris.shadows.ShadowRenderingState;
import net.minecraft.block.Block;
import dhj.embeddedt.embeddium.impl.gl.shader.GlProgram;
import dhj.embeddedt.embeddium.impl.render.chunk.RenderPassConfiguration;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderInterface;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexType;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchMode;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.Objects;

public class IrisCeleritasShaderProvider implements ShaderProvider {
    private final IrisCeleritasChunkProgramOverrides overrides = new IrisCeleritasChunkProgramOverrides();
    private TerrainVertexFormatRequirements vertexFormatRequirements = TerrainVertexFormatRequirements.all();
    private ChunkVertexType attributeVertexType = new ExtendedChunkVertexType(this.vertexFormatRequirements);
    private ChunkVertexType pulledVertexType = new QuadRelativeIrisVertexType(this.vertexFormatRequirements);
    private RenderPassConfiguration<?> renderPassConfiguration;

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
            return this.extendedVertexType();
        }
        return defaultType;
    }

    private ChunkVertexType extendedVertexType() {
        return VertexFetchMode.usePulling() ? this.pulledVertexType : this.attributeVertexType;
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
            overrides.prepareShaders(worldPipeline, terrain, terrainWarmupPass());
        } catch (RuntimeException failure) {
            ProgramBinaryCache.abortFolderCompile();
            Iris.logger.warn("Terrain program precompilation failed. Compilation will be retried at first draw", failure);
        }
    }

    public void deleteTerrainPrograms(WorldRenderingPipeline worldPipeline) {
        overrides.deleteShaders(worldPipeline);
    }

    private TerrainRenderPass terrainWarmupPass() {
        return TerrainRenderPass.builder().name("iris_terrain_warmup")
                .vertexType(this.extendedVertexType()).primitiveType(QuadPrimitiveType.TRIANGULATED).build();
    }

    /**
     * Compiles every terrain program of {@code pipeline} and throws the results away. A separate overrides instance
     * keeps the programs the renderer is actually using untouched.
     */
    public void compileTerrainPrograms(CeleritasTerrainPipeline pipeline) {
        if (pipeline == null) return;
        final IrisCeleritasChunkProgramOverrides scratch = new IrisCeleritasChunkProgramOverrides();
        IrisCeleritasChunkProgramOverrides.deletePrograms(scratch.createShaders(pipeline, terrainWarmupPass()));
    }

    public IrisCeleritasChunkProgramOverrides getOverrides() {
        return overrides;
    }

    /** Updates the shared section-VBO layout once every transformed terrain program has been inspected. */
    public void setVertexFormatRequirements(TerrainVertexFormatRequirements requirements) {
        Objects.requireNonNull(requirements, "Vertex format requirements must not be null");
        if (this.vertexFormatRequirements.equals(requirements)) {
            return;
        }

        this.vertexFormatRequirements = requirements;
        this.attributeVertexType = new ExtendedChunkVertexType(requirements);
        this.pulledVertexType = new QuadRelativeIrisVertexType(requirements);
        BlockRenderingSettings.INSTANCE.requestRendererReload();
        Iris.logger.info("Celeritas terrain vertex format changed ({} bytes per quad with attributes, {} with vertex pulling)",
                this.attributeVertexType.getLayout().bytesPerPrimitive(QuadPrimitiveType.TRIANGULATED),
                this.pulledVertexType.getLayout().bytesPerPrimitive(QuadPrimitiveType.TRIANGULATED));
    }
}

package net.coderbot.iris.pipeline;

import com.gtnewhorizon.gtnhlib.util.FastutilIterators;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebug;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.hooks.PendingProgramSelection;
import dhj.embeddedt.embeddium.api.shader.ShaderProvider;
import dhj.embeddedt.embeddium.api.shader.ShaderProviderHolder;
import it.unimi.dsi.fastutil.objects.Object2LongMap;
import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import lombok.Getter;
import net.coderbot.iris.Iris;
import net.coderbot.iris.block_rendering.BlockRenderingSettings;
import net.coderbot.iris.celeritas.IrisCeleritasShaderProvider;
import net.coderbot.iris.debug.flight.GlFlightRecording;
import net.coderbot.iris.gl.framebuffer.MinecraftFramebufferHelper;
import net.coderbot.iris.gl.program.RetainedPrograms;
import net.coderbot.iris.gl.sampler.SamplerLimits;
import net.coderbot.iris.texture.pbr.PBRTextureManager;
import net.coderbot.iris.uniforms.SystemTimeUniforms;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

import java.util.Optional;
import java.util.function.Function;

public class PipelineManager {

	private static final long IDLE_PIPELINE_TIMEOUT_NS = 30_000_000_000L;
	private static final long EVICTION_SCAN_INTERVAL_NS = 1_000_000_000L;

	private final Function<String, WorldRenderingPipeline> pipelineFactory;
    private final Object2ObjectMap<String, WorldRenderingPipeline> pipelinesPerDimension = new Object2ObjectOpenHashMap<>();
    private final Object2LongMap<String> pipelineLastUsedNs = new Object2LongOpenHashMap<>();
	private long lastEvictionScanNs;
	private WorldRenderingPipeline pipeline = new FixedFunctionWorldRenderingPipeline();
	private String lastPreparedDimension = null;
    @Getter
	private int versionCounterForSodiumShaderReload = 0;

	public PipelineManager(Function<String, WorldRenderingPipeline> pipelineFactory) {
		this.pipelineFactory = pipelineFactory;
		updateGlsmHookConsumers();
	}

	/**
	 * Only a DeferredWorldRenderingPipeline consumes the GLSM blend/program events with observable
	 * side effects; while fixed-function rendering is active the per-call snapshot/post work in
	 * GLStateManager is skipped entirely.
	 */
	private void updateGlsmHookConsumers() {
		GLSMHooks.consumersActive = pipeline instanceof DeferredWorldRenderingPipeline;
	}

	/**
	 * Drops a deferred program selection published by a pipeline that is no longer active, so a
	 * dimension switch or a teardown never leaves the slot pointing at another pipeline.
	 */
	private void clearStalePendingSelection() {
		final PendingProgramSelection pending = GLSMHooks.pendingProgramSelection;
		if (pending != null && pending != pipeline) {
			GLSMHooks.pendingProgramSelection = null;
		}
	}

	public WorldRenderingPipeline preparePipeline(String currentDimension) {
		// Portal views can switch dimensions within one frame.
		WorldRenderingPipeline previous = pipeline;
		long nowNs = System.nanoTime();
		evictIdlePipelines(currentDimension, nowNs);

		if (lastPreparedDimension != null && !lastPreparedDimension.equals(currentDimension)) {
			GlFlightRecording.dimensionChange(lastPreparedDimension, currentDimension);
		}
		lastPreparedDimension = currentDimension;

		WorldRenderingPipeline cached = pipelinesPerDimension.get(currentDimension);
		if (cached == null) {
			SystemTimeUniforms.COUNTER.reset();
			SystemTimeUniforms.TIMER.reset();

			Iris.logger.info("Creating pipeline for dimension '{}'", currentDimension);
			GlFlightRecording.beginPipelineCreate(currentDimension);
			Iris.beginFolderTracking(currentDimension);
			try {
				pipeline = pipelineFactory.apply(currentDimension);
				if (ShaderProviderHolder.getProvider() instanceof IrisCeleritasShaderProvider provider) {
					provider.prepareTerrainPrograms(pipeline);
				}
			} finally {
				Iris.endFolderTracking();
				if (Iris.getCurrentPack().isPresent()) RetainedPrograms.afterPipelineBuilt();
			}
			MinecraftFramebufferHelper.restoreMainFramebuffer(true);
			pipelinesPerDimension.put(currentDimension, pipeline);
			GlFlightRecording.endPipelineCreate(currentDimension);
		} else {
			pipeline = cached;
		}
		pipelineLastUsedNs.put(currentDimension, nowNs);

		if (pipeline != previous) {
			applyBlockRenderingSettings(currentDimension, cached != null);
			RenderSystem.onShaderPackReloaded(pipeline instanceof DeferredWorldRenderingPipeline ? Iris.getCurrentPackName() : "");
		}
		updateGlsmHookConsumers();
		clearStalePendingSelection();
		return pipeline;
	}

	private void applyBlockRenderingSettings(String dimension, boolean cached) {
		var settings = BlockRenderingSettings.INSTANCE;
		var previousMaterials = settings.getBlockMetaMatches();
		if (pipeline instanceof DeferredWorldRenderingPipeline deferred) {
			deferred.applyBlockRenderingSettings();
		} else {
			FixedFunctionWorldRenderingPipeline.applyBlockRenderingSettings();
		}
		if (GLSMPerfDebug.isEnabled()) {
			Iris.logger.info("[IrisTerrainResume] dimension={} cached={} materialsReused={} ao={} separateAo={} extended={} glassDepth={} reloadRequired={}",
				dimension, cached, previousMaterials != null && previousMaterials == settings.getBlockMetaMatches(),
				settings.getAmbientOcclusionLevel(), settings.shouldUseSeparateAo(), settings.shouldUseExtendedVertexFormat(),
				settings.shouldWriteStainedGlassDepth(), settings.isReloadRequired());
		}
	}

	private void evictIdlePipelines(String activeDimension, long nowNs) {
		if (nowNs - lastEvictionScanNs < EVICTION_SCAN_INTERVAL_NS) {
			return;
		}
		lastEvictionScanNs = nowNs;

        for (var iterator = FastutilIterators.fastIterator(pipelinesPerDimension); iterator.hasNext(); ) {
            var entry = iterator.next();
			String dimensionName = entry.getKey();
			if (dimensionName.equals(activeDimension)) {
				continue;
			}
            if (pipelineLastUsedNs.containsKey(dimensionName)
                && nowNs - pipelineLastUsedNs.getLong(dimensionName) <= IDLE_PIPELINE_TIMEOUT_NS) {
				continue;
			}

			GlFlightRecording.beginPipelineDestroy(dimensionName);
			Iris.logger.info("Destroying idle pipeline for dimension '{}'", dimensionName);
			if (ShaderProviderHolder.getProvider() instanceof IrisCeleritasShaderProvider provider) {
				provider.deleteTerrainPrograms(entry.getValue());
			}
			resetTextureState();
			entry.getValue().destroy();
			MinecraftFramebufferHelper.restoreMainFramebuffer(true);
			GlFlightRecording.endPipelineDestroy(dimensionName);
			iterator.remove();
            pipelineLastUsedNs.removeLong(dimensionName);
		}
	}

	/** Returns whether the given pipeline is still held by the per-dimension cache. */
	public boolean isPipelineCached(WorldRenderingPipeline candidate) {
		return pipelinesPerDimension.containsValue(candidate);
	}

	@Nullable
	public WorldRenderingPipeline getPipelineNullable() {
		return pipeline;
	}

	public Optional<WorldRenderingPipeline> getPipeline() {
		return Optional.ofNullable(pipeline);
	}


	/** Discards a throwaway pipeline built for precompiling one shader folder; active pipelines stay intact. */
	public void discardPipeline(WorldRenderingPipeline unused) {
		resetTextureState();
		unused.destroy();
		MinecraftFramebufferHelper.restoreMainFramebuffer(true);
	}

	/** Prepare a new pipeline before resuming world rendering after a shader reload. */
	public void destroyPipeline() {
        for (var iterator = FastutilIterators.fastIterator(pipelinesPerDimension); iterator.hasNext(); ) {
            var entry = iterator.next();
			String dimensionName = entry.getKey();
			WorldRenderingPipeline pipeline = entry.getValue();
			GlFlightRecording.beginPipelineDestroy(dimensionName);
			Iris.logger.info("Destroying pipeline for dimension '{}'", dimensionName);
			resetTextureState();
			pipeline.destroy();
			MinecraftFramebufferHelper.restoreMainFramebuffer(true);
			GlFlightRecording.endPipelineDestroy(dimensionName);
		}

		pipelinesPerDimension.clear();
		pipelineLastUsedNs.clear();
		pipeline = null;
		lastPreparedDimension = null;
		versionCounterForSodiumShaderReload++;
		RenderSystem.onShaderPackReloaded("");
		FixedFunctionWorldRenderingPipeline.applyBlockRenderingSettings();
		updateGlsmHookConsumers();
		clearStalePendingSelection();
		PBRTextureManager.INSTANCE.clear();

		// The lazy version-counter cleanup in the terrain shader provider only runs while
		// shaders are enabled; delete the chunk programs here so disabling shaders does not
		// strand them (and their references into the destroyed pipeline) until re-enable.
		deleteTerrainShaders(ShaderProviderHolder.getProvider());

		MinecraftFramebufferHelper.restoreMainFramebuffer(true);
	}

	static void deleteTerrainShaders(@Nullable ShaderProvider terrainShaderProvider) {
		if (terrainShaderProvider != null) {
			terrainShaderProvider.deleteShaders();
		}
	}

	private void resetTextureState() {
		// Release render target bindings before the pipeline deletes their textures.
		for (int i = 0; i < SamplerLimits.get().getMaxTextureUnits(); i++) {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + i);
			GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
		}

        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
	}
}

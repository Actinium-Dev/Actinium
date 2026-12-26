package net.coderbot.iris.pipeline;

import com.gtnewhorizon.gtnhlib.util.FastutilIterators;
import com.gtnewhorizons.angelica.glsm.DisplayListManager;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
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
import net.coderbot.iris.celeritas.CeleritasTerrainPipeline;
import net.coderbot.iris.celeritas.IrisCeleritasShaderProvider;
import net.coderbot.iris.debug.flight.GlFlightRecording;
import net.coderbot.iris.gl.blending.AlphaTestStorage;
import net.coderbot.iris.gl.blending.BlendModeStorage;
import net.coderbot.iris.gl.blending.DepthColorStorage;
import net.coderbot.iris.gl.framebuffer.MinecraftFramebufferHelper;
import net.coderbot.iris.shadows.ShadowRenderingState;
import net.coderbot.iris.texture.pbr.PBRTextureManager;
import net.coderbot.iris.uniforms.SystemTimeUniforms;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

public class PipelineManager {

	private static final long IDLE_PIPELINE_TIMEOUT_NS = 30_000_000_000L;
	private static final long EVICTION_SCAN_INTERVAL_NS = 1_000_000_000L;

	private final Function<String, WorldRenderingPipeline> pipelineFactory;
    private final Object2ObjectMap<String, WorldRenderingPipeline> pipelinesPerDimension = new Object2ObjectOpenHashMap<>();
    private final Object2LongMap<String> pipelineLastUsedNs = new Object2LongOpenHashMap<>();
	private long lastEvictionScanNs;
	// Constructing a new fixed-function pipeline would reset the loaded pack's block rendering settings.
	private final WorldRenderingPipeline shaderlessPipeline = new FixedFunctionWorldRenderingPipeline();
	private WorldRenderingPipeline pipeline = shaderlessPipeline;
	private Thread shaderlessDrawThread;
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

	/**
	 * Uses the original fixed-function pipeline between shaded world passes without reloading the pack.
	 * The caller binds the draw target and program, and restores GL state before hooks resume.
	 */
	public void runWithoutShaders(Runnable draw) {
		Objects.requireNonNull(draw, "draw");
		if (!GLStateManager.isMainThread() || DisplayListManager.isRecording()) {
			throw new IllegalStateException("Shaderless drawing requires the render thread outside display-list recording");
		}
		if (ShadowRenderingState.areShadowsCurrentlyBeingRendered() || BlendModeStorage.isOverrideHeld()
			|| AlphaTestStorage.isOverrideHeld() || DepthColorStorage.isOverrideHeld()) {
			throw new IllegalStateException("Release shader pass overrides before drawing without shaders");
		}

		final Thread previousDrawThread = shaderlessDrawThread;
		final boolean consumersActive = GLSMHooks.consumersActive;
		final PendingProgramSelection pending = GLSMHooks.pendingProgramSelection;
		shaderlessDrawThread = Thread.currentThread();
		GLSMHooks.consumersActive = false;
		GLSMHooks.pendingProgramSelection = null;
		try {
			draw.run();
		} finally {
			GLSMHooks.pendingProgramSelection = pending;
			GLSMHooks.consumersActive = consumersActive;
			shaderlessDrawThread = previousDrawThread;
		}
	}

	/** Returns whether render-time queries on this thread use the temporary fixed-function pipeline. */
	public boolean isRenderingWithoutShaders() {
		return shaderlessDrawThread == Thread.currentThread();
	}

	public WorldRenderingPipeline preparePipeline(String currentDimension) {
		if (isRenderingWithoutShaders()) {
			return shaderlessPipeline;
		}

		// Portal-style mods (e.g. BetterPortals) legitimately render another dimension within the
		// same frame, so a dimension flip is not necessarily a world-load event: keep every
		// dimension's pipeline cached and just switch to it. Pipelines of dimensions that stop
		// being rendered (portal gone, dimension left behind) are destroyed once they have been
		// idle for IDLE_PIPELINE_TIMEOUT_NS so their render targets and programs are reclaimed;
		// shaderpack reload / world unload still tears down everything via destroyPipeline().
		long nowNs = System.nanoTime();
		evictIdlePipelines(currentDimension, nowNs);

		if (lastPreparedDimension != null && !lastPreparedDimension.equals(currentDimension)) {
			GlFlightRecording.dimensionChange(lastPreparedDimension, currentDimension);
		}
		lastPreparedDimension = currentDimension;

		if (!pipelinesPerDimension.containsKey(currentDimension)) {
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
			}
			MinecraftFramebufferHelper.restoreMainFramebuffer(true);
			pipelinesPerDimension.put(currentDimension, pipeline);
			GlFlightRecording.endPipelineCreate(currentDimension);
		} else {
			pipeline = pipelinesPerDimension.get(currentDimension);
		}
		pipelineLastUsedNs.put(currentDimension, nowNs);

		CeleritasTerrainPipeline terrain = pipeline.getCeleritasTerrainPipeline();
		BlockRenderingSettings.INSTANCE.setWriteStainedGlassDepth(terrain != null && terrain.shouldWriteStainedGlassDepth());
		updateGlsmHookConsumers();
		clearStalePendingSelection();
		return pipeline;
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
		return isRenderingWithoutShaders() ? shaderlessPipeline : pipeline;
	}

	public Optional<WorldRenderingPipeline> getPipeline() {
		return Optional.ofNullable(getPipelineNullable());
	}


	/** Discards a throwaway pipeline built for precompiling one shader folder; active pipelines stay intact. */
	public void discardPipeline(WorldRenderingPipeline unused) {
		resetTextureState();
		unused.destroy();
		MinecraftFramebufferHelper.restoreMainFramebuffer(true);
	}

	/**
	 * Destroys all the current pipelines.
	 *
	 * <p>This method is <b>EXTREMELY DANGEROUS!</b> It is a huge potential source of hard-to-trace inconsistencies
	 * in program state. You must make sure that you <i>immediately</i> re-prepare the pipeline after destroying
	 * it to prevent the program from falling into an inconsistent state.</p>
	 *
	 * <p>In particular, </p>
	 *
	 * @see <a href="https://github.com/IrisShaders/Iris/issues/1330">this GitHub issue</a>
	 */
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
		BlockRenderingSettings.INSTANCE.setWriteStainedGlassDepth(false);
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
		for (int i = 0; i < 16; i++) {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + i);
			GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
		}

        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
	}
}

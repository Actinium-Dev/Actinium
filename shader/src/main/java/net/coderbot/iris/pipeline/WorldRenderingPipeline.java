package net.coderbot.iris.pipeline;

import com.gtnewhorizons.angelica.compat.mojang.Camera;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import net.coderbot.iris.layer.GbufferPrograms;
import net.coderbot.iris.celeritas.CeleritasTerrainPipeline;
import net.coderbot.iris.compat.dh.DHCompat;
import net.coderbot.iris.features.FeatureFlags;
import net.coderbot.iris.gbuffer_overrides.matching.InputAvailability;
import net.coderbot.iris.gbuffer_overrides.matching.SpecialCondition;
import net.coderbot.iris.gbuffer_overrides.state.RenderTargetStateListener;
import net.coderbot.iris.gl.texture.TextureType;
import net.coderbot.iris.helpers.Tri;
import net.coderbot.iris.shaderpack.CloudSetting;
import net.coderbot.iris.shaderpack.texture.TextureStage;
import net.coderbot.iris.texture.pbr.PBRType;
import net.coderbot.iris.uniforms.FrameUpdateNotifier;
import net.minecraft.client.renderer.EntityRenderer;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.OptionalInt;

public interface WorldRenderingPipeline {
	void beginLevelRendering();

	/** Fixed-function rendering owns no shader targets. All pipelines share the layer scopes. */
	default void abortLevelRendering() {
		GbufferPrograms.abortFrame();
	}
	void renderPreSkyPrepare();
	void renderShadows(EntityRenderer levelRenderer, Camera camera);

	/** Returns the current shadow pass target, using the depth target for a pass without a program. */
	default int getShadowDrawFramebuffer(int depthTarget) {
		return depthTarget;
	}
	void addDebugText(List<String> messages);
	OptionalInt getForcedShadowRenderDistanceChunksForDisplay();

	WorldRenderingPhase getPhase();

	void setOverridePhase(WorldRenderingPhase phase);
	void setPhase(WorldRenderingPhase phase);
	void setInputs(InputAvailability availability);
	void setSpecialCondition(SpecialCondition special);

	/**
	 * Declares whether the following draws are translucent, or hands the decision back to the
	 * live blend state when null.
	 */
	void setDeclaredTranslucency(@Nullable Boolean translucent);

	RenderTargetStateListener getRenderTargetStateListener();

	int getCurrentNormalTexture();
	int getCurrentSpecularTexture();

	/** Zero leaves filtering to the texture on pipelines without PBR sampler objects. */
	default int getCurrentPbrSampler(PBRType type) {
		return 0;
	}

	void onBindTexture(int id);

	/** Reapplies the complete pass state after a temporary owned-program override. */
	void restoreActivePass();

	/** Restores the active pass and releases program overrides held by a foreign renderer. */
	default void restorePassAfterForeignDraw() {
		restoreActivePass();
	}

	/** Rebinds the active pass program and framebuffer after a batch restored foreign draw state. */
	default void rebindCurrentPass() {
	}

	/** Called at each entity render boundary so the pass can be re-matched between entities. */
	default void onEntityRenderBoundary() {
	}

	void beginHand();

	void beginTranslucents();
	void finalizeLevelRendering();
	void destroy();

	CeleritasTerrainPipeline getCeleritasTerrainPipeline();
	FrameUpdateNotifier getFrameUpdateNotifier();
	DHCompat getDHCompat();

	/** Returns whether the shader pack requires geometry outside the main view frustum. */
	default boolean shouldDisableFrustumCulling() {
		return false;
	}

	/** Iris omits opaque terrain and visible entities from the main view for this directive. */
	default boolean skipAllRendering() {
		return false;
	}

	boolean shouldDisableVanillaEntityShadows();
	boolean shouldDisableDirectionalShading();
	CloudSetting getCloudSetting();
	boolean shouldRenderUnderwaterOverlay();
	boolean shouldRenderVignette();
	boolean shouldRenderSun();
	boolean shouldRenderMoon();
	boolean shouldRenderStars();
	boolean shouldRenderSkyDisc();
	boolean shouldRenderWeather();
	boolean shouldRenderWeatherParticles();

    /** Whether this pack needs sections behind occluders to remain in the main terrain list. */
    default boolean shouldDisableOcclusionCulling() {
        return false;
    }
	boolean shouldWriteRainAndSnowToDepthBuffer();
	boolean shouldRenderParticlesBeforeDeferred();

	/**
	 * Returns whether Forge pass 1 entities must render before the deferred stage because the
	 * active shader pack routes translucent entities through a deferred entity program.
	 */
	default boolean shouldRenderPassOneEntitiesBeforeDeferred() {
		return false;
	}

	boolean allowConcurrentCompute();

	float getSunPathRotation();

	boolean hasFeature(FeatureFlags flag);
	Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> getTextureMap();
}

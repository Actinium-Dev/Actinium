package net.coderbot.iris.pipeline;

import com.gtnewhorizons.angelica.compat.mojang.Camera;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import dhj.embeddedt.embeddium.impl.model.light.debug.AODebug;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectMaps;
import net.coderbot.iris.block_rendering.BlockRenderingSettings;
import net.coderbot.iris.celeritas.CeleritasTerrainPipeline;
import net.coderbot.iris.compat.dh.DHCompat;
import net.coderbot.iris.features.FeatureFlags;
import net.coderbot.iris.gbuffer_overrides.matching.InputAvailability;
import net.coderbot.iris.gbuffer_overrides.matching.SpecialCondition;
import net.coderbot.iris.gbuffer_overrides.state.RenderTargetStateListener;
import net.coderbot.iris.gl.texture.TextureType;
import net.coderbot.iris.gl.framebuffer.MinecraftFramebufferHelper;
import net.coderbot.iris.helpers.Tri;
import net.coderbot.iris.shaderpack.CloudSetting;
import net.coderbot.iris.shaderpack.texture.TextureStage;
import net.coderbot.iris.uniforms.FrameUpdateNotifier;
import net.minecraft.client.renderer.EntityRenderer;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.OptionalInt;

public class FixedFunctionWorldRenderingPipeline implements WorldRenderingPipeline {
    static void applyBlockRenderingSettings() {
        var settings = BlockRenderingSettings.INSTANCE;
        settings.setMaterials(null);
        settings.setDisableDirectionalShading(false);
        settings.setUseSeparateAo(false);
        settings.setAmbientOcclusionLevel(1.0f);
        settings.setUseExtendedVertexFormat(false);
        settings.setWriteStainedGlassDepth(false);
        AODebug.logSettings("fixed", 1.0f, false);
    }

	@Override
	public void beginLevelRendering() {
        MinecraftFramebufferHelper.bindWorldFramebuffer(true);
		GLSMPrograms.glUseProgram(0);
	}

	@Override
	public void renderPreSkyPrepare() {
	}

	@Override
	public void renderShadows(EntityRenderer levelRenderer, Camera camera) {
	}

	@Override
	public void addDebugText(List<String> messages) {
	}

	@Override
	public OptionalInt getForcedShadowRenderDistanceChunksForDisplay() {
		return OptionalInt.empty();
	}

	@Override
	public WorldRenderingPhase getPhase() {
		return WorldRenderingPhase.NONE;
	}

	@Override
	public void setOverridePhase(WorldRenderingPhase phase) {

	}

	@Override
	public void setPhase(WorldRenderingPhase phase) {

	}

	@Override
	public void setInputs(InputAvailability availability) {

	}

	@Override
	public void setSpecialCondition(SpecialCondition special) {

	}

	@Override
	public void setDeclaredTranslucency(@Nullable Boolean translucent) {

	}

	@Override
	public RenderTargetStateListener getRenderTargetStateListener() {
		return RenderTargetStateListener.NOP;
	}

	@Override
	public int getCurrentNormalTexture() {
		return 0;
	}

	@Override
	public int getCurrentSpecularTexture() {
		return 0;
	}

	@Override
	public void onBindTexture(int id) {

	}

	@Override
	public void restoreActivePass() {
		// Fixed-function rendering has no shader-pack pass state to restore.
	}

	@Override
	public void beginHand() {
	}

	@Override
	public void beginTranslucents() {
	}

	@Override
	public void finalizeLevelRendering() {
	}

	@Override
	public void destroy() {
	}

	@Override
	public CeleritasTerrainPipeline getCeleritasTerrainPipeline() {
		return null;
	}

	@Override
	public FrameUpdateNotifier getFrameUpdateNotifier() {
		return new FrameUpdateNotifier();
	}

	private static final DHCompat DH_COMPAT = new DHCompat(null, false);

	@Override
	public DHCompat getDHCompat() {
		return DH_COMPAT;
	}

	@Override
	public boolean shouldDisableVanillaEntityShadows() {
		return false;
	}

	@Override
	public boolean shouldDisableDirectionalShading() {
		return false;
	}

	@Override
	public CloudSetting getCloudSetting() {
		return CloudSetting.DEFAULT;
	}

	@Override
	public boolean shouldRenderUnderwaterOverlay() {
		return true;
	}

	@Override
	public boolean shouldRenderVignette() {
		return true;
	}

	@Override
	public boolean shouldRenderSun() {
		return true;
	}

	@Override
	public boolean shouldRenderMoon() {
		return true;
	}

	@Override
	public boolean shouldRenderStars() {
		return true;
	}

	@Override
	public boolean shouldRenderSkyDisc() {
		return true;
	}

	@Override
	public boolean shouldRenderWeather() {
		return true;
	}

	@Override
	public boolean shouldRenderWeatherParticles() {
		return true;
	}

	@Override
	public boolean shouldWriteRainAndSnowToDepthBuffer() {
		return false;
	}

	@Override
	public boolean shouldRenderParticlesBeforeDeferred() {
		return false;
	}

	@Override
	public boolean allowConcurrentCompute() {
		return false;
	}

	@Override
	public float getSunPathRotation() {
		return 0;
	}

	@Override
	public boolean hasFeature(FeatureFlags flag) {
		return false;
	}

	@Override
	public Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> getTextureMap() {
		return Object2ObjectMaps.emptyMap();
	}
}

package net.coderbot.iris.pipeline;

import com.gtnewhorizons.angelica.api.shadows.ShadowCasters;
import com.gtnewhorizons.angelica.api.shadows.ShadowStage;
import com.gtnewhorizons.angelica.glsm.profiling.GpuStage;
import com.gtnewhorizons.angelica.glsm.profiling.GpuTimings;
import com.gtnewhorizons.angelica.glsm.profiling.RenderViewKind;
import com.gtnewhorizons.angelica.glsm.profiling.ProfilePoint;
import com.gtnewhorizons.angelica.glsm.profiling.RenderProfiling;

import com.google.common.collect.ImmutableList;
import com.gtnewhorizons.angelica.compat.mojang.Camera;
import com.gtnewhorizons.angelica.compat.mojang.GameModeUtil;
import com.gtnewhorizons.angelica.glsm.CompatUniformManager;
import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLDebug;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.StateSet;
import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebug;
import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import com.gtnewhorizons.angelica.glsm.shadow.InternalShadowRenderingState;
import com.gtnewhorizons.angelica.rendering.RenderingState;
import dhj.embeddedt.embeddium.impl.gl.device.RenderDevice;
import dhj.embeddedt.embeddium.impl.render.terrain.SimpleWorldRenderer;
import dhj.embeddedt.embeddium.impl.render.viewport.Viewport;
import dhj.embeddedt.embeddium.impl.render.viewport.ViewportProvider;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.coderbot.iris.Iris;
import net.coderbot.iris.celeritas.WorldRendererCompat;
import net.coderbot.iris.celeritas.WorldRendererCompatBridge;
import net.coderbot.iris.compat.dh.DHCompat;
import net.coderbot.iris.compat.rfp2.Rfp2Compat;
import net.coderbot.iris.debug.IrisDebugOptions;
import net.coderbot.iris.debug.IrisGlDebug;
import net.coderbot.iris.debug.ShaderRenderCaptures;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureScope;
import net.coderbot.iris.gl.MatrixStack;
import net.coderbot.iris.gl.framebuffer.GlFramebuffer;
import net.coderbot.iris.gl.framebuffer.MinecraftFramebufferHelper;
import net.coderbot.iris.gl.program.ProgramUniforms;
import net.coderbot.iris.gui.option.IrisVideoSettings;
import net.coderbot.iris.layer.GbufferPrograms;
import net.coderbot.iris.shaderpack.PackDirectives;
import net.coderbot.iris.shaderpack.PackShadowDirectives;
import net.coderbot.iris.shaderpack.ProgramSource;
import net.coderbot.iris.shaderpack.ShadowCullState;
import net.coderbot.iris.shadow.ShadowMatrices;
import net.coderbot.iris.rendertarget.WorldViewBridge;
import net.coderbot.iris.shadows.CullingDataCache;
import net.coderbot.iris.shadows.ShadowCompositeRenderer;
import net.coderbot.iris.shadows.ShadowRenderTargets;
import net.coderbot.iris.shadows.frustum.BoxCuller;
import net.coderbot.iris.shadows.frustum.CullEverythingFrustum;
import net.coderbot.iris.shadows.frustum.FrustumHolder;
import net.coderbot.iris.shadows.frustum.advanced.AdvancedShadowCullingFrustum;
import net.coderbot.iris.shadows.frustum.advanced.SafeZoneCullingFrustum;
import net.coderbot.iris.shadows.frustum.fallback.BoxCullingFrustum;
import net.coderbot.iris.shadows.frustum.fallback.NonCullingFrustum;
import net.coderbot.iris.uniforms.CapturedRenderingState;
import net.coderbot.iris.uniforms.CelestialUniforms;
import net.coderbot.iris.uniforms.EntityIdHelper;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.EntityRenderer;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.profiler.Profiler;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.ARBTextureSwizzle;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL30;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

public class ShadowRenderer {
	public static final Matrix4f MODELVIEW = new Matrix4f();
    public static final FloatBuffer MODELVIEW_BUFFER = BufferUtils.createFloatBuffer(16);
	public static final Matrix4f PROJECTION = new Matrix4f();
    public static final List<TileEntity> visibleTileEntities = new ObjectArrayList<>();
    public static final List<TileEntity> globalTileEntities = new ObjectArrayList<>();
	public static boolean ACTIVE = false;
	private static ShadowRenderer activeRenderer;
	/** Shadow uniforms must use the angle used to build the visible lists. */
	private static float activeShadowAngle = Float.NaN;

	public static Frustum FRUSTUM;

	private static final Comparator<Entity> ENTITY_CLASS_COMPARATOR = Comparator.comparingInt(a -> System.identityHashCode(a.getClass()));
	private static final NonCullingFrustum NON_CULLING_FRUSTUM = new NonCullingFrustum();
	private static final CullEverythingFrustum CULL_EVERYTHING_FRUSTUM = new CullEverythingFrustum();
	private static final List<BlockRenderLayer> OPAQUE_SHADOW_TERRAIN_LAYERS = ImmutableList.of(
		BlockRenderLayer.SOLID,
		BlockRenderLayer.CUTOUT_MIPPED,
		BlockRenderLayer.CUTOUT
	);

	public static ShadowRenderTargets CURRENT_TARGETS = null;
	private final float halfPlaneLength;
	private final float voxelDistance;
	private final float renderDistanceMultiplier;
	private final float entityShadowDistanceMultiplier;
	private final int resolution;
	private final float intervalSize;
	private final Float fov;
	private final ShadowRenderTargets targets;
	private final ShadowCullState packCullingState;
	private final ShadowCompositeRenderer compositeRenderer;
	private boolean packHasVoxelization;
	private final boolean shouldRenderTerrain;
	private final boolean shouldRenderTranslucent;
	private final boolean shouldRenderEntities;
	private final boolean shouldRenderPlayer;
	private final boolean shouldRenderBlockEntities;
	private final boolean shouldRenderLightBlockEntities;
	private final float sunPathRotation;
    private final ObjectArrayList<MipmapPass> mipmapPasses = new ObjectArrayList<>();
	private final String debugStringOverall;
	private FrustumHolder terrainFrustumHolder;
	private FrustumHolder entityFrustumHolder;
	private int renderedShadowEntities = 0;
	private int renderedShadowTileEntities = 0;
	private int celeritasShadowFrame = 0;
	private final ShadowSearchTracker shadowSearchTracker = new ShadowSearchTracker();
	private WorldClient terrainSnapshotWorld;
	private float terrainSnapshotAngle;
	private Profiler profiler;
    private final ObjectArrayList<Entity> renderedEntitiesList = new ObjectArrayList<>(64);
	private final MatrixStack shadowModelView = new MatrixStack();
	private final CelestialUniforms celestialUniforms;


	private final AdvancedShadowCullingFrustum cachedAdvancedFrustum = new AdvancedShadowCullingFrustum();
	private final Vector3f shadowLightVectorCache = new Vector3f();
	private BoxCuller cachedBoxCuller;
	private BoxCullingFrustum cachedBoxCullingFrustum;
	private BoxCuller cachedAdvancedBoxCuller;
	private BoxCuller cachedTileEntityCuller;
	private double lastBoxCullerDistance = -1;
	private double lastAdvancedBoxCullerDistance = -1;
	private double lastTileEntityCullerDistance = -1;
	private final boolean shouldRenderDH;
	private final float nearPlane, farPlane;

	public ShadowRenderer(ProgramSource shadow, PackDirectives directives, ShadowRenderTargets shadowRenderTargets, ShadowCompositeRenderer compositeRenderer) {

		this.profiler = Minecraft.getMinecraft().profiler;
		activeShadowAngle = Float.NaN;

		final PackShadowDirectives shadowDirectives = directives.getShadowDirectives();
		this.nearPlane = shadowDirectives.getNearPlane();
		this.farPlane = shadowDirectives.getFarPlane();

		this.halfPlaneLength = shadowDirectives.getDistance();
		this.voxelDistance = shadowDirectives.getVoxelDistance();
		this.renderDistanceMultiplier = shadowDirectives.getDistanceRenderMul();
		this.entityShadowDistanceMultiplier = shadowDirectives.getEntityShadowDistanceMul();
		this.resolution = shadowDirectives.getResolution();
		this.intervalSize = shadowDirectives.getIntervalSize();
		this.shouldRenderTerrain = shadowDirectives.shouldRenderTerrain();
		this.shouldRenderTranslucent = shadowDirectives.shouldRenderTranslucent();
		this.shouldRenderEntities = shadowDirectives.shouldRenderEntities();
		this.shouldRenderPlayer = shadowDirectives.shouldRenderPlayer();
		this.shouldRenderBlockEntities = shadowDirectives.shouldRenderBlockEntities();
		this.shouldRenderLightBlockEntities = shadowDirectives.shouldRenderLightBlockEntities();
		this.shouldRenderDH = shadowDirectives.isDhShadowEnabled().orElse(false);

		this.compositeRenderer = compositeRenderer;

		debugStringOverall = "half plane = " + halfPlaneLength + " meters @ " + resolution + "x" + resolution;

		this.terrainFrustumHolder = new FrustumHolder();
		this.entityFrustumHolder = new FrustumHolder();

		this.fov = shadowDirectives.getFov();
		this.targets = shadowRenderTargets;

		if (shadow != null) {
			// Geometry shaders and image writes can voxelize terrain outside the visible frustum.
			this.packHasVoxelization = shadow.getGeometrySource().isPresent();
			this.packCullingState = shadowDirectives.getCullingState();
		} else {
			this.packHasVoxelization = false;
			this.packCullingState = ShadowCullState.DEFAULT;
		}

		this.sunPathRotation = directives.getSunPathRotation();
		this.celestialUniforms = new CelestialUniforms(this.sunPathRotation);

		configureSamplingSettings(shadowDirectives);
	}

	public void setUsesImages(boolean usesImages) {
		this.packHasVoxelization = packHasVoxelization || usesImages;
	}

	/** Whether this shadow pass includes ordinary block entities. */
	public static boolean shadowsBlockEntities() {
		return activeRenderer != null && activeRenderer.shouldRenderBlockEntities;
	}

	/** Whether this shadow pass explicitly includes light-emitting block entities. */
	public static boolean shadowsLightBlockEntities() {
		return activeRenderer != null && activeRenderer.shouldRenderLightBlockEntities;
	}

	/** Voxelizing shadow passes need a fresh caster search even when the light is stationary. */
	public boolean canReuseShadowGraph() {
		return shouldRenderTerrain && !packHasVoxelization;
	}

	public static MatrixStack createShadowModelView(float sunPathRotation, float intervalSize) {
		final Vector3d entityPos = getShadowCameraAnchor();

		final float shadowAngle = Float.isNaN(activeShadowAngle) ? getShadowAngle() : activeShadowAngle;

		final MatrixStack modelView = new MatrixStack();
		ShadowMatrices.createModelViewMatrix(modelView, shadowAngle, intervalSize, sunPathRotation, entityPos.x, entityPos.y, entityPos.z);

		return modelView;
	}

	private MatrixStack getShadowModelView(float shadowAngle) {
		final Vector3d entityPos = getShadowCameraAnchor();

		shadowModelView.reset();
		ShadowMatrices.createModelViewMatrix(shadowModelView, shadowAngle, this.intervalSize, this.sunPathRotation, entityPos.x, entityPos.y, entityPos.z);
		return shadowModelView;
	}

	private static Vector3d getShadowCameraAnchor() {
		return Camera.INSTANCE.getPos();
	}

	private static WorldClient getLevel() {
		return Objects.requireNonNull(Minecraft.getMinecraft().world);
	}

	private static float getSkyAngle() {
        return Minecraft.getMinecraft().world.getCelestialAngle(CapturedRenderingState.INSTANCE.getTickDelta());
	}

	private static float getSunAngle() {
		final float skyAngle = getSkyAngle();

		if (skyAngle < 0.75F) {
			return skyAngle + 0.25F;
		} else {
			return skyAngle - 0.75F;
		}
	}

	private static float getShadowAngle() {
		float shadowAngle = getSunAngle();

		if (!CelestialUniforms.isDay()) {
			shadowAngle -= 0.5F;
		}

		return shadowAngle;
	}

	private void configureSamplingSettings(PackShadowDirectives shadowDirectives) {
		final ImmutableList<PackShadowDirectives.DepthSamplingSettings> depthSamplingSettings =
			shadowDirectives.getDepthSamplingSettings();

		GLSMTextures.glActiveTexture(GL13.GL_TEXTURE4);

		configureDepthSampler(targets.getDepthTexture().getTextureId(), depthSamplingSettings.get(0));

		configureDepthSampler(targets.getDepthTextureNoTranslucents().getTextureId(), depthSamplingSettings.get(1));

		GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
	}

    private final IntBuffer swizzleBuf = BufferUtils.createIntBuffer(4);
	private void configureDepthSampler(int glTextureId, PackShadowDirectives.DepthSamplingSettings settings) {
		// Without sampler objects the texture itself must perform the depth comparison.
		if (settings.getHardwareFiltering() && !RenderSystem.supportsSamplerObjects()) {
			RenderSystem.texParameteri(glTextureId, GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_COMPARE_MODE, GL30.GL_COMPARE_REF_TO_TEXTURE);
		}

		// Workaround for issues with old shader packs like Chocapic v4.
		// They expected the driver to put the depth value in z, but it's supposed to only
		// be available in r. So we set up the swizzle to fix that.
        swizzleBuf.rewind();
        swizzleBuf.put(new int[] { GL11.GL_RED, GL11.GL_RED, GL11.GL_RED, GL11.GL_ONE }).rewind();
		RenderSystem.texParameteriv(glTextureId, GL11.GL_TEXTURE_2D, ARBTextureSwizzle.GL_TEXTURE_SWIZZLE_RGBA, swizzleBuf);

		configureSampler(glTextureId, settings);
	}

	private void configureSampler(int glTextureId, PackShadowDirectives.SamplingSettings settings) {
		if (settings.getMipmap()) {
			final int filteringMode = settings.getNearest() ? GL11.GL_NEAREST_MIPMAP_LINEAR : GL11.GL_LINEAR_MIPMAP_LINEAR;
			mipmapPasses.add(new MipmapPass(glTextureId, filteringMode));
		}

		if (!settings.getNearest()) {
			RenderSystem.texParameteri(glTextureId, GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
			RenderSystem.texParameteri(glTextureId, GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
		} else {
			RenderSystem.texParameteri(glTextureId, GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
			RenderSystem.texParameteri(glTextureId, GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
		}
	}

	private void generateMipmaps() {
		targets.markAllDirty();
		GLSMTextures.glActiveTexture(GL13.GL_TEXTURE4);
        final var mipmapPassesSize = mipmapPasses.size();
        final Object[] mipmapPassesArray = mipmapPasses.elements();
        for (int mipmapPassIndex = 0; mipmapPassIndex < mipmapPassesSize; mipmapPassIndex++) {
            MipmapPass mipmapPass = (MipmapPass) mipmapPassesArray[mipmapPassIndex];
			setupMipmappingForTexture(mipmapPass.getTexture(), mipmapPass.getTargetFilteringMode());
		}
		targets.generateMainColorMipmaps();

		GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
	}

	private void setupMipmappingForTexture(int texture, int filteringMode) {
		RenderSystem.generateMipmaps(texture, GL11.GL_TEXTURE_2D);
		RenderSystem.texParameteri(texture, GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, filteringMode);
	}

	private FrustumHolder createShadowFrustum(float renderMultiplier, FrustumHolder holder) {
		// The graph threshold also needs the light elevation for distance-only frusta.
		final Vector4f light = celestialUniforms.getShadowLightPositionInWorldSpace();
		shadowLightVectorCache.set(light.x(), light.y(), light.z()).normalize();
		String distanceInfo;
		String cullingInfo;
		if ((packCullingState == ShadowCullState.DISTANCE || packHasVoxelization) && packCullingState != ShadowCullState.ADVANCED && packCullingState != ShadowCullState.SAFE_ZONE) {
			double distance = halfPlaneLength * renderMultiplier;

			String reason;

			if (packCullingState == ShadowCullState.DISTANCE) {
				reason = "(set by shader pack)";
			} else {
				reason = "(voxelization detected)";
			}

			if (distance <= 0 || distance > Minecraft.getMinecraft().gameSettings.renderDistanceChunks * 16) {
				distanceInfo = Minecraft.getMinecraft().gameSettings.renderDistanceChunks * 16
					+ " blocks (capped by normal render distance)";
				cullingInfo = "disabled " + reason;
				return holder.setInfo(NON_CULLING_FRUSTUM, distanceInfo, cullingInfo);
			} else {
				distanceInfo = distance + " blocks (set by shader pack)";
				cullingInfo = "distance only " + reason;
				holder.setInfo(getOrCreateBoxCullingFrustum(distance), distanceInfo, cullingInfo);
			}
		} else {
			BoxCuller boxCuller;

			boolean hasSafeZone = packCullingState == ShadowCullState.SAFE_ZONE;

			if (hasSafeZone && renderMultiplier < 0) renderMultiplier = 1.0f;

			double distance = (hasSafeZone ? voxelDistance : halfPlaneLength) * renderMultiplier;
			String setter = "(set by shader pack)";

			if (renderMultiplier < 0) {
				distance = IrisVideoSettings.shadowDistance * 16;
				setter = "(set by user)";
			}

			if (distance >= Minecraft.getMinecraft().gameSettings.renderDistanceChunks * 16 && !hasSafeZone) {
				distanceInfo = Minecraft.getMinecraft().gameSettings.renderDistanceChunks * 16
					+ " blocks (capped by normal render distance)";
				boxCuller = null;
			} else {
				distanceInfo = distance + " blocks " + setter;

				if (distance == 0.0 && !hasSafeZone) {
					cullingInfo = "no shadows rendered";
					return holder.setInfo(CULL_EVERYTHING_FRUSTUM, distanceInfo, cullingInfo);
				}

				boxCuller = getOrCreateAdvancedBoxCuller(distance);
			}

			cullingInfo = hasSafeZone ? "Safe Zone Frustum Culling enabled" : "Advanced Occlusion Culling enabled";

			Matrix4fc stable = WorldViewBridge.stableProjection(new Matrix4f(CapturedRenderingState.INSTANCE.getGbufferProjection()));
			Matrix4fc projView = shouldRenderDH && DHCompat.hasRenderingEnabled() ? DHCompat.getStableProjection(stable) : stable;

			if (hasSafeZone) {
				BoxCuller distanceCuller = new BoxCuller(halfPlaneLength * renderMultiplier);
				SafeZoneCullingFrustum safeZoneFrustum = new SafeZoneCullingFrustum(
					Camera.INSTANCE.getModelViewMatrix(), projView,
					shadowLightVectorCache, boxCuller, distanceCuller);
				return holder.setInfo(safeZoneFrustum, distanceInfo, cullingInfo);
		} else {
			cachedAdvancedFrustum.init(Camera.INSTANCE.getModelViewMatrix(), projView, shadowLightVectorCache, boxCuller);
			return holder.setInfo(cachedAdvancedFrustum, distanceInfo, cullingInfo);
		}
		}

		return holder;
	}

	private FrustumHolder createEntityShadowFrustum(float renderMultiplier, FrustumHolder holder) {
		double distance = halfPlaneLength * renderMultiplier;
		String setter = "(set by shader pack)";

		if (renderMultiplier < 0) {
			distance = IrisVideoSettings.shadowDistance * 16;
			setter = "(set by user)";
		}

		int renderDistanceBlocks = Minecraft.getMinecraft().gameSettings.renderDistanceChunks * 16;
		if (distance <= 0 || distance > renderDistanceBlocks) {
			return holder.setInfo(
				NON_CULLING_FRUSTUM,
				renderDistanceBlocks + " blocks (capped by normal render distance)",
				"disabled (entity shadow stability)"
			);
		}

		return holder.setInfo(
			getOrCreateBoxCullingFrustum(distance),
			distance + " blocks " + setter,
			"distance only (entity shadow stability)"
		);
	}

	private BoxCullingFrustum getOrCreateBoxCullingFrustum(double distance) {
		if (cachedBoxCuller == null) {
			cachedBoxCuller = new BoxCuller(distance);
			cachedBoxCullingFrustum = new BoxCullingFrustum(cachedBoxCuller);
			lastBoxCullerDistance = distance;
		} else if (lastBoxCullerDistance != distance) {
			cachedBoxCuller.setMaxDistance(distance);
			lastBoxCullerDistance = distance;
		}
		return cachedBoxCullingFrustum;
	}

	private BoxCuller getOrCreateAdvancedBoxCuller(double distance) {
		if (cachedAdvancedBoxCuller == null) {
			cachedAdvancedBoxCuller = new BoxCuller(distance);
			lastAdvancedBoxCullerDistance = distance;
		} else if (lastAdvancedBoxCullerDistance != distance) {
			cachedAdvancedBoxCuller.setMaxDistance(distance);
			lastAdvancedBoxCullerDistance = distance;
		}
		return cachedAdvancedBoxCuller;
	}

	private BoxCuller getOrCreateTileEntityCuller(double distance) {
		if (cachedTileEntityCuller == null) {
			cachedTileEntityCuller = new BoxCuller(distance);
			lastTileEntityCullerDistance = distance;
		} else if (lastTileEntityCullerDistance != distance) {
			cachedTileEntityCuller.setMaxDistance(distance);
			lastTileEntityCullerDistance = distance;
		}
		return cachedTileEntityCuller;
	}

	static final class ShadowGlState implements AutoCloseable {
		private Runnable restoreTarget;
		private int previousMode;
		private int projectionDepth;
		private boolean cullEnabled;
		private boolean initialized;

		void setup(GlFramebuffer framebuffer, int resolution, Matrix4f projection, Runnable restoreTarget) {
			previousMode = GLSMMatrices.getMatrixMode().getMode();
			projectionDepth = GLSMMatrices.getMatrixStackDepth(GLSMMatrices.getProjectionMatrix());
			cullEnabled = GLSMRasterizer.getCullState().isEnabled();
			this.restoreTarget = restoreTarget;
			framebuffer.bind();
			GLSMRasterizer.glViewport(0, 0, resolution, resolution);
			RenderSystem.setupProjectionMatrix(projection);
			// Back faces can cast shadows even when the light cannot see the front faces.
			GLStateManager.disableCull();
			initialized = true;
		}

		@Override
		public void close() {
			if (restoreTarget == null) return;
			// A failed batch flush would run again on both the projection pop and the viewport change.
			if (!initialized) BatchStateGuard.suspend();
			try {
				try {
					if (initialized || cullEnabled) GLStateManager.enableCull();
					else GLStateManager.disableCull();
				} finally {
					restoreProjection();
				}
			} finally {
				try {
					restoreTarget.run();
				} finally {
					if (!initialized) BatchStateGuard.resume();
				}
			}
		}

		private void restoreProjection() {
			try {
				// setupProjectionMatrix can fail between the push and the matrix load.
				if (GLSMMatrices.getMatrixStackDepth(GLSMMatrices.getProjectionMatrix()) > projectionDepth) {
					RenderSystem.restoreProjectionMatrix();
				}
			} finally {
				GLSMMatrices.glMatrixMode(previousMode);
			}
		}
	}

	private static void restoreWorldTarget() {
		try {
			MinecraftFramebufferHelper.restoreWorldFramebuffer(false);
		} finally {
			var target = WorldViewBridge.framebuffer();
			GLSMRasterizer.glViewport(0, 0, target.framebufferWidth, target.framebufferHeight);
		}
	}

	private void copyPreTranslucentDepth() {
		profiler.endStartSection("translucent depth copy");

		targets.copyPreTranslucentDepth();
	}

	static boolean rendersInEitherPass(Entity entity) {
		return entity.shouldRenderInPass(0) || entity.shouldRenderInPass(1);
	}

	static boolean rendersInEitherPass(TileEntity tile) {
		return tile.shouldRenderInPass(0) || tile.shouldRenderInPass(1);
	}

	static void collectLightning(List<Entity> weatherEffects, List<Entity> casters, double cameraX, double cameraY, double cameraZ) {
		for (int i = 0; i < weatherEffects.size(); i++) {
			Entity entity = weatherEffects.get(i);
			if (EntityIdHelper.isLightningBolt(entity) && rendersInEitherPass(entity)
					&& entity.isInRangeToRender3d(cameraX, cameraY, cameraZ)) {
				casters.add(entity);
			}
		}
	}

	private void renderEntities(EntityRenderer levelRenderer, Frustum frustum, Object bufferSource, MatrixStack modelView, double cameraX, double cameraY, double cameraZ, float tickDelta) {
		profiler.startSection("cull");

		renderedEntitiesList.clear();

		final boolean playerIsSpectator = GameModeUtil.isSpectator();
		final EntityPlayer player = Minecraft.getMinecraft().player;
		final RenderManager renderManager = Minecraft.getMinecraft().getRenderManager();

		collectLightning(getLevel().weatherEffects, renderedEntitiesList, cameraX, cameraY, cameraZ);
		for (Entity entity : getLevel().loadedEntityList) {
			if (playerIsSpectator && entity == player) continue;
			if (Rfp2Compat.isPlayerDummy(entity)) continue;

			// Proxy entities may reject range rendering until their target becomes available.
			if (!renderManager.shouldRender(entity, frustum, cameraX, cameraY, cameraZ)) continue;
			if (!rendersInEitherPass(entity)) continue;

			renderedEntitiesList.add(entity);
		}

		profiler.endStartSection("sort");

		renderedEntitiesList.sort(ENTITY_CLASS_COMPARATOR);

		profiler.endStartSection("build geometry");

		Throwable failure = null;
		try {
			setupEntityShadowState(modelView, cameraX, cameraY, cameraZ);
            final var renderedEntitiesListSize = renderedEntitiesList.size();
            final Object[] renderedEntitiesListArray = renderedEntitiesList.elements();
            for (int entityIndex = 0; entityIndex < renderedEntitiesListSize; entityIndex++) {
                Entity entity = (Entity) renderedEntitiesListArray[entityIndex];
				renderManager.renderEntityStatic(entity, tickDelta, false);
			}
			renderedShadowEntities = renderedEntitiesList.size();
		} catch (Throwable thrown) {
			failure = thrown;
			throw thrown;
		} finally {
			renderedEntitiesList.clear();
			// The batch hook can fail after setup has entered the entity phase.
			if (entityShadowPhaseActive) finishEntityShadowPass(failure);
		}

		profiler.endSection();
	}

    private double savedRenderPosX, savedRenderPosY, savedRenderPosZ;
    private double savedViewerPosX, savedViewerPosY, savedViewerPosZ;
    private boolean savedRenderShadow;
    private boolean entityShadowPhaseActive;
    private WorldRenderingPhase savedShadowPhase;
    private int savedMatrixMode;
    private final Matrix4f savedRenderingStateModelView = new Matrix4f();
    private final Matrix4f savedRenderingStateProjection = new Matrix4f();

    private void setupEntityShadowState(MatrixStack modelView, double cameraX, double cameraY, double cameraZ) {
        RenderManager renderManager = Minecraft.getMinecraft().getRenderManager();
        savedRenderPosX = renderManager.renderPosX;
        savedRenderPosY = renderManager.renderPosY;
        savedRenderPosZ = renderManager.renderPosZ;
        savedViewerPosX = renderManager.viewerPosX;
        savedViewerPosY = renderManager.viewerPosY;
        savedViewerPosZ = renderManager.viewerPosZ;
        savedRenderShadow = renderManager.isRenderShadow();

        try {
            renderManager.setRenderPosition(cameraX, cameraY, cameraZ);
            renderManager.viewerPosX = cameraX;
            renderManager.viewerPosY = cameraY;
            renderManager.viewerPosZ = cameraZ;
            renderManager.setRenderShadow(false);

            IrisGlDebug.logShadowEntityState(
                "setup", cameraX, cameraY, cameraZ,
                renderManager.renderPosX, renderManager.renderPosY, renderManager.renderPosZ,
                renderManager.viewerPosX, renderManager.viewerPosY, renderManager.viewerPosZ,
                renderedEntitiesList.size()
            );

            GLSMEnable.glEnable(GL11.GL_POLYGON_OFFSET_FILL);
            GLSMRasterizer.glPolygonOffset(1.0f, 1.0f);
            beginShadowPhase(modelView, GbufferPrograms::beginEntities);
            entityShadowPhaseActive = true;
        } finally {
            if (!entityShadowPhaseActive) restoreEntityShadowState();
        }
    }

    private void finishEntityShadowPass(Throwable failure) {
        if (failure == null) {
            teardownEntityShadowState();
            return;
        }
        // Phase and matrix changes can request a flush even without the batching mixin.
        BatchStateGuard.suspend();
        try {
            teardownEntityShadowState();
        } catch (Throwable cleanup) {
            if (cleanup != failure) failure.addSuppressed(cleanup);
        } finally {
            BatchStateGuard.resume();
        }
    }

    private void teardownEntityShadowState() {
        entityShadowPhaseActive = false;
        try {
            endShadowPhase(GbufferPrograms::endEntities);
        } finally {
            restoreEntityShadowState();
        }
    }

    private void restoreEntityShadowState() {
        try {
            GLSMEnable.glDisable(GL11.GL_POLYGON_OFFSET_FILL);
            GLSMRasterizer.glPolygonOffset(0.0f, 0.0f);
        } finally {
            RenderManager renderManager = Minecraft.getMinecraft().getRenderManager();
            renderManager.setRenderPosition(savedRenderPosX, savedRenderPosY, savedRenderPosZ);
            renderManager.viewerPosX = savedViewerPosX;
            renderManager.viewerPosY = savedViewerPosY;
            renderManager.viewerPosZ = savedViewerPosZ;
            renderManager.setRenderShadow(savedRenderShadow);
        }
    }

    private void beginShadowPhase(MatrixStack modelView, Runnable beginPhase) {
        savedShadowPhase = GbufferPrograms.getCurrentPhase();
        pushShadowRenderingState(modelView);
        try {
            beginPhase.run();
        } catch (RuntimeException | Error failure) {
            // GbufferPrograms sets the pipeline phase before it takes ownership.
            restoreShadowPhase();
            throw failure;
        }
    }

    private void endShadowPhase(Runnable endPhase) {
        try {
            endPhase.run();
        } finally {
            restoreShadowPhase();
        }
    }

    private void restoreShadowPhase() {
        try {
            final WorldRenderingPipeline pipeline = Iris.getPipelineManager().getPipelineNullable();
            if (pipeline != null && pipeline.getPhase() != savedShadowPhase) {
                pipeline.setPhase(savedShadowPhase);
            }
        } finally {
            popShadowRenderingState();
        }
    }

    private void pushShadowRenderingState(MatrixStack modelView) {
        savedMatrixMode = GLSMMatrices.getMatrixMode().getMode();
        savedRenderingStateModelView.set(RenderingState.INSTANCE.getModelViewMatrix());
        savedRenderingStateProjection.set(RenderingState.INSTANCE.getProjectionMatrix());
        boolean pushed = false;
        try {
            GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
            GLSMMatrices.glPushMatrix();
            pushed = true;
            MODELVIEW_BUFFER.clear().rewind();
            modelView.peek().getModel().get(MODELVIEW_BUFFER);
            GLSMMatrices.glLoadMatrix(MODELVIEW_BUFFER);
            RenderingState.INSTANCE.setModelViewMatrix(modelView.peek().getModel());
            RenderingState.INSTANCE.setProjectionMatrix(PROJECTION);
            ProgramUniforms.refreshActiveUniforms();
            CompatUniformManager.refreshCurrentProgramMatrices();
        } catch (RuntimeException | Error failure) {
            if (pushed) popShadowRenderingState();
            else GLSMMatrices.glMatrixMode(savedMatrixMode);
            throw failure;
        }
    }

    private void popShadowRenderingState() {
        try {
            GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
            GLSMMatrices.glPopMatrix();
        } finally {
            try {
                GLSMMatrices.glMatrixMode(savedMatrixMode);
            } finally {
                RenderingState.INSTANCE.setModelViewMatrix(savedRenderingStateModelView);
                RenderingState.INSTANCE.setProjectionMatrix(savedRenderingStateProjection);
                CompatUniformManager.refreshCurrentProgramMatrices();
            }
        }
    }

	private void renderPlayerEntity(EntityRenderer levelRenderer, Frustum frustum, Object bufferSource, MatrixStack modelView, double cameraX, double cameraY, double cameraZ, float tickDelta) {
		profiler.startSection("cull");

		Entity player = Minecraft.getMinecraft().player;
		RenderManager renderManager = Minecraft.getMinecraft().getRenderManager();

		if (GameModeUtil.isSpectator()) {
			profiler.endSection();
			renderedShadowEntities = 0;
			return;
		}

		if (!renderManager.shouldRender(player, frustum, cameraX, cameraY, cameraZ)) {
			profiler.endSection();
			renderedShadowEntities = 0;
			return;
		}

		profiler.endStartSection("build geometry");

		int shadowEntities = 0;

		setupEntityShadowState(modelView, cameraX, cameraY, cameraZ);
		try {
			for (Entity passenger : player.getPassengers()) {
				if (!rendersInEitherPass(passenger)) continue;
				renderManager.renderEntityStatic(passenger, tickDelta, false);
				shadowEntities++;
			}

			Entity mount = player.getRidingEntity();
			if (mount != null && rendersInEitherPass(mount)) {
				renderManager.renderEntityStatic(mount, tickDelta, false);
				shadowEntities++;
			}

			if (rendersInEitherPass(player)) {
				renderManager.renderEntityStatic(player, tickDelta, false);
				shadowEntities++;
			}
		} finally {
			teardownEntityShadowState();
		}

		renderedShadowEntities = shadowEntities;

		profiler.endSection();
	}

	private static void cacheActiveRenderInfo(Minecraft mc, float tickDelta) {
		Entity viewer = Objects.requireNonNull(mc.getRenderViewEntity(), "Shadow rendering requires a view entity");
		TileEntityRendererDispatcher.instance.prepare(
			mc.world, mc.getTextureManager(), mc.fontRenderer, viewer, mc.objectMouseOver, tickDelta);
		mc.getRenderManager().cacheActiveRenderInfo(
			mc.world, mc.fontRenderer, viewer, mc.pointedEntity, mc.gameSettings, tickDelta);
		cacheStaticPlayerPosition(viewer, tickDelta);
	}

	static void cacheStaticPlayerPosition(Entity viewer, float tickDelta) {
		TileEntityRendererDispatcher.staticPlayerX = viewer.lastTickPosX + (viewer.posX - viewer.lastTickPosX) * tickDelta;
		TileEntityRendererDispatcher.staticPlayerY = viewer.lastTickPosY + (viewer.posY - viewer.lastTickPosY) * tickDelta;
		TileEntityRendererDispatcher.staticPlayerZ = viewer.lastTickPosZ + (viewer.posZ - viewer.lastTickPosZ) * tickDelta;
	}

	/**
	 * @param lightsOnly whether only the block entities whose block emits light may be drawn, which is
	 *                   how a pack that switched the full set off keeps its light sources in the map
	 */
	private static boolean isShadowTileEntityVisible(TileEntity tileEntity, boolean hasEntityFrustum, BoxCuller culler, boolean lightsOnly) {
		final BlockPos pos = tileEntity.getPos();
		if (hasEntityFrustum && (culler.isCulled(pos.getX() - 1, pos.getY() - 1, pos.getZ() - 1, pos.getX() + 1, pos.getY() + 1, pos.getZ() + 1))) {
			return false;
		}
		return !lightsOnly || emitsLight(tileEntity);
	}

	private static boolean emitsLight(TileEntity tileEntity) {
		final World world = tileEntity.getWorld();
		final BlockPos pos = tileEntity.getPos();
		return emitsLight(world.getBlockState(pos), world, pos);
	}

	/** @return whether the block state emits light, the filter the lights-only pass applies */
	static boolean emitsLight(IBlockState state, IBlockAccess world, BlockPos pos) {
		return state.getLightValue(world, pos) > 0;
	}

    private boolean renderTileEntity(TileEntity tile, double cameraX, double cameraY, double cameraZ, float partialTicks) {
        if (tile.getDistanceSq(cameraX, cameraY, cameraZ) >= tile.getMaxRenderDistanceSquared() || !rendersInEitherPass(tile)) {
            return false;
        }
        BlockPos pos = tile.getPos();
        int brightness = tile.getWorld().getCombinedLight(pos, 0);
        GLStateManager.setLightmapTextureCoords(GL13.GL_TEXTURE1, (float) brightness % 65536, (float) brightness / 65536);
        GLSMCurrentAttribs.glColor4f(1.0F, 1.0F, 1.0F, 1.0F);
        TileEntityRendererDispatcher.instance.render(tile,
            (double)pos.getX() - cameraX,
            (double)pos.getY() - cameraY,
            (double)pos.getZ() - cameraZ,
            partialTicks
        );
        return true;
    }

    private void renderBlockEntityShadows(MatrixStack modelView, double cameraX, double cameraY, double cameraZ,
                                          float partialTicks, boolean hasEntityFrustum, boolean lightsOnly) {
        profiler.startSection("build blockentities");
        try {
            beginShadowPhase(modelView, GbufferPrograms::beginBlockEntities);
            try {
                // The renderTileEntities wrapper flushes both batches before returning.
                renderTileEntities(null, modelView, cameraX, cameraY, cameraZ, partialTicks, hasEntityFrustum, lightsOnly);
            } finally {
                endShadowPhase(GbufferPrograms::endBlockEntities);
            }
        } finally {
            profiler.endSection();
        }
    }

	private void renderTileEntities(Object bufferSource, MatrixStack modelView, double cameraX, double cameraY, double cameraZ, float partialTicks, boolean hasEntityFrustum, boolean lightsOnly) {
		int shadowTileEntities = 0;
		BoxCuller culler = null;
		if (hasEntityFrustum) {
			double distance = halfPlaneLength * (renderDistanceMultiplier * entityShadowDistanceMultiplier);
			culler = getOrCreateTileEntityCuller(distance);
			culler.setPosition(cameraX, cameraY, cameraZ);
		}

        final var visibleTileEntitiesSize = visibleTileEntities.size();
        final Object[] visibleTileEntitiesArray = ((ObjectArrayList<TileEntity>) visibleTileEntities).elements();
        for (int tileEntityIndex = 0; tileEntityIndex < visibleTileEntitiesSize; tileEntityIndex++) {
            TileEntity tileEntity = (TileEntity) visibleTileEntitiesArray[tileEntityIndex];
            if (!isShadowTileEntityVisible(tileEntity, hasEntityFrustum, culler, lightsOnly)) {
                continue;
            }
            if (renderTileEntity(tileEntity, cameraX, cameraY, cameraZ, partialTicks)) shadowTileEntities++;
        }
        final var globalTileEntitiesSize = globalTileEntities.size();
        final Object[] globalTileEntitiesArray = ((ObjectArrayList<TileEntity>) globalTileEntities).elements();
        for (int tileEntityIndex = 0; tileEntityIndex < globalTileEntitiesSize; tileEntityIndex++) {
            TileEntity tileEntity = (TileEntity) globalTileEntitiesArray[tileEntityIndex];
            if (!isShadowTileEntityVisible(tileEntity, hasEntityFrustum, culler, lightsOnly)) {
                continue;
            }
            if (renderTileEntity(tileEntity, cameraX, cameraY, cameraZ, partialTicks)) shadowTileEntities++;
        }

        renderedShadowTileEntities = shadowTileEntities;
	}

	private void renderShadowCasters(WorldRenderingPipeline pipeline, ShadowStage stage, MatrixStack modelView,
									 double cameraX, double cameraY, double cameraZ, float partialTicks) {
		if (!ShadowCasters.hasCasters() || FRUSTUM == CULL_EVERYTHING_FRUSTUM) return;

		// getPhase() returns the override. Save the underlying phase before replacing it.
		final WorldRenderingPhase previousOverride = GbufferPrograms.getOverridePhase();
		try {
			if (previousOverride != null) GbufferPrograms.setOverridePhase(null);
			beginShadowPhase(modelView, GbufferPrograms::beginBlockEntities);
			try {
				drawCasterStage(pipeline, stage, cameraX, cameraY, cameraZ, partialTicks);
			} finally {
				endShadowPhase(GbufferPrograms::endBlockEntities);
			}
		} finally {
			try {
				if (previousOverride != null) GbufferPrograms.setOverridePhase(previousOverride);
			} finally {
				pipeline.restoreActivePass();
			}
		}
	}

	static void drawCasterStage(WorldRenderingPipeline pipeline, ShadowStage stage,
								double cameraX, double cameraY, double cameraZ, float partialTicks) {
		final WorldRenderingPhase previous = GbufferPrograms.getOverridePhase();
		final int depth = GLSMAttribStack.pushState(StateSet.BATCH);
		try {
			GLSMRasterizer.disableCull();
			// Only the translucent terrain phase resolves shadow_water and its shadow fallback.
			final WorldRenderingPhase override = stage == ShadowStage.TRANSLUCENT
				? WorldRenderingPhase.TERRAIN_TRANSLUCENT : null;
			if (override != previous) GbufferPrograms.setOverridePhase(override);
			pipeline.rebindCurrentPass();
			ShadowCasters.renderAll(stage, cameraX, cameraY, cameraZ, partialTicks);
		} finally {
			try {
				if (GbufferPrograms.getOverridePhase() != previous) GbufferPrograms.setOverridePhase(previous);
			} finally {
				GLSMAttribStack.popStateTo(depth);
			}
		}
	}

	public void renderShadows(EntityRenderer levelRenderer, Camera playerCamera) {
		long view = GpuTimings.beginView(RenderViewKind.SHADOW);
		long gpuToken = GpuTimings.begin(GpuStage.SHADOW_RENDER);
		long cpuToken = RenderProfiling.beginCpu(ProfilePoint.SHADOW);
		final boolean perfDebugEnabled = GLSMPerfDebug.isEnabled();
		final long perfStart = perfDebugEnabled ? GLSMPerfDebug.begin(GLSMPerfDebug.Stage.SHADOW_RENDER) : 0L;
		try (CaptureScope ignored = ShaderRenderCaptures.pass("shadow", "shadow", true)) {
			renderShadowsInternal(levelRenderer, playerCamera, perfDebugEnabled);
		} finally {
			try {
				try {
					GpuTimings.end(gpuToken);
				} finally {
					GLSMPerfDebug.end(GLSMPerfDebug.Stage.SHADOW_RENDER, perfStart);
				}
			} finally {
				try {
					GpuTimings.endView(view);
				} finally {
					RenderProfiling.endCpu(cpuToken);
				}
			}
		}
	}

	private void renderShadowsInternal(EntityRenderer levelRenderer, Camera playerCamera, boolean perfDebugEnabled) {
		final WorldRenderingPipeline renderingPipeline = Objects.requireNonNull(
			Iris.getPipelineManager().getPipelineNullable(),
			"Cannot render shadows without an active world rendering pipeline"
		);

		this.profiler = Minecraft.getMinecraft().profiler;

		profiler.endStartSection("shadows");

		final WorldRendererCompat celeritasRenderer;
		if (IrisDebugOptions.enableCeleritas()) {
			celeritasRenderer = Objects.requireNonNull(WorldRendererCompatBridge.instance(),
				"Shadow rendering requires the world renderer's terrain surface");
		} else {
			celeritasRenderer = null;
		}
		final Viewport savedTerrainViewport = celeritasRenderer != null ? celeritasRenderer.getLastViewport() : null;
		if (celeritasRenderer != null) {
			// The in-flight shadow search reads terrainFrustumHolder's frustum, which createShadowFrustum re-inits below.
			celeritasRenderer.finishAllGraphUpdates();
		}

		profiler.startSection("terrain_setup");
		try {
			ACTIVE = true;
			activeRenderer = this;
			CURRENT_TARGETS = this.targets;

			visibleTileEntities.clear();
			globalTileEntities.clear();

			final float currentShadowAngle = getShadowAngle();
			final boolean asynchronous = celeritasRenderer != null && celeritasRenderer.isShadowSearchAsync();
			final long frameNanos = System.nanoTime();
			final WorldClient world = getLevel();
			final Vector3d anchor = getShadowCameraAnchor();

			final Matrix4f shadowProjection;
			if (this.fov != null) {
				shadowProjection = ShadowMatrices.createPerspectiveMatrix(this.fov);
			} else {
				shadowProjection = ShadowMatrices.createOrthoMatrix(halfPlaneLength, nearPlane < 0 ? -DHCompat.getRenderDistance() : nearPlane, farPlane < 0 ? DHCompat.getRenderDistance() : farPlane);
			}

			// While ACTIVE, needsUpdate() reads the shadow list's dirty flag.
			final var sections = celeritasRenderer instanceof SimpleWorldRenderer<?, ?, ?, ?, ?> renderer
				? renderer.getRenderSectionManager() : null;
			final boolean alwaysRelay = sections == null || !canReuseShadowGraph()
				|| IrisVideoSettings.shadowGraphAngleMilliDegrees == 0
				|| (shouldRenderDH && DHCompat.hasRenderingEnabled()) || targets.hasPersistentColors();
			boolean relayTerrain = alwaysRelay || sections.needsUpdate()
				|| !targets.isTerrainSnapshotValid() || world != terrainSnapshotWorld
				|| !shadowSearchTracker.canReuseSnapshot(frameNanos, asynchronous, anchor, intervalSize, shadowProjection);
			if (relayTerrain) targets.invalidateTerrainSnapshot();
			final float frameShadowAngle = shadowSearchTracker.angleForFrame(currentShadowAngle, asynchronous);
			activeShadowAngle = relayTerrain ? frameShadowAngle : terrainSnapshotAngle;
			final MatrixStack modelView = getShadowModelView(activeShadowAngle);
			MODELVIEW.set(modelView.peek().getModel());
			PROJECTION.set(shadowProjection);
			final boolean rendersBlockEntities = shouldRenderBlockEntities || shouldRenderLightBlockEntities;
			InternalShadowRenderingState.begin(MODELVIEW, PROJECTION, shouldRenderEntities, shouldRenderPlayer, rendersBlockEntities);
			IrisGlDebug.logShadowPassState(
				"begin",
				shouldRenderTerrain,
				shouldRenderTranslucent,
				shouldRenderEntities,
				shouldRenderPlayer,
				rendersBlockEntities,
				0,
				0,
				0
			);

			if (levelRenderer instanceof CullingDataCache cache) cache.saveState();
			try (ShadowGlState glState = new ShadowGlState()) {
				profiler.startSection("initialize frustum");

				terrainFrustumHolder = createShadowFrustum(renderDistanceMultiplier, terrainFrustumHolder);
				FRUSTUM = terrainFrustumHolder.getFrustum();

				// Match the world origin used by camera uniforms and main-view reconstruction.
				final Vector3d entityPos = playerCamera.getPos();
				final double entityX = entityPos.x;
				final double entityY = entityPos.y;
				final double entityZ = entityPos.z;

				terrainFrustumHolder.getFrustum().setPosition(entityX, entityY, entityZ);

				profiler.endSection();

				if (celeritasRenderer != null) RenderDevice.enterManagedCode();
				try {
					boolean searchPending = false;
					if (celeritasRenderer != null) {
						final Viewport terrainViewport = ((ViewportProvider)terrainFrustumHolder.getFrustum()).sodium$createViewport();
						if (!canReuseShadowGraph() || shadowSearchTracker.needsAngleUpdate(currentShadowAngle,
								shadowLightVectorCache.y(), IrisVideoSettings.shadowGraphAngleMilliDegrees,
								IrisVideoSettings.shadowGraphHorizonPercent)) {
							celeritasRenderer.markShadowGraphDirty();
						}
						final int shadowSearchesBefore = celeritasRenderer.getShadowSearchSubmissions();
						final long setupTerrainStart = perfDebugEnabled
							? GLSMPerfDebug.begin(GLSMPerfDebug.Stage.SHADOW_SETUP_TERRAIN) : 0L;
						try {
							celeritasRenderer.setupShadowTerrain(
								terrainViewport,
								new SimpleWorldRenderer.CameraState(
									entityX,
									entityY,
									entityZ,
									playerCamera.getPitch(),
									playerCamera.getYaw(),
									halfPlaneLength
								),
								this.celeritasShadowFrame++,
								false
							);
						} finally {
							if (perfDebugEnabled) {
								GLSMPerfDebug.end(GLSMPerfDebug.Stage.SHADOW_SETUP_TERRAIN, setupTerrainStart);
							}
						}
						final int shadowSearchesAfter = celeritasRenderer.getShadowSearchSubmissions();
						shadowSearchTracker.recordSubmissions(shadowSearchesBefore, shadowSearchesAfter, currentShadowAngle);
						final boolean searchSubmitted = shadowSearchesAfter != shadowSearchesBefore;
						searchPending = asynchronous && searchSubmitted;
						if (!relayTerrain && searchSubmitted) {
							targets.invalidateTerrainSnapshot();
							relayTerrain = true;
							activeShadowAngle = frameShadowAngle;
							MODELVIEW.set(getShadowModelView(activeShadowAngle).peek().getModel());
							InternalShadowRenderingState.update(MODELVIEW, PROJECTION);
						}
						celeritasRenderer.setCurrentViewport(terrainViewport);
					}

					profiler.endStartSection("terrain");

					glState.setup(targets.getDepthSourceFb(), resolution, PROJECTION, ShadowRenderer::restoreWorldTarget);

					GLDebug.pushGroup(relayTerrain ? "shadow:terrain" : "shadow:terrain_restore");
					try {
						if (relayTerrain) {
							drawOpaqueShadowTerrain(renderingPipeline, entityX, entityY, entityZ, perfDebugEnabled);
							final boolean graphDirty = sections != null && sections.needsUpdate();
							if (targets.updateTerrainSnapshot(alwaysRelay, searchPending, graphDirty)) {
								terrainSnapshotWorld = world;
								shadowSearchTracker.recordSnapshot(frameNanos, anchor, intervalSize, shadowProjection);
								terrainSnapshotAngle = activeShadowAngle;
							} else {
								terrainSnapshotWorld = null;
							}
						} else {
							targets.restoreTerrainSnapshot();
						}
					} finally {
						GLDebug.popGroup();
					}

					drawShadowLayers(levelRenderer, renderingPipeline, celeritasRenderer, modelView,
						entityX, entityY, entityZ, perfDebugEnabled);
				} finally {
					if (celeritasRenderer != null) RenderDevice.exitManagedCode();
				}

				profiler.endStartSection("generate mipmaps");

				generateMipmaps();

				profiler.endStartSection("restore gl state");
			} finally {
				if (levelRenderer instanceof CullingDataCache cache) cache.restoreState();
			}

			IrisGlDebug.logShadowPassState(
				"after-render",
				shouldRenderTerrain,
				shouldRenderTranslucent,
				shouldRenderEntities,
				shouldRenderPlayer,
				shouldRenderBlockEntities || shouldRenderLightBlockEntities,
				IrisDebugOptions.enableCeleritas() ? WorldRendererCompatBridge.instance().getVisibleChunkCount() : -1,
				renderedShadowEntities,
				renderedShadowTileEntities
			);

			profiler.endStartSection("shadowcomp");

			if (compositeRenderer != null) {
				final long compositeStart = perfDebugEnabled ? GLSMPerfDebug.begin(GLSMPerfDebug.Stage.SHADOW_COMPOSITE) : 0L;
				try {
					compositeRenderer.renderAll();
				} finally {
					restoreWorldTarget();
					if (perfDebugEnabled) {
						GLSMPerfDebug.end(GLSMPerfDebug.Stage.SHADOW_COMPOSITE, compositeStart);
					}
				}
			}
		} finally {
			activeRenderer = null;
			ACTIVE = false;
			CURRENT_TARGETS = null;
			InternalShadowRenderingState.end();
			if (savedTerrainViewport != null) celeritasRenderer.setCurrentViewport(savedTerrainViewport);
			profiler.endSection();
			profiler.endStartSection("updatechunks");
		}
	}

	private void drawOpaqueShadowTerrain(WorldRenderingPipeline renderingPipeline,
										 double entityX, double entityY, double entityZ, boolean perfDebugEnabled) {
		if (shouldRenderDH) {
			DHCompat.renderShadow(false);
		}

		if (shouldRenderTerrain) {
			Minecraft.getMinecraft().renderEngine.bindTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
			final long opaqueTerrainStart = perfDebugEnabled
				? GLSMPerfDebug.begin(GLSMPerfDebug.Stage.SHADOW_OPAQUE_TERRAIN) : 0L;
			try {
				TerrainPhaseScope.runOpaque(renderingPipeline, WorldRendererCompatBridge.instance(),
					entityX, entityY, entityZ);
			} finally {
				if (perfDebugEnabled) {
					GLSMPerfDebug.end(GLSMPerfDebug.Stage.SHADOW_OPAQUE_TERRAIN, opaqueTerrainStart);
				}
			}
		}
	}

	private void drawShadowLayers(EntityRenderer levelRenderer, WorldRenderingPipeline renderingPipeline,
								  WorldRendererCompat celeritasRenderer, MatrixStack modelView,
								  double entityX, double entityY, double entityZ, boolean perfDebugEnabled) {
		final Minecraft mc = Minecraft.getMinecraft();
		final float tickDelta = CapturedRenderingState.INSTANCE.getTickDelta();

		GLSMRasterizer.glViewport(0, 0, resolution, resolution);

		profiler.endStartSection("entities");

		boolean hasEntityFrustum = false;

		if (entityShadowDistanceMultiplier == 1.0F || entityShadowDistanceMultiplier < 0.0F) {
			entityFrustumHolder = createEntityShadowFrustum(renderDistanceMultiplier, entityFrustumHolder);
		} else {
			hasEntityFrustum = true;
			entityFrustumHolder = createEntityShadowFrustum(renderDistanceMultiplier * entityShadowDistanceMultiplier, entityFrustumHolder);
		}

		Frustum entityShadowFrustum = entityFrustumHolder.getFrustum();
		entityShadowFrustum.setPosition(entityX, entityY, entityZ);

		if (celeritasRenderer != null) {
			celeritasRenderer.setCurrentViewport(((ViewportProvider) entityShadowFrustum).sodium$createViewport());
		}

		cacheActiveRenderInfo(mc, tickDelta);

		final long entitiesStart = perfDebugEnabled ? GLSMPerfDebug.begin(GLSMPerfDebug.Stage.SHADOW_ENTITIES) : 0L;
		try {
			if (shouldRenderEntities) {
				renderEntities(levelRenderer, entityShadowFrustum, null, modelView, entityX, entityY, entityZ, tickDelta);
			} else if (shouldRenderPlayer) {
				renderPlayerEntity(levelRenderer, entityShadowFrustum, null, modelView, entityX, entityY, entityZ, tickDelta);
			}

			if (shouldRenderBlockEntities || shouldRenderLightBlockEntities) {
				renderBlockEntityShadows(modelView, entityX, entityY, entityZ, tickDelta, hasEntityFrustum,
					!shouldRenderBlockEntities);
			}
		} finally {
			if (perfDebugEnabled) {
				GLSMPerfDebug.end(GLSMPerfDebug.Stage.SHADOW_ENTITIES, entitiesStart);
			}
		}

		profiler.endStartSection("draw entities");

		renderShadowCasters(renderingPipeline, ShadowStage.SOLID, modelView,
			entityX, entityY, entityZ, tickDelta);
		copyPreTranslucentDepth();

		profiler.endStartSection("translucent terrain");

		if (shouldRenderTranslucent) {
			if (shouldRenderDH) {
				DHCompat.renderShadow(true);
			}
			final long translucentTerrainStart = perfDebugEnabled
				? GLSMPerfDebug.begin(GLSMPerfDebug.Stage.SHADOW_TRANSLUCENT_TERRAIN) : 0L;
			try {
				TerrainPhaseScope.runTranslucent(renderingPipeline,
					() -> WorldRendererCompatBridge.instance().drawChunkLayer(
						BlockRenderLayer.TRANSLUCENT, entityX, entityY, entityZ));
			} finally {
				if (perfDebugEnabled) {
					GLSMPerfDebug.end(GLSMPerfDebug.Stage.SHADOW_TRANSLUCENT_TERRAIN, translucentTerrainStart);
				}
			}
			renderShadowCasters(renderingPipeline, ShadowStage.TRANSLUCENT, modelView,
				entityX, entityY, entityZ, tickDelta);
		}
	}

	static final class TerrainPhaseScope {
		private TerrainPhaseScope() {
		}

		static void runOpaque(WorldRenderingPipeline pipeline, Runnable action) {
			run(pipeline, WorldRenderingPhase.TERRAIN_SOLID, action);
		}

		static void runOpaque(WorldRenderingPipeline pipeline, WorldRendererCompat renderer,
							  double x, double y, double z) {
			WorldRenderingPhase previousPhase = pipeline.getPhase();
			try {
				renderer.drawChunkLayersDeduplicated(OPAQUE_SHADOW_TERRAIN_LAYERS, x, y, z,
					layer -> pipeline.setPhase(phaseForLayer(layer)));
			} finally {
				pipeline.setPhase(previousPhase);
			}
		}

		private static WorldRenderingPhase phaseForLayer(BlockRenderLayer layer) {
			return switch (layer) {
				case SOLID -> WorldRenderingPhase.TERRAIN_SOLID;
				case CUTOUT_MIPPED -> WorldRenderingPhase.TERRAIN_CUTOUT_MIPPED;
				case CUTOUT -> WorldRenderingPhase.TERRAIN_CUTOUT;
				default -> throw new IllegalArgumentException("Not an opaque terrain layer: " + layer);
			};
		}

		static void runCutoutMipped(WorldRenderingPipeline pipeline, Runnable action) {
			run(pipeline, WorldRenderingPhase.TERRAIN_CUTOUT_MIPPED, action);
		}

		static void runCutout(WorldRenderingPipeline pipeline, Runnable action) {
			run(pipeline, WorldRenderingPhase.TERRAIN_CUTOUT, action);
		}

		static void runTranslucent(WorldRenderingPipeline pipeline, Runnable action) {
			run(pipeline, WorldRenderingPhase.TERRAIN_TRANSLUCENT, action);
		}

		private static void run(WorldRenderingPipeline pipeline, WorldRenderingPhase phase, Runnable action) {
			WorldRenderingPhase previousPhase = pipeline.getPhase();
			pipeline.setPhase(phase);
			try {
				action.run();
			} finally {
				pipeline.setPhase(previousPhase);
			}
		}
	}

	public void addDebugText(List<String> messages) {
		if (IrisVideoSettings.getOverriddenShadowDistance(IrisVideoSettings.shadowDistance) == 0) {
			messages.add("[" + Iris.MODNAME + "] Shadow Maps: off, shadow distance 0");
			return;
		}

		String shadowTerrain = WorldRendererCompatBridge.instance().getChunksDebugString();
		if (Iris.getIrisConfig().areDebugOptionsEnabled()) {
			messages.add("[" + Iris.MODNAME + "] Shadow Maps: " + debugStringOverall);
			messages.add("[" + Iris.MODNAME + "] Shadow Distance Terrain: " + terrainFrustumHolder.getDistanceInfo() + " Entity: " + entityFrustumHolder.getDistanceInfo());
			messages.add("[" + Iris.MODNAME + "] Shadow Culling Terrain: " + terrainFrustumHolder.getCullingInfo() + " Entity: " + entityFrustumHolder.getCullingInfo());
			messages.add("[" + Iris.MODNAME + "] Shadow Projection: " + getProjectionInfo());
			messages.add("[" + Iris.MODNAME + "] Shadow Terrain: " + shadowTerrain
				+ (shouldRenderTerrain ? "" : " (no terrain) ") + (shouldRenderTranslucent ? "" : "(no translucent)"));
			messages.add("[" + Iris.MODNAME + "] Shadow Entities: " + getEntitiesDebugString());
			messages.add("[" + Iris.MODNAME + "] Shadow Block Entities: " + getTileEntitiesDebugString());
		} else {
			messages.add("[" + Iris.MODNAME + "] Shadow info: " + shadowTerrain);
			messages.add("[" + Iris.MODNAME + "] E: " + renderedShadowEntities);
			messages.add("[" + Iris.MODNAME + "] BE: " + renderedShadowTileEntities);
		}
	}

	private String getProjectionInfo() {
		return "Near: " + nearPlane + " Far: " + farPlane + " distance " + halfPlaneLength;
	}

	private String getEntitiesDebugString() {
		return (shouldRenderEntities || shouldRenderPlayer) ? (renderedShadowEntities + "/" + Minecraft.getMinecraft().world.loadedEntityList.size()) : "disabled by pack";
	}

	private String getTileEntitiesDebugString() {
		return shouldRenderBlockEntities || shouldRenderLightBlockEntities
			? (renderedShadowTileEntities + "/" + Minecraft.getMinecraft().world.loadedTileEntityList.size())
			: "disabled by pack";
	}

	private static class MipmapPass {
		private final int texture;
		private final int targetFilteringMode;

		public MipmapPass(int texture, int targetFilteringMode) {
			this.texture = texture;
			this.targetFilteringMode = targetFilteringMode;
		}

		public int getTexture() {
			return texture;
		}

		public int getTargetFilteringMode() {
			return targetFilteringMode;
		}
	}
}

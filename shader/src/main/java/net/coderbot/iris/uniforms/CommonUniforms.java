package net.coderbot.iris.uniforms;

import java.util.Map;
import java.util.function.BiFunction;
import net.coderbot.iris.debug.IrisDebugOptions;
import com.gtnewhorizons.angelica.compat.mojang.GameModeUtil;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.streaming.GpuModelDrawState;
import com.gtnewhorizons.angelica.glsm.states.BlendState;
import com.gtnewhorizons.angelica.glsm.texture.TextureInfo;
import com.gtnewhorizons.angelica.glsm.texture.TextureInfoCache;
import com.gtnewhorizons.angelica.client.rendering.TextureTracker;
import dhj.embeddedt.embeddium.api.shader.ShaderProviderHolder;
import net.coderbot.iris.Iris;
import net.coderbot.iris.block_rendering.BlockRenderingSettings.Materials;
import net.coderbot.iris.celeritas.IrisCeleritasShaderProvider;
import net.coderbot.iris.compat.dh.DHCompat;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderCaptures;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureEvidence;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureStackSite;
import net.coderbot.iris.gl.state.FogMode;
import net.coderbot.iris.gl.state.StateUpdateNotifiers;
import net.coderbot.iris.gl.uniform.DynamicUniformHolder;
import net.coderbot.iris.gl.uniform.UniformHolder;
import net.coderbot.iris.layer.GbufferPrograms;
import net.coderbot.iris.shaderpack.IdMap;
import net.coderbot.iris.shaderpack.PackDirectives;
import net.coderbot.iris.shaderpack.option.RealtimeSettings;
import net.coderbot.iris.uniforms.transforms.SmoothedFloat;
import net.coderbot.iris.uniforms.transforms.SmoothedVec2f;
import net.minecraft.block.Block;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.init.Blocks;
import net.minecraft.init.MobEffects;
import net.minecraft.potion.PotionEffect;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import org.jetbrains.annotations.Nullable;
import org.joml.Math;
import org.joml.Vector2f;
import org.joml.Vector2i;
import org.joml.Vector3d;
import org.joml.Vector4i;
import com.gtnewhorizon.gtnhlib.client.renderer.postprocessing.PostProcessingBridge;

import java.util.function.IntSupplier;
import java.util.function.Supplier;

import static net.coderbot.iris.gl.uniform.UniformUpdateFrequency.PER_FRAME;
import static net.coderbot.iris.gl.uniform.UniformUpdateFrequency.PER_TICK;
import static net.coderbot.iris.gl.uniform.UniformUpdateFrequency.ONCE;
import static java.lang.Math.PI;

public final class CommonUniforms {
	private static final Minecraft client = Minecraft.getMinecraft();
	private static final Vector2i ZERO_VECTOR_2i = new Vector2i();
	private static final Vector3d ZERO_VECTOR_3d = new Vector3d();
	private static Material cameraMaterial = Material.AIR;

    // Push notifications borrow these vectors only on the GL thread.
	private static final Vector2i scratch2i = new Vector2i();
	private static final Vector4i scratch4i = new Vector4i();

	private CommonUniforms() {
	}

    /** Only an active frame has a matching clock snapshot, camera history and captured view matrices. */
    public static boolean setupNeedsFrame(String name) {
        return switch (name) {
            case "worldTime", "worldDay", "iris_worldTimeSmooth", "endFlashIntensity", "previousEndFlashIntensity",
                "endFlashPosition", "shadowLightPosition", "cameraPosition", "cameraPositionInt", "cameraPositionFract",
                "previousCameraPosition", "previousCameraPositionInt", "previousCameraPositionFract", "eyeAltitude",
                "eyePosition", "relativeEyePosition", "relativeVehiclePosition", "currentSelectedBlockPos",
                "lightningBoltPosition", "sunPosition", "moonPosition", "upPosition", "fogColor", "isEyeInWater",
                "gbufferModelView", "gbufferModelViewInverse", "gbufferPreviousModelView", "gbufferProjection",
                "gbufferProjectionInverse", "gbufferPreviousProjection", "dhProjection", "dhProjectionInverse",
                "dhPreviousProjection", "shadowModelView", "shadowModelViewInverse", "timeAngle", "timeBrightness",
                "moonBrightness", "day", "night", "dawnDusk", "velocity", "starter", "effectStrength",
                "isPrecipitationRain", "isEyeInCave" -> true;
            case "viewWidth", "viewHeight", "aspectRatio", "actiniumInputWidth", "actiniumInputHeight", "near", "far",
                "frameTime", "frameTimeCounter", "frameCounter", "frameTimeSmooth", "currentDate", "currentTime",
                "currentYearTime", "currentColorSpace", "glintAlpha", "isRightHanded", "hideGUI", "screenBrightness",
                "textureReloadCount", "pi", "darknessFactor", "darknessLightFactor", "bedrockLevel", "maxPlayerHunger",
                "maxPlayerArmor", "shadowProjection", "shadowProjectionInverse", RealtimeSettings.ADJUSTING_UNIFORM -> false;
            default -> Minecraft.getMinecraft().world == null && !name.startsWith(RealtimeSettings.UNIFORM_PREFIX);
        };
    }

    public static void addNonDynamicUniforms(UniformHolder uniforms, IdMap idMap, PackDirectives directives, FrameUpdateNotifier updateNotifier) {
        addNonDynamicUniforms(uniforms, idMap, directives, updateNotifier, () -> null);
    }

    public static void addNonDynamicUniforms(UniformHolder uniforms, IdMap idMap, PackDirectives directives,
                                              FrameUpdateNotifier updateNotifier, Supplier<Materials> setupMaterials) {
        CameraUniforms.addCameraUniforms(uniforms, updateNotifier);
        ViewportUniforms.addViewportUniforms(uniforms);
        if (directives.getTemporalDirectives().scene() >= 0) {
            ViewportUniforms.addSceneSizeUniforms(uniforms);
        }
        WorldTimeUniforms.addWorldTimeUniforms(uniforms);
        SystemTimeUniforms.addSystemTimeUniforms(uniforms);
        BiomeUniforms.addBiomeUniforms(uniforms, idMap.getBiomeIds(), idMap.usesLegacyBiomeIds());
        new CelestialUniforms(directives.getSunPathRotation()).addCelestialUniforms(uniforms);
        IrisExclusiveUniforms.addIrisExclusiveUniforms(uniforms, setupMaterials);
        IdMapUniforms.addIdMapUniforms(updateNotifier, uniforms, idMap, directives.isOldHandLight());
        MatrixUniforms.addMatrixUniforms(uniforms, directives);

        if (IrisDebugOptions.enableHardcodedCustomUniforms()) {
            HardcodedCustomUniforms.addHardcodedCustomUniforms(uniforms, updateNotifier);
        }

        addTerrainUniforms(uniforms);
        CommonUniforms.generalCommonUniforms(uniforms, updateNotifier, directives);
    }

	public static void addDynamicUniforms(DynamicUniformHolder uniforms, FogMode fogMode) {
        addDynamicUniforms(uniforms, fogMode, () -> GbufferPrograms.getCurrentPhase().ordinal());
    }

    public static void addDynamicUniforms(DynamicUniformHolder uniforms, FogMode fogMode, IntSupplier renderStage) {
        uniforms.uniform1i("actinium_CubePartBase", GpuModelDrawState::partBase,
            GpuModelDrawState::setPartBaseListener);
		ExternallyManagedUniforms.addExternallyManagedUniforms116(uniforms);
        IdMapUniforms.addEntityIdMapUniforms(uniforms);
		FogUniforms.addFogUniforms(uniforms, fogMode);
		IrisInternalUniforms.addFogUniforms(uniforms, fogMode);
		IrisInternalUniforms.addWeatherUniforms(uniforms);

		uniforms.uniform2i("atlasSize", () -> {
			final int glId = GLStateManager.getBoundTextureForServerState(0);

			final AbstractTexture texture = TextureTracker.INSTANCE.getTexture(glId);
			if (texture instanceof TextureMap) {
				final TextureInfo info = TextureInfoCache.INSTANCE.getInfo(glId);
				return scratch2i.set(info.getWidth(), info.getHeight());
			}

			return scratch2i.set(0, 0);
		}, StateUpdateNotifiers.bindTextureNotifier);

		uniforms.uniform1i("gtextureId", () -> GLStateManager.getBoundTextureForServerState(0), StateUpdateNotifiers.bindTextureNotifier);

		uniforms.uniform2i("gtextureSize", () -> {
			final int glId = GLStateManager.getBoundTextureForServerState(0);

			final TextureInfo info = TextureInfoCache.INSTANCE.getInfo(glId);
			return scratch2i.set(info.getWidth(), info.getHeight());

		}, StateUpdateNotifiers.bindTextureNotifier);

		uniforms.uniform4i("blendFunc", () -> {
            if(GLStateManager.getBlendMode().isEnabled()) {
                final BlendState blend = GLStateManager.getBlendState();
                return scratch4i.set(blend.getSrcRgb(), blend.getDstRgb(), blend.getSrcAlpha(), blend.getDstAlpha());
            }
            return scratch4i.set(0, 0, 0, 0);
		}, StateUpdateNotifiers.blendFuncNotifier);

        uniforms.uniform1i("renderStage", renderStage, StateUpdateNotifiers.phaseChangeNotifier);

        uniforms.uniform4f("entityColor", CapturedRenderingState.INSTANCE::getCurrentEntityColor, CapturedRenderingState.INSTANCE.getEntityColorNotifier());

	}

	public static void generalCommonUniforms(UniformHolder uniforms, FrameUpdateNotifier updateNotifier, PackDirectives directives) {
		ExternallyManagedUniforms.addExternallyManagedUniforms116(uniforms);

		addViewUniforms(uniforms, client, updateNotifier, directives.getEyeBrightnessHalfLife());
		// Keep volumetric cloud offsets stable across sleep/time-set jumps without changing raw worldTime.
		final SmoothedFloat worldTimeSmooth = new SmoothedFloat(20, 20, WorldTimeUniforms::getContinuousWorldTime, updateNotifier);

        uniforms
            .uniform1i(PER_FRAME, "textureReloadCount", CapturedRenderingState.INSTANCE::getTextureReloadCount)
            .uniform1f(ONCE, "darknessFactor", () -> 0.0F)
            .uniform1f(ONCE, "darknessLightFactor", () -> 0.0F)
			.uniform1b(PER_FRAME, "hideGUI", () -> client.gameSettings.hideGUI)
			.uniform1i(PER_FRAME, "isEyeInWater", CommonUniforms::isEyeInWater)
			.uniform1f(PER_FRAME, "iris_worldTimeSmooth", () -> {
				final float rawContinuous = WorldTimeUniforms.getContinuousWorldTime();
				final float smoothContinuous = worldTimeSmooth.getAsFloat();
				final float cloudTime = smoothContinuous - (WorldTimeUniforms.getWorldDay() % 100) * 24000.0F;
                if (RenderCaptures.wants(CaptureEvidence.STATE)) {
                    RenderCaptures.event(CaptureEvidence.STATE, "cloud_time", Map.of(
                        "worldTime", WorldTimeUniforms.getWorldDayTime(), "worldDay", WorldTimeUniforms.getWorldDay(),
                        "rawContinuous", rawContinuous, "smoothContinuous", smoothContinuous, "cloudTime", cloudTime),
                        CaptureStackSite.DETECTION);
                }
				return cloudTime;
			})
            .uniform1b(PER_FRAME, "is_sneaking", CommonUniforms::isSneaking)
            .uniform1b(PER_FRAME, "is_sprinting", CommonUniforms::isSprinting)
            .uniform1b(PER_FRAME, "is_hurt", CommonUniforms::isHurt)
            .uniform1b(PER_FRAME, "is_invisible", CommonUniforms::isInvisible)
            .uniform1b(PER_FRAME, "is_on_ground", CommonUniforms::isOnGround)
			.uniform1f(PER_FRAME, "screenBrightness", () -> client.gameSettings.gammaSetting)
			.uniform1f(ONCE, "pi", () -> PI)
			.uniform1f(PER_TICK, "rainStrength", CommonUniforms::getRainStrength)
			.uniform1f(PER_TICK, "wetness", new SmoothedFloat(directives.getWetnessHalfLife(), directives.getDrynessHalfLife(), CommonUniforms::getRainStrength, updateNotifier))
			.uniform3d(PER_FRAME, "skyColor", CommonUniforms::getSkyColor)
			.uniform3d(PER_FRAME, "fogColor", CapturedRenderingState.INSTANCE::getFogColor)
			.uniform1f(PER_FRAME, "dhFarPlane", DHCompat::getFarPlane)
			.uniform1f(PER_FRAME, "dhNearPlane", DHCompat::getNearPlane)
			.uniform1i(PER_FRAME, "dhRenderDistance", DHCompat::getRenderDistance);
	}

    static void addTerrainUniforms(UniformHolder uniforms) {
        uniforms.uniform1f(PER_FRAME, "chunkFadeTimeInv", () -> {
            int duration = ShaderProviderHolder.getProvider() instanceof IrisCeleritasShaderProvider provider
                    ? provider.getChunkFadeInDurationMs() : 0;
            // Iris reports positive infinity when a zero duration disables the fade.
            return 1.0f / duration;
        });
        uniforms.uniform1i(PER_FRAME, "anisotropicFiltering", CommonUniforms::getAnisotropicFiltering);
        // Active shader packs use native terrain sampling without the built-in RGSS variant.
        uniforms.uniform1i(PER_FRAME, "textureFilteringMode", () -> getAnisotropicFiltering() > 0 ? 2 : 0);
    }

    private static int getAnisotropicFiltering() {
        if (ShaderProviderHolder.getProvider() instanceof IrisCeleritasShaderProvider provider) {
            int anisotropy = provider.getTerrainQualityAnisotropy();
            return anisotropy > 1 ? anisotropy : 0;
        }
        return 0;
    }

    private static boolean isOnGround() {
        return client.player != null && client.player.onGround;
    }

    private static boolean isHurt() {
        return (client.player != null &&  client.player.hurtTime > 0);
    }

	private static boolean isInvisible() {
        return (client.player != null &&  client.player.isInvisible());
    }

    private static boolean isSneaking() {
        return (client.player != null && client.player.isSneaking());
    }

    private static boolean isSprinting() {
        return (client.player != null && client.player.isSprinting());
    }

	private static Vector3d getSkyColor() {
        Entity cameraEntity = client.getRenderViewEntity();
        if (client.world == null || cameraEntity == null) {
			return ZERO_VECTOR_3d;
		}
        final Vec3d skyColor = client.world.getSkyColor(cameraEntity, CapturedRenderingState.INSTANCE.getTickDelta());
        return new Vector3d(skyColor.x, skyColor.y, skyColor.z);
	}

	/** Spectating changes the viewpoint and its effects while the fire flag still belongs to the player. */
	static void addViewUniforms(UniformHolder uniforms, Minecraft game, FrameUpdateNotifier updates, float halfLife) {
		PlayerMood.LOCAL.addUniforms(uniforms, game);
		var smooth = new SmoothedVec2f(halfLife, halfLife, () -> getEyeBrightness(game), updates);
		uniforms.uniform1b(PER_FRAME, "is_burning", () -> game.player != null && game.player.isBurning());
		uniforms.uniform1f(PER_FRAME, "blindness", () -> getBlindness(game.getRenderViewEntity()));
		uniforms.uniform1f(PER_FRAME, "nightVision", () -> getNightVision(game.getRenderViewEntity()));
		uniforms.uniform2i(PER_FRAME, "eyeBrightness", () -> getEyeBrightness(game));
		uniforms.uniform2i(PER_FRAME, "eyeBrightnessSmooth", () -> {
			Vector2f value = smooth.get();
			return new Vector2i((int) value.x(), (int) value.y());
		});
	}

	static float getBlindness(@Nullable Entity camera) {
		if (!(camera instanceof EntityLivingBase living)) return 0.0F;
		PotionEffect effect = living.getActivePotionEffect(MobEffects.BLINDNESS);
		return effect == null ? 0.0F : Math.clamp(0.0F, 1.0F, effect.getDuration() / 20.0F);
	}

	static float getRainStrength() {
        if (client.world == null) {
			return 0f;
		}

		// Custom servers can send out-of-range weather values.
        return Math.clamp(0.0F, 1.0F, client.world.getRainStrength(CapturedRenderingState.INSTANCE.getTickDelta()));

	}

	/** Legacy combined light substitutes neighboring values when the camera entity's eyes are inside a slab. */
	static int getEyeLight(Minecraft game) {
		Entity camera = game.getRenderViewEntity();
		World world = game.world;
		if (camera == null || world == null) return 0;
		BlockPos eyes = new BlockPos(camera.posX, Math.max(0.0, camera.posY + camera.getEyeHeight()), camera.posZ);
		var chunk = LightSample.loadedChunk(world, eyes);
		return LightSample.sky(world, chunk, eyes) << 20 | LightSample.block(chunk, eyes) << 4;
	}

	private static Vector2i getEyeBrightness(Minecraft game) {
		int light = getEyeLight(game);
		return light == 0 ? ZERO_VECTOR_2i : new Vector2i(light & 0xFFFF, light >>> 16);
	}

	private static float getNightVision(@Nullable Entity camera) {
		if (!(camera instanceof EntityLivingBase living) || living.getActivePotionEffect(MobEffects.NIGHT_VISION) == null) return 0.0F;
		float strength = PostProcessingBridge.getNightVisionBrightness(living, CapturedRenderingState.INSTANCE.getTickDelta());
		return Math.clamp(0.0F, 1.0F, strength);
	}

	/** Samples the already captured main view before Iris programs update their uniforms. */
	public static void captureCameraMaterial(World world, @Nullable BiFunction<IBlockAccess, BlockPos, IBlockState> fluidLookup) {
		cameraMaterial = getCameraMaterial(world, CameraUniforms.getUnshiftedCameraPosition(), fluidLookup);
	}

	static int isEyeInWater() {
		if (client.world == null || client.getRenderViewEntity() == null) {
			return 0;
		}

		if (cameraMaterial == Material.WATER) {
			return 1;
		}
		if (cameraMaterial == Material.LAVA && !GameModeUtil.isSpectator()) {
			return 2;
		}
		return 0;
	}

	static Material getCameraMaterial(World world, Vector3d camera,
			@Nullable BiFunction<IBlockAccess, BlockPos, IBlockState> fluidLookup) {
		BlockPos pos = new BlockPos(camera.x, camera.y, camera.z);
		IBlockState state = fluidLookup == null ? world.getBlockState(pos) : fluidLookup.apply(world, pos);
		Block block = state.getBlock();
		IBlockState viewpoint = block.getStateAtViewpoint(state, world, pos, new Vec3d(camera.x, camera.y, camera.z));

		// Fluidlogged API supplies its own liquid surface through getStateAtViewpoint.
		if (fluidLookup == null && viewpoint == state
			&& (block == Blocks.WATER || block == Blocks.FLOWING_WATER || block == Blocks.LAVA || block == Blocks.FLOWING_LAVA)
			&& camera.y >= BlockLiquid.getLiquidHeight(state, world, pos)
			&& world.getBlockState(pos.up()).getMaterial() != state.getMaterial()) {
			return Material.AIR;
		}
		return viewpoint.getMaterial();
	}

	static {
		GbufferPrograms.init();
	}
}

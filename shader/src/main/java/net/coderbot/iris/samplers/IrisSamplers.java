package net.coderbot.iris.samplers;

import com.google.common.collect.ImmutableList;
import com.gtnewhorizon.gtnhlib.util.ReadOnlyIntSets;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import it.unimi.dsi.fastutil.ints.IntLinkedOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.ints.IntSets;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import net.coderbot.iris.compat.dh.DHCompat;
import net.coderbot.iris.gbuffer_overrides.matching.InputAvailability;
import net.coderbot.iris.gl.image.GlImage;
import net.coderbot.iris.gl.program.ProgramSamplers;
import net.coderbot.iris.gl.sampler.GlSampler;
import net.coderbot.iris.gl.sampler.SamplerHolder;
import net.coderbot.iris.gl.state.StateUpdateNotifiers;
import net.coderbot.iris.gl.texture.TextureAccess;
import net.coderbot.iris.gl.texture.TextureType;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.coderbot.iris.rendertarget.RenderTargets;
import net.coderbot.iris.shaderpack.PackRenderTargetDirectives;
import net.coderbot.iris.shaderpack.PackShadowDirectives;
import net.coderbot.iris.shadows.ShadowRenderTargets;
import net.minecraft.client.renderer.texture.AbstractTexture;

import java.util.Set;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

public class IrisSamplers {
	public static final int ALBEDO_TEXTURE_UNIT = 0;
	public static final int LIGHTMAP_TEXTURE_UNIT = 1;

    public static final IntSet WORLD_RESERVED_TEXTURE_UNITS = ReadOnlyIntSets.view(new IntLinkedOpenHashSet(new int[]{0, 1}));

    public static final IntSet COMPOSITE_RESERVED_TEXTURE_UNITS = IntSets.singleton(1);

	private static GlSampler SHADOW_SAMPLER_NEAREST;
	private static GlSampler SHADOW_SAMPLER_LINEAR;
	private static GlSampler MIPPED_SHADOW_NEAREST;
	private static GlSampler MIPPED_SHADOW_LINEAR;

	private IrisSamplers() {
	}

	public static void initRenderer() {
		if (!RenderSystem.supportsSamplerObjects()) {
			return;
		}
		SHADOW_SAMPLER_NEAREST = new GlSampler(false, false, true, true);
		SHADOW_SAMPLER_LINEAR = new GlSampler(true, false, true, true);
		MIPPED_SHADOW_NEAREST = new GlSampler(false, true, true, true);
		MIPPED_SHADOW_LINEAR = new GlSampler(true, true, true, true);
	}

	private static GlSampler hardwareShadowSampler(PackShadowDirectives.DepthSamplingSettings settings) {
		if (!settings.getHardwareFiltering()) return null;
		if (settings.getMipmap()) return settings.getNearest() ? MIPPED_SHADOW_NEAREST : MIPPED_SHADOW_LINEAR;
		return settings.getNearest() ? SHADOW_SAMPLER_NEAREST : SHADOW_SAMPLER_LINEAR;
	}

    public static void addRenderTargetSamplers(SamplerHolder samplers, Supplier<IntSet> flipped,
											   RenderTargets renderTargets, boolean isFullscreenPass,
											   WorldRenderingPipeline pipeline) {
		final int startIndex = isFullscreenPass ? 0 : 4;

		for (int i = startIndex; i < renderTargets.getRenderTargetCount(); i++) {
			final int index = i;

            final IntSupplier texture = () -> renderTargets.getColorTexture(index, flipped.get());

			final String name = "colortex" + i;

			String[] names = i < PackRenderTargetDirectives.LEGACY_RENDER_TARGETS.size()
				? new String[]{name, PackRenderTargetDirectives.LEGACY_RENDER_TARGETS.get(i)}
				: new String[]{name};
			boolean used = i == 0 ? samplers.addDefaultSampler(texture, names) : samplers.addDynamicSampler(texture, names);
			if (used && !(samplers instanceof ProgramSamplers.CustomTextureSamplerInterceptor interceptor && interceptor.hasOverride(names))) {
				renderTargets.getOrCreate(i);
			}
		}

		if (pipeline != null && DHCompat.isDistantHorizonsLoaded()) {
			samplers.addDynamicSampler(TextureType.TEXTURE_2D, () -> pipeline.getDHCompat().getDepthTex(), (GlSampler) null, "dhDepthTex", "dhDepthTex0");
			samplers.addDynamicSampler(TextureType.TEXTURE_2D, () -> pipeline.getDHCompat().getDepthTexNoTranslucent(), (GlSampler) null, "dhDepthTex1");
		}
	}

	public static void addNoiseSampler(SamplerHolder samplers, TextureAccess sampler) {
		samplers.addDynamicSampler(sampler.getTextureId(), "noisetex");
	}

	public static boolean hasShadowSamplers(SamplerHolder samplers) {
		final ImmutableList.Builder<String> shadowSamplers = ImmutableList.<String>builder()
			.add("shadowtex0", "shadowtex0HW", "shadowtex0DH", "shadowtex1", "shadowtex1HW", "shadowtex1DH", "shadow", "watershadow", "shadowcolor");

		for (int i = 0; i < PackShadowDirectives.MAX_SHADOW_COLOR_BUFFERS_IRIS; i++) {
			shadowSamplers.add("shadowcolor" + i);
			shadowSamplers.add("shadowcolorimg" + i);
		}

		for (String samplerName : shadowSamplers.build()) {
			if (samplers.hasSampler(samplerName)) {
				return true;
			}
		}

		return false;
	}

    public static boolean addShadowSamplers(SamplerHolder samplers, ShadowRenderTargets shadowRenderTargets, IntSet flipped, boolean separateHardwareSamplers) {
        final IntSet flippedSnapshot = flipped == null ? null : ReadOnlyIntSets.view(new IntLinkedOpenHashSet(flipped));
		boolean usesShadows;

        // Legacy packs that sample watershadow expect shadow to select the second depth texture.
		final boolean waterShadowEnabled = samplers.hasSampler("watershadow");

		final GlSampler hwSampler0 = hardwareShadowSampler(shadowRenderTargets.getDepthSamplingSettings(0));
		final GlSampler hwSampler1 = hardwareShadowSampler(shadowRenderTargets.getDepthSamplingSettings(1));
		final GlSampler sampler0 = separateHardwareSamplers ? null : hwSampler0;
		final GlSampler sampler1 = separateHardwareSamplers ? null : hwSampler1;

		if (waterShadowEnabled) {
			usesShadows = true;
			samplers.addDynamicSampler(TextureType.TEXTURE_2D, shadowRenderTargets.getDepthTexture()::getTextureId, sampler0, "shadowtex0", "watershadow");
			samplers.addDynamicSampler(TextureType.TEXTURE_2D, shadowRenderTargets.getDepthTextureNoTranslucents()::getTextureId, sampler1, "shadowtex1", "shadow");
		} else {
			usesShadows = samplers.addDynamicSampler(TextureType.TEXTURE_2D, shadowRenderTargets.getDepthTexture()::getTextureId, sampler0, "shadowtex0", "shadow");
			usesShadows |= samplers.addDynamicSampler(TextureType.TEXTURE_2D, shadowRenderTargets.getDepthTextureNoTranslucents()::getTextureId, sampler1, "shadowtex1");
		}

        if (flippedSnapshot == null) {
			if (samplers.addDynamicSampler(() -> shadowRenderTargets.getColorTextureId(0), "shadowcolor")) {
				shadowRenderTargets.createIfEmpty(0);
			}
			for (int i = 0; i < shadowRenderTargets.getRenderTargetCount(); i++) {
				final int finalI = i;
				if (samplers.addDynamicSampler(() -> shadowRenderTargets.getColorTextureId(finalI), "shadowcolor" + i)) {
					shadowRenderTargets.createIfEmpty(finalI);
				}
			}
		} else {
            if (samplers.addDynamicSampler(() -> flippedSnapshot.contains(0) ? shadowRenderTargets.get(0).getAltTexture() : shadowRenderTargets.get(0).getMainTexture(), "shadowcolor")) {
				shadowRenderTargets.createIfEmpty(0);
			}
			for (int i = 0; i < shadowRenderTargets.getRenderTargetCount(); i++) {
				final int finalI = i;
                if (samplers.addDynamicSampler(() -> flippedSnapshot.contains(finalI) ? shadowRenderTargets.get(finalI).getAltTexture() : shadowRenderTargets.get(finalI).getMainTexture(), "shadowcolor" + finalI)) {
					shadowRenderTargets.createIfEmpty(finalI);
				}
			}
		}

		if (separateHardwareSamplers && hwSampler0 != null) {
			usesShadows |= samplers.addDynamicSampler(TextureType.TEXTURE_2D, shadowRenderTargets.getDepthTexture()::getTextureId, hwSampler0, "shadowtex0HW");
		}

		if (separateHardwareSamplers && hwSampler1 != null) {
			usesShadows |= samplers.addDynamicSampler(TextureType.TEXTURE_2D, shadowRenderTargets.getDepthTextureNoTranslucents()::getTextureId, hwSampler1, "shadowtex1HW");
		}

		return usesShadows;
	}

	public static boolean hasPBRSamplers(SamplerHolder samplers) {
		return samplers.hasSampler("normals") || samplers.hasSampler("specular");
	}

	public static void addLevelSamplers(SamplerHolder samplers, WorldRenderingPipeline pipeline, AbstractTexture whitePixel, InputAvailability availability) {
		if (availability.texture) {
			samplers.addExternalSampler(ALBEDO_TEXTURE_UNIT, "tex", "texture", "gtexture");
		} else {
			samplers.addDynamicSampler(whitePixel::getGlTextureId, "tex", "texture", "gtexture", "gcolor", "colortex0");
		}

		if (availability.lightmap) {
			samplers.addExternalSampler(LIGHTMAP_TEXTURE_UNIT, "lightmap");
		} else {
			samplers.addDynamicSampler(whitePixel::getGlTextureId, "lightmap");
		}

		samplers.addDynamicSampler(pipeline::getCurrentNormalTexture, StateUpdateNotifiers.normalTextureChangeNotifier, "normals");
		samplers.addDynamicSampler(pipeline::getCurrentSpecularTexture, StateUpdateNotifiers.specularTextureChangeNotifier, "specular");
	}

	public static void addWorldDepthSamplers(SamplerHolder samplers, RenderTargets renderTargets) {
		samplers.addDynamicSampler(renderTargets::getDepthTexture, "depthtex0");
		addDepthCopySamplers(samplers, renderTargets);
	}

	public static void addCompositeSamplers(SamplerHolder samplers, RenderTargets renderTargets) {
		samplers.addDynamicSampler(renderTargets::getDepthTexture, "gdepthtex", "depthtex0");
		addDepthCopySamplers(samplers, renderTargets);
	}

	private static void addDepthCopySamplers(SamplerHolder samplers, RenderTargets renderTargets) {
		samplers.addDynamicSampler(renderTargets.getDepthTextureNoTranslucents()::getTextureId, "depthtex1");
		samplers.addDynamicSampler(renderTargets.getDepthTextureNoHand()::getTextureId, "depthtex2");
	}

	public static void addCustomTextures(SamplerHolder samplers, Object2ObjectMap<String, TextureAccess> irisCustomTextures) {
		irisCustomTextures.forEach((name, texture) -> {
			samplers.addDynamicSampler(texture.getType(), texture.getTextureId(), name);
		});
	}

	public static void addCustomImages(SamplerHolder images, Set<GlImage> customImages) {
		customImages.forEach(image -> {
			if (image.getSamplerName() != null) {
				images.addDynamicSampler(image.getTarget(), image::getId, image.getSamplerName());
			}
		});
	}
}

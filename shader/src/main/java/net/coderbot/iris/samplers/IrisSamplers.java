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
import net.coderbot.iris.texture.pbr.PBRType;
import net.minecraft.client.renderer.texture.AbstractTexture;
import org.lwjgl.opengl.GL20;

import java.util.HashSet;
import java.util.Set;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

public class IrisSamplers {
	public static final int ALBEDO_TEXTURE_UNIT = 0;
	public static final int LIGHTMAP_TEXTURE_UNIT = 1;

    public static final IntSet WORLD_RESERVED_TEXTURE_UNITS = ReadOnlyIntSets.view(new IntLinkedOpenHashSet(new int[]{0, 1}));

    public static final IntSet COMPOSITE_RESERVED_TEXTURE_UNITS = IntSets.singleton(1);

	private static ShadowFilters depthFilters;
	private static ShadowFilters comparisonFilters;

	private IrisSamplers() {
	}

	public static void initRenderer() {
		if (!RenderSystem.supportsSamplerObjects()) {
			return;
		}
		depthFilters = new ShadowFilters(false);
		comparisonFilters = new ShadowFilters(true);
	}

	private record ShadowFilters(GlSampler nearest, GlSampler linear, GlSampler mippedNearest, GlSampler mippedLinear) {
		ShadowFilters(boolean comparison) {
			this(new GlSampler(false, false, true, comparison), new GlSampler(true, false, true, comparison),
				new GlSampler(false, true, true, comparison), new GlSampler(true, true, true, comparison));
		}

		GlSampler select(PackShadowDirectives.DepthSamplingSettings settings, boolean forceNearest) {
			if (forceNearest) return nearest;
			if (settings.getMipmap()) return settings.getNearest() ? mippedNearest : mippedLinear;
			return settings.getNearest() ? nearest : linear;
		}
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

	public static void addShadowSamplers(SamplerHolder samplers, Supplier<ShadowRenderTargets> targets,
			boolean separateHardwareSamplers) {
		if (hasShadowSamplers(samplers)) addShadowSamplers(samplers, targets.get(), null, separateHardwareSamplers);
	}

	public static boolean addShadowSamplers(SamplerHolder samplers, ShadowRenderTargets targets, IntSet flipped, boolean separateHardwareSamplers) {
		var comparisons = comparisonSamplers(samplers);
		// Legacy packs that sample watershadow expect shadow to select the second depth texture.
		boolean water = samplers.hasSampler("watershadow");
		boolean used = addShadowDepth(samplers, comparisons, targets.getDepthTexture()::getTextureId,
			targets.getDepthSamplingSettings(0), separateHardwareSamplers, "shadowtex0", water ? "watershadow" : "shadow");
		if (addShadowDepth(samplers, comparisons, targets.getDepthTextureNoTranslucents()::getTextureId,
			targets.getDepthSamplingSettings(1), separateHardwareSamplers, "shadowtex1", water ? "shadow" : null)) {
			targets.requirePreTranslucentDepth();
			used = true;
		}

		for (int i = 0; i < targets.getRenderTargetCount(); i++) {
			final int index = i;
			String name = "shadowcolor" + index;
			if (comparisons.contains(name) || (index == 0 && comparisons.contains("shadowcolor"))) {
				throw new IllegalArgumentException("Comparison sampler requires a depth texture: " + name);
			}
			// Color textures retain the pack's filtering and integer format constraints.
			IntSupplier texture = flipped == null ? () -> targets.getColorTextureId(index)
				: flipped.contains(index) ? () -> targets.get(index).getAltTexture() : () -> targets.get(index).getMainTexture();
			String[] names = index == 0 ? new String[]{"shadowcolor", name} : new String[]{name};
			if (samplers.addDynamicSampler(texture, names)
				&& !(samplers instanceof ProgramSamplers.CustomTextureSamplerInterceptor custom && custom.hasOverride(names))) {
				targets.createIfEmpty(index);
			}
		}

		return used;
	}

	private static Set<String> comparisonSamplers(SamplerHolder samplers) {
		var comparisons = new HashSet<String>();
		samplers.getLinkedUniforms().inspect((name, size, type) -> {
			if (type == GL20.GL_SAMPLER_2D_SHADOW) comparisons.add(name);
		});
		return comparisons;
	}

	private static boolean addShadowDepth(SamplerHolder samplers, Set<String> comparisons, IntSupplier texture,
			PackShadowDirectives.DepthSamplingSettings settings, boolean separate, String name, String alias) {
		boolean compare = comparisons.contains(name);
		boolean used;
		if (alias == null) {
			used = bindDepth(samplers, texture, settings, separate, compare, name);
		} else if (compare == comparisons.contains(alias) || !samplers.hasSampler(name) || !samplers.hasSampler(alias)) {
			used = bindDepth(samplers, texture, settings, separate, compare || comparisons.contains(alias), name, alias);
		} else {
			// Different GLSL sampler types cannot share a texture unit, even for the same depth map.
			used = bindDepth(samplers, texture, settings, separate, compare, name);
			used |= bindDepth(samplers, texture, settings, separate, comparisons.contains(alias), alias);
		}
		if (separate && settings.getHardwareFiltering()) {
			String hardware = name + "HW";
			used |= bindDepth(samplers, texture, settings, false, comparisons.contains(hardware), hardware);
		}
		return used;
	}

	private static boolean bindDepth(SamplerHolder samplers, IntSupplier texture, PackShadowDirectives.DepthSamplingSettings settings,
			boolean forceNearest, boolean comparison, String... names) {
		GlSampler sampler = null;
		if (samplers instanceof ProgramSamplers.CustomTextureSamplerInterceptor custom && custom.hasOverride(names)) {
			// Pack overrides are color textures with their own filtering and wrap modes.
			if (comparison) throw new IllegalArgumentException("Comparison sampler requires a depth texture: " + names[0]);
			samplers.addDynamicSampler(texture, names);
			return false;
		}
		if (RenderSystem.supportsSamplerObjects()) {
			sampler = (comparison ? comparisonFilters : depthFilters).select(settings, forceNearest);
		}
		return samplers.addDynamicSampler(TextureType.TEXTURE_2D, texture, sampler, names);
	}

	public static boolean hasPBRSamplers(SamplerHolder samplers) {
		return requiresAlbedoMap(samplers, "normals") || requiresAlbedoMap(samplers, "specular");
	}

	private static boolean requiresAlbedoMap(SamplerHolder samplers, String name) {
		return samplers.hasSampler(name)
			&& !(samplers instanceof ProgramSamplers.CustomTextureSamplerInterceptor custom && custom.hasOverride(name));
	}

	public static void addLevelSamplers(SamplerHolder samplers, WorldRenderingPipeline pipeline, AbstractTexture whitePixel, InputAvailability availability) {
		addLevelSamplers(samplers, pipeline, whitePixel, availability, whitePixel::getGlTextureId);
	}

	public static void addLevelSamplers(SamplerHolder samplers, WorldRenderingPipeline pipeline, AbstractTexture whitePixel,
			InputAvailability availability, IntSupplier overlay) {
		// Minecraft 1.12 has no water-mask attachment. Iris supplies white when the target is absent.
		samplers.addDynamicSampler(whitePixel::getGlTextureId, "waterMaskSampler");
		if (availability.texture) {
			samplers.addExternalSampler(ALBEDO_TEXTURE_UNIT, "tex", "texture", "gtexture", "u_MainSampler", "Sampler0");
		} else {
			samplers.addDynamicSampler(whitePixel::getGlTextureId, "tex", "texture", "gtexture", "u_MainSampler", "Sampler0", "gcolor", "colortex0");
		}

		samplers.addDynamicSampler(overlay, "iris_overlay", "Sampler1");
		if (availability.lightmap) {
			samplers.addExternalSampler(LIGHTMAP_TEXTURE_UNIT, "lightmap", "Sampler2");
		} else {
			samplers.addDynamicSampler(whitePixel::getGlTextureId, "lightmap", "Sampler2");
		}

		samplers.addDynamicSampler(TextureType.TEXTURE_2D, pipeline::getCurrentNormalTexture,
			StateUpdateNotifiers.normalTextureChangeNotifier, () -> pipeline.getCurrentPbrSampler(PBRType.NORMAL), "normals");
		samplers.addDynamicSampler(TextureType.TEXTURE_2D, pipeline::getCurrentSpecularTexture,
			StateUpdateNotifiers.specularTextureChangeNotifier, () -> pipeline.getCurrentPbrSampler(PBRType.SPECULAR), "specular");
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
		boolean water = samplers.addDynamicSampler(renderTargets.getDepthTextureNoTranslucents()::getTextureId, "depthtex1");
		boolean hand = samplers.addDynamicSampler(renderTargets.getDepthTextureNoHand()::getTextureId, "depthtex2");
		if (samplers instanceof ProgramSamplers.CustomTextureSamplerInterceptor custom) {
			water = water && !custom.hasOverride("depthtex1");
			hand = hand && !custom.hasOverride("depthtex2");
		}
		renderTargets.requireDepthCopies(water, hand);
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

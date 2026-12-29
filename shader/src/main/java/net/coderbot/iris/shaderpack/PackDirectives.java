package net.coderbot.iris.shaderpack;

import com.gtnewhorizon.gtnhlib.util.FastutilIterators;

import it.unimi.dsi.fastutil.ints.Int2BooleanLinkedOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2BooleanMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.objects.Object2BooleanMap;
import it.unimi.dsi.fastutil.objects.Object2BooleanMaps;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import lombok.Getter;
import net.coderbot.iris.Iris;
import net.coderbot.iris.gl.buffer.ShaderStorageInfo;
import net.coderbot.iris.gl.texture.InternalTextureFormat;
import net.coderbot.iris.gl.texture.TextureScaleOverride;
import net.coderbot.iris.gl.texture.TextureType;
import net.coderbot.iris.helpers.Tri;
import net.coderbot.iris.shaderpack.texture.TextureStage;
import net.coderbot.iris.util.ReadOnlyIntMaps;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector2i;

import java.util.Map;
import java.util.Optional;

public class PackDirectives {
    @Getter private TemporalDirectives temporalDirectives = TemporalDirectives.NONE;
	@Getter private int noiseTextureResolution;
	@Getter private float sunPathRotation;
	@Getter private float ambientOcclusionLevel;
	@Getter private float wetnessHalfLife;
	@Getter private float drynessHalfLife;
	@Getter private float eyeBrightnessHalfLife;
	@Getter private float centerDepthHalfLife;
	@Getter private CloudSetting cloudSetting;
	private CloudSetting dhCloudSetting;
	private boolean underwaterOverlay;
	private boolean vignette;
	private boolean sun;
	private boolean moon;
	private boolean stars;
	private boolean sky;
	private boolean weather;
	private boolean weatherParticles;
	private boolean rainDepth;
	private boolean separateAo;
	private boolean voxelizeLightBlocks;
	private boolean separateEntityDraws;
    @Getter private boolean endFlashShadows;
	private boolean skipAllRendering;
	private boolean frustumCulling;
	private boolean occlusionCulling;
	@Getter private boolean oldLighting;
	private boolean concurrentCompute;
	@Getter private boolean oldHandLight;
	@Getter private boolean prepareBeforeShadow;
	@Getter private boolean supportsColorCorrection;
	@Getter private int fallbackTex;
	private Object2ObjectMap<String, Object2BooleanMap<String>> explicitFlips = new Object2ObjectOpenHashMap<>();
	private Object2ObjectMap<String, TextureScaleOverride> scaleOverrides = new Object2ObjectOpenHashMap<>();
	@Getter private Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> textureMap;
	@Getter private Int2ObjectMap<ShaderStorageInfo> bufferObjects;
	@Getter private Optional<ParticleRenderingSettings> particleRenderingSettings;

	@Getter private final PackRenderTargetDirectives renderTargetDirectives;
	@Getter private final PackShadowDirectives shadowDirectives;
	@Getter private Map<String, InternalTextureFormat> glesImageFormats = Map.of();

    private PackDirectives(IntSet supportedRenderTargets, PackShadowDirectives packShadowDirectives) {
		noiseTextureResolution = 256;
		sunPathRotation = 0.0F;
		supportsColorCorrection = false;
		ambientOcclusionLevel = 1.0F;
		wetnessHalfLife = 600.0f;
		drynessHalfLife = 200.0f;
		eyeBrightnessHalfLife = 10.0f;
		centerDepthHalfLife = 1.0F;
		bufferObjects = new Int2ObjectOpenHashMap<>();
		renderTargetDirectives = new PackRenderTargetDirectives(supportedRenderTargets);
		shadowDirectives = packShadowDirectives;
	}

    PackDirectives(IntSet supportedRenderTargets, ShaderProperties properties) {
		this(supportedRenderTargets, new PackShadowDirectives(properties));
        temporalDirectives = properties.getTemporalDirectives();
		cloudSetting = properties.getCloudSetting();
		dhCloudSetting = properties.getDhCloudSetting();
		underwaterOverlay = properties.getUnderwaterOverlay().orElse(false);
		vignette = properties.getVignette().orElse(false);
		sun = properties.getSun().orElse(true);
		moon = properties.getMoon().orElse(true);
		stars = properties.getStars().orElse(true);
		sky = properties.getSky().orElse(true);
		weather = properties.getWeather().orElse(true);
		weatherParticles = properties.getWeatherParticles().orElse(true);
		rainDepth = properties.getRainDepth().orElse(false);
		separateAo = properties.getSeparateAo().orElse(false);
		voxelizeLightBlocks = properties.getVoxelizeLightBlocks().orElse(false);
		separateEntityDraws = properties.getSeparateEntityDraws().orElse(false);
        endFlashShadows = properties.getEndFlashShadows().orElse(false);
		skipAllRendering = properties.getSkipAllRendering().orElse(false);
		frustumCulling = properties.getFrustumCulling().orElse(true);
		occlusionCulling = properties.getOcclusionCulling().orElse(true);
		oldLighting = properties.getOldLighting().orElse(false);
		fallbackTex = properties.getFallbackTex();
		supportsColorCorrection = properties.getSupportsColorCorrection().orElse(false);
		concurrentCompute = properties.getConcurrentCompute().orElse(false);
		oldHandLight = properties.getOldHandLight().orElse(true);
		explicitFlips = properties.getExplicitFlips();
		scaleOverrides = properties.getTextureScaleOverrides();
        if (temporalDirectives.hasInputs()) validateTemporalScales();
		prepareBeforeShadow = properties.getPrepareBeforeShadow().orElse(false);
		particleRenderingSettings = properties.getParticleRenderingSettings();
		textureMap = properties.getCustomTexturePatching();
		bufferObjects = properties.getBufferObjects();
	}

    PackDirectives(IntSet supportedRenderTargets, PackDirectives directives) {
		this(supportedRenderTargets, new PackShadowDirectives(directives.getShadowDirectives()));
        temporalDirectives = directives.temporalDirectives;
		cloudSetting = directives.cloudSetting;
		separateAo = directives.separateAo;
		voxelizeLightBlocks = directives.voxelizeLightBlocks;
		separateEntityDraws = directives.separateEntityDraws;
        endFlashShadows = directives.endFlashShadows;
		skipAllRendering = directives.skipAllRendering;
		frustumCulling = directives.frustumCulling;
		occlusionCulling = directives.occlusionCulling;
		oldLighting = directives.oldLighting;
		supportsColorCorrection = directives.supportsColorCorrection;
		concurrentCompute = directives.concurrentCompute;
		explicitFlips = directives.explicitFlips;
		scaleOverrides = directives.scaleOverrides;
		prepareBeforeShadow = directives.prepareBeforeShadow;
		particleRenderingSettings = directives.particleRenderingSettings;
		textureMap = directives.textureMap;
		bufferObjects = directives.bufferObjects;
		glesImageFormats = directives.glesImageFormats;
	}

	void setGlesImageFormats(Map<String, InternalTextureFormat> formats) {
		glesImageFormats = Map.copyOf(formats);
		shadowDirectives.setGlesImageTargets(glesImageFormats.keySet());
	}

    public boolean underwaterOverlay() {
		return underwaterOverlay;
	}

	public boolean vignette() {
		return vignette;
	}

	public boolean shouldRenderSun() {
		return sun;
	}

	public boolean shouldRenderMoon() {
		return moon;
	}

	public boolean shouldRenderStars() {
		return stars;
	}

	public boolean shouldRenderSkyDisc() {
		return sky;
	}

	public boolean shouldRenderWeather() {
		return weather;
	}

	public boolean shouldRenderWeatherParticles() {
		return weatherParticles;
	}

	public boolean rainDepth() {
		return rainDepth;
	}

	public boolean shouldUseSeparateAo() {
		return separateAo;
	}

	public boolean shouldVoxelizeLightBlocks() {
		return voxelizeLightBlocks;
	}

	public boolean shouldUseSeparateEntityDraws() {
		return separateEntityDraws;
	}

	public boolean skipAllRendering() {
		return skipAllRendering;
	}

	public boolean shouldUseFrustumCulling() {
		return frustumCulling;
	}

	public boolean shouldUseOcclusionCulling() {
		return occlusionCulling;
	}

	public boolean getConcurrentCompute() {
		return concurrentCompute;
	}

	public CloudSetting getDHCloudSetting() {
		return dhCloudSetting;
	}

    private static float clamp(float val, float lo, float hi) {
		return Math.max(lo, Math.min(hi, val));
	}

	public void acceptDirectivesFrom(DirectiveHolder directives) {
		renderTargetDirectives.acceptDirectives(directives);
		shadowDirectives.acceptDirectives(directives);

		directives.acceptConstIntDirective("noiseTextureResolution", noiseTextureResolution -> this.noiseTextureResolution = noiseTextureResolution);
		directives.acceptConstFloatDirective("sunPathRotation", sunPathRotation -> this.sunPathRotation = sunPathRotation);
		directives.acceptConstFloatDirective("ambientOcclusionLevel", ambientOcclusionLevel -> this.ambientOcclusionLevel = clamp(ambientOcclusionLevel, 0.0f, 1.0f));
		directives.acceptConstFloatDirective("wetnessHalflife", wetnessHalfLife -> this.wetnessHalfLife = wetnessHalfLife);
		directives.acceptConstFloatDirective("drynessHalflife", wetnessHalfLife -> this.wetnessHalfLife = wetnessHalfLife);
		directives.acceptConstFloatDirective("eyeBrightnessHalflife", eyeBrightnessHalfLife -> this.eyeBrightnessHalfLife = eyeBrightnessHalfLife);
		directives.acceptConstFloatDirective("centerDepthHalflife", centerDepthHalfLife -> this.centerDepthHalfLife = centerDepthHalfLife);
	}

    public Int2BooleanMap getExplicitFlips(String pass) {
        final Int2BooleanMap explicitFlips = new Int2BooleanLinkedOpenHashMap();

		Object2BooleanMap<String> explicitFlipsStr = this.explicitFlips.get(pass);

		if (explicitFlipsStr == null) {
			explicitFlipsStr = Object2BooleanMaps.emptyMap();
		}

        for (var iterator = FastutilIterators.fastIterator(explicitFlipsStr); iterator.hasNext(); ) {
            var entry = iterator.next();
            String buffer = entry.getKey();
			int index = PackRenderTargetDirectives.LEGACY_RENDER_TARGETS.indexOf(buffer);

			if (index == -1 && buffer.startsWith("colortex")) {
				final String id = buffer.substring("colortex".length());

				try {
					index = Integer.parseInt(id);
				} catch (NumberFormatException e) {
                    Iris.logger.warn("Invalid flip buffer {} in pass {}", buffer, pass, e);
                    continue;
				}
			}

			if (index != -1) {
                if (explicitFlips.containsKey(index)) {
                    throw new IllegalArgumentException("Multiple flip directives for buffer " + index + " in pass " + pass);
                }
                explicitFlips.put(index, entry.getBooleanValue());
			} else {
				Iris.logger.warn("Unknown buffer with ID " + buffer + " specified in flip directive for pass " + pass);
			}
        }

        return ReadOnlyIntMaps.booleanSnapshot(explicitFlips);
	}

    /** A fixed dimension can happen to match the initial world size and diverge on the next resize. */
    private void validateTemporalScales() {
        var inputs = temporalDirectives;
        for (int index : new int[]{inputs.scene(), inputs.motion(), inputs.motionMask(),
                inputs.reactiveMask(), inputs.transparencyMask()}) {
            if (index < 0) continue;
            var scale = textureScale(index);
            if (scale != null && (!scale.isXRelative || !scale.isYRelative
                    || scale.relativeX != 1f || scale.relativeY != 1f)) {
                throw new IllegalArgumentException("Temporal colortex" + index + " must track the world size (1.0 1.0)");
            }
        }
        if (inputs.exposure() >= 0) {
            var scale = textureScale(inputs.exposure());
            if (scale == null || scale.isXRelative || scale.isYRelative || scale.sizeX != 1 || scale.sizeY != 1) {
                throw new IllegalArgumentException("Exposure requires size.buffer.colortex" + inputs.exposure() + "=1 1");
            }
        }
    }

    private @Nullable TextureScaleOverride textureScale(int index) {
        if (index < PackRenderTargetDirectives.LEGACY_RENDER_TARGETS.size()) {
            var legacy = scaleOverrides.get(PackRenderTargetDirectives.LEGACY_RENDER_TARGETS.get(index));
            if (legacy != null) return legacy;
        }
        return scaleOverrides.get("colortex" + index);
    }

    public Vector2i getTextureScaleOverride(int index, int dimensionX, int dimensionY) {
        var scale = textureScale(index);
        return scale == null ? new Vector2i(dimensionX, dimensionY)
            : new Vector2i(scale.getX(dimensionX), scale.getY(dimensionY));
    }
}

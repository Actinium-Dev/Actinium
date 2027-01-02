package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebug;
import com.gtnewhorizons.angelica.glsm.ffp.Instancing;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.hooks.ShaderTransformPostProcessor;
import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import it.unimi.dsi.fastutil.objects.Object2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import net.coderbot.iris.Iris;
import net.coderbot.iris.gbuffer_overrides.matching.InputAvailability;
import net.coderbot.iris.gl.image.ImageInformation;
import net.coderbot.iris.gl.shader.ShaderCompileException;
import net.coderbot.iris.gl.texture.InternalTextureFormat;
import net.coderbot.iris.gl.texture.TextureType;
import net.coderbot.iris.helpers.Tri;
import net.coderbot.iris.pipeline.AdaptiveShadowBoundsStats;
import net.coderbot.iris.pipeline.transform.parameter.AttributeParameters;
import net.coderbot.iris.pipeline.transform.parameter.CeleritasTerrainParameters;
import net.coderbot.iris.pipeline.transform.parameter.ComputeParameters;
import net.coderbot.iris.pipeline.transform.parameter.DHParameters;
import net.coderbot.iris.pipeline.transform.parameter.Parameters;
import net.coderbot.iris.pipeline.transform.parameter.TextureStageParameters;
import net.coderbot.iris.rendertarget.RenderTargets;
import net.coderbot.iris.shaderpack.ComputeSource;
import net.coderbot.iris.shaderpack.ProgramSet;
import net.coderbot.iris.shaderpack.ProgramSource;
import net.coderbot.iris.shaderpack.texture.TextureStage;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public class TransformPatcher {

    private static final int MAX_CACHE_ENTRIES = 400;
    private static final Object2ObjectLinkedOpenHashMap<CacheKey, Map<PatchShaderType, String>> cache =
        new Object2ObjectLinkedOpenHashMap<>(MAX_CACHE_ENTRIES + 1, .75F);

    private static final boolean useCache = true;

    private enum CacheDomain {
        GRAPHICS("graphics"),
        COMPUTE("compute");

        private final String logLabel;

        CacheDomain(String logLabel) {
            this.logLabel = logLabel;
        }
    }

    /** Shader targets can share a GL version while requiring different rewrites. */
    private record TransformCapabilities(boolean gles, boolean spirv, int maxSourceVersion, boolean tessellation, boolean ssbo,
                                         boolean imageLoadStore, boolean emulatedClipDistance, boolean clipDistanceMask,
                                         boolean deduplicateSamplers, boolean zeroInit, boolean graphicsWrites,
                                         boolean computeAtomics) {
        static TransformCapabilities current() {
            return new TransformCapabilities(RenderSystem.isGLES(), RenderSystem.requiresSpirvShaders(),
                RenderSystem.getMaxShaderSourceVersion(), RenderSystem.supportsTesselation(),
                RenderSystem.supportsSSBO(), RenderSystem.supportsImageLoadStore(),
                RenderSystem.isClipDistanceEmulated(), RenderSystem.requiresClipDistanceMask(),
                RenderSystem.requiresSamplerAliasDedup(), RenderSystem.requiresLocalZeroInit(),
                RenderSystem.supportsGraphicsStageStorageWrites(), BackendManager.RENDER_BACKEND.supportsComputeImageAtomics());
        }
    }

    private static final class CacheKey {
        final Parameters parameters;
        final TransformCapabilities capabilities = TransformCapabilities.current();
        final Set<SamplerToStorageImageRewriter.Candidate> imageSamplers = SamplerToStorageImageRewriter.activeCandidates();
        final Map<String, ImageInformation> customImages = RwImageStoreExtractor.activeCustomImages();
        final String imageAtomics = RwImageStoreExtractor.atomicCustomImagesKey();
        final String vertex;
        final String geometry;
        final String tessControl;
        final String tessEval;
        final String fragment;
        final String compute;
        final Map<String, InternalTextureFormat> glesImageFormats;
        final boolean adaptiveShadowBoundsInstrumentation;
        final int adaptiveShadowBoundsBinding;

        public CacheKey(Parameters parameters, String vertex, String geometry, String tessControl, String tessEval,
                        String fragment, Map<String, InternalTextureFormat> glesImageFormats) {
            this.parameters = parameters;
            this.vertex = vertex;
            this.geometry = geometry;
            this.tessControl = tessControl;
            this.tessEval = tessEval;
            this.fragment = fragment;
            this.compute = null;
            this.glesImageFormats = glesImageFormats;
            this.adaptiveShadowBoundsInstrumentation = AdaptiveShadowBoundsStats.isInstrumentationEnabled();
            this.adaptiveShadowBoundsBinding = this.adaptiveShadowBoundsInstrumentation
                ? AdaptiveShadowBoundsStats.getActiveBinding() : -1;
        }

        public CacheKey(Parameters parameters, String compute) {
            this.parameters = parameters;
            this.vertex = null;
            this.geometry = null;
            this.tessControl = null;
            this.tessEval = null;
            this.fragment = null;
            this.compute = compute;
            this.glesImageFormats = Map.of();
            this.adaptiveShadowBoundsInstrumentation = AdaptiveShadowBoundsStats.isInstrumentationEnabled();
            this.adaptiveShadowBoundsBinding = this.adaptiveShadowBoundsInstrumentation
                ? AdaptiveShadowBoundsStats.getActiveBinding() : -1;
        }

        @Override
        public int hashCode() {
            final int prime = 31;
            int result = 1;
            result = prime * result + ((fragment == null) ? 0 : fragment.hashCode());
            result = prime * result + ((geometry == null) ? 0 : geometry.hashCode());
            result = prime * result + ((tessControl == null) ? 0 : tessControl.hashCode());
            result = prime * result + ((tessEval == null) ? 0 : tessEval.hashCode());
            result = prime * result + ((parameters == null) ? 0 : parameters.hashCode());
            result = prime * result + ((vertex == null) ? 0 : vertex.hashCode());
            result = prime * result + ((compute == null) ? 0 : compute.hashCode());
            result = prime * result + (adaptiveShadowBoundsInstrumentation ? 1 : 0);
            result = prime * result + adaptiveShadowBoundsBinding;
            result = prime * result + capabilities.hashCode();
            result = prime * result + imageSamplers.hashCode();
            result = prime * result + customImages.hashCode();
            result = prime * result + glesImageFormats.hashCode();
            result = prime * result + imageAtomics.hashCode();
            return result;
        }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) return true;
            if (obj == null || getClass() != obj.getClass()) return false;
            final TransformPatcher.CacheKey other = (TransformPatcher.CacheKey) obj;
            return Objects.equals(fragment, other.fragment)
                && Objects.equals(geometry, other.geometry)
                && Objects.equals(tessControl, other.tessControl)
                && Objects.equals(tessEval, other.tessEval)
                && Objects.equals(parameters, other.parameters)
                && Objects.equals(vertex, other.vertex)
                && Objects.equals(compute, other.compute)
                && adaptiveShadowBoundsInstrumentation == other.adaptiveShadowBoundsInstrumentation
                && adaptiveShadowBoundsBinding == other.adaptiveShadowBoundsBinding
                && capabilities.equals(other.capabilities)
                && imageSamplers.equals(other.imageSamplers)
                && customImages.equals(other.customImages)
                && glesImageFormats.equals(other.glesImageFormats)
                && imageAtomics.equals(other.imageAtomics);
        }
    }

    private static Map<PatchShaderType, String> transform(String vertex, String geometry, String tessControl, String tessEval, String fragment, Parameters parameters) {
        return transform(null, vertex, geometry, tessControl, tessEval, fragment, parameters, Map.of());
    }

    private static Map<PatchShaderType, String> transform(ProgramSource source, Parameters parameters) {
        if (source.getTessControlSource().isPresent() && source.getTessEvalSource().isEmpty()) {
            throw new ShaderCompileException(source.getName() + ".tcs", "Tessellation control requires an evaluation shader");
        }
        if (RenderSystem.isGLES() && source.getTessEvalSource().isPresent() && source.getTessControlSource().isEmpty()) {
            throw new ShaderCompileException(source.getName() + ".tes", "OpenGL ES requires a matching tessellation control shader");
        }
        return transform(source.getName(), source.getVertexSource().orElse(null), source.getGeometrySource().orElse(null),
            source.getTessControlSource().orElse(null), source.getTessEvalSource().orElse(null), source.getFragmentSource().orElse(null),
            parameters, glesImageFormats(source.getParent()));
    }

    private static Map<String, InternalTextureFormat> glesImageFormats(ProgramSet programs) {
        return RenderSystem.isGLES() && programs != null ? programs.getPackDirectives().getGlesImageFormats() : Map.of();
    }

    private static Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> textureMap(ProgramSource source) {
        ProgramSet programs = source.getParent();
        return programs == null ? null : programs.getPackDirectives().getTextureMap();
    }

    private static Map<PatchShaderType, String> transform(@Nullable String name, String vertex, String geometry, String tessControl, String tessEval,
                                                         String fragment, Parameters parameters, Map<String, InternalTextureFormat> glesImageFormats) {
        if (vertex == null && geometry == null && tessControl == null && tessEval == null && fragment == null) {
            return null;
        }

        final CacheKey key = new CacheKey(parameters, vertex, geometry, tessControl, tessEval, fragment, glesImageFormats);
        final boolean logCacheEvents = GLSMPerfDebug.isEnabled();
        if (useCache) {
            final Map<PatchShaderType, String> cached = getCached(key, CacheDomain.GRAPHICS, logCacheEvents);
            if (cached != null) {
                return cached;
            }
        }

        final long transformStart = logCacheEvents ? System.nanoTime() : 0L;
        final Map<PatchShaderType, String> transformed = ShaderTransformer.transform(name, vertex, geometry, tessControl, tessEval,
            fragment, parameters, glesImageFormats);
        if (!useCache) {
            return finishWithoutCache(transformed, CacheDomain.GRAPHICS, transformStart, logCacheEvents);
        }

        return cacheResult(key, transformed, CacheDomain.GRAPHICS, transformStart, logCacheEvents);
    }

    static Map<PatchShaderType, String> transformCompute(String compute, Parameters parameters) {
        if (compute == null) {
            return null;
        }

        final CacheKey key = new CacheKey(parameters, compute);
        final boolean logCacheEvents = GLSMPerfDebug.isEnabled();
        if (useCache) {
            final Map<PatchShaderType, String> cached = getCached(key, CacheDomain.COMPUTE, logCacheEvents);
            if (cached != null) {
                return cached;
            }
        }

        final long transformStart = logCacheEvents ? System.nanoTime() : 0L;
        final Map<PatchShaderType, String> transformed = ShaderTransformer.transformCompute(compute, parameters);
        if (!useCache) {
            return finishWithoutCache(transformed, CacheDomain.COMPUTE, transformStart, logCacheEvents);
        }

        return cacheResult(key, transformed, CacheDomain.COMPUTE, transformStart, logCacheEvents);
    }

    private static Map<PatchShaderType, String> getCached(CacheKey key, CacheDomain domain, boolean logCacheEvents) {
        final Map<PatchShaderType, String> cached;
        synchronized (cache) {
            cached = cache.getAndMoveToLast(key);
        }
        if (cached != null && logCacheEvents) {
            Iris.logger.info("[ShaderTransformCache] {} hit cacheSize={}", domain.logLabel, cacheSize());
        }
        return cached;
    }

    private static Map<PatchShaderType, String> cacheResult(CacheKey key, Map<PatchShaderType, String> transformed,
                                                             CacheDomain domain, long transformStart, boolean logCacheEvents) {
        final Map<PatchShaderType, String> immutable = immutableResult(transformed);
        final Map<PatchShaderType, String> result;
        final boolean reused;
        final int size;
        synchronized (cache) {
            // Another transform may have completed while this caller was parsing GLSL.
            final Map<PatchShaderType, String> existing = cache.getAndMoveToLast(key);
            if (existing != null) {
                result = existing;
                reused = true;
            } else {
                cache.putAndMoveToLast(key, immutable);
                if (cache.size() > MAX_CACHE_ENTRIES) cache.removeFirst();
                result = immutable;
                reused = false;
            }
            size = cache.size();
        }
        if (!reused && key.capabilities.spirv()
            && (key.parameters.patch != Patch.CELERITAS_TERRAIN || key.capabilities.graphicsWrites())) prewarm(result);
        if (logCacheEvents) {
            final long transformNanos = System.nanoTime() - transformStart;
            Iris.logger.info("[ShaderTransformCache] {} {} transformMs={} cacheSize={}",
                domain.logLabel, reused ? "raceReuse" : "miss", transformNanos / 1_000_000.0, size);
        }
        return result;
    }

    private static Map<PatchShaderType, String> finishWithoutCache(Map<PatchShaderType, String> transformed,
                                                                     CacheDomain domain, long transformStart, boolean logCacheEvents) {
        final Map<PatchShaderType, String> immutable = immutableResult(transformed);
        if (RenderSystem.requiresSpirvShaders()) prewarm(immutable);
        if (logCacheEvents) {
            final long transformNanos = System.nanoTime() - transformStart;
            Iris.logger.info("[ShaderTransformCache] {} uncached transformMs={}", domain.logLabel,
                transformNanos / 1_000_000.0);
        }
        return immutable;
    }

    private static void prewarm(Map<PatchShaderType, String> stages) {
        final ShaderTransformPostProcessor processor = GLSMHooks.postTransformProcessor;
        if (processor == null) return;
        // Formatting and image extraction change token offsets, so only the final source is valid here.
        Runnable compile = () -> stages.forEach((type, source) ->
            processor.onTransformed(source, ShaderType.valueOf(type.glShaderType.name())));
        if (Iris.ShaderTransformExecutor.isOnWorker()) {
            compile.run();
        } else {
            Iris.ShaderTransformExecutor.submitTracked(compile).whenComplete((unused, failure) -> {
                if (failure != null) Iris.logger.error("Failed to prewarm shader pack stages", failure);
            });
        }
    }

    private static int cacheSize() {
        synchronized (cache) {
            return cache.size();
        }
    }

    private static Map<PatchShaderType, String> immutableResult(Map<PatchShaderType, String> transformed) {
        final EnumMap<PatchShaderType, String> copy = new EnumMap<>(PatchShaderType.class);
        copy.putAll(transformed);
        return Collections.unmodifiableMap(copy);
    }

    public static Map<PatchShaderType, String> patchAttributes(String vertex, String geometry, String tessControl, String tessEval, String fragment, InputAvailability inputs) {
        return patchAttributesInstanced(vertex, geometry, tessControl, tessEval, fragment, inputs, Instancing.NONE);
    }

    public static Map<PatchShaderType, String> patchAttributes(ProgramSource source, InputAvailability inputs,
                                                               Instancing instancing, boolean clipDiscard) {
        return patchAttributes(source, inputs, instancing, clipDiscard, AttributeParameters.LineMode.NONE);
    }

    private static Map<PatchShaderType, String> patchAttributes(ProgramSource source, InputAvailability inputs,
                                                                Instancing instancing, boolean clipDiscard, AttributeParameters.LineMode mode) {
        return transform(source, new AttributeParameters(Patch.ATTRIBUTES, source.getGeometrySource().isPresent(),
            source.getTessControlSource().isPresent(), source.getTessEvalSource().isPresent(), inputs,
            instancing, clipDiscard, mode, textureMap(source)));
    }

    /**
     * Transforms the vertex stage to read a per-instance attribute layout while leaving the other
     * stages alone. The layout is a cache key component, so each {@link Instancing} kind keeps its
     * own transformed source.
     */
    public static Map<PatchShaderType, String> patchAttributesInstanced(String vertex, String geometry, String tessControl, String tessEval, String fragment, InputAvailability inputs, Instancing instancing) {
        return patchAttributesInstanced(vertex, geometry, tessControl, tessEval, fragment, inputs, instancing, false);
    }

    public static Map<PatchShaderType, String> patchAttributesInstanced(String vertex, String geometry, String tessControl, String tessEval, String fragment, InputAvailability inputs, Instancing instancing, boolean clipDiscard) {
        return transform(vertex, geometry, tessControl, tessEval, fragment, new AttributeParameters(Patch.ATTRIBUTES,
            geometry != null, tessControl != null, tessEval != null, inputs, instancing, clipDiscard, AttributeParameters.LineMode.NONE));
    }

    public static Map<PatchShaderType, String> patchLine(ProgramSource source, InputAvailability inputs,
                                                        boolean clipDiscard, AttributeParameters.LineMode mode) {
        return patchAttributes(source, inputs, Instancing.NONE, clipDiscard, mode);
    }

    public static Map<PatchShaderType, String> patchAttributes(String vertex, String geometry, String fragment, InputAvailability inputs) {
        return patchAttributes(vertex, geometry, null, null, fragment, inputs);
    }

    public static Map<PatchShaderType, String> patchCeleritasTerrain(String vertex, String geometry, String fragment) {
        return patchCeleritasTerrain(vertex, geometry, fragment, true);
    }

    public static Map<PatchShaderType, String> patchCeleritasTerrain(String vertex, String geometry, String fragment, boolean chunkFade) {
        return transform(vertex, geometry, null, null, fragment, new CeleritasTerrainParameters(Patch.CELERITAS_TERRAIN, chunkFade));
    }

    public static Map<PatchShaderType, String> patchCeleritasTerrain(ProgramSource source, boolean chunkFade) {
        return transform(source, new CeleritasTerrainParameters(Patch.CELERITAS_TERRAIN, chunkFade, textureMap(source)));
    }

    /** Keep cached transforms independent of the layout selected by each world pipeline. */
    public static Map<PatchShaderType, String> prepareTerrainReplay(Map<PatchShaderType, String> transformed, @Nullable TerrainRenderPass layout) {
        var stages = new EnumMap<PatchShaderType, String>(PatchShaderType.class);
        stages.putAll(transformed);
        if (layout != null) {
            stages.computeIfPresent(PatchShaderType.VERTEX, (stage, source) -> ShaderTransformer.useTerrainVertexPulling(source, layout));
        }
        ShaderTransformer.extractRwImageStores(stages, Patch.CELERITAS_TERRAIN, RwImageStoreExtractor::supportsAtomics);
        if (RenderSystem.requiresSpirvShaders()) prewarm(stages);
        return stages;
    }

    public static Map<PatchShaderType, String> patchComposite(String vertex, String geometry, String fragment) {
        return patchComposite(vertex, geometry, null, null, fragment, TextureStage.COMPOSITE_AND_FINAL, null);
    }

    public static Map<PatchShaderType, String> patchComposite(String vertex, String geometry, String tessControl, String tessEval, String fragment, TextureStage stage, Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> textureMap) {
        return transform(vertex, geometry, tessControl, tessEval, fragment, new TextureStageParameters(Patch.COMPOSITE, stage, textureMap));
    }

    public static Map<PatchShaderType, String> patchComposite(ProgramSource source, TextureStage stage,
                                                               Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> textureMap) {
        return transform(source, new TextureStageParameters(Patch.COMPOSITE, stage, textureMap));
    }


    public static Map<PatchShaderType, String> patchDHTerrain(
        String name, String vertex, String tessControl, String tessEval, String geometry, String fragment,
        Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> textureMap) {
        return transform(name, vertex, geometry, tessControl, tessEval, fragment,
            new DHParameters(Patch.DH_TERRAIN, textureMap), Map.of());
    }

    public static Map<PatchShaderType, String> patchDHTerrain(ProgramSource source,
                                                               Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> textureMap) {
        return transform(source, new DHParameters(Patch.DH_TERRAIN, textureMap));
    }


    public static Map<PatchShaderType, String> patchDHGeneric(
        String name, String vertex, String tessControl, String tessEval, String geometry, String fragment,
        Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> textureMap) {
        return transform(name, vertex, geometry, tessControl, tessEval, fragment,
            new DHParameters(Patch.DH_GENERIC, textureMap), Map.of());
    }

    public static Map<PatchShaderType, String> patchDHGeneric(ProgramSource source,
                                                                Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> textureMap) {
        return transform(source, new DHParameters(Patch.DH_GENERIC, textureMap));
    }

    public static Map<PatchShaderType, String> patchComposite(String vertex, String geometry, String fragment, TextureStage stage, Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> textureMap) {
        return patchComposite(vertex, geometry, null, null, fragment, stage, textureMap);
    }

    public static String patchCompute(String name, String compute, TextureStage stage, Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> textureMap) {
        return patchCompute(name, compute, stage, textureMap, Map.of());
    }

    public static String patchCompute(ComputeSource source, TextureStage stage,
                                      Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> textureMap,
                                      RenderTargets renderTargets) {
        String code = source.getSource().orElse(null);
        if (RenderSystem.isGLES() && source.getParent() != null) {
            return patchCompute(source.getName(), code, stage, textureMap, glesImageFormats(source.getParent()));
        }
        if (!RenderSystem.requiresSpirvShaders() && !RenderSystem.isGLES()) {
            return patchCompute(source.getName(), code, stage, textureMap);
        }
        var formats = new HashMap<String, InternalTextureFormat>();
        if (renderTargets != null) {
            for (int i = 0; i < renderTargets.getRenderTargetCount(); i++) {
                formats.put("colorimg" + i, renderTargets.getColorFormat(i));
            }
        }
        var programs = source.getParent();
        if (programs != null) {
            var shadows = programs.getPackDirectives().getShadowDirectives().getColorSamplingSettings();
            int count = programs.shadowColorBufferCount();
            for (int i = 0; i < count; i++) formats.put("shadowcolorimg" + i, shadows.get(i).getFormat());
        }
        var images = programs == null ? RwImageStoreExtractor.activeCustomImages() : programs.getPack().getCustomImages();
        for (ImageInformation image : images.values()) formats.put(image.name(), image.internalTextureFormat());
        return patchCompute(source.getName(), code, stage, textureMap, formats);
    }

    public static String patchCompute(String name, String compute, TextureStage stage,
                                      Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> textureMap,
                                      RenderTargets renderTargets) {
        return patchCompute(new ComputeSource(name, compute, null), stage, textureMap, renderTargets);
    }

    static String patchCompute(String name, String compute, TextureStage stage,
                               Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> textureMap,
                               Map<String, InternalTextureFormat> colorImageFormats) {
        try {
            Map<PatchShaderType, String> result = transformCompute(compute, new ComputeParameters(Patch.COMPUTE, stage, textureMap, colorImageFormats));
            return result != null ? result.get(PatchShaderType.COMPUTE) : null;
        } catch (RuntimeException e) {
            throw ShaderCompileException.wrap(PatchShaderType.COMPUTE.glShaderType.fileName(name), e);
        }
    }

    public static void clearCache() {
        final int cachedEntries;
        synchronized (cache) {
            cachedEntries = cache.size();
            cache.clear();
        }
        if (GLSMPerfDebug.isEnabled()) {
            Iris.logger.info("[ShaderTransformCache] cleared entries={}", cachedEntries);
        }
        ShaderTransformer.clearSessionState();
    }
}

package net.coderbot.iris.celeritas;

import com.google.common.primitives.Ints;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import dhj.embeddedt.embeddium.api.shader.ShaderProviderHolder;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.parameters.AlphaCutoffParameter;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import lombok.Getter;
import lombok.experimental.Accessors;
import net.coderbot.iris.celeritas.IrisCeleritasChunkProgramOverrides.TerrainPrograms;
import net.coderbot.iris.celeritas.vertices.TerrainVertexFormatRequirements;
import net.coderbot.iris.gl.blending.AlphaTest;
import net.coderbot.iris.gl.blending.AlphaTestFunction;
import net.coderbot.iris.gl.blending.AlphaTestOverride;
import net.coderbot.iris.gl.blending.BlendModeOverride;
import net.coderbot.iris.gl.blending.BufferBlendOverride;
import net.coderbot.iris.gl.framebuffer.GlFramebuffer;
import net.coderbot.iris.gl.program.LinkedUniforms;
import net.coderbot.iris.gl.program.ProgramImages;
import net.coderbot.iris.gl.program.ProgramSamplers;
import net.coderbot.iris.gl.program.ProgramUniforms;
import net.coderbot.iris.gl.shader.ShaderCompileException;
import net.coderbot.iris.gl.shader.ShaderType;
import net.coderbot.iris.gl.state.FogMode;
import net.coderbot.iris.pipeline.PatchedShaderPrinter;
import net.coderbot.iris.pipeline.transform.PatchShaderType;
import net.coderbot.iris.pipeline.transform.TransformPatcher;
import net.coderbot.iris.shaderpack.ProgramDirectives;
import net.coderbot.iris.shaderpack.ProgramFallbackResolver;
import net.coderbot.iris.shaderpack.ProgramSource;
import net.coderbot.iris.shaderpack.loading.ProgramId;
import net.coderbot.iris.uniforms.CommonUniforms;
import net.coderbot.iris.uniforms.builtin.BuiltinReplacementUniforms;
import net.coderbot.iris.uniforms.custom.CustomUniforms;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

public class CeleritasTerrainPipeline {
    private final EnumMap<IrisTerrainPass, PassInfo> passInfoMap = new EnumMap<>(IrisTerrainPass.class);

    @Getter
    private final CustomUniforms customUniforms;

    @Getter
    private final TerrainVertexFormatRequirements vertexFormatRequirements;

    @Nullable
    @Getter
    private final TerrainRenderPass replayLayout;

    private final Function<LinkedUniforms, ProgramSamplers> createTerrainSamplers;
    private final Function<LinkedUniforms, ProgramSamplers> createShadowSamplers;

    private final Function<LinkedUniforms, ProgramImages> createTerrainImages;
    private final Function<LinkedUniforms, ProgramImages> createShadowImages;
    private final boolean writeStainedGlassDepth;
    @Nullable
    private TerrainPrograms preparedGbuffers;

    @Getter
    @Accessors(fluent = true)
    public static final class PassInfo {
        private final IrisTerrainPass pass;
        private final String sourceName;
        private final EnumMap<PatchShaderType, Optional<String>> sources = new EnumMap<>(PatchShaderType.class);
        private GlFramebuffer framebuffer;
        private AlphaTestOverride alphaTestOverride;
        private BlendModeOverride blendModeOverride;
        private List<BufferBlendOverride> bufferBlendOverrides;
        private float alphaReference;

        private PassInfo(IrisTerrainPass pass, String sourceName) {
            this.pass = pass;
            this.sourceName = sourceName;
            for (PatchShaderType type : PatchShaderType.VALUES) {
                sources.put(type, Optional.empty());
            }
        }

        private void setSource(PatchShaderType type, @Nullable String source) {
            sources.put(type, Optional.ofNullable(source));
        }

        private String fragmentForPass(@Nullable String fragment) {
            try {
                return SolidPassAlphaDiscardTransformer.forPass(pass, sourceName, alphaTestOverride, fragment);
            } catch (RuntimeException e) {
                throw ShaderCompileException.wrap(ShaderType.FRAGMENT.fileName(sourceName), e);
            }
        }
    }

    public CeleritasTerrainPipeline(
            Function<LinkedUniforms, ProgramSamplers> createTerrainSamplers,
            Function<LinkedUniforms, ProgramSamplers> createShadowSamplers,
            Function<LinkedUniforms, ProgramImages> createTerrainImages,
            Function<LinkedUniforms, ProgramImages> createShadowImages,
            CustomUniforms customUniforms,
            ProgramFallbackResolver resolver,
            Map<ProgramSource, CompletableFuture<Map<PatchShaderType, String>>> transforms,
            Function<IrisTerrainPass, GlFramebuffer> framebuffers
    ) {
        this.customUniforms = customUniforms;
        this.createTerrainSamplers = createTerrainSamplers;
        this.createShadowSamplers = createShadowSamplers;
        this.createTerrainImages = createTerrainImages;
        this.createShadowImages = createShadowImages;
        this.writeStainedGlassDepth = resolver.resolve(ProgramId.Water)
                .filter(source -> ProgramId.Water.getSourceName().equals(source.getName()))
                .flatMap(source -> source.getDirectives().getBlendModeOverride())
                .orElse(null) == BlendModeOverride.OFF;

        for (IrisTerrainPass pass : IrisTerrainPass.VALUES) {
            Optional<ProgramSource> source = resolver.resolve(pass.program());
            PassInfo info = new PassInfo(pass, source.map(ProgramSource::getName).orElse(pass.getName()));
            passInfoMap.put(pass, info);
            info.framebuffer = framebuffers.apply(pass);
            Optional<ProgramDirectives> directives = source.map(ProgramSource::getDirectives);
            info.blendModeOverride = directives.flatMap(ProgramDirectives::getBlendModeOverride)
                    .orElse(pass.isShadow() ? BlendModeOverride.OFF : pass.program().getBlendModeOverride());
            info.bufferBlendOverrides = directives.map(CeleritasTerrainPipeline::resolveBufferBlendOverrides)
                    .orElseGet(Collections::emptyList);
            Optional<AlphaTestOverride> alpha = directives.flatMap(ProgramDirectives::getAlphaTestOverride);
            info.alphaTestOverride = resolveAlphaTestOverride(alpha, pass, info.sourceName);
            info.alphaReference = info.alphaTestOverride.getReference();
        }

        var transformed = new LinkedHashMap<String, Map<PatchShaderType, String>>();
        transforms.forEach((source, future) -> {
            try {
                transformed.put(source.getName(), future.join());
            } catch (RuntimeException e) {
                throw ShaderCompileException.wrap(source.getName(), e);
            }
        });
        // Include inputs used only by imageStore before splitting the raster and compute stages.
        vertexFormatRequirements = TerrainVertexFormatRequirements.analyze(transformed.values().stream()
                .map(stages -> stages.get(PatchShaderType.VERTEX)).toList());
        replayLayout = ShaderProviderHolder.getProvider() instanceof IrisCeleritasShaderProvider provider
                && !RenderSystem.supportsGraphicsStageStorageWrites() ? provider.terrainWarmupPass(this) : null;
        transformed.forEach(this::processShaders);
    }

    private static List<BufferBlendOverride> resolveBufferBlendOverrides(ProgramDirectives directives) {
        if (directives.getBufferBlendOverrides().isEmpty()) {
            return Collections.emptyList();
        }

        final List<BufferBlendOverride> overrides = new ObjectArrayList<>();
        directives.getBufferBlendOverrides().forEach(information -> {
            final int index = Ints.indexOf(directives.getDrawBuffers(), information.getIndex());
            if (index >= 0) {
                overrides.add(new BufferBlendOverride(index, information.getBlendMode()));
            }
        });
        return overrides;
    }

    private void processShaders(String sourceName, Map<PatchShaderType, String> transformed) {
        try {
            var result = RenderSystem.supportsGraphicsStageStorageWrites() ? transformed
                    : TransformPatcher.prepareTerrainReplay(transformed, replayLayout);
            final String vertexSource = result.get(PatchShaderType.VERTEX);
            final String geometrySource = result.get(PatchShaderType.GEOMETRY);
            final String controlSource = result.get(PatchShaderType.TESS_CONTROL);
            final String evaluationSource = result.get(PatchShaderType.TESS_EVAL);
            final String fragmentSource = result.get(PatchShaderType.FRAGMENT);
            for (PassInfo target : passInfoMap.values()) {
                if (!sourceName.equals(target.sourceName)) continue;
                final String targetFragment = target.fragmentForPass(fragmentSource);
                result.forEach(target::setSource);
                target.setSource(PatchShaderType.FRAGMENT, targetFragment);
                if (targetFragment != null && !targetFragment.equals(fragmentSource)) {
                    PatchedShaderPrinter.debugPatchedShaders(sourceName + "_celeritas_" + target.pass().name().toLowerCase(Locale.ROOT),
                        null, null, targetFragment);
                }
            }
            PatchedShaderPrinter.debugPatchedShaders(sourceName + "_celeritas",
                vertexSource, geometrySource, controlSource, evaluationSource, fragmentSource);
        } catch (RuntimeException e) {
            throw ShaderCompileException.wrap(sourceName, e);
        }
    }

    public PassInfo getPassInfo(IrisTerrainPass pass) {
        return passInfoMap.get(pass);
    }

    /** A translucent g-buffer with blending disabled needs the nearest glass depth for compositing. */
    public boolean shouldWriteStainedGlassDepth() {
        return this.writeStainedGlassDepth;
    }

    public ProgramUniforms.Builder initUniforms(int programId) {
        final ProgramUniforms.Builder uniforms = ProgramUniforms.builder("<celeritas shaders>", programId);
        CommonUniforms.addDynamicUniforms(uniforms, FogMode.PER_VERTEX);
        BuiltinReplacementUniforms.addBuiltinReplacementUniforms(uniforms);
        return uniforms;
    }

    /** Terrain vertex inputs can keep a sampler active even when the world variant optimized it out. */
    public void prepareGbuffers() {
        if (ShaderProviderHolder.getProvider() instanceof IrisCeleritasShaderProvider provider) {
            var layout = provider.terrainWarmupPass(this);
            preparedGbuffers = new TerrainPrograms(layout, provider.getOverrides().createShaders(this, layout));
        }
    }

    @Nullable
    TerrainPrograms takePreparedGbuffers() {
        var prepared = preparedGbuffers;
        preparedGbuffers = null;
        return prepared;
    }

    public void discardPreparedGbuffers() {
        var prepared = takePreparedGbuffers();
        if (prepared != null) prepared.discard();
    }

    public void attachShadowFramebuffers(Function<IrisTerrainPass, GlFramebuffer> framebuffers) {
        for (IrisTerrainPass pass : IrisTerrainPass.VALUES) {
            if (pass.isShadow()) getPassInfo(pass).framebuffer = framebuffers.apply(pass);
        }
    }

    public boolean hasShadowPass() {
        return getPassInfo(IrisTerrainPass.SHADOW).framebuffer != null;
    }

    public ProgramSamplers initTerrainSamplers(LinkedUniforms linked) {
        return createTerrainSamplers.apply(linked);
    }

    public ProgramSamplers initShadowSamplers(LinkedUniforms linked) {
        return createShadowSamplers.apply(linked);
    }

    public ProgramImages initTerrainImages(LinkedUniforms linked) {
        return createTerrainImages.apply(linked);
    }

    public ProgramImages initShadowImages(LinkedUniforms linked) {
        return createShadowImages.apply(linked);
    }

    static AlphaTestOverride resolveAlphaTestOverride(Optional<AlphaTestOverride> shaderPackOverride,
                                                      IrisTerrainPass pass, String sourceName) {
        if (pass.usesOpaqueAlpha(sourceName)) {
            return AlphaTestOverride.OFF;
        }
        return shaderPackOverride.orElseGet(() -> switch (pass) {
            case GBUFFER_CUTOUT, SHADOW_CUTOUT -> new AlphaTestOverride(
                    new AlphaTest(AlphaTestFunction.GREATER, AlphaCutoffParameter.HALF.cutoff()));
            default -> pass.program().getDefaultAlphaTestOverride();
        });
    }
}

package net.coderbot.iris.celeritas;

import com.google.common.primitives.Ints;
import dhj.embeddedt.embeddium.api.shader.ShaderProvider;
import dhj.embeddedt.embeddium.api.shader.ShaderProviderHolder;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.parameters.AlphaCutoffParameter;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.experimental.Accessors;
import net.coderbot.iris.celeritas.vertices.TerrainVertexFormatRequirements;
import net.coderbot.iris.gl.blending.AlphaTest;
import net.coderbot.iris.gl.blending.AlphaTestFunction;
import net.coderbot.iris.gl.blending.AlphaTestOverride;
import net.coderbot.iris.gl.blending.BlendModeOverride;
import net.coderbot.iris.gl.blending.BufferBlendOverride;
import net.coderbot.iris.gl.framebuffer.GlFramebuffer;
import net.coderbot.iris.gl.program.ProgramImages;
import net.coderbot.iris.gl.program.ProgramSamplers;
import net.coderbot.iris.gl.program.ProgramUniforms;
import net.coderbot.iris.gl.shader.ShaderCompileException;
import net.coderbot.iris.gl.shader.ShaderType;
import net.coderbot.iris.gl.state.FogMode;
import net.coderbot.iris.pipeline.PatchedShaderPrinter;
import net.coderbot.iris.pipeline.transform.PatchShaderType;
import net.coderbot.iris.rendertarget.RenderTargets;
import net.coderbot.iris.shaderpack.ProgramDirectives;
import net.coderbot.iris.shaderpack.ProgramSource;
import net.coderbot.iris.shaderpack.loading.ProgramId;
import net.coderbot.iris.uniforms.CommonUniforms;
import net.coderbot.iris.uniforms.builtin.BuiltinReplacementUniforms;
import net.coderbot.iris.uniforms.custom.CustomUniforms;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.IntFunction;

public class CeleritasTerrainPipeline {
    private static final int[] DEFAULT_DRAW_BUFFERS = {0};
    private static final int[] SHADOW_DRAW_BUFFERS = {0, 1};

    private final EnumMap<IrisTerrainPass, PassInfo> passInfoMap = new EnumMap<>(IrisTerrainPass.class);

    @Getter
    private final CustomUniforms customUniforms;

    @Getter
    private final TerrainVertexFormatRequirements vertexFormatRequirements;

    private final IntFunction<ProgramSamplers> createTerrainSamplers;
    private final IntFunction<ProgramSamplers> createShadowSamplers;

    private final IntFunction<ProgramImages> createTerrainImages;
    private final IntFunction<ProgramImages> createShadowImages;
    private final boolean writeStainedGlassDepth;

    @Getter
    @Accessors(fluent = true)
    public static final class PassInfo {
        private final IrisTerrainPass pass;
        private final String sourceName;
        @Getter(AccessLevel.NONE)
        private final int[] colorTargets;
        private final EnumMap<PatchShaderType, Optional<String>> sources = new EnumMap<>(PatchShaderType.class);
        private GlFramebuffer framebuffer;
        private AlphaTestOverride alphaTestOverride;
        private BlendModeOverride blendModeOverride;
        private List<BufferBlendOverride> bufferBlendOverrides;
        private float alphaReference;

        private PassInfo(IrisTerrainPass pass, String sourceName, int[] drawBuffers) {
            this.pass = pass;
            this.sourceName = sourceName;
            this.colorTargets = drawBuffers.clone();
            for (PatchShaderType type : PatchShaderType.VALUES) {
                sources.put(type, Optional.empty());
            }
        }

        public int colorAttachmentCount() {
            return colorTargets.length;
        }

        /** RenderTargets attaches colortexN textures to consecutive slots in draw buffer order. */
        public int colorTargetIndex(int slot) {
            return colorTargets[slot];
        }

        private void setSource(PatchShaderType type, @Nullable String source) {
            sources.put(type, Optional.ofNullable(source));
        }

        private String fragmentForPass(@Nullable String fragment) {
            try {
                return SolidPassAlphaDiscardTransformer.forPass(pass, fragment);
            } catch (RuntimeException e) {
                throw ShaderCompileException.wrap(ShaderType.FRAGMENT.fileName(sourceName), e);
            }
        }
    }

    public CeleritasTerrainPipeline(
            IntFunction<ProgramSamplers> createTerrainSamplers,
            IntFunction<ProgramSamplers> createShadowSamplers,
            IntFunction<ProgramImages> createTerrainImages,
            IntFunction<ProgramImages> createShadowImages,
            CustomUniforms customUniforms,
            Optional<ProgramSource> terrainSource,
            Optional<ProgramSource> translucentSource,
            Optional<ProgramSource> shadowSource,
            Optional<ProgramSource> shadowTranslucentSource,
            CompletableFuture<Map<PatchShaderType, String>> terrainFuture,
            CompletableFuture<Map<PatchShaderType, String>> translucentFuture,
            CompletableFuture<Map<PatchShaderType, String>> shadowFuture,
            CompletableFuture<Map<PatchShaderType, String>> shadowTranslucentFuture,
            RenderTargets renderTargets,
            IntSet flippedAfterPrepare,
            IntSet flippedAfterTranslucent,
            @Nullable GlFramebuffer shadowFramebuffer
    ) {
        this.customUniforms = customUniforms;
        this.createTerrainSamplers = createTerrainSamplers;
        this.createShadowSamplers = createShadowSamplers;
        this.createTerrainImages = createTerrainImages;
        this.createShadowImages = createShadowImages;
        this.writeStainedGlassDepth = translucentSource
                .filter(source -> ProgramId.Water.getSourceName().equals(source.getName()))
                .flatMap(source -> source.getDirectives().getBlendModeOverride())
                .orElse(null) == BlendModeOverride.OFF;

        final EnumMap<IrisTerrainPass, Optional<ProgramSource>> gbufferProgramSource = new EnumMap<>(IrisTerrainPass.class);
        gbufferProgramSource.put(IrisTerrainPass.GBUFFER_SOLID, terrainSource);
        gbufferProgramSource.put(IrisTerrainPass.GBUFFER_CUTOUT, terrainSource);
        gbufferProgramSource.put(IrisTerrainPass.GBUFFER_TRANSLUCENT, translucentSource.isPresent() ? translucentSource : terrainSource);
        gbufferProgramSource.put(IrisTerrainPass.SHADOW, shadowSource);
        gbufferProgramSource.put(IrisTerrainPass.SHADOW_CUTOUT, shadowSource);
        gbufferProgramSource.put(IrisTerrainPass.SHADOW_TRANSLUCENT, shadowTranslucentSource.isPresent() ? shadowTranslucentSource : shadowSource);

        for (IrisTerrainPass pass : IrisTerrainPass.VALUES) {
            Optional<ProgramSource> source = gbufferProgramSource.get(pass);
            final Optional<ProgramDirectives> directives = source.map(ProgramSource::getDirectives);
            final int[] drawBuffers = pass.isShadow() ? SHADOW_DRAW_BUFFERS
                    : directives.map(ProgramDirectives::getDrawBuffers).orElse(DEFAULT_DRAW_BUFFERS);
            PassInfo passInfo = new PassInfo(pass, source.map(ProgramSource::getName).orElse(pass.getName()), drawBuffers);
            passInfoMap.put(pass, passInfo);

            passInfo.bufferBlendOverrides = Collections.emptyList();

            if (pass.isShadow()) {
                passInfo.framebuffer = shadowFramebuffer;
                passInfo.blendModeOverride = directives.flatMap(ProgramDirectives::getBlendModeOverride).orElse(BlendModeOverride.OFF);
                if (directives.isPresent()) {
                    passInfo.bufferBlendOverrides = resolveBufferBlendOverrides(directives.get(), SHADOW_DRAW_BUFFERS);
                }
            } else {
                final ProgramId programId = pass == IrisTerrainPass.GBUFFER_TRANSLUCENT ? ProgramId.Water : ProgramId.Terrain;
                passInfo.blendModeOverride = programId.getBlendModeOverride();

                if (renderTargets != null) {
                    final IntSet flipped = pass == IrisTerrainPass.GBUFFER_TRANSLUCENT ? flippedAfterTranslucent : flippedAfterPrepare;
                    passInfo.framebuffer = renderTargets.createGbufferFramebuffer(flipped, drawBuffers);
                    if (directives.isPresent()) {
                        final ProgramDirectives programDirectives = directives.get();
                        passInfo.blendModeOverride = programDirectives.getBlendModeOverride().orElse(passInfo.blendModeOverride);
                        passInfo.bufferBlendOverrides = resolveBufferBlendOverrides(programDirectives, drawBuffers);
                    }
                }
            }

            passInfo.alphaTestOverride = resolveAlphaTestOverride(directives.flatMap(ProgramDirectives::getAlphaTestOverride), pass);
            passInfo.alphaReference = passInfo.alphaTestOverride.getReference();
        }

        List<String> transformedVertexSources = new ObjectArrayList<>();
        processShaderFuture(terrainFuture, terrainSource, transformedVertexSources, passInfoMap.get(IrisTerrainPass.GBUFFER_SOLID), passInfoMap.get(IrisTerrainPass.GBUFFER_CUTOUT));
        processShaderFuture(translucentFuture, translucentSource, transformedVertexSources, passInfoMap.get(IrisTerrainPass.GBUFFER_TRANSLUCENT));
        processShaderFuture(shadowFuture, shadowSource, transformedVertexSources, passInfoMap.get(IrisTerrainPass.SHADOW), passInfoMap.get(IrisTerrainPass.SHADOW_CUTOUT));
        processShaderFuture(shadowTranslucentFuture, shadowTranslucentSource.isPresent() ? shadowTranslucentSource : shadowSource, transformedVertexSources, passInfoMap.get(IrisTerrainPass.SHADOW_TRANSLUCENT));
        this.vertexFormatRequirements = passInfoMap.values().stream()
                .anyMatch(info -> info.sources.get(PatchShaderType.COMPUTE).isPresent())
                ? TerrainVertexFormatRequirements.all()
                : TerrainVertexFormatRequirements.analyze(transformedVertexSources);
        updateVertexFormatRequirements(this.vertexFormatRequirements);
    }

    private static List<BufferBlendOverride> resolveBufferBlendOverrides(ProgramDirectives directives, int[] drawBuffers) {
        if (directives.getBufferBlendOverrides().isEmpty()) {
            return Collections.emptyList();
        }

        final List<BufferBlendOverride> overrides = new ObjectArrayList<>();
        directives.getBufferBlendOverrides().forEach(information -> {
            final int index = Ints.indexOf(drawBuffers, information.getIndex());
            if (index >= 0) {
                overrides.add(new BufferBlendOverride(index, information.getBlendMode()));
            }
        });
        return overrides;
    }

    private void processShaderFuture(@Nullable CompletableFuture<Map<PatchShaderType, String>> future, Optional<ProgramSource> source,
                                     List<String> transformedVertexSources, PassInfo... targets) {
        if (future == null || source.isEmpty()) {
            return;
        }
        final String sourceName = source.get().getName();
        try {
            final Map<PatchShaderType, String> result = future.join();
            final String vertexSource = result.get(PatchShaderType.VERTEX);
            final String geometrySource = result.get(PatchShaderType.GEOMETRY);
            final String fragmentSource = result.get(PatchShaderType.FRAGMENT);
            transformedVertexSources.add(vertexSource == null ? "" : vertexSource);
            for (PassInfo target : targets) {
                final String targetFragment = target.fragmentForPass(fragmentSource);
                target.setSource(PatchShaderType.VERTEX, vertexSource);
                target.setSource(PatchShaderType.GEOMETRY, geometrySource);
                target.setSource(PatchShaderType.FRAGMENT, targetFragment);
                target.setSource(PatchShaderType.COMPUTE, result.get(PatchShaderType.COMPUTE));
                if (targetFragment != null && !targetFragment.equals(fragmentSource)) {
                    PatchedShaderPrinter.debugPatchedShaders(sourceName + "_celeritas_" + target.pass().name().toLowerCase(Locale.ROOT),
                        null, null, targetFragment);
                }
            }
            PatchedShaderPrinter.debugPatchedShaders(sourceName + "_celeritas",
                vertexSource, geometrySource, fragmentSource);
        } catch (RuntimeException e) {
            throw ShaderCompileException.wrap(sourceName, e);
        }
    }

    private static void updateVertexFormatRequirements(TerrainVertexFormatRequirements requirements) {
        ShaderProvider provider = ShaderProviderHolder.getProvider();
        if (provider instanceof IrisCeleritasShaderProvider celeritasProvider) {
            celeritasProvider.setVertexFormatRequirements(requirements);
        }
    }

    public Optional<String> getShadowVoxelizationComputeSource() {
        final PassInfo shadow = passInfoMap.get(IrisTerrainPass.SHADOW);
        return shadow.sources.get(PatchShaderType.COMPUTE);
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
        customUniforms.assignTo(uniforms);

        BuiltinReplacementUniforms.addBuiltinReplacementUniforms(uniforms);
        return uniforms;
    }

    public boolean hasShadowPass() {
        return createShadowSamplers != null;
    }

    public ProgramSamplers initTerrainSamplers(int programId) {
        return createTerrainSamplers.apply(programId);
    }

    public ProgramSamplers initShadowSamplers(int programId) {
        return createShadowSamplers.apply(programId);
    }

    public ProgramImages initTerrainImages(int programId) {
        return createTerrainImages.apply(programId);
    }

    public ProgramImages initShadowImages(int programId) {
        return createShadowImages.apply(programId);
    }

    static AlphaTestOverride resolveAlphaTestOverride(Optional<AlphaTestOverride> shaderPackOverride, IrisTerrainPass pass) {
        if (pass.usesOpaqueAlpha()) {
            return AlphaTestOverride.OFF;
        }
        return shaderPackOverride.orElseGet(() -> switch (pass) {
            case GBUFFER_CUTOUT, SHADOW_CUTOUT -> new AlphaTestOverride(
                    new AlphaTest(AlphaTestFunction.GREATER, AlphaCutoffParameter.HALF.cutoff()));
            case GBUFFER_TRANSLUCENT, SHADOW_TRANSLUCENT -> new AlphaTestOverride(new AlphaTest(AlphaTestFunction.GREATER, 0.0001f));
            default -> AlphaTestOverride.OFF;
        });
    }
}

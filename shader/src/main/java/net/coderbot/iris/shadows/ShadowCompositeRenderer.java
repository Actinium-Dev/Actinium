package net.coderbot.iris.shadows;

import net.coderbot.iris.debug.ShaderRenderCaptures;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureScope;

import com.google.common.collect.ImmutableList;
import com.gtnewhorizon.gtnhlib.util.FastutilIterators;
import com.gtnewhorizon.gtnhlib.util.ReadOnlyIntSets;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import it.unimi.dsi.fastutil.ints.Int2BooleanMap;
import it.unimi.dsi.fastutil.ints.IntLinkedOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import net.coderbot.iris.debug.IrisGlDebug;
import net.coderbot.iris.features.FeatureFlags;
import net.coderbot.iris.gl.blending.BlendModeOverride;
import net.coderbot.iris.gl.buffer.ShaderStorageBufferHolder;
import net.coderbot.iris.gl.framebuffer.GlFramebuffer;
import net.coderbot.iris.gl.framebuffer.ViewportData;
import net.coderbot.iris.gl.image.GlImage;
import net.coderbot.iris.gl.program.ComputeProgram;
import net.coderbot.iris.gl.program.Program;
import net.coderbot.iris.gl.program.ProgramBuilder;
import net.coderbot.iris.gl.program.ProgramSamplers;
import net.coderbot.iris.gl.program.ProgramUniforms;
import net.coderbot.iris.gl.state.FogMode;
import net.coderbot.iris.gl.texture.TextureAccess;
import net.coderbot.iris.pipeline.PatchedShaderPrinter;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.coderbot.iris.pipeline.transform.PatchShaderType;
import net.coderbot.iris.pipeline.transform.RwImageStoreExtractor;
import net.coderbot.iris.pipeline.transform.TransformPatcher;
import net.coderbot.iris.postprocess.FullScreenQuadRenderer;
import net.coderbot.iris.postprocess.FullscreenBlend;
import net.coderbot.iris.postprocess.FullscreenReplay;
import net.coderbot.iris.postprocess.PassPrograms;
import net.coderbot.iris.rendertarget.RenderTargets;
import net.coderbot.iris.samplers.IrisImages;
import net.coderbot.iris.samplers.IrisSamplers;
import net.coderbot.iris.shaderpack.ComputeSource;
import net.coderbot.iris.shaderpack.PackDirectives;
import net.coderbot.iris.shaderpack.ProgramDirectives;
import net.coderbot.iris.shaderpack.ProgramSource;
import net.coderbot.iris.shaderpack.texture.TextureStage;
import net.coderbot.iris.uniforms.CommonUniforms;
import net.coderbot.iris.uniforms.FrameUpdateNotifier;
import net.coderbot.iris.uniforms.custom.CustomUniforms;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

public class ShadowCompositeRenderer {

    private final ShadowRenderTargets renderTargets;
    private final RenderTargets mainRenderTargets;
    private final Supplier<IntSet> mainFlipped;

    private final ImmutableList<Pass> passes;
    private final TextureAccess noiseTexture;
    private final FrameUpdateNotifier updateNotifier;
    private final Object2ObjectMap<String, TextureAccess> customTextureIds;
    private final IntSet flippedAtLeastOnceFinal;
    private final CustomUniforms customUniforms;
    private final PassPrograms ownedPrograms;
    private final Object2ObjectMap<String, TextureAccess> irisCustomTextures;
    private final WorldRenderingPipeline pipeline;
    private final Set<GlImage> irisCustomImages;
    @Nullable
    private final ShaderStorageBufferHolder ssboHolder;

    public ShadowCompositeRenderer(WorldRenderingPipeline pipeline, PackDirectives packDirectives, ProgramSource[] sources, ComputeSource[][] computes,
            ShadowRenderTargets renderTargets, RenderTargets mainRenderTargets, Supplier<IntSet> mainFlipped,
            @Nullable ShaderStorageBufferHolder ssboHolder, TextureAccess noiseTexture, FrameUpdateNotifier updateNotifier,
                                   Object2ObjectMap<String, TextureAccess> customTextureIds, Set<GlImage> customImages, Int2BooleanMap explicitPreFlips,
            Object2ObjectMap<String, TextureAccess> irisCustomTextures, CustomUniforms customUniforms) {
        this.pipeline = pipeline;
        this.noiseTexture = noiseTexture;
        this.updateNotifier = updateNotifier;
        this.renderTargets = renderTargets;
        this.mainRenderTargets = mainRenderTargets;
        this.mainFlipped = mainFlipped;
        this.ssboHolder = ssboHolder;
        this.customTextureIds = customTextureIds;
        this.irisCustomTextures = irisCustomTextures;
        this.irisCustomImages = customImages;
        this.customUniforms = customUniforms;
        this.ownedPrograms = new PassPrograms(customUniforms);

        final ImmutableList.Builder<Pass> passes = ImmutableList.builder();
        final IntSet flippedAtLeastOnce = new IntLinkedOpenHashSet();

        for (var iterator = FastutilIterators.fastIterator(explicitPreFlips); iterator.hasNext(); ) {
            var entry = iterator.next();
            if (entry.getBooleanValue()) {
                renderTargets.flip(entry.getIntKey());
            }
        }

        try {
            for (int i = 0, sourcesLength = sources.length; i < sourcesLength; i++) {
                ProgramSource source = sources[i];

                boolean raster = source != null && source.isValid();
                if (!raster && (computes[i] == null || computes[i].length == 0)) continue;

                IntSet flipped = renderTargets.snapshot();
                IntSet flippedAtLeastOnceSnapshot = ReadOnlyIntSets.view(new IntLinkedOpenHashSet(flippedAtLeastOnce));

                if (!raster) {
                    ComputeOnlyPass pass = new ComputeOnlyPass();
                    pass.sourceName = source == null ? "shadowcomp:" + i : source.getName();
                    pass.computes = createComputes(computes[i], flipped, flippedAtLeastOnceSnapshot, renderTargets);
                    passes.add(pass);
                    continue;
                }

                Pass pass = new Pass();
                pass.sourceName = source.getName();
                ProgramDirectives directives = source.getDirectives();

                final Map<PatchShaderType, String> transformed = TransformPatcher.patchComposite(
                    source, TextureStage.SHADOWCOMP, pipeline.getTextureMap());
                pass.program = createProgram(source, transformed, flipped, flippedAtLeastOnceSnapshot, renderTargets);
                final String replaySource = transformed.get(PatchShaderType.COMPUTE);
                if (RwImageStoreExtractor.parseSentinel(replaySource) != null) {
                    pass.replay = ownedPrograms.replay(buildReplayProgram(source.getName(), replaySource,
                        flipped, flippedAtLeastOnceSnapshot, renderTargets), replaySource);
                }
                pass.computes = createComputes(computes[i], flipped, flippedAtLeastOnceSnapshot, renderTargets);
                int[] drawBuffers = directives.getDrawBuffers();

                GlFramebuffer framebuffer = renderTargets.createColorFramebuffer(flipped, drawBuffers);

                pass.blend = new FullscreenBlend(directives);
                pass.drawBuffers = drawBuffers;
                pass.stageReadsFromAlt = flipped;
                pass.framebuffer = framebuffer;
                pass.viewportScale = directives.getViewportScale();
                pass.mipmappedBuffers = directives.getMipmappedBuffers();
                pass.flippedAtLeastOnce = flippedAtLeastOnceSnapshot;

                passes.add(pass);

                Int2BooleanMap explicitFlips = directives.getExplicitFlips();

                for (int buffer : drawBuffers) {
                    if (explicitFlips.containsKey(buffer) && !explicitFlips.get(buffer)) {
                        continue;
                    }

                    renderTargets.flip(buffer);
                    flippedAtLeastOnce.add(buffer);
                }

                for (var iterator = FastutilIterators.fastIterator(explicitFlips); iterator.hasNext(); ) {
                    var entry = iterator.next();
                    if (entry.getBooleanValue()) {
                        renderTargets.flip(entry.getIntKey());
                        flippedAtLeastOnce.add(entry.getIntKey());
                    }
                }
            }

            this.passes = passes.build();
            IrisGlDebug.logCompositePasses("shadowcomp", sources.length, this.passes.size());
            for (Pass pass : this.passes) {
                if (!(pass instanceof ComputeOnlyPass)) FullScreenQuadRenderer.INSTANCE.prepare(pass.framebuffer, pass.program, pass.blend);
            }
            this.flippedAtLeastOnceFinal = ReadOnlyIntSets.view(new IntLinkedOpenHashSet(flippedAtLeastOnce));

            GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, 0);
        } catch (RuntimeException | Error failure) {
            ownedPrograms.release(failure);
            throw failure;
        }
    }

    public IntSet getFlippedAtLeastOnceFinal() {
        return this.flippedAtLeastOnceFinal;
    }

    public void renderAll() {
        BlendModeOverride.restore();
        GLStateManager.disableBlend();

        FullScreenQuadRenderer.INSTANCE.renderPass(quad -> {
            for (Pass renderPass : passes) {
                try (CaptureScope ignored = ShaderRenderCaptures.pass(renderPass.sourceName, "shadowcomp", false)) {
                    boolean ranCompute = false;
                    for (ComputeProgram computeProgram : renderPass.computes) {
                        if (computeProgram != null) {
                            ranCompute = true;
                            computeProgram.use();
                            ShaderRenderCaptures.program("compute", computeProgram.getProgramId());
                            this.customUniforms.push(computeProgram);
                            computeProgram.dispatch(renderTargets.getResolution(), renderTargets.getResolution());
                        }
                    }

                    if (ranCompute) {
                        RenderSystem.memoryBarrier(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT | GL42.GL_TEXTURE_FETCH_BARRIER_BIT | GL43.GL_SHADER_STORAGE_BARRIER_BIT);
                    }

                    Program.unbind();

                    if (renderPass instanceof ComputeOnlyPass) {
                        continue;
                    }

                    if (!renderPass.mipmappedBuffers.isEmpty()) {
                        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);

                        for (int index : renderPass.mipmappedBuffers) {
                            renderTargets.generateColorMipmaps(index, renderPass.stageReadsFromAlt.contains(index));
                        }
                    }

                    int scaledWidth = (int) (renderTargets.getResolution() * renderPass.viewportScale.scale());
                    int scaledHeight = (int) (renderTargets.getResolution() * renderPass.viewportScale.scale());
                    int beginWidth = (int) (renderTargets.getResolution() * renderPass.viewportScale.viewportX());
                    int beginHeight = (int) (renderTargets.getResolution() * renderPass.viewportScale.viewportY());
                    GLSMRasterizer.glViewport(beginWidth, beginHeight, scaledWidth, scaledHeight);

                    try (var replay = renderPass.replay; var blend = renderPass.blend) {
                        if (replay != null) replay.beforeDraw(customUniforms, beginWidth, beginHeight, scaledWidth, scaledHeight,
                            renderTargets.getResolution(), renderTargets.getResolution());
                        renderPass.framebuffer.bind();
                        blend.apply();
                        renderPass.program.use();
                        ShaderRenderCaptures.program("raster", renderPass.program.getProgramId(), renderPass.drawBuffers);
                        this.customUniforms.push(renderPass.program);
                        FullScreenQuadRenderer.uploadCompositeMatrices();
                        quad.renderQuad();
                    }
                    if (renderPass.replay != null) {
                        renderPass.replay.afterDraw(customUniforms, beginWidth, beginHeight, scaledWidth, scaledHeight,
                            renderTargets.getResolution(), renderTargets.getResolution());
                    }
                }
            }
        });

        ProgramUniforms.clearActiveUniforms();
        ProgramSamplers.clearActiveSamplers();

        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
    }

    private Program createProgram(ProgramSource source, Map<PatchShaderType, String> transformed, IntSet flipped, IntSet flippedAtLeastOnceSnapshot,
            ShadowRenderTargets targets) {
        String vertex = transformed.get(PatchShaderType.VERTEX);
        String geometry = transformed.get(PatchShaderType.GEOMETRY);
        String tessControl = transformed.get(PatchShaderType.TESS_CONTROL);
        String tessEval = transformed.get(PatchShaderType.TESS_EVAL);
        String fragment = transformed.get(PatchShaderType.FRAGMENT);
        PatchedShaderPrinter.debugPatchedShaders(source.getName(), vertex, geometry, tessControl, tessEval, fragment);

        Objects.requireNonNull(flipped);
        ProgramBuilder builder;

        try {
            builder = ProgramBuilder.begin(source.getName(), vertex, geometry, tessControl, tessEval, fragment, IrisSamplers.COMPOSITE_RESERVED_TEXTURE_UNITS);
        } catch (RuntimeException e) {
            throw new RuntimeException("Shader compilation failed for shadow composite " + source.getName() + "!", e);
        }

        return ownedPrograms.build(builder, b -> {
            bindResources(b, flipped, flippedAtLeastOnceSnapshot, targets, false);
            return b.build();
        });
    }

    private void bindResources(ProgramBuilder builder, IntSet flipped, IntSet flippedAtLeastOnceSnapshot,
                               ShadowRenderTargets targets, boolean replay) {
        var samplers = ProgramSamplers.customTextureSamplerInterceptor(builder, customTextureIds, flippedAtLeastOnceSnapshot);

        CommonUniforms.addDynamicUniforms(builder, FogMode.OFF);
        this.customUniforms.assignTo(builder);

        IrisSamplers.addNoiseSampler(samplers, noiseTexture);
        IrisSamplers.addCustomTextures(samplers, irisCustomTextures);

        IrisSamplers.addShadowSamplers(samplers, targets, flipped, pipeline.hasFeature(FeatureFlags.SEPARATE_HARDWARE_SAMPLERS));
        IrisImages.addShadowColorImages(builder, targets, flipped);
        if (!replay && RenderSystem.isGLES()) {
            IrisImages.addRenderTargetImages(builder, mainFlipped, mainRenderTargets);
        }
        IrisImages.addCustomImages(builder, irisCustomImages);
        IrisSamplers.addCustomImages(samplers, irisCustomImages);
    }

    private ComputeProgram buildReplayProgram(String name, String computeSource, IntSet flipped, IntSet flippedAtLeastOnceSnapshot, ShadowRenderTargets targets) {
        PatchedShaderPrinter.debugPatchedShaders(name + "_pre_compute", null, null, null, computeSource);
        final ProgramBuilder builder;
        try {
            builder = ProgramBuilder.beginCompute(name + "_pre", computeSource, IrisSamplers.COMPOSITE_RESERVED_TEXTURE_UNITS);
        } catch (RuntimeException e) {
            throw new RuntimeException("Storage replay compilation failed for shadow composite " + name, e);
        }
        return ownedPrograms.build(builder, b -> {
            bindResources(b, flipped, flippedAtLeastOnceSnapshot, targets, true);
            return b.buildCompute();
        });
    }

    private ComputeProgram[] createComputes(ComputeSource[] sources, IntSet flipped, IntSet flippedAtLeastOnceSnapshot,
            ShadowRenderTargets targets) {
        if (sources == null) {
            return new ComputeProgram[0];
        }

        ComputeProgram[] programs = new ComputeProgram[sources.length];
        for (int i = 0; i < programs.length; i++) {
            ComputeSource source = sources[i];
            if (source == null || !source.isValid()) continue;
            Objects.requireNonNull(flipped);
            ProgramBuilder builder;

            try {
                String transformed = TransformPatcher.patchCompute(source, TextureStage.SHADOWCOMP, pipeline.getTextureMap(), null);
                PatchedShaderPrinter.debugPatchedShaders(source.getName() + "_compute", null, null, null, transformed);
                builder = ProgramBuilder.beginCompute(source.getName(), transformed, IrisSamplers.COMPOSITE_RESERVED_TEXTURE_UNITS);
            } catch (RuntimeException e) {
                throw new RuntimeException("Shader compilation failed for shadowcomp compute " + source.getName() + "!", e);
            }

            programs[i] = ownedPrograms.build(builder, b -> {
                bindResources(b, flipped, flippedAtLeastOnceSnapshot, targets, false);
                return b.buildCompute(source, ssboHolder);
            });
        }
        return programs;
    }

    public void destroy() {
        ownedPrograms.release(null);
    }

    public void discard(Throwable failure) {
        ownedPrograms.release(failure);
    }

    private static class Pass {
        String sourceName;
        int[] drawBuffers;

        Program program;
        GlFramebuffer framebuffer;
        IntSet flippedAtLeastOnce;
        IntSet stageReadsFromAlt;
        IntSet mipmappedBuffers;
        ViewportData viewportScale;
        FullscreenBlend blend;
        ComputeProgram[] computes;
        @Nullable FullscreenReplay replay;
    }

    private static final class ComputeOnlyPass extends Pass {}
}

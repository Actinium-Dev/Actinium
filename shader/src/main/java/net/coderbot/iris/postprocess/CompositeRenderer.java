package net.coderbot.iris.postprocess;

import com.google.common.collect.ImmutableList;
import com.google.common.primitives.Ints;
import com.gtnewhorizon.gtnhlib.util.FastutilIterators;
import com.gtnewhorizon.gtnhlib.util.ReadOnlyIntSets;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import it.unimi.dsi.fastutil.ints.Int2BooleanMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.IntLinkedOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import lombok.Getter;
import net.coderbot.iris.debug.IrisGlDebug;
import net.coderbot.iris.debug.ShaderRenderCaptures;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureScope;
import net.coderbot.iris.features.FeatureFlags;
import net.coderbot.iris.gl.blending.BlendModeOverride;
import net.coderbot.iris.gl.blending.BufferBlendOverride;
import net.coderbot.iris.gl.framebuffer.GlFramebuffer;
import net.coderbot.iris.gl.framebuffer.MinecraftFramebufferHelper;
import net.coderbot.iris.gl.framebuffer.ViewportData;
import net.coderbot.iris.gl.image.GlImage;
import net.coderbot.iris.gl.program.ComputeProgram;
import net.coderbot.iris.gl.program.Program;
import net.coderbot.iris.gl.program.ProgramBuilder;
import net.coderbot.iris.gl.program.ProgramSamplers;
import net.coderbot.iris.gl.program.ProgramUniforms;
import net.coderbot.iris.gl.sampler.SamplerLimits;
import net.coderbot.iris.gl.state.FogMode;
import net.coderbot.iris.gl.texture.TextureAccess;
import net.coderbot.iris.pipeline.PatchedShaderPrinter;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.coderbot.iris.pipeline.transform.PatchShaderType;
import net.coderbot.iris.pipeline.transform.PreRasterComputeDispatcher;
import net.coderbot.iris.pipeline.transform.RwImageStoreExtractor;
import net.coderbot.iris.pipeline.transform.TransformPatcher;
import net.coderbot.iris.rendertarget.RenderTarget;
import net.coderbot.iris.rendertarget.RenderTargets;
import net.coderbot.iris.samplers.IrisImages;
import net.coderbot.iris.samplers.IrisSamplers;
import net.coderbot.iris.shaderpack.ComputeSource;
import net.coderbot.iris.shaderpack.PackDirectives;
import net.coderbot.iris.shaderpack.ProgramDirectives;
import net.coderbot.iris.shaderpack.ProgramSource;
import net.coderbot.iris.shaderpack.texture.TextureStage;
import net.coderbot.iris.shadows.ShadowRenderTargets;
import net.coderbot.iris.uniforms.CommonUniforms;
import net.coderbot.iris.uniforms.FrameUpdateNotifier;
import net.coderbot.iris.uniforms.custom.CustomUniforms;
import net.minecraft.client.Minecraft;
import net.minecraft.client.shader.Framebuffer;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Supplier;

public class CompositeRenderer {
	private final RenderTargets renderTargets;

	private final ImmutableList<Pass> passes;
	private final TextureAccess noiseTexture;
	private final FrameUpdateNotifier updateNotifier;
	private final CenterDepthSampler centerDepthSampler;
    private final CustomUniforms customUniforms;
	private final Object2ObjectMap<String, TextureAccess> customTextureIds;
	@Nullable private final Set<GlImage> customImages;
	@Nullable private final Object2ObjectMap<String, TextureAccess> irisCustomTextures;
	@Nullable private final WorldRenderingPipeline pipeline;
	private final TextureStage textureStage;
	@Getter
    private final IntSet flippedAtLeastOnceFinal;

	public CompositeRenderer(PackDirectives packDirectives, ProgramSource[] sources, ComputeSource[][] computes, RenderTargets renderTargets,
							 TextureAccess noiseTexture, FrameUpdateNotifier updateNotifier,
							 CenterDepthSampler centerDepthSampler, BufferFlipper bufferFlipper,
							 Supplier<ShadowRenderTargets> shadowTargetsSupplier,
                             Object2ObjectMap<String, TextureAccess> customTextureIds, Int2BooleanMap explicitPreFlips,
							 CustomUniforms customUniforms,
                             Int2ObjectMap<CompletableFuture<Map<PatchShaderType, String>>> precomputedTransformFutures) {
		this(sources, computes, bufferFlipper, new ProgramBuildContext(renderTargets, noiseTexture, updateNotifier, centerDepthSampler, shadowTargetsSupplier, customTextureIds, customUniforms, null, null, null), explicitPreFlips, precomputedTransformFutures, "unknown", TextureStage.COMPOSITE_AND_FINAL);
	}

    public CompositeRenderer(ProgramSource[] sources, ComputeSource[][] computes, BufferFlipper bufferFlipper, ProgramBuildContext context, Int2BooleanMap explicitPreFlips, Int2ObjectMap<CompletableFuture<Map<PatchShaderType, String>>> precomputedTransformFutures, String stageName, TextureStage textureStage) {
		this.noiseTexture = context.noiseTexture();
		this.updateNotifier = context.updateNotifier();
		this.centerDepthSampler = context.centerDepthSampler();
		this.renderTargets = context.renderTargets();
		this.customTextureIds = context.customTextureIds();
        this.customUniforms = context.customUniforms();
		this.customImages = context.customImages();
		this.irisCustomTextures = context.irisCustomTextures();
		this.pipeline = context.pipeline();
		this.textureStage = textureStage;

		final ImmutableList.Builder<Pass> passes = ImmutableList.builder();
        final IntSet flippedAtLeastOnce = new IntLinkedOpenHashSet();

        for (var iterator = FastutilIterators.fastIterator(explicitPreFlips); iterator.hasNext(); ) {
            var entry = iterator.next();
            if (entry.getBooleanValue()) {
                bufferFlipper.flip(entry.getIntKey());
				// NB: Flipping deferred_pre or composite_pre does NOT cause the "flippedAtLeastOnce" flag to trigger
			}
        }

		for (int i = 0; i < sources.length; i++) {
			final ProgramSource source = sources[i];

            IntSet flipped = bufferFlipper.snapshot();
            IntSet flippedAtLeastOnceSnapshot = ReadOnlyIntSets.view(new IntLinkedOpenHashSet(flippedAtLeastOnce));

			if (source == null || !source.isValid()) {
				if (computes[i] != null) {
					final ComputeOnlyPass pass = new ComputeOnlyPass();
                    pass.sourceName = source == null ? stageName + ":" + i : source.getName();
					pass.computes = createComputes(computes[i], flipped, flippedAtLeastOnceSnapshot, context.shadowTargetsSupplier());
					passes.add(pass);
				}
				continue;
			}

			final Pass pass = new Pass();
			final ProgramDirectives directives = source.getDirectives();

            Map<PatchShaderType, String> transformed = getTransformed(source, precomputedTransformFutures, i, stageName);
			pass.sourceName = source.getName();
			pass.program = createProgramFromTransformed(source, transformed, flipped, flippedAtLeastOnceSnapshot, context.shadowTargetsSupplier());
            final String preComputeSource = transformed.get(PatchShaderType.COMPUTE);
            pass.preRasterMode = RwImageStoreExtractor.parseSentinel(preComputeSource);
            if (pass.preRasterMode != null) {
                pass.preRasterCompute = buildPreRasterCompute(source.getName(), preComputeSource, flipped, flippedAtLeastOnceSnapshot, context.shadowTargetsSupplier());
            }
			pass.computes = createComputes(computes[i], flipped, flippedAtLeastOnceSnapshot, context.shadowTargetsSupplier());
			pass.blendModeOverride = directives.getBlendModeOverride().orElse(null);
			final int[] drawBuffers = directives.getDrawBuffers();
			pass.bufferBlendOverrides = createBufferBlendOverrides(directives, drawBuffers);
            IrisGlDebug.logFullscreenProgram(this.textureStage.name(), pass.sourceName, pass.program.getProgramId(), drawBuffers);

			final GlFramebuffer framebuffer = renderTargets.createColorFramebuffer(flipped, drawBuffers);

			int passWidth = 0, passHeight = 0;
			// Flip the buffers that this shader wrote to, and set pass width and height
            final Int2BooleanMap explicitFlips = directives.getExplicitFlips();

			for (int buffer : drawBuffers) {
				final RenderTarget target = renderTargets.get(buffer);
				if ((passWidth > 0 && passWidth != target.getWidth()) || (passHeight > 0 && passHeight != target.getHeight())) {
					throw new IllegalStateException("Pass widths must match");
				}
				passWidth = target.getWidth();
				passHeight = target.getHeight();

                if (explicitFlips.containsKey(buffer) && !explicitFlips.get(buffer)) {
					continue;
				}

				bufferFlipper.flip(buffer);
				flippedAtLeastOnce.add(buffer);
			}

            for (var iterator = FastutilIterators.fastIterator(explicitFlips); iterator.hasNext(); ) {
                var entry = iterator.next();
                if (entry.getBooleanValue()) {
                    bufferFlipper.flip(entry.getIntKey());
                    flippedAtLeastOnce.add(entry.getIntKey());
                }
            }

			pass.drawBuffers = directives.getDrawBuffers();
			pass.viewWidth = passWidth;
			pass.viewHeight = passHeight;
			pass.stageReadsFromAlt = flipped;
			pass.framebuffer = framebuffer;
			pass.viewportScale = directives.getViewportScale();
			pass.mipmappedBuffers = directives.getMipmappedBuffers();

			passes.add(pass);
		}

		this.passes = passes.build();
        this.flippedAtLeastOnceFinal = ReadOnlyIntSets.view(new IntLinkedOpenHashSet(flippedAtLeastOnce));

		GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, 0);
	}

    private static ObjectArrayList<BufferBlendOverride> createBufferBlendOverrides(ProgramDirectives directives, int[] drawBuffers) {
        ObjectArrayList<BufferBlendOverride> overrides = new ObjectArrayList<>();
        directives.getBufferBlendOverrides().forEach(information -> {
            int drawBuffer = Ints.indexOf(drawBuffers, information.getIndex());
            if (drawBuffer >= 0) {
                overrides.add(new BufferBlendOverride(drawBuffer, information.getBlendMode()));
            }
        });
        return overrides;
	}

    public void recalculateSizes() {
		for (Pass pass : passes) {
			if (pass instanceof ComputeOnlyPass) {
				continue;
			}
			int passWidth = 0, passHeight = 0;
			for (int buffer : pass.drawBuffers) {
				final RenderTarget target = renderTargets.get(buffer);
				if ((passWidth > 0 && passWidth != target.getWidth()) || (passHeight > 0 && passHeight != target.getHeight())) {
					throw new IllegalStateException("Pass widths must match");
				}
				passWidth = target.getWidth();
				passHeight = target.getHeight();
			}
			renderTargets.destroyFramebuffer(pass.framebuffer);
            pass.framebuffer = renderTargets.createColorFramebuffer(pass.stageReadsFromAlt, pass.drawBuffers);
            pass.viewWidth = passWidth;
			pass.viewHeight = passHeight;
		}
	}

	private static void applyBlendOverrides(Pass pass) {
		if (pass.blendModeOverride != null) {
			pass.blendModeOverride.apply();
		} else if (!pass.bufferBlendOverrides.isEmpty()) {
			BlendModeOverride.OFF.apply();
		} else {
			BlendModeOverride.restore();
		}

        final var passbufferBlendOverridesSize = pass.bufferBlendOverrides.size();
        final Object[] passbufferBlendOverridesArray = pass.bufferBlendOverrides.elements();
        for (int overrideIndex = 0; overrideIndex < passbufferBlendOverridesSize; overrideIndex++) {
            BufferBlendOverride override = (BufferBlendOverride) passbufferBlendOverridesArray[overrideIndex];
            override.apply();
        }
    }

    private Map<PatchShaderType, String> getTransformed(ProgramSource source, Int2ObjectMap<CompletableFuture<Map<PatchShaderType, String>>> transformFutures, int index, String stageName) {
        if (transformFutures != null) {
            final CompletableFuture<Map<PatchShaderType, String>> future = transformFutures.get(index);
            if (future != null) {
                try {
                    final Map<PatchShaderType, String> result = future.join();
                    if (result != null) {
                        return result;
                    }
                } catch (CompletionException e) {
                    throw new RuntimeException("Shader transformation failed for '" + source.getName() + "' in stage '" + stageName + "' (pass " + index + ")", e.getCause() != null ? e.getCause() : e);
                }
            }
        }

        return TransformPatcher.patchComposite(source.getVertexSource().orElseThrow(NullPointerException::new), source.getGeometrySource().orElse(null), source.getTessControlSource().orElse(null), source.getTessEvalSource().orElse(null), source.getFragmentSource().orElseThrow(NullPointerException::new), this.textureStage, pipeline != null ? pipeline.getTextureMap() : null);
    }

    // TODO: Don't just copy this from DeferredWorldRenderingPipeline
    private Program createProgramFromTransformed(ProgramSource source, Map<PatchShaderType, String> transformed,
                                                 IntSet flipped, IntSet flippedAtLeastOnceSnapshot,
                                                 Supplier<ShadowRenderTargets> shadowTargetsSupplier) {
        String vertex = transformed.get(PatchShaderType.VERTEX);
        String geometry = transformed.get(PatchShaderType.GEOMETRY);
        String tessControl = transformed.get(PatchShaderType.TESS_CONTROL);
        String tessEval = transformed.get(PatchShaderType.TESS_EVAL);
        String fragment = transformed.get(PatchShaderType.FRAGMENT);
        PatchedShaderPrinter.debugPatchedShaders(source.getName(), vertex, geometry, tessControl, tessEval, fragment);

        Objects.requireNonNull(flipped);
        ProgramBuilder builder;

        try {
            builder = ProgramBuilder.begin(source.getName(), vertex, geometry, tessControl, tessEval, fragment,
                IrisSamplers.COMPOSITE_RESERVED_TEXTURE_UNITS);
        } catch (RuntimeException e) {
            // TODO: Better error handling
            throw new RuntimeException("Shader compilation failed!", e);
        }

        CommonUniforms.addDynamicUniforms(builder, FogMode.OFF);
        this.customUniforms.assignTo(builder);

        ProgramSamplers.CustomTextureSamplerInterceptor customTextureSamplerInterceptor = ProgramSamplers.customTextureSamplerInterceptor(builder, customTextureIds, flippedAtLeastOnceSnapshot);

        IrisSamplers.addRenderTargetSamplers(customTextureSamplerInterceptor, () -> flipped, renderTargets, true, pipeline);
        IrisSamplers.addCustomImages(customTextureSamplerInterceptor, customImages);
        IrisSamplers.addCustomTextures(customTextureSamplerInterceptor, irisCustomTextures);

        IrisImages.addRenderTargetImages(builder, () -> flipped, renderTargets);
        IrisImages.addCustomImages(builder, customImages);

        IrisSamplers.addNoiseSampler(customTextureSamplerInterceptor, noiseTexture);
        IrisSamplers.addCompositeSamplers(customTextureSamplerInterceptor, renderTargets);

        if (IrisSamplers.hasShadowSamplers(customTextureSamplerInterceptor)) {
            IrisSamplers.addShadowSamplers(customTextureSamplerInterceptor, shadowTargetsSupplier.get(), null, pipeline != null && pipeline.hasFeature(FeatureFlags.SEPARATE_HARDWARE_SAMPLERS));
            IrisImages.addShadowColorImages(builder, shadowTargetsSupplier.get(), null);
        }

        // TODO: Don't duplicate this with FinalPassRenderer
        centerDepthSampler.setUsage(builder.addDynamicSampler(centerDepthSampler::getCenterDepthTexture, "iris_centerDepthSmooth"));

        Program build = builder.build();

        this.customUniforms.mapholderToPass(builder, build);

        return build;
    }

	private static void restoreBlendOverrides(Pass pass) {
		if (pass.blendModeOverride != null || !pass.bufferBlendOverrides.isEmpty()) {
			BlendModeOverride.restore();
		}
	}

	private class ComputeOnlyPass extends Pass {
		@Override
		protected void destroy() {
			for (ComputeProgram compute : this.computes) {
				if (compute != null) {
					compute.destroy();
				}
			}
		}
	}

	public void renderAll() {
        IrisGlDebug.check("composite:start");
        GLStateManager.disableBlend();
        GLStateManager.disableAlphaTest();

		FullScreenQuadRenderer.INSTANCE.begin();

		for (Pass renderPass : passes) {
            try (CaptureScope ignored = ShaderRenderCaptures.pass(renderPass.sourceName, textureStage.name(), false)) {
                boolean ranCompute = false;
                for (ComputeProgram computeProgram : renderPass.computes) {
                    if (computeProgram != null) {
                        ranCompute = true;
                        final Framebuffer main = Minecraft.getMinecraft().getFramebuffer();
                        computeProgram.use();
                        ShaderRenderCaptures.program("compute", computeProgram.getProgramId());
                        this.customUniforms.push(computeProgram);
                        computeProgram.dispatch(main.framebufferWidth, main.framebufferHeight);
                    }
                }

                if (ranCompute) {
                    RenderSystem.memoryBarrier(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT | GL42.GL_TEXTURE_FETCH_BARRIER_BIT | GL43.GL_SHADER_STORAGE_BARRIER_BIT);
                    IrisGlDebug.check("composite:compute-barrier");
                }

                Program.unbind();

                if (renderPass instanceof ComputeOnlyPass) {
                    continue;
                }

                if (!renderPass.mipmappedBuffers.isEmpty()) {
                    IrisGlDebug.markStage("composite:mipmap");
                    GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);

                    for (int index : renderPass.mipmappedBuffers) {
                        setupMipmapping(CompositeRenderer.this.renderTargets.get(index), renderPass.stageReadsFromAlt.contains(index));
                    }
                }

                final float scaledWidth = renderPass.viewWidth * renderPass.viewportScale.scale();
                final float scaledHeight = renderPass.viewHeight * renderPass.viewportScale.scale();
                final float viewportX = renderPass.viewWidth * renderPass.viewportScale.viewportX();
                final float viewportY = renderPass.viewHeight * renderPass.viewportScale.viewportY();
                GLSMRasterizer.glViewport((int) viewportX, (int) viewportY, (int) scaledWidth, (int) scaledHeight);

                IrisGlDebug.markStage("composite:draw");
                if (renderPass.preRasterCompute != null) {
                    renderPass.preRasterTargetSizeLoc = PreRasterComputeDispatcher.dispatch(
                        renderPass.preRasterCompute, renderPass.preRasterMode, renderPass.preRasterTargetSizeLoc,
                        renderPass.viewWidth, renderPass.viewHeight, customUniforms);
                }
                renderPass.framebuffer.bind();
                IrisGlDebug.check("composite:bind-fbo");
                applyBlendOverrides(renderPass);
                renderPass.program.use();
                ShaderRenderCaptures.program("raster", renderPass.program.getProgramId(), renderPass.drawBuffers);
                IrisGlDebug.check("composite:use-program");

                this.customUniforms.push(renderPass.program);
                IrisGlDebug.check("composite:uniforms");
                IrisGlDebug.logFullscreenPassState(this.textureStage.name(), renderPass.sourceName, renderPass.program.getProgramId(), renderPass.drawBuffers, renderPass.stageReadsFromAlt, this.renderTargets);
                IrisGlDebug.logWorldPassState(this.textureStage.name(), "fullscreen", renderPass.sourceName);
                IrisGlDebug.logFullscreenSamplerSamples(this.textureStage.name(), renderPass.sourceName, renderPass.program.getProgramId());
                IrisGlDebug.logCloudControlPixels(this.textureStage.name(), renderPass.sourceName, this.renderTargets);
                IrisGlDebug.logCompositeChainPixels(this.textureStage.name(), renderPass.sourceName, this.renderTargets);
                if (this.pipeline != null) {
                    IrisGlDebug.logCompositeDepthPixels(this.textureStage.name(), renderPass.sourceName, this.renderTargets, this.pipeline.getDHCompat().getDepthTex(), this.pipeline.getDHCompat().getDepthTexNoTranslucent());
                    IrisGlDebug.logCloudTerrainChainPixels(this.textureStage.name(), renderPass.sourceName, this.renderTargets, this.pipeline.getDHCompat().getDepthTex(), this.pipeline.getDHCompat().getDepthTexNoTranslucent());
                }
                FullScreenQuadRenderer.uploadCompositeMatrices();
                IrisGlDebug.check("composite:matrices");

                String previousSamplePhase = IrisGlDebug.replaceFramebufferSamplePhase("composite-pass");
                FullScreenQuadRenderer.INSTANCE.renderQuad();
                IrisGlDebug.check("composite:render-quad");
                IrisGlDebug.logCurrentFramebufferSamples("composite:" + renderPass.sourceName, renderPass.drawBuffers.length);
                IrisGlDebug.restoreFramebufferSamplePhase(previousSamplePhase);
                restoreBlendOverrides(renderPass);
            }
		}

		FullScreenQuadRenderer.end();

        IrisGlDebug.check("composite:end");
        MinecraftFramebufferHelper.bindMainFramebuffer(true);
        IrisGlDebug.check("composite:restore-main");
		ProgramUniforms.clearActiveUniforms();
		ProgramSamplers.clearActiveSamplers();
		BlendModeOverride.restore();
		GLSMPrograms.glUseProgram(0);

		// NB: Unbinding all of these textures is necessary for proper shaderpack reloading.
		for (int i = 0; i < SamplerLimits.get().getMaxTextureUnits(); i++) {
			// Unbind all textures that we may have used.
			// NB: This is necessary for shader pack reloading to work propely
			GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + i);
			GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
		}

		GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
	}

	private static void setupMipmapping(RenderTarget target, boolean readFromAlt) {
		int texture = readFromAlt ? target.getAltTexture() : target.getMainTexture();

		// TODO: Only generate the mipmap if a valid mipmap hasn't been generated or if we've written to the buffer
		// (since the last mipmap was generated)
		//
		// NB: We leave mipmapping enabled even if the buffer is written to again, this appears to match the
		// behavior of ShadersMod/OptiFine, however I'm not sure if it's desired behavior. It's possible that a
		// program could use mipmapped sampling with a stale mipmap, which probably isn't great. However, the
		// sampling mode is always reset between frames, so this only persists after the first program to use
		// mipmapping on this buffer.
		//
		// Also note that this only applies to one of the two buffers in a render target buffer pair - making it
		// unlikely that this issue occurs in practice with most shader packs.
		RenderSystem.generateMipmaps(texture, GL11.GL_TEXTURE_2D);

		int filter = GL11.GL_LINEAR_MIPMAP_LINEAR;
		if (target.getInternalFormat().getPixelFormat().isInteger()) {
			filter = GL11.GL_NEAREST_MIPMAP_NEAREST;
		}

		RenderSystem.texParameteri(texture, GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, filter);
	}

    private ComputeProgram buildPreRasterCompute(String name, String computeSource, IntSet flipped, IntSet flippedAtLeastOnceSnapshot, Supplier<ShadowRenderTargets> shadowTargetsSupplier) {
		PatchedShaderPrinter.debugPatchedShaders(name + "_pre_compute", null, null, null, computeSource);
		final ProgramBuilder builder;
		try {
			builder = ProgramBuilder.beginCompute(name + "_pre", computeSource, IrisSamplers.COMPOSITE_RESERVED_TEXTURE_UNITS);
		} catch (RuntimeException e) {
			throw new RuntimeException("Pre-raster compute compilation failed for " + name, e);
		}
		final ProgramSamplers.CustomTextureSamplerInterceptor customTextureSamplerInterceptor = ProgramSamplers.customTextureSamplerInterceptor(builder, customTextureIds, flippedAtLeastOnceSnapshot);

		CommonUniforms.addDynamicUniforms(builder, FogMode.OFF);
		this.customUniforms.assignTo(builder);

		IrisSamplers.addRenderTargetSamplers(customTextureSamplerInterceptor, () -> flipped, renderTargets, true, pipeline);
		IrisSamplers.addCustomImages(customTextureSamplerInterceptor, customImages);
		IrisSamplers.addCustomTextures(customTextureSamplerInterceptor, irisCustomTextures);

		IrisImages.addRenderTargetImages(builder, () -> flipped, renderTargets);
		IrisImages.addCustomImages(builder, customImages);

		IrisSamplers.addNoiseSampler(customTextureSamplerInterceptor, noiseTexture);
		IrisSamplers.addCompositeSamplers(customTextureSamplerInterceptor, renderTargets);

		if (IrisSamplers.hasShadowSamplers(customTextureSamplerInterceptor)) {
			IrisSamplers.addShadowSamplers(customTextureSamplerInterceptor, shadowTargetsSupplier.get(), null, pipeline != null && pipeline.hasFeature(FeatureFlags.SEPARATE_HARDWARE_SAMPLERS));
			IrisImages.addShadowColorImages(builder, shadowTargetsSupplier.get(), null);
		}

        centerDepthSampler.setUsage(builder.addDynamicSampler(centerDepthSampler::getCenterDepthTexture, "iris_centerDepthSmooth"));
		final ComputeProgram cp = builder.buildCompute();
		this.customUniforms.mapholderToPass(builder, cp);
		return cp;
	}

    private ComputeProgram[] createComputes(ComputeSource[] compute, IntSet flipped, IntSet flippedAtLeastOnceSnapshot, Supplier<ShadowRenderTargets> shadowTargetsSupplier) {
		ComputeProgram[] programs = new ComputeProgram[compute.length];
		for (int i = 0; i < programs.length; i++) {
			ComputeSource source = compute[i];
			if (source == null || !source.getSource().isPresent()) {
				continue;
			} else {
				// TODO: Properly handle empty shaders
				Objects.requireNonNull(flipped);
				ProgramBuilder builder;

				try {
					String transformed = TransformPatcher.patchCompute(source.getName(), source.getSource().orElse(null),
						this.textureStage, pipeline != null ? pipeline.getTextureMap() : null, renderTargets);
					PatchedShaderPrinter.debugPatchedShaders(source.getName() + "_compute", null, null, null, transformed);
					builder = ProgramBuilder.beginCompute(source.getName(), transformed, IrisSamplers.COMPOSITE_RESERVED_TEXTURE_UNITS);
				} catch (RuntimeException e) {
					// TODO: Better error handling
					throw new RuntimeException("Shader compilation failed!", e);
				}

				ProgramSamplers.CustomTextureSamplerInterceptor customTextureSamplerInterceptor = ProgramSamplers.customTextureSamplerInterceptor(builder, customTextureIds, flippedAtLeastOnceSnapshot);

				CommonUniforms.addDynamicUniforms(builder, FogMode.OFF);

                this.customUniforms.assignTo(builder);

				IrisSamplers.addRenderTargetSamplers(customTextureSamplerInterceptor, () -> flipped, renderTargets, true, pipeline);
				IrisSamplers.addCustomImages(customTextureSamplerInterceptor, customImages);
				IrisSamplers.addCustomTextures(customTextureSamplerInterceptor, irisCustomTextures);

				IrisImages.addRenderTargetImages(builder, () -> flipped, renderTargets);
				IrisImages.addCustomImages(builder, customImages);

				IrisSamplers.addNoiseSampler(customTextureSamplerInterceptor, noiseTexture);
				IrisSamplers.addCompositeSamplers(customTextureSamplerInterceptor, renderTargets);

				if (IrisSamplers.hasShadowSamplers(customTextureSamplerInterceptor)) {
					IrisSamplers.addShadowSamplers(customTextureSamplerInterceptor, shadowTargetsSupplier.get(), null, pipeline != null && pipeline.hasFeature(FeatureFlags.SEPARATE_HARDWARE_SAMPLERS));
					IrisImages.addShadowColorImages(builder, shadowTargetsSupplier.get(), null);
				}

				// TODO: Don't duplicate this with FinalPassRenderer
				centerDepthSampler.setUsage(builder.addDynamicSampler(centerDepthSampler::getCenterDepthTexture, "iris_centerDepthSmooth"));

				programs[i] = builder.buildCompute();

                customUniforms.mapholderToPass(builder, programs[i]);

				programs[i].setWorkGroupInfo(source.getWorkGroupRelative(), source.getWorkGroups(), null);
			}
		}


		return programs;
	}

    private static class Pass {
        int[] drawBuffers;
        int viewWidth;
        int viewHeight;
        String sourceName;
        Program program;
        ComputeProgram[] computes;
        @Nullable ComputeProgram preRasterCompute;
        @Nullable RwImageStoreExtractor.RwExtractMode preRasterMode;
        int preRasterTargetSizeLoc = PreRasterComputeDispatcher.LOC_UNRESOLVED;
        GlFramebuffer framebuffer;
        IntSet stageReadsFromAlt;
        IntSet mipmappedBuffers;
        ViewportData viewportScale;
        @Nullable
        BlendModeOverride blendModeOverride;
        ObjectArrayList<BufferBlendOverride> bufferBlendOverrides = new ObjectArrayList<>();

        protected void destroy() {
            this.program.destroy();
            if (preRasterCompute != null) preRasterCompute.destroy();
            for (ComputeProgram compute : this.computes) {
                if (compute != null) {
                    compute.destroy();
                }
            }
        }
    }

	public void destroy() {
		for (Pass renderPass : passes) {
			renderPass.destroy();
		}
	}
}

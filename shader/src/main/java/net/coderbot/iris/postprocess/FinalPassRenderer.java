package net.coderbot.iris.postprocess;

import com.google.common.primitives.Ints;
import com.gtnewhorizon.gtnhlib.util.ReadOnlyIntSets;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import it.unimi.dsi.fastutil.ints.IntLinkedOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.ints.IntSets;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.coderbot.iris.debug.IrisGlDebug;
import net.coderbot.iris.debug.ShaderRenderCaptures;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureScope;
import net.coderbot.iris.features.FeatureFlags;
import net.coderbot.iris.gl.GlResource;
import net.coderbot.iris.gl.blending.BlendModeOverride;
import net.coderbot.iris.gl.blending.BufferBlendOverride;
import net.coderbot.iris.gl.framebuffer.GlFramebuffer;
import net.coderbot.iris.gl.framebuffer.MinecraftFramebufferHelper;
import net.coderbot.iris.gl.image.GlImage;
import net.coderbot.iris.gl.program.ComputeProgram;
import net.coderbot.iris.gl.program.Program;
import net.coderbot.iris.gl.program.ProgramBuilder;
import net.coderbot.iris.gl.program.ProgramSamplers;
import net.coderbot.iris.gl.program.ProgramUniforms;
import net.coderbot.iris.gl.sampler.SamplerLimits;
import net.coderbot.iris.gl.state.FogMode;
import net.coderbot.iris.gl.texture.TextureAccess;
import net.coderbot.iris.gl.texture.TextureType;
import net.coderbot.iris.pipeline.PatchedShaderPrinter;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.coderbot.iris.pipeline.transform.PatchShaderType;
import net.coderbot.iris.pipeline.transform.PreRasterComputeDispatcher;
import net.coderbot.iris.pipeline.transform.RwImageStoreExtractor;
import net.coderbot.iris.pipeline.transform.TransformPatcher;
import net.coderbot.iris.rendertarget.FinalPassInputs;
import net.coderbot.iris.rendertarget.IRenderTargetExt;
import net.coderbot.iris.rendertarget.RenderTarget;
import net.coderbot.iris.rendertarget.RenderTargets;
import net.coderbot.iris.samplers.IrisImages;
import net.coderbot.iris.samplers.IrisSamplers;
import net.coderbot.iris.shaderpack.ComputeSource;
import net.coderbot.iris.shaderpack.PackRenderTargetDirectives;
import net.coderbot.iris.shaderpack.ProgramDirectives;
import net.coderbot.iris.shaderpack.ProgramSet;
import net.coderbot.iris.shaderpack.ProgramSource;
import net.coderbot.iris.shaderpack.texture.TextureStage;
import net.coderbot.iris.shadows.ShadowRenderTargets;
import net.coderbot.iris.uniforms.CommonUniforms;
import net.coderbot.iris.uniforms.FrameUpdateNotifier;
import net.coderbot.iris.uniforms.custom.CustomUniforms;
import net.coderbot.iris.rendertarget.WorldViewBridge;
import net.minecraft.client.shader.Framebuffer;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Function;
import java.util.function.Supplier;

public class FinalPassRenderer {
	private final RenderTargets renderTargets;
    private final FinalPassInputs temporalInputs;

	@Nullable
	private final Pass finalPass;
    private final ComputeProgram[] finalComputes;
    private final int temporalImageUnits;
    private final ObjectArrayList<GlResource> ownedPrograms = new ObjectArrayList<>();
    private final ObjectArrayList<SwapPass> swapPasses = new ObjectArrayList<>();
	private final GlFramebuffer baseline;
	@Nullable private final Program integerColorCopy;
	private final GlFramebuffer colorHolder;
	private Framebuffer colorOwner;
	private int lastColorTextureId;
	private int lastColorTextureVersion;
	private final TextureAccess noiseTexture;
	private final CenterDepthSampler centerDepthSampler;
	private final Object2ObjectMap<String, TextureAccess> customTextureIds;
    private final CustomUniforms customUniforms;
	@Nullable private final Set<GlImage> customImages;
	@Nullable private final Object2ObjectMap<String, TextureAccess> irisCustomTextures;
	@Nullable private final WorldRenderingPipeline pipeline;

	public FinalPassRenderer(ProgramSet pack, RenderTargets renderTargets, TextureAccess noiseTexture,
                             FrameUpdateNotifier updateNotifier, IntSet flippedBuffers,
							 CenterDepthSampler centerDepthSampler,
							 Supplier<ShadowRenderTargets> shadowTargetsSupplier,
							 Object2ObjectMap<String, TextureAccess> customTextureIds,
                             IntSet flippedAtLeastOnce, CustomUniforms customUniforms,
							 CompletableFuture<Map<PatchShaderType, String>> precomputedTransformFuture) {
		this(pack, new ProgramBuildContext(renderTargets, noiseTexture, updateNotifier, centerDepthSampler, shadowTargetsSupplier, customTextureIds, customUniforms, null, null, null), flippedBuffers, flippedAtLeastOnce, precomputedTransformFuture, "final");
	}

    public FinalPassRenderer(ProgramSet pack, ProgramBuildContext context, IntSet flippedBuffers, IntSet flippedAtLeastOnce, CompletableFuture<Map<PatchShaderType, String>> precomputedTransformFuture, String stageName) {
        final IntSet flippedBuffersSnapshot = ReadOnlyIntSets.view(new IntLinkedOpenHashSet(flippedBuffers));
		this.centerDepthSampler = context.centerDepthSampler();
		this.customTextureIds = context.customTextureIds();

		this.noiseTexture = context.noiseTexture();
		this.renderTargets = context.renderTargets();
        this.customUniforms = context.customUniforms();
		this.customImages = context.customImages();
		this.irisCustomTextures = context.irisCustomTextures();
		this.pipeline = context.pipeline();
        var temporal = pack.getPackDirectives().getTemporalDirectives();
        int scene = temporal.scene();
        if (scene >= 0 && !flippedAtLeastOnce.contains(scene)
                && (customTextureIds.containsKey("colortex" + scene)
                || scene < PackRenderTargetDirectives.LEGACY_RENDER_TARGETS.size()
                && customTextureIds.containsKey(PackRenderTargetDirectives.LEGACY_RENDER_TARGETS.get(scene)))) {
            throw new IllegalArgumentException("A custom sampler overrides the temporal scene colortex" + scene);
        }
        this.temporalInputs = new FinalPassInputs(temporal, renderTargets, flippedBuffersSnapshot, customUniforms);
        try {
            var shadows = context.shadowTargetsSupplier();
            var source = pack.getCompositeFinal().filter(ProgramSource::isValid).orElse(null);
            this.finalPass = source == null ? null : createRasterPass(source,
                getTransformed(source, precomputedTransformFuture, stageName), flippedBuffersSnapshot, flippedAtLeastOnce, shadows);
            this.finalComputes = finalPass != null || temporal.hasInputs()
                ? createComputes(pack.getFinalCompute(), flippedBuffersSnapshot, flippedAtLeastOnce, shadows)
                : new ComputeProgram[0];
            this.temporalImageUnits = temporal.hasInputs() ? countImageUnits() : 0;

            this.baseline = renderTargets.createColorFramebuffer(
                flippedBuffersSnapshot.contains(0) ? IntSets.EMPTY_SET : IntSets.singleton(0), new int[]{0});
            this.colorHolder = new GlFramebuffer();
            this.colorHolder.drawBuffers(new int[]{0});
            attachWorldColor(WorldViewBridge.framebuffer());

            var format = renderTargets.get(0).getInternalFormat();
            this.integerColorCopy = finalPass == null && format.getPixelFormat().isInteger()
                ? createIntegerColorCopy(format.name().endsWith("UI")) : null;
            var cleared = pack.getPackDirectives().getRenderTargetDirectives().getBuffersToBeCleared();
            for (int target : flippedBuffersSnapshot) {
                if (cleared.contains(target)) continue;
                var swap = new SwapPass();
                swap.target = target;
                swap.refresh(renderTargets);
                swapPasses.add(swap);
            }
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, 0);
        } catch (RuntimeException | Error failure) {
            try {
                releaseResources();
            } catch (RuntimeException | Error cleanup) {
                if (cleanup != failure) failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    private Pass createRasterPass(ProgramSource source, Map<PatchShaderType, String> transformed,
                                  IntSet flipped, IntSet flippedAtLeastOnce, Supplier<ShadowRenderTargets> shadows) {
        Pass pass = new Pass();
        ProgramDirectives directives = source.getDirectives();
        pass.sourceName = source.getName();
        pass.program = createProgramFromTransformed(source, transformed, flipped, flippedAtLeastOnce, shadows);
        String preComputeSource = transformed.get(PatchShaderType.COMPUTE);
        pass.preRasterMode = RwImageStoreExtractor.parseSentinel(preComputeSource);
        if (pass.preRasterMode != null) {
            pass.preRasterCompute = buildPreRasterCompute(source.getName(), preComputeSource, flipped, flippedAtLeastOnce, shadows);
        }
        pass.stageReadsFromAlt = flipped;
        pass.mipmappedBuffers = directives.getMipmappedBuffers();
        pass.blendModeOverride = directives.getBlendModeOverride().orElse(null);
        pass.bufferBlendOverrides = createBufferBlendOverrides(directives, directives.getDrawBuffers());
        IrisGlDebug.logFullscreenProgram("FINAL", pass.sourceName, pass.program.getProgramId(), directives.getDrawBuffers());
        return pass;
    }

	private Map<PatchShaderType, String> getTransformed(ProgramSource source, CompletableFuture<Map<PatchShaderType, String>> precomputedTransformFuture, String stageName) {
		if (precomputedTransformFuture != null) {
			try {
				final Map<PatchShaderType, String> result = precomputedTransformFuture.join();
				if (result != null) {
					return result;
				}
			} catch (CompletionException e) {
				throw new RuntimeException("Shader transformation failed for '" + source.getName() + "' in stage '" + stageName + "'", e.getCause() != null ? e.getCause() : e);
			}
		}
		return TransformPatcher.patchComposite(
			source.getVertexSource().orElseThrow(NullPointerException::new),
			source.getGeometrySource().orElse(null),
			source.getTessControlSource().orElse(null),
			source.getTessEvalSource().orElse(null),
			source.getFragmentSource().orElseThrow(NullPointerException::new),
			TextureStage.COMPOSITE_AND_FINAL,
			pipeline != null ? pipeline.getTextureMap() : null);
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

    private int countImageUnits() {
        int count = 0;
        for (ComputeProgram compute : finalComputes) {
            count = Math.max(count, compute.getActiveImages());
        }
        if (finalPass != null) {
            count = Math.max(count, finalPass.program.getActiveImages());
            if (finalPass.preRasterCompute != null) {
                count = Math.max(count, finalPass.preRasterCompute.getActiveImages());
            }
        }
        return count;
    }

    private static final class SwapPass {
        int target;
        int width;
        int height;
        GlFramebuffer from;
        int targetTexture;

        void refresh(RenderTargets targets) {
            RenderTarget attachment = targets.get(target);
            GlFramebuffer next = targets.createColorFramebuffer(IntSets.EMPTY_SET, new int[]{target});
            if (from != null) targets.destroyFramebuffer(from);
            from = next;
            width = attachment.getWidth();
            height = attachment.getHeight();
            targetTexture = attachment.getMainTexture();
        }
    }

    public void renderFinalPass() {
        String name = finalPass == null ? "final_copy" : finalPass.sourceName;
        try (CaptureScope ignored = ShaderRenderCaptures.pass(name, "final", false)) {
            temporalInputs.beforeFinal();
            try {
                renderFinalPassInternal();
            } finally {
                restoreFinalState();
            }
            temporalInputs.afterFinal();
        } finally {
            temporalInputs.release();
        }
    }

    private void renderFinalPassInternal() {
        IrisGlDebug.check("final:start");
        GLStateManager.disableBlend();
        GLStateManager.disableAlphaTest();
        GLSMDepthStencilAlpha.glDepthMask(false);

        Framebuffer world = WorldViewBridge.framebuffer();
        int width = world.framebufferWidth;
        int height = world.framebufferHeight;
        attachWorldColor(world);
        if (finalPass != null || finalComputes.length != 0) {
            colorHolder.bind();
            IrisGlDebug.check("final:bind-color-holder");
            GLSMRasterizer.glViewport(0, 0, width, height);
        }
        if (finalPass != null) {
            IrisGlDebug.markStage("final:draw");
            FullScreenQuadRenderer.INSTANCE.begin();
            try {
                renderRasterPass(width, height);
            } finally {
                FullScreenQuadRenderer.end();
            }
            if (finalPass.program.getActiveImages() > 0 || finalPass.preRasterCompute != null) {
                RenderSystem.imageMemoryBarrier(GL42.GL_FRAMEBUFFER_BARRIER_BIT | GL42.GL_TEXTURE_UPDATE_BARRIER_BIT);
            }
            IrisGlDebug.check("final:quad-end");
        } else {
            dispatchComputes(width, height);
            IrisGlDebug.markStage("final:copy");
            copyColorToWorld(world);
        }

        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        for (SwapPass swapPass : swapPasses) {
            IrisGlDebug.markStage("final:swap");
            // Keep both framebuffer bindings on the original low-resolution history source.
            swapPass.from.bind();
            IrisGlDebug.check("final:swap-bind");
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, swapPass.targetTexture);
            GLSMTextures.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 0, 0, swapPass.width, swapPass.height);
            IrisGlDebug.check("final:swap-copy");
        }
    }

    private void renderRasterPass(int width, int height) {
        IrisGlDebug.check("final:quad-begin");
        dispatchComputes(width, height);
        if (!finalPass.mipmappedBuffers.isEmpty()) {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            for (int index : finalPass.mipmappedBuffers) {
                temporalInputs.setupMipmapping(index);
            }
        }
        if (finalPass.preRasterCompute != null) {
            finalPass.preRasterTargetSizeLoc = PreRasterComputeDispatcher.dispatch(
                finalPass.preRasterCompute, finalPass.preRasterMode, finalPass.preRasterTargetSizeLoc,
                width, height, customUniforms);
        }
        applyBlendOverrides(finalPass);
        finalPass.program.use();
        ShaderRenderCaptures.program("raster", finalPass.program.getProgramId(), 0);
        IrisGlDebug.check("final:use-program");
        customUniforms.push(finalPass.program);
        IrisGlDebug.check("final:uniforms");
        IrisGlDebug.logFullscreenPassState("FINAL", finalPass.sourceName, finalPass.program.getProgramId(),
            new int[] {0}, finalPass.stageReadsFromAlt, renderTargets);
        IrisGlDebug.logWorldPassState("FINAL", "fullscreen", finalPass.sourceName);
        IrisGlDebug.capturePassPixels("FINAL:" + finalPass.sourceName, renderTargets,
            pipeline == null ? 0 : pipeline.getDHCompat().getDepthTex(),
            pipeline == null ? 0 : pipeline.getDHCompat().getDepthTexNoTranslucent());
        FullScreenQuadRenderer.uploadCompositeMatrices();
        IrisGlDebug.check("final:matrices");
        FullScreenQuadRenderer.INSTANCE.renderQuad();
        IrisGlDebug.check("final:render-quad");
        IrisGlDebug.logCurrentFramebufferSamples("final:" + finalPass.sourceName, 1);
    }

    private void restoreFinalState() {
        IrisGlDebug.check("final:before-restore-main");
        MinecraftFramebufferHelper.restoreWorldFramebuffer(true);
        ProgramUniforms.clearActiveUniforms();
        ProgramSamplers.clearActiveSamplers();
        BlendModeOverride.restore();
        GLSMDepthStencilAlpha.glDepthMask(true);
        GLSMBlend.glColorMask(true, true, true, true);

        // ProgramImages assigns contiguous units from zero. A borrowed scene cannot stay bound for later draws.
        for (int i = 0; i < temporalImageUnits; i++) {
            RenderSystem.bindImageTexture(i, 0, 0, false, 0, GL15.GL_READ_ONLY, GL11.GL_RGBA8);
        }
        for (int i = 0; i < renderTargets.getRenderTargetCount(); i++) {
            resetRenderTarget(renderTargets.get(i));
        }
        for (int i = 0; i < SamplerLimits.get().getMaxTextureUnits(); i++) {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + i);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        }
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        IrisGlDebug.check("final:restore-main");
        IrisGlDebug.markStage("final:end");
    }

    private void dispatchComputes(int width, int height) {
        for (ComputeProgram compute : finalComputes) {
            compute.use();
            ShaderRenderCaptures.program("compute", compute.getProgramId());
            IrisGlDebug.check("final:compute-use");
            customUniforms.push(compute);
            IrisGlDebug.check("final:compute-uniforms");
            compute.dispatch(width, height);
            IrisGlDebug.check("final:compute-dispatch");
        }
        if (finalComputes.length != 0) {
            RenderSystem.memoryBarrier(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT | GL42.GL_TEXTURE_FETCH_BARRIER_BIT
                | GL43.GL_SHADER_STORAGE_BARRIER_BIT | GL42.GL_TEXTURE_UPDATE_BARRIER_BIT | GL42.GL_FRAMEBUFFER_BARRIER_BIT);
            IrisGlDebug.check("final:memory-barrier");
        }
    }

    private void attachWorldColor(Framebuffer world) {
        int version = ((IRenderTargetExt) world).iris$getColorBufferVersion();
        if (colorOwner != world || lastColorTextureVersion != version || lastColorTextureId != world.framebufferTexture) {
            colorHolder.addColorAttachment(0, world.framebufferTexture);
            colorOwner = world;
            lastColorTextureVersion = version;
            lastColorTextureId = world.framebufferTexture;
        }
    }

    private void copyColorToWorld(Framebuffer world) {
        RenderTarget color = renderTargets.get(0);
        int width = world.framebufferWidth;
        int height = world.framebufferHeight;
        if (temporalInputs.replacement() != 0) {
            int original = baseline.getColorAttachment(0);
            try {
                baseline.addColorAttachment(0, temporalInputs.replacement());
                baseline.bindAsReadBuffer();
                RenderSystem.copyTexSubImage2D(world.framebufferTexture, GL11.GL_TEXTURE_2D, 0, 0, 0, 0, 0, width, height);
            } finally {
                baseline.addColorAttachment(0, original);
            }
            return;
        }
        if (integerColorCopy == null && color.getWidth() == width && color.getHeight() == height) {
            baseline.bindAsReadBuffer();
            RenderSystem.copyTexSubImage2D(world.framebufferTexture, GL11.GL_TEXTURE_2D, 0, 0, 0, 0, 0, width, height);
            return;
        }

        if (integerColorCopy != null) {
            colorHolder.bind();
        }
        int state = GL11.GL_SCISSOR_BIT;
        if (integerColorCopy != null) {
            state |= GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT | GL11.GL_ENABLE_BIT | GL11.GL_POLYGON_BIT;
        }
        GLSMAttribStack.glPushAttrib(state);
        try {
            GLSMRasterizer.disableScissorTest();
            if (integerColorCopy != null) {
                GLSMRasterizer.glViewport(0, 0, width, height);
                GLSMRasterizer.disableCull();
                GLSMRasterizer.glPolygonMode(GL11.GL_FRONT_AND_BACK, GL11.GL_FILL);
                GLSMEnable.glDisable(GL30.GL_RASTERIZER_DISCARD);
                GLStateManager.disableColorLogic();
                GLSMBlend.glColorMask(true, true, true, true);
                integerColorCopy.use();
                FullScreenQuadRenderer.INSTANCE.render();
            } else {
                RenderSystem.blitFramebuffer(baseline.getId(), colorHolder.getId(), 0, 0, color.getWidth(), color.getHeight(),
                    0, 0, width, height, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_LINEAR);
            }
        } finally {
            GLSMAttribStack.glPopAttrib();
        }
    }

    private Program createIntegerColorCopy(boolean unsigned) {
        // GL framebuffer copies require integer color attachments at both ends when the source is integer.
        String vertex = """
            #version 130
            out vec2 uv;
            void main() {
                uv = vec2(gl_VertexID & 1, gl_VertexID >> 1);
                gl_Position = vec4(uv * 2.0 - 1.0, 0.0, 1.0);
            }
            """;
        String fragment = """
            #version 130
            uniform %s inputColor;
            in vec2 uv;
            out vec4 color;
            void main() {
                ivec2 pixel = ivec2(uv * vec2(textureSize(inputColor, 0)));
                color = vec4(texelFetch(inputColor, pixel, 0));
            }
            """.formatted(unsigned ? "usampler2D" : "isampler2D");
        try (var builder = ProgramBuilder.begin("iris_copy_integer_color", vertex, null, fragment, IntSets.EMPTY_SET)) {
            builder.addDynamicSampler(TextureType.TEXTURE_2D, () -> baseline.getColorAttachment(0), "inputColor");
            Program program = builder.build();
            ownedPrograms.add(program);
            return program;
        }
    }

    private static void resetRenderTarget(RenderTarget target) {
        int filter = GL11.GL_LINEAR;
        if (target.getInternalFormat().getPixelFormat().isInteger()) {
            filter = GL11.GL_NEAREST;
        }

        RenderSystem.texParameteri(target.getMainTexture(), GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, filter);
        RenderSystem.texParameteri(target.getAltTexture(), GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, filter);

        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
    }

    public void recalculateSwapPassSize() {
        for (SwapPass swap : swapPasses) swap.refresh(renderTargets);
    }

	private Program createProgramFromTransformed(ProgramSource source, Map<PatchShaderType, String> transformed,
                                                 IntSet flipped, IntSet flippedAtLeastOnceSnapshot,
												 Supplier<ShadowRenderTargets> shadowTargetsSupplier) {
		final String vertex = transformed.get(PatchShaderType.VERTEX);
		final String geometry = transformed.get(PatchShaderType.GEOMETRY);
		final String tessControl = transformed.get(PatchShaderType.TESS_CONTROL);
		final String tessEval = transformed.get(PatchShaderType.TESS_EVAL);
		final String fragment = transformed.get(PatchShaderType.FRAGMENT);
		PatchedShaderPrinter.debugPatchedShaders(source.getName(), vertex, geometry, tessControl, tessEval, fragment);

		Objects.requireNonNull(flipped);
		final ProgramBuilder builder;

		try {
			builder = ProgramBuilder.begin(source.getName(), vertex, geometry, tessControl, tessEval, fragment,
				IrisSamplers.COMPOSITE_RESERVED_TEXTURE_UNITS);
		} catch (RuntimeException e) {
			throw new RuntimeException("Shader compilation failed!", e);
		}

        return buildProgram(builder, ProgramBuilder::build, flipped, flippedAtLeastOnceSnapshot, shadowTargetsSupplier);
    }

    private ComputeProgram buildPreRasterCompute(String name, String computeSource, IntSet flipped,
                                                 IntSet flippedAtLeastOnce, Supplier<ShadowRenderTargets> shadows) {
        PatchedShaderPrinter.debugPatchedShaders(name + "_pre_compute", null, null, null, computeSource);
        final ProgramBuilder builder;
        try {
            builder = ProgramBuilder.beginCompute(name + "_pre", computeSource, IrisSamplers.COMPOSITE_RESERVED_TEXTURE_UNITS);
        } catch (RuntimeException e) {
            throw new IllegalStateException("Pre-raster compute compilation failed for " + name, e);
        }
        return buildProgram(builder, ProgramBuilder::buildCompute, flipped, flippedAtLeastOnce, shadows);
    }

    private ComputeProgram[] createComputes(ComputeSource[] sources, IntSet flipped, IntSet flippedAtLeastOnce,
                                            Supplier<ShadowRenderTargets> shadows) {
        var programs = new ObjectArrayList<ComputeProgram>();
        for (ComputeSource source : sources) {
            if (source == null || source.getSource().isEmpty()) continue;
            final ProgramBuilder builder;
            try {
                String transformed = TransformPatcher.patchCompute(source.getName(), source.getSource().orElseThrow(),
                    TextureStage.COMPOSITE_AND_FINAL, pipeline != null ? pipeline.getTextureMap() : null, renderTargets);
                PatchedShaderPrinter.debugPatchedShaders(source.getName() + "_compute", null, null, null, transformed);
                builder = ProgramBuilder.beginCompute(source.getName(), transformed, IrisSamplers.COMPOSITE_RESERVED_TEXTURE_UNITS);
            } catch (RuntimeException e) {
                throw new IllegalStateException("Final compute compilation failed for " + source.getName(), e);
            }
            var program = buildProgram(builder, ProgramBuilder::buildCompute, flipped, flippedAtLeastOnce, shadows);
            program.setWorkGroupInfo(source.getWorkGroupRelative(), source.getWorkGroups(), null);
            programs.add(program);
        }
        return programs.toArray(new ComputeProgram[0]);
    }

    /** A later stage can fail before the final pass or compute array is assigned to the renderer. */
    private <P extends GlResource> P buildProgram(ProgramBuilder builder, Function<ProgramBuilder, P> build,
                                                  IntSet flipped, IntSet flippedAtLeastOnce,
                                                  Supplier<ShadowRenderTargets> shadows) {
        try (builder) {
            customUniforms.assignTo(builder);
            CommonUniforms.addDynamicUniforms(builder, FogMode.OFF);
            addFinalTextures(builder, flipped, flippedAtLeastOnce, shadows);
            P program = build.apply(builder);
            ownedPrograms.add(program);
            customUniforms.mapholderToPass(builder, program);
            return program;
        } catch (RuntimeException | Error failure) {
            customUniforms.removePass(builder);
            throw failure;
        }
    }

    /** Raster and compute stages must resolve the same current scene for both colortex and colorimg. */
    private void addFinalTextures(ProgramBuilder builder, IntSet flipped, IntSet flippedAtLeastOnce,
                                  Supplier<ShadowRenderTargets> shadows) {
        var samplers = ProgramSamplers.customTextureSamplerInterceptor(builder, customTextureIds, flippedAtLeastOnce);
        IrisSamplers.addRenderTargetSamplers(samplers, () -> flipped, renderTargets, true, pipeline);
        if (customImages != null) IrisSamplers.addCustomImages(samplers, customImages);
        if (irisCustomTextures != null) IrisSamplers.addCustomTextures(samplers, irisCustomTextures);
        IrisImages.addRenderTargetImages(builder, () -> flipped, renderTargets);
        if (customImages != null) IrisImages.addCustomImages(builder, customImages);
        IrisSamplers.addNoiseSampler(samplers, noiseTexture);
        IrisSamplers.addCompositeSamplers(samplers, renderTargets);
        if (IrisSamplers.hasShadowSamplers(samplers)) {
            ShadowRenderTargets shadowTargets = shadows.get();
            IrisSamplers.addShadowSamplers(samplers, shadowTargets, null,
                pipeline != null && pipeline.hasFeature(FeatureFlags.SEPARATE_HARDWARE_SAMPLERS));
            IrisImages.addShadowColorImages(builder, shadowTargets, null);
        }
        centerDepthSampler.setUsage(builder.addDynamicSampler(centerDepthSampler::getCenterDepthTexture, "iris_centerDepthSmooth"));
    }

    private static final class Pass {
        Program program;
        @Nullable ComputeProgram preRasterCompute;
        @Nullable RwImageStoreExtractor.RwExtractMode preRasterMode;
        int preRasterTargetSizeLoc = PreRasterComputeDispatcher.LOC_UNRESOLVED;
        IntSet stageReadsFromAlt;
        IntSet mipmappedBuffers;
        String sourceName;
        @Nullable
        BlendModeOverride blendModeOverride;
        ObjectArrayList<BufferBlendOverride> bufferBlendOverrides = new ObjectArrayList<>();
    }

    public void destroy() {
        releaseResources();
    }

    private void releaseResources() {
        for (GlResource program : ownedPrograms) {
            customUniforms.removePass(program);
            program.destroy();
        }
        ownedPrograms.clear();
        for (SwapPass swap : swapPasses) renderTargets.destroyFramebuffer(swap.from);
        swapPasses.clear();
        if (baseline != null) renderTargets.destroyFramebuffer(baseline);
        if (colorHolder != null) colorHolder.destroy();
    }
}

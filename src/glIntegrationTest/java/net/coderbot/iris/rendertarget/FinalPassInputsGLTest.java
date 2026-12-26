package net.coderbot.iris.rendertarget;

import com.google.common.collect.ImmutableList;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import it.unimi.dsi.fastutil.ints.IntLinkedOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.ints.IntSets;
import it.unimi.dsi.fastutil.objects.Object2ObjectMaps;
import net.coderbot.iris.gl.blending.DepthColorStorage;
import net.coderbot.iris.gl.framebuffer.GlFramebuffer;
import net.coderbot.iris.gl.image.ImageHolder;
import net.coderbot.iris.gl.image.ImageLimits;
import net.coderbot.iris.gl.program.RetainedPrograms;
import net.coderbot.iris.gl.sampler.SamplerHolder;
import net.coderbot.iris.gl.texture.DepthBufferFormat;
import net.coderbot.iris.gl.texture.InternalTextureFormat;
import net.coderbot.iris.gl.texture.TextureAccess;
import net.coderbot.iris.pipeline.PatchedShaderPrinter;
import net.coderbot.iris.pipeline.transform.PatchShaderType;
import net.coderbot.iris.postprocess.CenterDepthSampler;
import net.coderbot.iris.postprocess.FinalPassRenderer;
import net.coderbot.iris.postprocess.ProgramBuildContext;
import net.coderbot.iris.rendertarget.ShaderFrame.ColorSpace;
import net.coderbot.iris.rendertarget.ShaderFrame.Coverage;
import net.coderbot.iris.samplers.IrisImages;
import net.coderbot.iris.samplers.IrisSamplers;
import net.coderbot.iris.shaderpack.PackDirectives;
import net.coderbot.iris.shaderpack.PackDirectivesFixtures;
import net.coderbot.iris.shaderpack.ProgramSet;
import net.coderbot.iris.shaderpack.ShaderPack;
import net.coderbot.iris.shaderpack.ShaderProperties;
import net.coderbot.iris.shaderpack.TemporalDirectives;
import net.coderbot.iris.shaderpack.include.AbsolutePackPath;
import net.coderbot.iris.shaderpack.include.IncludeGraph;
import net.coderbot.iris.shaderpack.option.ShaderPackOptions;
import net.coderbot.iris.uniforms.FrameUpdateNotifier;
import net.coderbot.iris.uniforms.ViewportUniforms;
import net.coderbot.iris.uniforms.custom.CustomUniforms;
import net.minecraft.client.shader.Framebuffer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.joml.Matrix4f;
import org.joml.Vector2i;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.mockito.ArgumentCaptor;
import org.mockito.MockMakers;

import java.io.IOException;
import java.nio.FloatBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntSupplier;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class FinalPassInputsGLTest extends GLStateManagerIntegrationFixture {
    private enum FinalStage { RASTER, COMPUTE, COPY }
    private enum Failure { COMPUTE_COMPILE, IMAGE_BINDING }
    private static final IntLinkedOpenHashSet linkedPrograms = new IntLinkedOpenHashSet();

    private static final String VERTEX = """
        #version 150
        void main() {
            vec2 position = vec2(gl_VertexID & 1, gl_VertexID >> 1);
            gl_Position = vec4(position * 2.0 - 1.0, 0.0, 1.0);
        }
        """;
    private static final String FINAL = """
        #version 150
        uniform sampler2D colortex0;
        uniform sampler2D noisetex;
        uniform float viewWidth;
        uniform float viewHeight;
        const bool colortex0MipmapEnabled = true;
        out vec4 result;
        void main() {
            vec2 scale = vec2(viewWidth, viewHeight) / vec2(textureSize(colortex0, 0));
            result = vec4(texelFetch(colortex0, ivec2(gl_FragCoord.xy), 0).r, scale, texelFetch(noisetex, ivec2(0), 0).a);
        }
        """;
    private static final String COMPOSITE = """
        const int colortex0Format = RGBA16F;
        const bool colortex0Clear = false;
        const int colortex1Format = RG16F;
        const int colortex2Format = R32F;
        const int colortex3Format = R8;
        const int colortex4Format = R8;
        const int colortex5Format = R8;
        """;
    private static final String COMPUTE = """
        #version 430
        layout(local_size_x = 1, local_size_y = 1) in;
        layout(std430, binding = 0) buffer Readback { ivec4 sizes; ivec4 samples; };
        layout(rgba16f) readonly uniform image2D colorimg0;
        uniform sampler2D colortex0;
        void main() {
            if (all(equal(gl_GlobalInvocationID, uvec3(0)))) {
                sizes = ivec4(ivec2(gl_NumWorkGroups.xy), textureSize(colortex0, 0));
                samples = ivec4(imageSize(colorimg0), floatBitsToInt(imageLoad(colorimg0, ivec2(0)).r),
                    floatBitsToInt(texelFetch(colortex0, ivec2(0), 0).r));
            }
        }
        """;

    @BeforeAll
    static void initializeGlsm() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.markSplashComplete("FinalPassInputsGLTest");
        GLStateManager.recreateDefaultVertexArray();
        var caps = GL.getCapabilities();
        RenderSystem.initializeGlslCapabilityForTesting(caps.OpenGL43 ? 430 : 150);
        RenderSystem.initializeFormatFallbackSupportForTesting(caps.OpenGL31, caps.OpenGL30);
        RenderSystem.initializeImageLoadStoreSupportForTesting(caps.OpenGL42 || caps.GL_ARB_shader_image_load_store
            || caps.GL_EXT_shader_image_load_store);
        GLSMHooks.PROGRAM_CHANGE.addListener(event -> {
            if (event.postBind && event.newProgram != 0) linkedPrograms.add(event.newProgram);
        });
    }

    @ParameterizedTest
    @EnumSource(Failure.class)
    void failedComputeStageReleasesTheEarlierProgramsAndTheirBindings(Failure failure, @TempDir Path root) {
        assumeTrue(GL.getCapabilities().OpenGL43);
        boolean active = GLSMHooks.consumersActive;
        try (var scene = new FinalScene()) {
            scene.failure = failure;
            GLSMHooks.consumersActive = true;
            linkedPrograms.clear();
            assertThrows(IllegalStateException.class, () -> scene.initialize(root, FinalStage.RASTER, true));
            int minimum = failure == Failure.COMPUTE_COMPILE ? 3 : 2;
            assertTrue(linkedPrograms.size() >= minimum, "The preceding shader stages must have linked");
            RetainedPrograms.useConfiguration(null);
            for (int id : linkedPrograms) {
                assertFalse(DepthColorStorage.isOwnedProgram(id), "Stale Iris registration for " + id);
                assertFalse(GL20.glIsProgram(id), "Leaked GL program " + id);
            }
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLSMHooks.consumersActive = active;
        }
    }

    @ParameterizedTest
    @EnumSource(FinalStage.class)
    void nativeFinalConsumesHdrOutputWhileHistoryKeepsCompositePixels(FinalStage stage, @TempDir Path root)
            throws IOException {
        if (stage == FinalStage.COMPUTE) assumeTrue(GL.getCapabilities().OpenGL43);
        try (var scene = new FinalScene()) {
            scene.initialize(root, stage, true);
            scene.render(true);
            RenderTargets targets = scene.targets;
            assertEquals(6, targets.getCreatedTargetCount(), "Only the six declared temporal inputs need storage");
            assertEquals(1, scene.received.size());
            assertEquals(new ShaderFrame(targets.get(0).getAltTexture(), GL30.GL_RGBA16F, 3, 2,
                targets.get(1).getMainTexture(), Coverage.DYNAMIC_OBJECTS, targets.get(2).getMainTexture(),
                targets.get(3).getAltTexture(), targets.get(4).getMainTexture(), ColorSpace.LINEAR, 0.25f, -0.5f,
                targets.getDepthTextureNoHand().getTextureId(), targets.getDepthTextureNoTranslucents().getTextureId(),
                targets.get(5).getAltTexture()), scene.received.getFirst());
            scene.assertReleased();
            assertEquals(0.25f, sample(targets.get(0).getMainTexture(), 2, 1).get(0));
            FloatBuffer pixel = sample(scene.output.getMainTexture(), 6, 4);
            assertEquals(2.5f, pixel.get(0));
            assertEquals(stage == FinalStage.RASTER ? 1f : 0f, pixel.get(1));
            assertEquals(stage == FinalStage.RASTER ? 1f : 0f, pixel.get(2));

            scene.render(false);
            assertEquals(2, scene.received.size());
            assertEquals(targets.get(0).getAltTexture(), scene.received.getFirst().colorTexture());
            assertEquals(0, scene.received.getLast().colorTexture());
            assertEquals(ColorSpace.UNKNOWN, scene.received.getLast().colorSpace());
            assertEquals(0.25f, sample(scene.original.getMainTexture(), 2, 1).get(0));
            assertEquals(2.5f, sample(scene.output.getMainTexture(), 6, 4).get(0));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        }
    }

    @Test
    void cachedBindingsReadSetupThenTheLatestCompositeAcrossWorldSizeChanges(@TempDir Path root) throws IOException {
        try (var scene = new FinalScene()) {
            scene.initialize(root, FinalStage.COPY, true);
            var stage = new AtomicReference<IntSet>(IntSets.EMPTY_SET);
            var samplers = mock(SamplerHolder.class, withSettings().mockMaker(MockMakers.PROXY));
            var images = mock(ImageHolder.class, withSettings().mockMaker(MockMakers.PROXY));
            when(images.hasImage("colorimg0")).thenReturn(true);
            IrisSamplers.addRenderTargetSamplers(samplers, stage::get, scene.targets, true, null);
            IrisImages.addRenderTargetImages(images, stage::get, scene.targets);
            var binding = ArgumentCaptor.forClass(IntSupplier.class);
            verify(samplers).addDefaultSampler(binding.capture(), any(String[].class));
            IntSupplier sampler = binding.getValue();
            verify(images).addTextureImage(binding.capture(), any(), eq("colorimg0"));
            IntSupplier image = binding.getValue();

            RenderTarget color = scene.targets.get(0);
            writeColor(color, image.getAsInt(), 0.5f);
            assertEquals(0.5f, sample(sampler.getAsInt(), 0, 0).get(0));
            stage.set(scene.flipped);
            assertEquals(0.25f, sample(sampler.getAsInt(), 0, 0).get(0));
            assertEquals(sampler.getAsInt(), image.getAsInt());
            scene.render(true);
            stage.set(IntSets.EMPTY_SET);
            writeColor(color, color.getAltTexture(), 0.125f);
            assertEquals(0.25f, sample(sampler.getAsInt(), 0, 0).get(0));
            assertEquals(sampler.getAsInt(), image.getAsInt());
            scene.render(false);
            assertEquals(0.125f, sample(image.getAsInt(), 0, 0).get(0));

            scene.resize(5, 3);
            scene.render(true);
            assertEquals(0.75f, sample(sampler.getAsInt(), 4, 2).get(0));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        }
    }

    @Test
    void changingTheWorldResolutionUpdatesSceneAndHistoryWithoutResizingExposure(@TempDir Path root)
            throws IOException {
        try (var scene = new FinalScene()) {
            scene.initialize(root, FinalStage.RASTER, true);
            scene.render(true);
            scene.resize(5, 3);
            scene.render(true);
            var inputs = scene.received.getFirst();
            assertEquals(5, inputs.width());
            assertEquals(3, inputs.height());
            assertEquals(1, scene.targets.get(2).getWidth());
            assertEquals(1, scene.targets.get(2).getHeight());
            assertEquals(0.75f, sample(scene.targets.get(0).getMainTexture(), 4, 2).get(0));
            assertEquals(2.5f, sample(scene.output.getMainTexture(), 6, 4).get(0));
            scene.render(false);
            assertEquals(0.75f, sample(scene.original.getMainTexture(), 4, 2).get(0));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        }
    }

    @Test
    void failedFinalReleasesTheBorrowedSceneAndRestoresDrawState(@TempDir Path root) throws IOException {
        try (var scene = new FinalScene()) {
            scene.initialize(root, FinalStage.RASTER, true);
            scene.failSampler = true;
            var projection = new Matrix4f(GLStateManager.getProjectionMatrix());
            var modelView = new Matrix4f(GLStateManager.getModelViewMatrix());
            var failure = assertThrows(IllegalStateException.class, () -> scene.render(true));
            assertEquals("Noise texture unavailable", failure.getMessage());
            assertEquals(projection, GLStateManager.getProjectionMatrix());
            assertEquals(modelView, GLStateManager.getModelViewMatrix());
            assertEquals(0, GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM));
            assertEquals(0, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
            assertTrue(GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK));
            scene.assertReleased();
            scene.failSampler = false;
            scene.render(false);
            assertEquals(0.25f, sample(scene.original.getMainTexture(), 2, 1).get(0));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        }
    }

    @Test
    void computeOnlyCanPublishAuxiliaryInputsWithoutOfferingAnHdrScene(@TempDir Path root) throws IOException {
        assumeTrue(GL.getCapabilities().OpenGL43);
        try (var scene = new FinalScene()) {
            scene.initialize(root, FinalStage.COMPUTE, false);
            scene.render(false);
            assertEquals(1, scene.received.size());
            ShaderFrame frame = scene.received.getFirst();
            assertEquals(0, frame.colorTexture());
            assertEquals(ColorSpace.LINEAR, frame.colorSpace());
            assertEquals(scene.targets.get(1).getMainTexture(), frame.motionTexture());
            assertEquals(scene.targets.get(3).getAltTexture(), frame.reactiveMaskTexture());
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        }
    }

    private static final class FinalScene implements AutoCloseable {
        private final IntLinkedOpenHashSet flipped = new IntLinkedOpenHashSet(new int[]{0, 3, 5});
        private final List<ShaderFrame> received = new ArrayList<>();
        private final DepthTexture depth = new DepthTexture(3, 2, DepthBufferFormat.DEPTH24);
        private final RenderTarget output = hdrTarget(7, 5);
        private final RenderTarget original = hdrTarget(3, 2);
        private final GlFramebuffer window = new GlFramebuffer();
        private final GlFramebuffer world = new GlFramebuffer();
        private final Framebuffer nativeTarget = framebuffer(window, output);
        private final Framebuffer sourceTarget = framebuffer(world, original);
        private final WorldView view = mock(WorldView.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        private final WorldView previous = WorldViewBridge.setView(view);
        private Framebuffer current = sourceTarget;
        private RenderTargets targets;
        private PackDirectives directives;
        private CustomUniforms uniforms;
        private FinalPassRenderer renderer;
        private FinalStage stage;
        private boolean accept;
        private boolean failSampler;
        private Failure failure;

        private static RenderTarget hdrTarget(int width, int height) {
            return RenderTarget.builder().setDimensions(width, height)
                .setInternalFormat(InternalTextureFormat.RGBA16F).build();
        }

        private static Framebuffer framebuffer(GlFramebuffer framebuffer, RenderTarget color) {
            framebuffer.addColorAttachment(0, color.getMainTexture());
            Framebuffer target = mock(Framebuffer.class,
                withSettings().mockMaker(MockMakers.SUBCLASS).extraInterfaces(IRenderTargetExt.class));
            target.framebufferObject = framebuffer.getId();
            target.framebufferTexture = color.getMainTexture();
            target.framebufferWidth = color.getWidth();
            target.framebufferHeight = color.getHeight();
            return target;
        }

        private void initialize(Path root, FinalStage stage, boolean offerScene) throws IOException {
            this.stage = stage;
            boolean withFinal = stage == FinalStage.RASTER;
            Files.writeString(root.resolve("composite.fsh"), COMPOSITE);
            var graph = new IncludeGraph(root, ImmutableList.of(AbsolutePackPath.fromAbsolutePath("/composite.fsh")));
            String declaration = offerScene ? "actinium.temporal.scene=colortex0\n" : "";
            var properties = new ShaderProperties(declaration + """
                actinium.temporal.motion=colortex1
                actinium.temporal.exposure=colortex2
                actinium.temporal.reactiveMask=colortex3
                actinium.temporal.transparencyMask=colortex4
                actinium.temporal.motionMask=colortex5
                actinium.temporal.coverage=DYNAMIC_OBJECTS
                actinium.temporal.colorSpace=LINEAR
                actinium.temporal.jitter=packOffset
                uniform.vec2.packOffset=vec2(0.25, -0.5)
                size.buffer.colortex2=1 1
                """, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
            ProgramSet pack = new ProgramSet(AbsolutePackPath.fromAbsolutePath("/"), path -> switch (path.getPathString()) {
                case "/composite.fsh" -> COMPOSITE;
                case "/final.vsh" -> withFinal ? VERTEX : null;
                case "/final.fsh" -> withFinal ? FINAL : null;
                case "/final.csh" -> stage == FinalStage.COMPUTE || failure != null ? COMPUTE : null;
                case "/final_a.csh" -> failure == Failure.COMPUTE_COMPILE
                    ? "#version 430\nlayout(local_size_x = 1) in;\nvoid main() { unresolvedFunction(); }\n" : null;
                default -> null;
            }, properties, mock(ShaderPack.class, withSettings().mockMaker(MockMakers.SUBCLASS)));
            uniforms = properties.getCustomUniforms().build(ViewportUniforms::addViewportUniforms);
            directives = pack.getPackDirectives();
            targets = new RenderTargets(depth, original.getWidth(), original.getHeight(), depth.getTextureId(), 0,
                DepthBufferFormat.DEPTH24, directives);
            when(view.framebuffer()).thenAnswer(call -> current);
            when(view.temporalActive()).thenReturn(true);
            when(view.processShaderFrame(any())).thenAnswer(call -> {
                ShaderFrame frame = call.getArgument(0);
                received.add(frame);
                if (!accept || frame.colorTexture() == 0) return 0;
                current = nativeTarget;
                return output.getAltTexture();
            });
            TextureAccess noise = mock(TextureAccess.class, withSettings().mockMaker(MockMakers.SUBCLASS));
            when(noise.getTextureId()).thenReturn(() -> {
                if (failSampler) throw new IllegalStateException("Noise texture unavailable");
                return original.getAltTexture();
            });
            var context = new ProgramBuildContext(targets, noise, new FrameUpdateNotifier(),
                mock(CenterDepthSampler.class, withSettings().mockMaker(MockMakers.SUBCLASS)),
                () -> { throw new AssertionError("This pack does not use a shadow map"); },
                Object2ObjectMaps.emptyMap(), uniforms, Set.of(), Object2ObjectMaps.emptyMap(), null, null);
            var stages = failure == Failure.COMPUTE_COMPILE
                ? Map.of(PatchShaderType.VERTEX, VERTEX, PatchShaderType.FRAGMENT, FINAL,
                    PatchShaderType.COMPUTE, "// _vg_mode: composite-fsh\n" + COMPUTE)
                : Map.of(PatchShaderType.VERTEX, VERTEX, PatchShaderType.FRAGMENT, FINAL);
            // The GL fixture has no Minecraft directory or LWJGL 2 capabilities.
            ImageLimits limits = mock(ImageLimits.class, withSettings().mockMaker(MockMakers.SUBCLASS));
            when(limits.getMaxImageUnits()).thenReturn(failure != Failure.IMAGE_BINDING && GL.getCapabilities().OpenGL42
                ? GL11.glGetInteger(GL42.GL_MAX_IMAGE_UNITS) : 0);
            try (var debugOutput = mockStatic(PatchedShaderPrinter.class);
                 var imageLimits = mockStatic(ImageLimits.class)) {
                imageLimits.when(ImageLimits::get).thenReturn(limits);
                renderer = new FinalPassRenderer(pack, context, flipped, flipped,
                    CompletableFuture.completedFuture(stages), "final");
            }
            uniforms.optimise();
            writeColor(targets.get(0), targets.get(0).getAltTexture(), 0.25f);
            writeColor(output, output.getAltTexture(), 2.5f);
        }

        private void resize(int width, int height) {
            original.resize(new Vector2i(width, height), List.of(world));
            sourceTarget.framebufferTexture = original.getMainTexture();
            sourceTarget.framebufferWidth = width;
            sourceTarget.framebufferHeight = height;
            depth.resize(width, height, DepthBufferFormat.DEPTH24);
            assertTrue(targets.resizeIfNeeded(depth, 1, depth.getTextureId(), width, height,
                DepthBufferFormat.DEPTH24, directives));
            renderer.recalculateSwapPassSize();
            writeColor(targets.get(0), targets.get(0).getAltTexture(), 0.75f);
        }

        private void render(boolean reconstruct) {
            current = sourceTarget;
            accept = reconstruct;
            received.clear();
            uniforms.update();
            targets.onLevelRenderStart();
            targets.copyPreHandDepth();
            targets.copyPreTranslucentDepth();
            if (stage == FinalStage.COMPUTE) {
                verifyCompute(renderer, reconstruct ? output : original, reconstruct ? 2.5f : 0.25f);
            } else {
                renderer.renderFinalPass();
            }
        }

        private void assertReleased() {
            assertEquals(targets.get(0).getAltTexture(), targets.getColorTexture(0, flipped));
            assertEquals(GL11.GL_LINEAR, RenderSystem.getTexParameteri(output.getAltTexture(),
                GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER));
        }

        @Override
        public void close() {
            WorldViewBridge.setView(previous);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            if (renderer != null) renderer.destroy();
            RetainedPrograms.useConfiguration(null);
            window.destroy();
            world.destroy();
            output.destroy();
            original.destroy();
            if (targets != null) targets.destroy();
            depth.destroy();
        }
    }

    private static void verifyCompute(FinalPassRenderer renderer, RenderTarget output, float red) {
        int buffer = GLSMBuffers.glGenBuffers();
        try {
            GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, buffer);
            GLSMBuffers.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, new int[8], GL15.GL_DYNAMIC_READ);
            GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 0, buffer);
            renderer.renderFinalPass();
            GL42.glMemoryBarrier(GL42.GL_BUFFER_UPDATE_BARRIER_BIT);
            int[] dimensions = new int[8];
            GLSMBuffers.glGetBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0, dimensions);
            int width = output.getWidth();
            int height = output.getHeight();
            int bits = Float.floatToIntBits(red);
            assertArrayEquals(new int[]{width, height, width, height, width, height, bits, bits}, dimensions);
            assertEquals(0, GL30.glGetIntegeri(GL42.GL_IMAGE_BINDING_NAME, 0));
        } finally {
            GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 0, 0);
            GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
            GLSMBuffers.glDeleteBuffers(buffer);
        }
    }

    @Test
    void standardPackReportsOnlyFreshSnapshotsAndRejectsMismatchedTextures() {
        var depth = new DepthTexture(4, 3, DepthBufferFormat.DEPTH24);
        var targets = new RenderTargets(depth, 4, 3, depth.getTextureId(), 0,
            DepthBufferFormat.DEPTH24, PackDirectivesFixtures.colortex0());
        var view = mock(WorldView.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        var previous = WorldViewBridge.setView(view);
        try {
            List<ShaderFrame> received = new ArrayList<>();
            when(view.processShaderFrame(any())).thenAnswer(call -> {
                received.add(call.getArgument(0));
                return 0;
            });
            var uniforms = new CustomUniforms.Builder().build();
            var inputs = new FinalPassInputs(ShaderProperties.empty().getTemporalDirectives(), targets, IntSets.EMPTY_SET, uniforms);
            inputs.beforeFinal();
            inputs.afterFinal();
            assertTrue(received.isEmpty());
            when(view.temporalActive()).thenReturn(true);
            targets.copyPreHandDepth();
            inputs.beforeFinal();
            assertTrue(received.isEmpty());
            inputs.afterFinal();
            assertEquals(targets.getDepthTextureNoHand().getTextureId(), received.get(0).depthBeforeHandTexture());
            assertEquals(0, received.get(0).depthBeforeTranslucentsTexture());
            targets.onLevelRenderStart();
            targets.copyPreTranslucentDepth();
            inputs.afterFinal();
            assertEquals(0, received.get(1).depthBeforeHandTexture());
            assertEquals(targets.getDepthTextureNoTranslucents().getTextureId(), received.get(1).depthBeforeTranslucentsTexture());
            assertEquals(0, targets.getCreatedTargetCount(), "Depth snapshots need no color textures");
            var scene = new TemporalDirectives(0, -1, -1, Coverage.CAMERA, -1, 0, -1, ColorSpace.LINEAR, null);
            var declined = new FinalPassInputs(scene, targets, IntSets.singleton(0), uniforms);
            assertEquals(1, targets.getCreatedTargetCount(), "The scene and reactive mask share colortex0");
            declined.beforeFinal();
            assertEquals(targets.get(0).getAltTexture(), received.get(2).colorTexture());
            assertEquals(ColorSpace.LINEAR, received.get(2).colorSpace());
            declined.afterFinal();
            assertEquals(0, received.get(3).colorTexture());
            assertEquals(ColorSpace.UNKNOWN, received.get(3).colorSpace());
            assertEquals(targets.get(0).getAltTexture(), received.get(3).reactiveMaskTexture());
            var unavailable = new TemporalDirectives(1, -1, -1, Coverage.CAMERA, -1, -1, -1, ColorSpace.UNKNOWN, null);
            assertThrows(IllegalArgumentException.class, () -> new FinalPassInputs(unavailable, targets, IntSets.EMPTY_SET, uniforms));
            var badMotion = new TemporalDirectives(-1, 0, -1, Coverage.CAMERA, -1, -1, -1, ColorSpace.UNKNOWN, null);
            var badExposure = new TemporalDirectives(-1, -1, -1, Coverage.CAMERA, 0, -1, -1, ColorSpace.UNKNOWN, null);
            assertThrows(IllegalArgumentException.class, () -> new FinalPassInputs(badMotion, targets, IntSets.EMPTY_SET, uniforms));
            assertThrows(IllegalArgumentException.class, () -> new FinalPassInputs(badExposure, targets, IntSets.EMPTY_SET, uniforms));
        } finally {
            WorldViewBridge.setView(previous);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            targets.destroy();
            depth.destroy();
        }
    }

    private static void writeColor(RenderTarget target, int texture, float red) {
        FloatBuffer pixels = BufferUtils.createFloatBuffer(target.getWidth() * target.getHeight() * 4);
        while (pixels.hasRemaining()) pixels.put(red).put(0).put(0).put(1);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, target.getWidth(), target.getHeight(),
            GL11.GL_RGBA, GL11.GL_FLOAT, pixels.flip());
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
    }

    private static FloatBuffer sample(int texture, int x, int y) {
        GlFramebuffer probe = new GlFramebuffer();
        try {
            probe.addColorAttachment(0, texture);
            probe.bindAsReadBuffer();
            FloatBuffer pixel = BufferUtils.createFloatBuffer(4);
            GLSMFramebuffer.glReadPixels(x, y, 1, 1, GL11.GL_RGBA, GL11.GL_FLOAT, pixel);
            return pixel;
        } finally {
            probe.destroy();
        }
    }
}

package net.coderbot.iris.rendertarget;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryStack;
import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureResources;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntSets;
import it.unimi.dsi.fastutil.objects.Object2ObjectMaps;
import net.coderbot.iris.gl.framebuffer.GlFramebuffer;
import net.coderbot.iris.gl.image.ImageHolder;
import net.coderbot.iris.gl.program.ProgramBuilder;
import net.coderbot.iris.gl.program.ProgramSamplers;
import net.coderbot.iris.gl.shader.ProgramCreator;
import net.coderbot.iris.gl.texture.DepthBufferFormat;
import net.coderbot.iris.gl.texture.InternalTextureFormat;
import net.coderbot.iris.gl.texture.TextureType;
import net.coderbot.iris.gl.texture.TextureWrapper;
import net.coderbot.iris.gl.texture.TextureScaleOverride;
import net.coderbot.iris.pipeline.ClearPassCreator;
import net.coderbot.iris.samplers.IrisImages;
import net.coderbot.iris.samplers.IrisSamplers;
import net.coderbot.iris.uniforms.CapturedRenderingState;
import net.coderbot.iris.shaderpack.PackDirectives;
import net.coderbot.iris.shaderpack.ProgramSet;
import net.coderbot.iris.shaderpack.ShaderPack;
import net.coderbot.iris.shaderpack.ShaderProperties;
import net.coderbot.iris.shaderpack.include.AbsolutePackPath;
import org.joml.Vector4f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.mockito.ArgumentCaptor;
import org.mockito.MockMakers;

import java.util.HashSet;
import java.util.Set;
import java.util.function.IntSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class RenderTargetsAllocationGLTest extends GLStateManagerIntegrationFixture {
    private PackDirectives directives;
    private DepthTexture depth;
    private RenderTargets targets;

    @BeforeAll
    static void initializeGlsm() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.markSplashComplete("RenderTargetsAllocationGLTest");
        var caps = GL.getCapabilities();
        RenderSystem.initializeGlslCapabilityForTesting(caps.OpenGL43 ? 430 : 150);
        RenderSystem.initializeFormatFallbackSupportForTesting(caps.OpenGL31, caps.OpenGL30);
    }

    @BeforeEach
    void createTargets() {
        var properties = ShaderProperties.empty();
        properties.getTextureScaleOverrides().put("colortex31", new TextureScaleOverride("0.5", "0.5"));
        var programs = new ProgramSet(AbsolutePackPath.fromAbsolutePath("/"), path -> switch (path.getPathString()) {
            case "/composite.vsh" -> "void main() {}";
            case "/composite.fsh" -> """
                const int colortex5Format = RGBA8;
                const int colortex31Format = RGBA16F;
                const bool colortex31Clear = false;
                const bool colortex17Clear = false;
                const vec4 colortex17ClearColor = vec4(0.75, 0.0, 0.0, 1.0);
                void main() {}
                """;
            default -> null;
        }, properties, mock(ShaderPack.class, withSettings().mockMaker(MockMakers.SUBCLASS)));
        directives = programs.getPackDirectives();
        depth = new DepthTexture(8, 6, DepthBufferFormat.DEPTH24);
        targets = new RenderTargets(depth, 8, 6, depth.getTextureId(), 0, DepthBufferFormat.DEPTH24, directives);
    }

    @AfterEach
    void releaseTargets() {
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        targets.destroy();
        depth.destroy();
    }

    @Test
    void failedDepthCopySetupReleasesAttachmentsAndPreservesSceneDepth() {
        int scene = depth.getTextureId();
        var textures = new IntArrayList();
        var framebuffers = new IntArrayList();
        var stack = MemoryStack.stackGet();
        var failure = new OutOfMemoryError("Depth framebuffer draw buffer allocation failed");
        try (var capture = mockStatic(CaptureResources.class); var allocator = mockStatic(MemoryStack.class)) {
            capture.when(() -> CaptureResources.created(anyString(), anyInt())).thenAnswer(call -> {
                String type = call.getArgument(0);
                int id = call.getArgument(1);
                if (type.equals("texture")) textures.add(id);
                if (type.equals("framebuffer")) framebuffers.add(id);
                return id;
            });
            allocator.when(MemoryStack::stackPush).thenAnswer(call -> {
                if (framebuffers.size() > 1) throw failure;
                return stack.push();
            });
            assertSame(failure, assertThrows(OutOfMemoryError.class,
                () -> new RenderTargets(depth, 8, 6, scene, 0, DepthBufferFormat.DEPTH24, directives)));
        }
        assertEquals(0, failure.getSuppressed().length);
        int next = GLSMTextures.glGenTextures();
        try {
            System.out.printf("[IrisDepthCleanup] scene=%d textures=%s framebuffers=%s%n", scene, textures, framebuffers);
            assertFalse(textures.isEmpty());
            for (int id : framebuffers) assertFalse(GL30.glIsFramebuffer(id), "Leaked framebuffer " + id);
            for (int id : textures) assertFalse(GL11.glIsTexture(id), "Leaked depth texture " + id);
            assertTrue(GL11.glIsTexture(scene));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLSMTextures.glDeleteTextures(next);
        }
    }

    @Test
    void metadataAndResizeLeaveUnusedTexturesUnallocated() {
        var settings = directives.getRenderTargetDirectives();
        assertEquals(InternalTextureFormat.RGBA16F, targets.getColorFormat(31));
        assertTrue(ClearPassCreator.createClearPasses(targets, true, settings).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> targets.getOrCreate(32));
        assertEquals(0, targets.getAllocatedCount());

        var main = targets.createColorFramebuffer(IntSets.singleton(31), new int[]{31});
        var alt = targets.createColorFramebuffer(IntSets.EMPTY_SET, new int[]{31});
        var target = targets.get(31);
        assertEquals(4, target.getWidth());
        assertEquals(3, target.getHeight());
        assertEquals(target.getMainTexture(), main.getColorAttachment(0));
        assertEquals(target.getAltTexture(), alt.getColorAttachment(0));
        assertTrue(ClearPassCreator.createClearPasses(targets, false, settings).isEmpty());
        assertEquals(2, ClearPassCreator.createClearPasses(targets, true, settings).size());

        depth.resize(14, 10, DepthBufferFormat.DEPTH24);
        assertTrue(targets.resizeIfNeeded(1, depth.getTextureId(), 14, 10, DepthBufferFormat.DEPTH24, directives));
        assertSame(target, targets.getOrCreate(31));
        assertEquals(7, target.getWidth());
        assertEquals(5, target.getHeight());
        assertTrue(main.isComplete());
        assertTrue(alt.isComplete());
        assertEquals(1, targets.getAllocatedCount());
        assertEquals(14, targets.getOrCreate(17).getWidth());
        assertNull(targets.get(0));
    }

    @Test
    void linkingAfterSetupInitializesBothSidesWithoutDisturbingHistoryOrBindings() {
        var history = targets.createColorFramebuffer(IntSets.singleton(31), new int[]{31});
        var previousRead = targets.createColorFramebuffer(IntSets.EMPTY_SET, new int[]{31});
        history.bindAsDrawBuffer();
        previousRead.bindAsReadBuffer();
        GLSMBlend.glClearColor(0.25f, 0, 0, 1);
        GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
        targets.onFullClear();
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, depth.getTextureId());
        GLSMAttribStack.glPushAttrib(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_SCISSOR_BIT);
        try {
            GLSMRasterizer.glScissor(1, 1, 2, 2);
            GLSMRasterizer.enableScissorTest();
            GLSMBlend.glColorMask(false, false, false, false);
            targets.getOrCreate(17);
            assertFalse(targets.isFullClearRequired());
            assertTrue(GL11.glIsEnabled(GL11.GL_SCISSOR_TEST));
            assertFalse(GLStateManager.getColorMask().red);
            assertEquals(depth.getTextureId(), GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
            assertEquals(previousRead.getId(), GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING));
            assertEquals(history.getId(), GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
        } finally {
            GLSMAttribStack.glPopAttrib();
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        }
        assertEquals(0.25f, readRed(history));
        assertEquals(0.75f, readRed(targets.createClearFramebuffer(true, new int[]{17})), 0.005f);
        assertEquals(0.75f, readRed(targets.createClearFramebuffer(false, new int[]{17})), 0.005f);
        assertEquals(2, targets.getAllocatedCount());
    }

    @Test
    void latePrimaryColorUsesTheNewWorldFogBeforeLegacyFogSetup() {
        var fog = CapturedRenderingState.INSTANCE.getFogColor();
        double previous = fog.x;
        try {
            fog.x = GLStateManager.getFogColor().x > 0.5 ? 0.2 : 0.8;
            targets.onFullClear();
            targets.getOrCreate(0);
            assertEquals(fog.x, readRed(targets.createClearFramebuffer(true, new int[]{0})), 0.005);
            assertEquals(fog.x, readRed(targets.createClearFramebuffer(false, new int[]{0})), 0.005);
        } finally {
            fog.x = previous;
        }
    }

    private static float readRed(GlFramebuffer framebuffer) {
        framebuffer.bindAsReadBuffer();
        var pixel = BufferUtils.createFloatBuffer(4);
        GLSMFramebuffer.glReadPixels(0, 0, 1, 1, GL11.GL_RGBA, GL11.GL_FLOAT, pixel);
        return pixel.get(0);
    }

    @Test
    void samplingAndDrawingUseLessColorStorageAndFewerClearsThanEagerAllocation() {
        int program = ProgramBuilder.compileGraphics("target_allocation", null, """
            #version 150
            void main() {
                vec2 corner = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
                gl_Position = vec4(corner * 2.0 - 1.0, 0.0, 1.0);
            }
            """, null, null, null, """
            #version 150
            uniform sampler2D colortex0, gaux1;
            out vec4 result;
            void main() {
                result = (texture(colortex0, vec2(0.5)) + 1.0 - texture(gaux1, vec2(0.5))) * 0.5;
            }
            """, GLSMPrograms::glShaderSource, ProgramCreator::bindDefaultAttributes);
        int vao = GLSMVertexInput.glGenVertexArrays();
        try {
            GLSMPrograms.glUseProgram(program);
            GLSMVertexInput.glBindVertexArray(vao);
            // Actinium 44661ae04 allocated colortex0 through colortex15 when loading the pack.
            var eager = measureLayout(program, 16);
            var onDemand = measureLayout(program, 0);
            onDemand.initial.assertSmallerThan(eager.initial);
            onDemand.resized.assertSmallerThan(eager.resized);
        } finally {
            GLSMVertexInput.glBindVertexArray(0);
            GLSMVertexInput.glDeleteVertexArrays(vao);
            GLSMPrograms.glUseProgram(0);
            GLSMPrograms.glDeleteProgram(program);
        }
    }

    private record Layout(Usage initial, Usage resized) {}

    private record Usage(Set<Integer> textures, long texels, long bytes, int fullClears, int frameClears) {
        void assertSmallerThan(Usage eager) {
            assertTrue(textures.size() < eager.textures.size());
            assertTrue(texels < eager.texels);
            assertTrue(bytes < eager.bytes);
            assertTrue(fullClears < eager.fullClears);
            assertTrue(frameClears < eager.frameClears);
        }
    }

    private Layout measureLayout(int program, int preallocate) {
        int width = 1280;
        int height = 720;
        String strategy = preallocate == 0 ? "onDemand" : "eager" + preallocate;
        var scene = new DepthTexture(width, height, DepthBufferFormat.DEPTH24);
        var buffers = new RenderTargets(scene, width, height, scene.getTextureId(), 0, DepthBufferFormat.DEPTH24, directives);
        Layout layout;
        try {
            for (int index = 0; index < preallocate; index++) buffers.getOrCreate(index);
            var builder = ProgramSamplers.builder(program, IrisSamplers.COMPOSITE_RESERVED_TEXTURE_UNITS);
            IrisSamplers.addRenderTargetSamplers(builder, () -> IntSets.EMPTY_SET, buffers, true, null);
            var samplers = builder.build();
            var output = buffers.createColorFramebuffer(IntSets.singleton(2), new int[]{2});
            var initial = drawAndMeasure(strategy, buffers, output, samplers);
            var active = Set.of(boundTexture(program, "colortex0"), boundTexture(program, "gaux1"), output.getColorAttachment(0));
            assertTrue(initial.textures.containsAll(active));
            assertEquals(Math.max(preallocate, active.size()), buffers.getAllocatedCount());

            scene.resize(width / 2, height / 2, DepthBufferFormat.DEPTH24);
            assertTrue(buffers.resizeIfNeeded(1, scene.getTextureId(), width / 2, height / 2, DepthBufferFormat.DEPTH24, directives));
            var resized = drawAndMeasure(strategy, buffers, output, samplers);
            assertEquals(initial.textures, resized.textures);
            assertTrue(resized.bytes < initial.bytes);
            layout = new Layout(initial, resized);
        } finally {
            ProgramSamplers.clearActiveSamplers();
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            buffers.destroy();
            scene.destroy();
        }

        // The next texture allocation flushes GLSM's deferred deletes before binding a new name.
        int next = GLSMTextures.glGenTextures();
        try {
            for (int texture : layout.resized.textures) assertFalse(GL11.glIsTexture(texture));
            System.out.printf("[IrisRenderTargets] strategy=%s reusedOnResize=%d releasedOnSwitch=%d%n",
                strategy, layout.initial.textures.size(), layout.resized.textures.size());
        } finally {
            GLSMTextures.glDeleteTextures(next);
        }
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        return layout;
    }

    private Usage drawAndMeasure(String strategy, RenderTargets buffers, GlFramebuffer output, ProgramSamplers samplers) {
        var textures = new HashSet<Integer>();
        for (int index = 0; index < buffers.getRenderTargetCount(); index++) {
            var target = buffers.get(index);
            if (target == null) continue;
            assertTrue(textures.add(target.getMainTexture()));
            assertTrue(textures.add(target.getAltTexture()));
        }
        assertEquals(buffers.getAllocatedCount() * 2, textures.size());
        long texels = 0;
        long bytes = 0;
        for (int texture : textures) {
            assertTrue(GL11.glIsTexture(texture));
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
            assertEquals(GL11.GL_RGBA8, levelParameter(GL11.GL_TEXTURE_INTERNAL_FORMAT));
            int width = levelParameter(GL11.GL_TEXTURE_WIDTH);
            int height = levelParameter(GL11.GL_TEXTURE_HEIGHT);
            assertEquals(buffers.getCurrentWidth(), width);
            assertEquals(buffers.getCurrentHeight(), height);
            int bits = levelParameter(GL11.GL_TEXTURE_RED_SIZE) + levelParameter(GL11.GL_TEXTURE_GREEN_SIZE)
                + levelParameter(GL11.GL_TEXTURE_BLUE_SIZE) + levelParameter(GL11.GL_TEXTURE_ALPHA_SIZE);
            texels += (long) width * height;
            bytes += (long) width * height * bits / Byte.SIZE;
        }
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        int fullClears = executeClears(buffers, true, textures);
        buffers.onFullClear();
        int frameClears = executeClears(buffers, false, textures);
        output.bind();
        samplers.update();
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        assertEquals(0.75f, readRed(output), 0.005f);
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        System.out.printf("[IrisRenderTargets] driver=%s strategy=%s world=%dx%d format=RGBA8 maxDrawBuffers=%d "
                + "textures=%d level0Texels=%d level0Bytes=%d fullClearPasses=%d frameClearPasses=%d%n",
            GL11.glGetString(GL11.GL_RENDERER), strategy, buffers.getCurrentWidth(), buffers.getCurrentHeight(),
            GL11.glGetInteger(GL20.GL_MAX_DRAW_BUFFERS), textures.size(), texels, bytes, fullClears, frameClears);
        return new Usage(textures, texels, bytes, fullClears, frameClears);
    }

    private static int levelParameter(int parameter) {
        return GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, parameter);
    }

    private int executeClears(RenderTargets buffers, boolean full, Set<Integer> textures) {
        var passes = ClearPassCreator.createClearPasses(buffers, full, directives.getRenderTargetDirectives());
        var cleared = new HashSet<Integer>();
        int limit = GL11.glGetInteger(GL20.GL_MAX_DRAW_BUFFERS);
        for (var pass : passes) {
            pass.execute(new Vector4f(0.5f, 0, 0, 1));
            for (int slot = 0; slot < limit; slot++) {
                int attachment = GL11.glGetInteger(GL20.GL_DRAW_BUFFER0 + slot);
                if (attachment == GL11.GL_NONE) break;
                assertTrue(cleared.add(GL30.glGetFramebufferAttachmentParameteri(GL30.GL_DRAW_FRAMEBUFFER,
                    attachment, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME)));
            }
            buffers.destroyFramebuffer(pass.getFramebuffer());
        }
        assertEquals(textures, cleared);
        return passes.size();
    }

    @Test
    void depthCopiesFollowLinkedSamplersAndTheActiveTemporalView() {
        int program = ProgramBuilder.compileGraphics("world_depth", null,
            "#version 150\nvoid main() { gl_Position = vec4(0.0); }", null, null, null, """
                #version 150
                uniform sampler2D depthtex0, depthtex1, depthtex2;
                out vec4 color;
                void main() { color = texelFetch(depthtex1, ivec2(0), 0); }
                """, GLSMPrograms::glShaderSource, ProgramCreator::bindDefaultAttributes);
        var view = mock(WorldView.class, withSettings().mockMaker(MockMakers.PROXY));
        var previous = WorldViewBridge.setView(view);
        try {
            var custom = new TextureWrapper(depth::getTextureId, TextureType.TEXTURE_2D);
            var overridden = ProgramSamplers.customTextureSamplerInterceptor(
                ProgramSamplers.builder(program, IrisSamplers.WORLD_RESERVED_TEXTURE_UNITS),
                Object2ObjectMaps.singleton("depthtex1", custom));
            IrisSamplers.addWorldDepthSamplers(overridden, targets);
            copyDepthForView();
            assertEquals(0, targets.depthBeforeHand());
            assertEquals(0, targets.depthBeforeTranslucents());

            IrisSamplers.addCompositeSamplers(ProgramSamplers.builder(program, IrisSamplers.COMPOSITE_RESERVED_TEXTURE_UNITS), targets);
            copyDepthForView();
            assertEquals(0, targets.depthBeforeHand());
            assertEquals(targets.getDepthTextureNoTranslucents().getTextureId(), targets.depthBeforeTranslucents());

            when(view.temporalActive()).thenReturn(true);
            copyDepthForView();
            assertEquals(targets.getDepthTextureNoHand().getTextureId(), targets.depthBeforeHand());
            assertEquals(targets.getDepthTextureNoTranslucents().getTextureId(), targets.depthBeforeTranslucents());
        } finally {
            WorldViewBridge.setView(previous);
            GLSMPrograms.glDeleteProgram(program);
        }
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    private void copyDepthForView() {
        targets.onLevelRenderStart();
        targets.capturePreHandDepth();
        targets.capturePreTranslucentDepth();
    }

    @Test
    void linkedSamplersAndImagesAllocateOnlyTheTargetsTheyRead() {
        int program = ProgramBuilder.compileGraphics("sparse_targets", null,
            "#version 150\nvoid main() { gl_Position = vec4(0); }", null, null, null, """
                #version 150
                uniform sampler2D gaux1, colortex28, colortex30;
                out vec4 result;
                void main() {
                    result = texture(gaux1, vec2(0)) + texture(colortex28, vec2(0)) + texture(colortex30, vec2(0));
                }
                """, GLSMPrograms::glShaderSource, ProgramCreator::bindDefaultAttributes);
        try {
            var custom = new TextureWrapper(depth::getTextureId, TextureType.TEXTURE_2D);
            var builder = ProgramSamplers.builder(program, IrisSamplers.WORLD_RESERVED_TEXTURE_UNITS);
            var samplers = ProgramSamplers.customTextureSamplerInterceptor(builder, Object2ObjectMaps.singleton("colortex28", custom));
            IrisSamplers.addRenderTargetSamplers(samplers, () -> IntSets.singleton(30), targets, false, null);
            GLSMPrograms.glUseProgram(program);
            builder.build().update();
            assertEquals(2, targets.getAllocatedCount());
            assertEquals(targets.get(4).getMainTexture(), boundTexture(program, "gaux1"));
            assertEquals(targets.get(30).getAltTexture(), boundTexture(program, "colortex30"));
            assertEquals(depth.getTextureId(), boundTexture(program, "colortex28"));
            assertNull(targets.get(28));

            var images = mock(ImageHolder.class, withSettings().mockMaker(MockMakers.PROXY));
            when(images.hasImage("colorimg31")).thenReturn(true);
            IrisImages.addRenderTargetImages(images, () -> IntSets.singleton(31), targets);
            var image = ArgumentCaptor.forClass(IntSupplier.class);
            verify(images).addTextureImage(image.capture(), eq(InternalTextureFormat.RGBA16F), eq("colorimg31"));
            assertEquals(targets.get(31).getAltTexture(), image.getValue().getAsInt());
            assertEquals(3, targets.getAllocatedCount());
        } finally {
            ProgramSamplers.clearActiveSamplers();
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMPrograms.glUseProgram(0);
            GLSMPrograms.glDeleteProgram(program);
        }
    }

    private static int boundTexture(int program, String name) {
        int unit = GL20.glGetUniformi(program, GL20.glGetUniformLocation(program, name));
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + unit);
        return GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
    }
}

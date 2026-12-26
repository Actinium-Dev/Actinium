package com.gtnewhorizons.angelica.glsm;

import com.dhj.actinium.render.CloudProgramFixture;
import com.dhj.actinium.startup.CoreProfileDisplayCreator;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.backend.WindowBackends;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMInitConfig;
import com.gtnewhorizons.angelica.glsm.streaming.TessellatorStreamingDrawer;
import com.gtnewhorizons.angelica.glsm.texture.TextureInfoCache;
import com.gtnewhorizons.angelica.lwjgl3.GlesTextureClearFixture;
import com.gtnewhorizons.angelica.lwjgl3.Lwjgl3GLRenderBackend;
import dhj.embeddedt.embeddium.impl.gl.array.GlVertexArray;
import dhj.embeddedt.embeddium.impl.gl.attribute.GlVertexAttributeBinding;
import dhj.embeddedt.embeddium.impl.gl.buffer.GlBufferMapFlags;
import dhj.embeddedt.embeddium.impl.gl.buffer.GlBufferUsage;
import dhj.embeddedt.embeddium.impl.gl.device.CommandList;
import dhj.embeddedt.embeddium.impl.gl.device.DirectMultiDrawBatch;
import dhj.embeddedt.embeddium.impl.gl.device.RenderDevice;
import dhj.embeddedt.embeddium.impl.gl.tessellation.GlVertexArrayTessellation;
import dhj.embeddedt.embeddium.impl.gl.tessellation.TessellationBinding;
import dhj.embeddedt.embeddium.impl.gl.util.EnumBitField;
import dhj.embeddedt.embeddium.impl.render.chunk.DefaultChunkRenderer;
import dhj.embeddedt.embeddium.impl.render.chunk.RenderPassConfiguration;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderInterface;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderOptions;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderTextureSlot;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.Material;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.parameters.AlphaCutoffParameter;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkMeshFormats;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexEncoder;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSets;
import net.coderbot.iris.gl.framebuffer.GlFramebuffer;
import net.coderbot.iris.gl.image.GlImage;
import net.coderbot.iris.gl.image.ImageInformation;
import net.coderbot.iris.gl.program.ComputeProgram;
import net.coderbot.iris.gl.program.Program;
import net.coderbot.iris.gl.program.ProgramBuilder;
import net.coderbot.iris.gl.shader.GlShader;
import net.coderbot.iris.gl.shader.ShaderType;
import net.coderbot.iris.gl.shader.StandardMacros;
import net.coderbot.iris.gl.texture.DepthBufferFormat;
import net.coderbot.iris.gl.texture.InternalTextureFormat;
import net.coderbot.iris.gl.texture.TextureType;
import net.coderbot.iris.gl.texture.PixelType;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.coderbot.iris.pipeline.transform.PatchShaderType;
import net.coderbot.iris.pipeline.transform.RwImageStoreExtractor;
import net.coderbot.iris.pipeline.transform.SamplerToStorageImageRewriter;
import net.coderbot.iris.pipeline.transform.TransformPatcher;
import net.coderbot.iris.rendertarget.DepthTexture;
import net.coderbot.iris.rendertarget.RenderTarget;
import net.coderbot.iris.rendertarget.RenderTargets;
import net.coderbot.iris.samplers.IrisImages;
import net.coderbot.iris.shaderpack.PackDirectivesFixtures;
import net.coderbot.iris.shaderpack.ProgramSet;
import net.coderbot.iris.shaderpack.ShaderPack;
import net.coderbot.iris.shaderpack.ShaderProperties;
import net.coderbot.iris.shaderpack.include.AbsolutePackPath;
import net.coderbot.iris.shaderpack.texture.TextureStage;
import net.coderbot.iris.shadows.ShadowRenderTargets;
import net.minecraftforge.common.ForgeEarlyConfig;
import org.joml.Matrix4f;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.LWJGLException;
import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.DisplayEvents;
import org.lwjgl.opengl.DisplayMode;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL21C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL33C;
import org.lwjgl.opengl.GL42C;
import org.lwjgl.opengl.GL43C;
import org.lwjgl.opengl.GLContext;
import org.lwjgl.opengl.PixelFormat;
import org.lwjgl.opengl.SharedDrawable;
import org.lwjgl.sdl.SDLVideo;
import org.lwjgl.system.JNI;
import org.lwjgl.system.MemoryStack;
import org.mockito.MockMakers;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.FutureTask;

import static com.mitchej123.lwjgl.LWJGLServiceProvider.LWJGL;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.system.MemoryUtil.memAddress;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.withSettings;

class GlesIntegrationTest {
    private static final int SIZE = 64;
    private static final int BLACK = 0x000000ff;
    private static boolean glsmInitialized;
    private static int framebuffer;
    private static int colorAttachment;

    @BeforeAll
    static void initialize() throws LWJGLException {
        WindowBackends.useSdl();
        ForgeEarlyConfig.windowStartIconified = true;
        Display.setDisplayMode(new DisplayMode(SIZE, SIZE));
        if (CoreProfileDisplayCreator.launcherControlsGlContext()) {
            // Simulate an Android launcher replacing the requested desktop profile with GLES.
            DisplayEvents.addPreWindowCreateListener(window -> {
                assertTrue(SDLVideo.SDL_GL_SetAttribute(SDLVideo.SDL_GL_CONTEXT_FLAGS, 0));
                assertTrue(SDLVideo.SDL_GL_SetAttribute(SDLVideo.SDL_GL_CONTEXT_PROFILE_MASK, SDLVideo.SDL_GL_CONTEXT_PROFILE_ES));
                assertTrue(SDLVideo.SDL_GL_SetAttribute(SDLVideo.SDL_GL_CONTEXT_MAJOR_VERSION, 3));
                assertTrue(SDLVideo.SDL_GL_SetAttribute(SDLVideo.SDL_GL_CONTEXT_MINOR_VERSION, 2));
            });
        }
        CoreProfileDisplayCreator.create(new PixelFormat().withStencilBits(8));
        assertTrue(Display.isCurrent());
        assertTrue(GLContext.getCapabilities().OpenGL31);
        assertSame(GLStateManager.primaryContext(), GLStateManager.ctx());
        assertEquals(SDLVideo.SDL_GL_GetCurrentContext(), GLStateManager.getBoundContextHandle());
        String version = GL11C.glGetString(GL11C.GL_VERSION);
        assertTrue(version != null && version.startsWith("OpenGL ES 3.2"), () -> "Expected GLES 3.2, got " + version);
        System.out.println(version + " / " + GL11C.glGetString(GL11C.GL_RENDERER));

        assertInstanceOf(Lwjgl3GLRenderBackend.class, BackendManager.RENDER_BACKEND);
        GLStateManagerIntegrationFixture.routeVertexFormats(true);
        GLStateManager.initialize(GLSMInitConfig.builder().displaySize(SIZE, SIZE)
            .directDrawer(TessellatorStreamingDrawer::drawDirect).build());
        glsmInitialized = true;
        GLStateManager.setRunningSplash(false);
        GLStateManager.markSplashComplete("GlesIntegrationTest");
        assertTrue(RenderSystem.isGLES());
        assertNoDriverError();

        colorAttachment = createTexture(SIZE, SIZE, null);
        framebuffer = GLSMFramebuffer.glGenFramebuffers();
        GLSMFramebuffer.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, framebuffer);
        GLSMFramebuffer.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0,
            GL11C.GL_TEXTURE_2D, colorAttachment, 0);
        assertEquals(GL30C.GL_FRAMEBUFFER_COMPLETE, GLSMFramebuffer.glCheckFramebufferStatus(GL30C.GL_FRAMEBUFFER));
        GLSMTextures.glBindTexture(GL11C.GL_TEXTURE_2D, 0);
        assertNoDriverError();
    }

    @AfterEach
    void checkDriverError() {
        assertNoDriverError();
    }

    @Test
    void celeritasUnmapsAndRemapsAnUploadBuffer() {
        RenderDevice.enterManagedCode();
        try (var commands = RenderDevice.INSTANCE.createCommandList()) {
            var buffer = commands.createMutableBuffer();
            try {
                commands.allocateStorage(buffer, Integer.BYTES, GlBufferUsage.STREAM_DRAW);
                var mapping = commands.mapBuffer(buffer, 0, Integer.BYTES, EnumBitField.of(GlBufferMapFlags.WRITE));
                int uploaded = 0x715a3328;
                mapping.getMemoryBuffer().putInt(0, uploaded);
                commands.unmap(mapping);
                assertTrue(mapping.isDisposed());

                var readback = commands.mapBuffer(buffer, 0, Integer.BYTES, EnumBitField.of(GlBufferMapFlags.READ));
                int downloaded = readback.getMemoryBuffer().getInt(0);
                commands.unmap(readback);
                assertEquals(uploaded, downloaded);
            } finally {
                commands.deleteBuffer(buffer);
            }
        } finally {
            RenderDevice.exitManagedCode();
        }
    }

    private static float samplerParameter(int sampler, int pname) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var value = stack.mallocFloat(1);
            long address = GL.getFunctionProvider().getFunctionAddress("glGetSamplerParameterfv");
            assertNotEquals(0L, address);
            JNI.callPV(sampler, pname, memAddress(value), address);
            return value.get(0);
        }
    }

    private static int divisor(int attribute) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var value = stack.mallocInt(4);
            GL20C.glGetVertexAttribiv(attribute, GL33C.GL_VERTEX_ATTRIB_ARRAY_DIVISOR, value);
            return value.get(0);
        }
    }

    @AfterAll
    static void shutdown() {
        try {
            if (glsmInitialized) {
                GLSMFramebuffer.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, 0);
                GLSMFramebuffer.glDeleteFramebuffers(framebuffer);
                GLSMTextures.glDeleteTextures(colorAttachment);
                BackendManager.shutdown();
            }
        } finally {
            if (Display.isCreated()) Display.destroy();
        }
    }

    @Test
    void splashThreadRestoresTheDisplayFunctionTableAndRenderState() throws Exception {
        long handle = SDLVideo.SDL_GL_GetCurrentContext();
        var capabilities = GL.getCapabilities();
        var legacyCaps = GLContext.getCapabilities();
        assertTrue(legacyCaps.OpenGL13 && legacyCaps.OpenGL14 && legacyCaps.OpenGL15);
        assertTrue(legacyCaps.OpenGL21 && legacyCaps.OpenGL30);
        Display.releaseContext();
        try {
            assertEquals(0L, GLStateManager.getBoundContextHandle());
            var splash = new FutureTask<Void>(() -> {
                Display.makeCurrent();
                try {
                    assertSame(capabilities, GL.getCapabilities());
                    assertSame(GLStateManager.primaryContext(), GLStateManager.ctx());
                    assertEquals(handle, GLStateManager.getBoundContextHandle());
                    assertEquals(framebuffer, GL11C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING));
                    assertNoDriverError();
                } finally {
                    Display.releaseContext();
                }
                return null;
            });
            new Thread(splash, "GLES splash").start();
            splash.get();
        } finally {
            Display.makeCurrent();
        }
        assertSame(capabilities, GL.getCapabilities());
        assertSame(legacyCaps, GLContext.getCapabilities());
        assertEquals(handle, GLStateManager.getBoundContextHandle());
    }

    @Test
    void forgeSharedDrawableSharesTexturesAndKeepsFramebufferStateLocal() throws Exception {
        var display = Display.getDrawable();
        var shared = new SharedDrawable(display);
        var displayCapabilities = GL.getCapabilities();
        clearTarget();
        display.releaseContext();
        try {
            shared.makeCurrent();
            assertNotSame(GLStateManager.primaryContext(), GLStateManager.ctx());
            assertEquals(SDLVideo.SDL_GL_GetCurrentContext(), GLStateManager.getBoundContextHandle());
            assertTrue(GL11C.glGetString(GL11C.GL_VERSION).startsWith("OpenGL ES 3.2"));
            assertTrue(GL11C.glIsTexture(colorAttachment));
            assertEquals(0, GL11C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING));
            try (var stack = MemoryStack.stackPush()) {
                var width = stack.mallocInt(1);
                var height = stack.mallocInt(1);
                assertTrue(SDLVideo.SDL_GetWindowSizeInPixels(SDLVideo.SDL_GL_GetCurrentWindow(), width, height));
                int[] bounds = {0, 0, width.get(0), height.get(0)};
                int[] actual = new int[4];
                GL11C.glGetIntegerv(GL11C.GL_VIEWPORT, actual);
                assertArrayEquals(bounds, actual, "shared drawable viewport");
                GL11C.glGetIntegerv(GL11C.GL_SCISSOR_BOX, actual);
                assertArrayEquals(bounds, actual, "shared drawable scissor");
            }
            assertNoDriverError();
            var splash = new FutureTask<Void>(() -> {
                display.makeCurrent();
                try {
                    drawQuad(1.0f, 0.0f, 0.0f);
                    assertNoDriverError();
                } finally {
                    display.releaseContext();
                }
                return null;
            });
            new Thread(splash, "Forge splash").start();
            splash.get();
            assertEquals(0, GL11C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING));
        } finally {
            shared.releaseContext();
            display.makeCurrent();
            shared.destroy();
        }
        assertSame(GLStateManager.primaryContext(), GLStateManager.ctx());
        assertSame(displayCapabilities, GL.getCapabilities());
        assertEquals(framebuffer, GL11C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING));
        assertEquals(0xff0000ff, readPixel(SIZE / 2, SIZE / 2));
    }

    @Test
    void samplerParametersBindingAndDeletionReachDriver() {
        assertTrue(RenderSystem.supportsSamplerObjects());
        int sampler = RenderSystem.genSampler();
        assertNotEquals(0, sampler);
        try {
            RenderSystem.samplerParameteri(sampler, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_LINEAR);
            BackendManager.RENDER_BACKEND.samplerParameterf(sampler, GL12C.GL_TEXTURE_MAX_LOD, 4.5f);
            RenderSystem.bindSamplerToUnit(0, sampler);
            assertTrue(BackendManager.RENDER_BACKEND.isSampler(sampler));
            assertEquals(GL11C.GL_LINEAR, samplerParameter(sampler, GL11C.GL_TEXTURE_MIN_FILTER));
            assertEquals(4.5f, samplerParameter(sampler, GL12C.GL_TEXTURE_MAX_LOD));
            assertEquals(sampler, GL11C.glGetInteger(GL33C.GL_SAMPLER_BINDING));
        } finally {
            RenderSystem.destroySampler(sampler);
        }
        assertFalse(BackendManager.RENDER_BACKEND.isSampler(sampler));
        assertEquals(0, GL11C.glGetInteger(GL33C.GL_SAMPLER_BINDING));
    }

    @Test
    void instanceAttributeDivisorsBelongToTheBoundVao() {
        int first = GLSMVertexInput.glGenVertexArrays();
        int second = GLSMVertexInput.glGenVertexArrays();
        int attribute = 5;
        try {
            GLSMVertexInput.glBindVertexArray(first);
            GLSMVertexInput.glVertexAttribDivisor(attribute, 2);
            assertEquals(2, divisor(attribute));
            GLSMVertexInput.glBindVertexArray(second);
            assertEquals(0, divisor(attribute));
            GLSMVertexInput.glVertexAttribDivisor(attribute, 1);
            assertEquals(1, divisor(attribute));
            GLSMVertexInput.glBindVertexArray(first);
            assertEquals(2, divisor(attribute));
        } finally {
            GLSMVertexInput.glBindVertexArray(0);
            GLSMVertexInput.glDeleteVertexArrays(first);
            GLSMVertexInput.glDeleteVertexArrays(second);
        }
    }

    @Test
    void compactChunkBatchDrawsBothBaseVerticesAndReturnsToTheGui() {
        clearTarget();
        RenderDevice.enterManagedCode();
        try (var commands = RenderDevice.INSTANCE.createCommandList(); var stack = MemoryStack.stackPush()) {
            var renderer = new TestChunkRenderer();
            int atlas = createTexture(1, 1, stack.malloc(4).putInt(0, 0xffffffff));
            try {
                renderer.draw(commands, stack);
                assertEquals(0xff0000ff, readPixel(SIZE / 4, SIZE / 2));
                assertEquals(0x00ff00ff, readPixel(3 * SIZE / 4, SIZE / 2));
            } finally {
                GLSMTextures.glDeleteTextures(atlas);
                renderer.delete(commands);
            }
        } finally {
            RenderDevice.exitManagedCode();
        }
        drawQuad(0.0f, 0.0f, 1.0f);
        assertEquals(0x0000ffff, readPixel(SIZE / 2, SIZE / 2));
    }

    private static final class TestChunkRenderer extends DefaultChunkRenderer {
        TestChunkRenderer() {
            super(RenderDevice.INSTANCE, new RenderPassConfiguration<>(Map.of(), Map.of(), null, null, null), null);
        }

        @Override
        protected void configureShaderInterface(ChunkShaderInterface shader) {
            shader.setProjectionMatrix(new Matrix4f());
            shader.setModelViewMatrix(new Matrix4f());
            shader.setRegionOffset(0, 0, 0);
            shader.setTextureSlot(ChunkShaderTextureSlot.BLOCK, 0);
            shader.setTextureSlot(ChunkShaderTextureSlot.LIGHT, 0);
        }

        void draw(CommandList commands, MemoryStack stack) {
            var pass = TerrainRenderPass.builder().name("cutout").vertexType(ChunkMeshFormats.COMPACT)
                .primitiveType(QuadPrimitiveType.TRIANGULATED).fragmentDiscard(true).build();
            var program = createShader("blocks/block_layer_opaque", new ChunkShaderOptions(List.of(), pass));
            var vertices = commands.createMutableBuffer();
            var indices = commands.createMutableBuffer();
            var batch = new DirectMultiDrawBatch(2);
            var format = pass.vertexType().getVertexFormat();
            var attributes = new GlVertexAttributeBinding[format.getAttributes().size()];
            int index = 0;
            for (var attribute : format.getAttributes()) {
                attributes[index] = new GlVertexAttributeBinding(index, attribute);
                index++;
            }
            var tessellation = new GlVertexArrayTessellation(new GlVertexArray(), new TessellationBinding[] {
                TessellationBinding.forVertexBuffer(vertices, attributes), TessellationBinding.forElementBuffer(indices)
            });
            try {
                var data = stack.calloc(8 * format.getStride());
                var material = new Material(pass, AlphaCutoffParameter.ZERO, false);
                var encoder = pass.vertexType().createEncoder();
                for (int side = 0; side < 2; side++) {
                    var quad = ChunkVertexEncoder.Vertex.uninitializedQuad();
                    for (int i = 0; i < quad.length; i++) {
                        quad[i].x = side - (i < 2 ? 1 : 0);
                        quad[i].y = i == 1 || i == 2 ? -1 : 1;
                        quad[i].color = side == 0 ? 0xff0000ff : 0xff00ff00;
                    }
                    encoder.writePrimitive(memAddress(data) + (long) side * 4 * format.getStride(), material, quad, 0);
                    batch.appendDrawCommand(side * 4, 6, 0);
                }
                commands.uploadData(vertices, data, GlBufferUsage.STATIC_DRAW);
                var elements = stack.ints(0, 1, 2, 2, 3, 0);
                commands.uploadData(indices, memAddress(elements), elements.remaining() * Integer.BYTES, GlBufferUsage.STATIC_DRAW);
                tessellation.init(commands);
                program.bind();
                var shader = program.getInterface();
                shader.setupState(pass);
                try {
                    configureShaderInterface(shader);
                    batch.execute(commands, tessellation, shader.getPrimitiveType());
                } finally {
                    shader.restoreState();
                }
            } finally {
                program.unbind();
                program.delete();
                commands.deleteTessellation(tessellation);
                batch.delete();
                commands.deleteBuffer(vertices);
                commands.deleteBuffer(indices);
            }
        }
    }

    @Test
    void fixedFunctionDrawSurvivesCeleritasProgramUnbind() {
        clearTarget();
        drawQuad(1.0f, 0.0f, 0.0f);
        assertEquals(0xff0000ff, readPixel(SIZE / 2, SIZE / 2));

        LWJGL.glUseProgram(0);
        drawQuad(0.0f, 1.0f, 0.0f);
        assertEquals(0x00ff00ff, readPixel(SIZE / 2, SIZE / 2));
    }

    @Test
    void cloudProgramsBindAllFourFogAndTextureVariants() {
        CloudProgramFixture.checkVariants();
        clearTarget();
        drawQuad(0.0f, 1.0f, 1.0f);
        assertEquals(0x00ffffff, readPixel(SIZE / 2, SIZE / 2));
    }

    @Test
    void uniformDefaultsSurviveLinkAndRestoreOnRelink() {
        int bound = linkedProgram("#version 330 core\nout vec4 color; void main() { color = vec4(1.0); }");
        int program = 0;
        try {
            GLSMPrograms.glUseProgram(bound);
            program = linkedProgram("""
                #version 330 core
                uniform float scale = 0.5;
                uniform vec4 tint = vec4(0.1, 0.2, 0.3, 0.4);
                uniform int count = -3;
                uniform float try = 0.625;
                uniform uint mask = 7u;
                uniform bool lit = true;
                uniform bvec2 sides = bvec2(false, true);
                uniform mat2x3 basis = mat2x3(1.0, 2.0, 3.0, 4.0, 5.0, 6.0);
                uniform float weights[] = float[3](0.25, 0.5, 0.75);
                out vec4 color;
                void main() {
                    color = tint * scale + vec4(basis * vec2(weights[0], weights[1]), weights[2]);
                    color.xy += vec2(float(count), float(mask)) * try;
                    if ((lit && sides.y) || sides.x) color.a = 1.0;
                }
                """);
            assertEquals(bound, GL11C.glGetInteger(GL20C.GL_CURRENT_PROGRAM));
            assertEquals(bound, GLSMPrograms.getActiveProgram());
            assertEquals(0.5f, GL20C.glGetUniformf(program, location(program, "scale")));
            float[] tint = new float[4];
            GL20C.glGetUniformfv(program, location(program, "tint"), tint);
            assertArrayEquals(new float[] {0.1f, 0.2f, 0.3f, 0.4f}, tint);
            assertEquals(-3, GL20C.glGetUniformi(program, location(program, "count")));
            assertEquals(0.625f, GL20C.glGetUniformf(program, location(program, "try")));
            assertEquals(7, GL20C.glGetUniformi(program, location(program, "mask")));
            assertEquals(1, GL20C.glGetUniformi(program, location(program, "lit")));
            int[] sides = new int[2];
            GL20C.glGetUniformiv(program, location(program, "sides"), sides);
            assertArrayEquals(new int[] {0, 1}, sides);
            float[] basis = new float[6];
            GL20C.glGetUniformfv(program, location(program, "basis"), basis);
            assertArrayEquals(new float[] {1, 2, 3, 4, 5, 6}, basis);
            assertEquals(0.25f, GL20C.glGetUniformf(program, location(program, "weights[0]")));
            assertEquals(0.5f, GL20C.glGetUniformf(program, location(program, "weights[1]")));
            assertEquals(0.75f, GL20C.glGetUniformf(program, location(program, "weights[2]")));

            GLSMPrograms.glUseProgram(program);
            GLSMPrograms.glUniform1f(location(program, "scale"), 2.0f);
            GLSMPrograms.glUseProgram(bound);
            GLSMPrograms.glUseProgram(program);
            assertEquals(2.0f, GL20C.glGetUniformf(program, location(program, "scale")));
            GLSMPrograms.glLinkProgram(program);
            assertLinked(program);
            assertEquals(0.5f, GL20C.glGetUniformf(program, location(program, "scale")));
            assertEquals(program, GL11C.glGetInteger(GL20C.GL_CURRENT_PROGRAM));
        } finally {
            GLSMPrograms.glUseProgram(0);
            GLSMPrograms.glDeleteProgram(program);
            GLSMPrograms.glDeleteProgram(bound);
        }
    }

    @Test
    void conflictingInitializersFailLinkUntilRecompiled() {
        int program = LWJGL.glCreateProgram();
        int vertex = LWJGL.glCreateShader(GL20C.GL_VERTEX_SHADER);
        int fragment = LWJGL.glCreateShader(GL20C.GL_FRAGMENT_SHADER);
        try {
            compile(vertex, "#version 330 core\nuniform float scale = 1.0; void main() { gl_Position = vec4(scale); }");
            compile(fragment, "#version 330 core\nuniform float scale = 2.0; out vec4 color; void main() { color = vec4(scale); }");
            LWJGL.glAttachShader(program, vertex);
            LWJGL.glAttachShader(program, fragment);
            LWJGL.glDeleteShader(vertex);
            LWJGL.glLinkProgram(program);
            assertEquals(GL11C.GL_FALSE, GL20C.glGetProgrami(program, GL20C.GL_LINK_STATUS));
            assertEquals(2, GL20C.glGetProgrami(program, GL20C.GL_ATTACHED_SHADERS));
            compile(fragment, "#version 330 core\nuniform float scale = 1.0; out vec4 color; void main() { color = vec4(scale); }");
            LWJGL.glLinkProgram(program);
            assertLinked(program);
            assertEquals(1.0f, GL20C.glGetUniformf(program, location(program, "scale")));
            GLSMPrograms.glDetachShader(program, vertex);
            assertFalse(GLSMPrograms.glIsShader(vertex));
            compile(fragment, "#version 320 es\nprecision highp float; uniform float scale; out vec4 color; void main() { color = vec4(scale); }");
            int replacement = LWJGL.glCreateShader(GL20C.GL_VERTEX_SHADER);
            try {
                compile(replacement, FULLSCREEN_VERTEX);
                LWJGL.glAttachShader(program, replacement);
                LWJGL.glLinkProgram(program);
                assertLinked(program);
                assertEquals(0.0f, GL20C.glGetUniformf(program, location(program, "scale")));
            } finally {
                LWJGL.glDeleteShader(replacement);
            }
        } finally {
            LWJGL.glDeleteProgram(program);
            LWJGL.glDeleteShader(fragment);
            if (GLSMPrograms.glIsShader(vertex)) LWJGL.glDeleteShader(vertex);
        }
    }

    private static int linkedProgram(String fragmentSource) {
        int program = GLSMPrograms.glCreateProgram();
        int vertex = GLSMPrograms.glCreateShader(GL20C.GL_VERTEX_SHADER);
        int fragment = GLSMPrograms.glCreateShader(GL20C.GL_FRAGMENT_SHADER);
        try {
            compile(vertex, FULLSCREEN_VERTEX);
            compile(fragment, fragmentSource);
            GLSMPrograms.glAttachShader(program, vertex);
            GLSMPrograms.glAttachShader(program, fragment);
            GLSMPrograms.glLinkProgram(program);
            assertLinked(program);
            return program;
        } catch (RuntimeException | Error failure) {
            GLSMPrograms.glDeleteProgram(program);
            throw failure;
        } finally {
            GLSMPrograms.glDeleteShader(vertex);
            GLSMPrograms.glDeleteShader(fragment);
        }
    }

    private static void compile(int shader, String source) {
        LWJGL.glShaderSourceSafe(shader, source);
        LWJGL.glCompileShader(shader);
        assertEquals(GL11C.GL_TRUE, GLSMPrograms.glGetShaderi(shader, GL20C.GL_COMPILE_STATUS),
            () -> GLSMPrograms.glGetShaderInfoLog(shader));
    }

    private static void assertLinked(int program) {
        assertEquals(GL11C.GL_TRUE, GLSMPrograms.glGetProgrami(program, GL20C.GL_LINK_STATUS),
            () -> GLSMPrograms.glGetProgramInfoLog(program));
    }

    private static int location(int program, String name) {
        int location = GLSMPrograms.glGetUniformLocation(program, name);
        assertNotEquals(-1, location, name);
        return location;
    }

    @Test
    void framebufferClearDecodesPackedFloatingPointRgbAtTheCurrentBufferPosition() {
        clearTarget();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            ByteBuffer pixel = stack.calloc(8).position(4);
            pixel.putInt(4, (15 << 6) | (15 << 27));
            GlesTextureClearFixture.clearRgbThroughFramebuffer(colorAttachment, GL30C.GL_UNSIGNED_INT_10F_11F_11F_REV, pixel);
            assertEquals(0xff00ffff, readPixel(0, 0));
            pixel.putInt(4, (16 << 27) | (256 << 9));
            GlesTextureClearFixture.clearRgbThroughFramebuffer(colorAttachment, GL30C.GL_UNSIGNED_INT_5_9_9_9_REV, pixel);
            assertEquals(0x00ff00ff, readPixel(0, 0));
            assertEquals(4, pixel.position());
        }
    }

    @Test
    void clientIndicesRespectBufferPositionsAndRestoreTheElementBinding() {
        final int program = linkedProgram("""
            #version 330 core
            out vec4 color;
            void main() { color = vec4(0.0, 1.0, 0.0, 1.0); }
            """);
        final int vao = GLSMVertexInput.glGenVertexArrays();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            GLSMVertexInput.glBindVertexArray(vao);
            GLSMPrograms.glUseProgram(program);
            for (int type : new int[] {GL11C.GL_UNSIGNED_BYTE, GL11C.GL_UNSIGNED_SHORT, GL11C.GL_UNSIGNED_INT}) {
                clearTarget();
                switch (type) {
                    case GL11C.GL_UNSIGNED_BYTE -> GLSMDraws.glDrawElements(GL11C.GL_TRIANGLES,
                        stack.bytes((byte) 1, (byte) 0, (byte) 1, (byte) 2).position(1));
                    case GL11C.GL_UNSIGNED_SHORT -> GLSMDraws.glDrawElements(GL11C.GL_TRIANGLES,
                        stack.shorts((short) 1, (short) 0, (short) 1, (short) 2).position(1));
                    case GL11C.GL_UNSIGNED_INT -> GLSMDraws.glDrawElements(GL11C.GL_TRIANGLES, stack.ints(1, 0, 1, 2).position(1));
                }
                assertEquals(0x00ff00ff, readPixel(SIZE / 2, SIZE / 2));
                assertEquals(0, GL11C.glGetInteger(GL15C.GL_ELEMENT_ARRAY_BUFFER_BINDING));
                assertEquals(0, GLStateManager.getBoundEBO());
            }
        } finally {
            GLSMVertexInput.glBindVertexArray(0);
            GLSMVertexInput.glDeleteVertexArrays(vao);
            GLSMPrograms.glUseProgram(0);
            GLSMPrograms.glDeleteProgram(program);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void legacyProgramsUseThePrimaryTextureMatrix(boolean explicitVertex) {
        clearTarget();
        int fragment = GLSMPrograms.glCreateShader(GL20C.GL_FRAGMENT_SHADER);
        int vertex = explicitVertex ? GLSMPrograms.glCreateShader(GL20C.GL_VERTEX_SHADER) : 0;
        int program = GLSMPrograms.glCreateProgram();
        GLSMMatrices.glMatrixMode(GL11.GL_TEXTURE);
        GLSMMatrices.glPushMatrix();
        try {
            GLSMMatrices.glLoadIdentity();
            GLSMMatrices.glTranslatef(1.0f, 0.0f, 0.0f);
            GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
            if (explicitVertex) {
                GLSMPrograms.glShaderSource(vertex, """
                    #version 120
                    void main() {
                        gl_Position = ftransform();
                        gl_TexCoord[0] = gl_TextureMatrix[0] * gl_MultiTexCoord0;
                    }
                    """);
                GLSMPrograms.glCompileShader(vertex);
                assertEquals(GL11C.GL_TRUE, GLSMPrograms.glGetShaderi(vertex, GL20C.GL_COMPILE_STATUS),
                    () -> GLSMPrograms.glGetShaderInfoLog(vertex));
                GLSMPrograms.glAttachShader(program, vertex);
            }
            GLSMPrograms.glShaderSource(fragment, """
                #version 120
                void main() { gl_FragColor = vec4(step(1.5, gl_TexCoord[0].x), 0.0, 0.0, 1.0); }
                """);
            GLSMPrograms.glCompileShader(fragment);
            GLSMPrograms.glAttachShader(program, fragment);
            GLSMPrograms.glLinkProgram(program);
            assertLinked(program);
            GLSMPrograms.glUseProgram(program);
            drawQuad(1, 1, 1);
            assertEquals(BLACK, readPixel(SIZE / 4, SIZE / 2));
            assertEquals(0xff0000ff, readPixel(3 * SIZE / 4, SIZE / 2));
        } finally {
            GLSMMatrices.glMatrixMode(GL11.GL_TEXTURE);
            GLSMMatrices.glPopMatrix();
            GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
            GLSMPrograms.glUseProgram(0);
            GLSMPrograms.glDeleteProgram(program);
            GLSMPrograms.glDeleteShader(fragment);
            if (explicitVertex) GLSMPrograms.glDeleteShader(vertex);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 70_000})
    void fragmentOnlyProgramInitializesCustomInputs(int padding) {
        clearTarget();
        int fragment = GLSMPrograms.glCreateShader(GL20C.GL_FRAGMENT_SHADER);
        int program = GLSMPrograms.glCreateProgram();
        try {
            GLSMPrograms.glShaderSource(fragment, "#version 330 core\n//" + "x".repeat(padding) + "\n" + """
                struct Pair { vec2 a; float b; };
                in vec4 own;
                in Pair pair;
                in float weights[2];
                in Block { vec3 tint; flat int id; } block;
                out vec4 color;
                void main() {
                    color = own + vec4(pair.a, pair.b, weights[1]) + vec4(block.tint, float(block.id))
                        + vec4(0.2, 0.4, 0.6, 1.0);
                }
                """);
            GLSMPrograms.glCompileShader(fragment);
            assertEquals(GL11C.GL_TRUE, GLSMPrograms.glGetShaderi(fragment, GL20C.GL_COMPILE_STATUS),
                () -> GLSMPrograms.glGetShaderInfoLog(fragment));
            GLSMPrograms.glAttachShader(program, fragment);
            GLSMPrograms.glLinkProgram(program);
            assertLinked(program);
            GLSMPrograms.glUseProgram(program);
            drawQuad(1, 1, 1);
            assertEquals(0x336699ff, readPixel(SIZE / 2, SIZE / 2));
        } finally {
            GLSMPrograms.glUseProgram(0);
            GLSMPrograms.glDeleteProgram(program);
            GLSMPrograms.glDeleteShader(fragment);
        }
    }

    @Test
    void fragmentOnlyProgramReceivesVertexColorAndTexCoords() {
        clearTarget();
        int fragment = GLSMPrograms.glCreateShader(GL20C.GL_FRAGMENT_SHADER);
        int program = GLSMPrograms.glCreateProgram();
        try {
            GLSMPrograms.glShaderSource(fragment, """
                #version 120
                void main() {
                    gl_FragColor = gl_TexCoord[0].x < 0.5 ? gl_Color : gl_Color.bgra;
                }
                """);
            GLSMPrograms.glCompileShader(fragment);
            assertEquals(GL11C.GL_TRUE, GLSMPrograms.glGetShaderi(fragment, GL20C.GL_COMPILE_STATUS),
                () -> GLSMPrograms.glGetShaderInfoLog(fragment));
            GLSMPrograms.glAttachShader(program, fragment);
            GLSMPrograms.glLinkProgram(program);
            assertEquals(GL11C.GL_TRUE, GLSMPrograms.glGetProgrami(program, GL20C.GL_LINK_STATUS),
                () -> GLSMPrograms.glGetProgramInfoLog(program));
            GLSMPrograms.glUseProgram(program);
            drawQuad(1.0f, 0.0f, 0.0f);
            assertEquals(0xff0000ff, readPixel(SIZE / 4, SIZE / 2));
            assertEquals(0x0000ffff, readPixel(3 * SIZE / 4, SIZE / 2));
        } finally {
            GLSMPrograms.glUseProgram(0);
            GLSMPrograms.glDeleteProgram(program);
            GLSMPrograms.glDeleteShader(fragment);
        }
    }

    @Test
    void untexturedFixedFunctionQuadWritesVertexColor() {
        clearTarget();
        drawQuad(1.0f, 0.0f, 1.0f);
        assertEquals(0xff00ffff, readPixel(SIZE / 2, SIZE / 2));
    }

    @Test
    void texturedFixedFunctionQuadSamplesBothTexels() {
        clearTarget();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            ByteBuffer texels = stack.bytes((byte) 255, (byte) 0, (byte) 0, (byte) 255,
                (byte) 0, (byte) 255, (byte) 255, (byte) 255);
            int texture = createTexture(2, 1, texels);
            try {
                GLSMEnable.glEnable(GL11C.GL_TEXTURE_2D);
                drawQuad(1.0f, 1.0f, 1.0f);
                assertEquals(0xff0000ff, readPixel(SIZE / 4, SIZE / 2), "Left texel");
                assertEquals(0x00ffffff, readPixel(3 * SIZE / 4, SIZE / 2), "Right texel");
            } finally {
                GLSMEnable.glDisable(GL11C.GL_TEXTURE_2D);
                GLSMTextures.glBindTexture(GL11C.GL_TEXTURE_2D, 0);
                GLSMTextures.glDeleteTextures(texture);
            }
        }
    }

    @Test
    void emulatedClipPlaneDiscardsOnlyTheEnabledHalfSpace() {
        boolean nativeClipDistance = RenderSystem.hasClipCullDistance();
        RenderSystem.initializeClipCullDistanceSupportForTesting(false);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            clearTarget();
            GLSMRasterizer.glClipPlane(GL30C.GL_CLIP_DISTANCE0 + 1, stack.doubles(0.0, 0.0, 0.0, -1.0));
            GLSMRasterizer.glClipPlane(GL30C.GL_CLIP_DISTANCE0, stack.doubles(1.0, 0.0, 0.0, 0.0));
            GLSMEnable.glEnable(GL30C.GL_CLIP_DISTANCE0);
            drawQuad(0.0f, 1.0f, 0.0f);
            assertEquals(BLACK, readPixel(SIZE / 4, SIZE / 2), "Pixels outside plane 0");
            assertEquals(0x00ff00ff, readPixel(3 * SIZE / 4, SIZE / 2), "Pixels inside plane 0, with plane 1 disabled");

            GLSMEnable.glDisable(GL30C.GL_CLIP_DISTANCE0);
            clearTarget();
            drawQuad(0.0f, 1.0f, 0.0f);
            assertEquals(0x00ff00ff, readPixel(SIZE / 4, SIZE / 2), "Pixels after disabling plane 0");
        } finally {
            GLSMEnable.glDisable(GL30C.GL_CLIP_DISTANCE0);
            RenderSystem.initializeClipCullDistanceSupportForTesting(nativeClipDistance);
        }
    }

    @Test
    void shaderMacrosParseTheCurrentEsDriverVersions() {
        String glVersion = StandardMacros.getGlVersion(GL11C.GL_VERSION);
        String glslVersion = StandardMacros.getGlVersion(GL20C.GL_SHADING_LANGUAGE_VERSION);
        assertEquals(glVersion, glslVersion);
        assertEquals(Integer.parseInt(glslVersion), RenderSystem.getMaxGlslVersion());
        assertEquals(RenderSystem.parseGlVersionString("4.6.0 NVIDIA"), RenderSystem.parseGlVersionString("4.60 NVIDIA"));
    }

    private static final String FULLSCREEN_VERTEX = """
            #version 130
            void main() {
                vec2 p = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
                gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
            }
            """;

    @ParameterizedTest
    @EnumSource(value = DepthBufferFormat.class, names = {"DEPTH24", "DEPTH24_STENCIL8"})
    void irisDepthSnapshotsSampleTheOpaqueAndTranslucentPasses(DepthBufferFormat format) {
        var directives = PackDirectivesFixtures.colortex0();
        var depth = new DepthTexture(SIZE, SIZE, format);
        var targets = new RenderTargets(SIZE, SIZE, depth.getTextureId(), 0, format,
            directives.getRenderTargetDirectives().getRenderTargetSettings(), directives);
        var scene = new GlFramebuffer();
        var program = ProgramBuilder.begin("depth_probe", FULLSCREEN_VERTEX, null, """
            #version 330 core
            uniform sampler2D snapshot;
            out vec4 color;
            void main() {
                color = texelFetch(snapshot, ivec2(0), 0);
            }
            """, IntSets.EMPTY_SET).build();
        try {
            scene.addDepthAttachment(depth.getTextureId());
            scene.noDrawBuffers();
            for (int frame = 0; frame < 2; frame++) {
                targets.onLevelRenderStart();
                scene.bind();
                GLSMDepthStencilAlpha.glClearDepth(0.25);
                GLSMFramebuffer.glClear(GL11C.GL_DEPTH_BUFFER_BIT);
                assertNoDriverError();
                targets.copyPreTranslucentDepth();
                assertNoDriverError();
                scene.bind();
                GLSMDepthStencilAlpha.glClearDepth(0.75);
                GLSMFramebuffer.glClear(GL11C.GL_DEPTH_BUFFER_BIT);
                targets.copyPreHandDepth();
                assertNoDriverError();
                clearTarget();
                program.use();
                assertDepth(program, targets.getDepthTextureNoTranslucents(), 0.25);
                assertDepth(program, targets.getDepthTextureNoHand(), 0.75);
            }
        } finally {
            Program.unbind();
            program.destroy();
            GLSMDepthStencilAlpha.glClearDepth(1.0);
            GLSMFramebuffer.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, framebuffer);
            scene.destroy();
            targets.destroy();
            depth.destroy();
        }
    }

    private static void assertDepth(Program program, DepthTexture texture, double expected) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            // ShadowRenderer exposes red depth in all three channels for legacy packs.
            RenderSystem.texParameteriv(texture.getTextureId(), GL11C.GL_TEXTURE_2D, GL33C.GL_TEXTURE_SWIZZLE_RGBA,
                stack.ints(GL11C.GL_RED, GL11C.GL_RED, GL11C.GL_RED, GL11C.GL_ONE));
        }
        assertNoDriverError();
        GLSMTextures.glBindTexture(GL11C.GL_TEXTURE_2D, texture.getTextureId());
        GLSMPrograms.glUniform1i(GLSMPrograms.glGetUniformLocation(program.getProgramId(), "snapshot"), 0);
        GLSMDraws.glDrawArrays(GL11C.GL_TRIANGLES, 0, 3);
        int color = readPixel(0, 0);
        assertEquals(expected, (color >>> 24) / 255.0, 1.0 / 255.0);
        assertEquals(color >>> 24, (color >>> 8) & 255);
        assertEquals(255, color & 255);
    }

    @Test
    void shadowTerrainSnapshotRestoresGlesColorsAndDepthAfterMipmapGeneration() {
        var pipeline = mock(WorldRenderingPipeline.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        var shadows = new ShadowRenderTargets(pipeline, SIZE, PackDirectivesFixtures.colortex0().getShadowDirectives());
        var program = ProgramBuilder.begin("shadow_terrain_probe", FULLSCREEN_VERTEX, null, """
            #version 330 core
            uniform sampler2D snapshot;
            out vec4 color;
            void main() {
                color = texelFetch(snapshot, ivec2(0), 0);
            }
            """, IntSets.EMPTY_SET).build();
        try {
            var first = shadows.getDepthSourceFb();
            var second = shadows.createFramebufferWritingToMain(new int[]{1});
            first.bind();
            GLSMDepthStencilAlpha.glClearDepth(0.25);
            GLSMBlend.glClearColor(1, 0, 0, 1);
            GLSMFramebuffer.glClear(GL11C.GL_COLOR_BUFFER_BIT | GL11C.GL_DEPTH_BUFFER_BIT);
            second.bind();
            GLSMBlend.glClearColor(0, 1, 0, 1);
            GLSMFramebuffer.glClear(GL11C.GL_COLOR_BUFFER_BIT);
            shadows.captureTerrainSnapshot();
            assertNoDriverError();
            shadows.get(0).setupMipmapping(false);
            shadows.get(1).setupMipmapping(false);
            GLSMDepthStencilAlpha.glClearDepth(1.0);
            GLSMBlend.glClearColor(0, 0, 0, 1);
            GLSMFramebuffer.glClear(GL11C.GL_COLOR_BUFFER_BIT | GL11C.GL_DEPTH_BUFFER_BIT);
            first.bind();
            GLSMFramebuffer.glClear(GL11C.GL_COLOR_BUFFER_BIT);
            shadows.restoreTerrainSnapshot();
            assertNoDriverError();
            assertEquals(0xff0000ff, readPixel(0, 0));
            second.bindAsReadBuffer();
            assertEquals(0x00ff00ff, readPixel(0, 0));
            clearTarget();
            program.use();
            assertDepth(program, shadows.getDepthTexture(), 0.25);
        } finally {
            Program.unbind();
            program.destroy();
            GLSMDepthStencilAlpha.glClearDepth(1.0);
            GLSMFramebuffer.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, framebuffer);
            shadows.destroy();
        }
    }

    @Test
    void firstShadowDepthSnapshotCopiesOutsideTheActiveScissor() {
        var pipeline = mock(WorldRenderingPipeline.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        var shadows = new ShadowRenderTargets(pipeline, SIZE, PackDirectivesFixtures.colortex0().getShadowDirectives());
        var destination = new GlFramebuffer();
        var program = ProgramBuilder.begin("shadow_depth_probe", FULLSCREEN_VERTEX, null, """
            #version 330 core
            uniform sampler2D snapshot;
            out vec4 color;
            void main() {
                color = texelFetch(snapshot, ivec2(0), 0);
            }
            """, IntSets.EMPTY_SET).build();
        try {
            destination.addDepthAttachment(shadows.getDepthTextureNoTranslucents().getTextureId());
            destination.noDrawBuffers();
            destination.bind();
            GLSMDepthStencilAlpha.glClearDepth(0.75);
            GLSMFramebuffer.glClear(GL11C.GL_DEPTH_BUFFER_BIT);
            shadows.getDepthSourceFb().bind();
            GLSMDepthStencilAlpha.glClearDepth(0.25);
            GLSMFramebuffer.glClear(GL11C.GL_DEPTH_BUFFER_BIT);

            GLSMRasterizer.glScissor(1, 1, 1, 1);
            GLSMEnable.glEnable(GL11C.GL_SCISSOR_TEST);
            shadows.copyPreTranslucentDepth();
            assertTrue(GL11C.glIsEnabled(GL11C.GL_SCISSOR_TEST));
            GLSMEnable.glDisable(GL11C.GL_SCISSOR_TEST);

            clearTarget();
            program.use();
            assertDepth(program, shadows.getDepthTextureNoTranslucents(), 0.25);
        } finally {
            Program.unbind();
            program.destroy();
            GLSMEnable.glDisable(GL11C.GL_SCISSOR_TEST);
            GLSMDepthStencilAlpha.glClearDepth(1.0);
            GLSMFramebuffer.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, framebuffer);
            destination.destroy();
            shadows.destroy();
        }
    }

    @Test
    void irisFollowsMinecraftSwitchingFromPackedStencilToFloatDepth() {
        var directives = PackDirectivesFixtures.colortex0();
        var format = DepthBufferFormat.DEPTH24_STENCIL8;
        var depth = new DepthTexture(SIZE, SIZE, format);
        var targets = new RenderTargets(SIZE, SIZE, depth.getTextureId(), 0, format,
            directives.getRenderTargetDirectives().getRenderTargetSettings(), directives);
        var scene = targets.createFramebufferWritingToMain(new int[]{0});
        int replacement = GLSMTextures.glGenTextures();
        try {
            GLSMTextures.glBindTexture(GL11C.GL_TEXTURE_2D, replacement);
            GLSMTextures.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_NEAREST);
            GLSMTextures.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_DEPTH_COMPONENT, SIZE, SIZE, 0,
                GL11C.GL_DEPTH_COMPONENT, GL11C.GL_FLOAT, (ByteBuffer) null);
            int internalFormat = TextureInfoCache.INSTANCE.getInfo(replacement).getInternalFormat();
            assertEquals(GL11C.glGetTexLevelParameteri(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_TEXTURE_INTERNAL_FORMAT), internalFormat);
            targets.resizeIfNeeded(1, replacement, SIZE, SIZE, DepthBufferFormat.fromGlEnumOrDefault(internalFormat), directives);
            assertTrue(scene.isComplete());
            assertEquals(GL11C.GL_NONE, GLSMFramebuffer.glGetFramebufferAttachmentParameteri(GL30C.GL_FRAMEBUFFER,
                GL30C.GL_STENCIL_ATTACHMENT, GL30C.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE));
            GLSMFramebuffer.glClear(GL11C.GL_DEPTH_BUFFER_BIT);
            targets.copyPreTranslucentDepth();
            targets.copyPreHandDepth();
            assertNoDriverError();
        } finally {
            GLSMFramebuffer.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, framebuffer);
            targets.destroy();
            GLSMTextures.glDeleteTextures(replacement);
            depth.destroy();
        }
    }

    @Test
    void irisCompositeWritesDistinctColorsToBothDrawBuffers() {
        var stages = TransformPatcher.patchComposite(FULLSCREEN_VERTEX, null, """
            #version 130
            void main() {
                gl_FragData[0] = vec4(0.0, 0.0, 1.0, 1.0);
                gl_FragData[1] = vec4(1.0, 1.0, 0.0, 1.0);
            }
            """);
        var program = ProgramBuilder.begin("gles_composite", stages.get(PatchShaderType.VERTEX), null,
            stages.get(PatchShaderType.FRAGMENT), IntSets.EMPTY_SET).build();
        clearTarget();
        int second = createTexture(SIZE, SIZE, null);
        try {
            GLSMFramebuffer.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT1,
                GL11C.GL_TEXTURE_2D, second, 0);
            GLSMFramebuffer.glDrawBuffers(new int[] {GL30C.GL_COLOR_ATTACHMENT0, GL30C.GL_COLOR_ATTACHMENT1});
            program.use();
            GLSMDraws.glDrawArrays(GL11C.GL_TRIANGLES, 0, 3);
            assertEquals(0x0000ffff, readPixel(SIZE / 2, SIZE / 2));
            GLSMFramebuffer.glReadBuffer(GL30C.GL_COLOR_ATTACHMENT1);
            assertEquals(0xffff00ff, readPixel(SIZE / 2, SIZE / 2));
        } finally {
            Program.unbind();
            program.destroy();
            GLSMFramebuffer.glReadBuffer(GL30C.GL_COLOR_ATTACHMENT0);
            GLSMFramebuffer.glDrawBuffer(GL30C.GL_COLOR_ATTACHMENT0);
            GLSMFramebuffer.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT1,
                GL11C.GL_TEXTURE_2D, 0, 0);
            GLSMTextures.glDeleteTextures(second);
        }
    }

    @Test
    void lateColorAllocationClearsBothSidesOutsideScissorAndRestoresBindings() {
        var directives = PackDirectivesFixtures.colortex0();
        var format = DepthBufferFormat.DEPTH24;
        var depth = new DepthTexture(SIZE, SIZE, format);
        var targets = new RenderTargets(SIZE, SIZE, depth.getTextureId(), 0, format,
            directives.getRenderTargetDirectives().getRenderTargetSettings(), directives);
        var probe = new GlFramebuffer();
        GLSMAttribStack.glPushAttrib(GL11.GL_FOG_BIT);
        try {
            targets.onFullClear();
            clearTarget();
            GLSMFog.fogColor(0, 1, 0, 0);
            GLSMTextures.glBindTexture(GL11C.GL_TEXTURE_2D, depth.getTextureId());
            GLSMRasterizer.glScissor(0, 0, 1, 1);
            GLSMRasterizer.enableScissorTest();
            GLSMBlend.glColorMask(false, false, false, false);
            var target = targets.getOrCreate(0);
            assertNotEquals(target.getMainTexture(), target.getAltTexture());
            assertEquals(framebuffer, GL11C.glGetInteger(GL30C.GL_READ_FRAMEBUFFER_BINDING));
            assertEquals(framebuffer, GL11C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING));
            assertEquals(depth.getTextureId(), GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D));
            assertTrue(GL11C.glIsEnabled(GL11C.GL_SCISSOR_TEST));
            try (MemoryStack stack = MemoryStack.stackPush()) {
                var mask = stack.malloc(4);
                GL11C.glGetBooleanv(GL11C.GL_COLOR_WRITEMASK, mask);
                for (int i = 0; i < 4; i++) assertEquals(0, mask.get(i));
            }
            for (int texture : new int[]{target.getMainTexture(), target.getAltTexture()}) {
                probe.addColorAttachment(0, texture);
                assertTrue(probe.isComplete());
                assertEquals(0x00ff00ff, readPixel(SIZE - 1, SIZE - 1), "colortex0 uses opaque fog color");
            }
        } finally {
            GLSMAttribStack.glPopAttrib();
            GLSMBlend.glColorMask(true, true, true, true);
            GLSMRasterizer.disableScissorTest();
            GLSMTextures.glBindTexture(GL11C.GL_TEXTURE_2D, 0);
            GLSMFramebuffer.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, framebuffer);
            probe.destroy();
            targets.destroy();
            depth.destroy();
        }
    }

    @Test
    void computeWritesFollowRenderTargetFlipsAndResizedFramebufferAttachments() {
        var sources = Map.of(
            "/composite.vsh", FULLSCREEN_VERTEX,
            "/composite.fsh", """
                #version 430 core
                const int colortex4Format = RG16F;
                void main() {}
                """,
            "/setup.csh", """
                #version 430 core
                layout(local_size_x = 1) in;
                coherent uniform image2D colorimg4;
                layout(rgba8) writeonly uniform image2D sourceImage;
                void main() {
                    ivec2 p = ivec2(gl_GlobalInvocationID.xy);
                    imageStore(colorimg4, p, vec4(0.0, 1.0, 1.0, 0.0));
                    memoryBarrierImage();
                    imageStore(sourceImage, p, imageLoad(colorimg4, p));
                }
                """);
        var pack = mock(ShaderPack.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        var programs = new ProgramSet(AbsolutePackPath.fromAbsolutePath("/"), path -> sources.get(path.getPathString()),
            ShaderProperties.empty(), pack);
        var directives = programs.getPackDirectives();
        var format = DepthBufferFormat.DEPTH24_STENCIL8;
        var depth = new DepthTexture(SIZE, SIZE, format);
        int resizedWidth = SIZE + 3;
        int resizedHeight = SIZE - 5;
        var resizedDepth = new DepthTexture(resizedWidth, resizedHeight, format);
        var targets = new RenderTargets(SIZE, SIZE, depth.getTextureId(), 0, format,
            directives.getRenderTargetDirectives().getRenderTargetSettings(), directives);
        var inputRead = new GlFramebuffer();
        var flipped = new IntOpenHashSet();
        var input = new GlImage.Relative("sourceImage", null, InternalTextureFormat.RGBA8.getPixelFormat(),
            InternalTextureFormat.RGBA8, PixelType.UNSIGNED_BYTE, true, 1.0f, 1.0f, SIZE, SIZE);
        var source = TransformPatcher.patchCompute(programs.getSetup()[0], TextureStage.SETUP, null, targets);
        assertEquals(InternalTextureFormat.RGBA16F, targets.getFormat(4));
        assertEquals(0, targets.getCreatedTargetCount(), "Compute translation only needs the GLES storage format");
        var builder = ProgramBuilder.beginCompute("color_write", source, IntSets.EMPTY_SET);
        builder.addTextureImage(input::getId, input.getInternalFormat(), input.getName());
        IrisImages.addRenderTargetImages(builder, () -> flipped, targets);
        var program = builder.buildCompute();
        try {
            assertEquals(1, targets.getCreatedTargetCount(), "Only the linked image needs a color target");
            var target = targets.get(4);
            assertEquals(InternalTextureFormat.RGBA16F, target.getInternalFormat());
            var main = targets.createFramebufferWritingToMain(new int[] {4});
            var alt = targets.createFramebufferWritingToAlt(new int[] {4});
            for (int size = 0; size < 2; size++) {
                int width = size == 0 ? SIZE : resizedWidth;
                int height = size == 0 ? SIZE : resizedHeight;
                if (size != 0) {
                    assertTrue(targets.resizeIfNeeded(1, resizedDepth.getTextureId(), width, height, format, directives));
                    input.updateNewSize(width, height);
                }
                assertEquals(1, targets.getCreatedTargetCount());
                assertNotEquals(target.getMainTexture(), target.getAltTexture());
                inputRead.addColorAttachment(0, input.getId());
                assertEquals(GL30C.GL_FRAMEBUFFER_COMPLETE, main.checkStatus());
                assertEquals(GL30C.GL_FRAMEBUFFER_COMPLETE, alt.checkStatus());
                assertEquals(target.getMainTexture(), main.getAttachmentParameter(0, GL30C.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME));
                assertEquals(target.getAltTexture(), alt.getAttachmentParameter(0, GL30C.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME));
                assertEquals(width, target.getWidth());
                assertEquals(height, target.getHeight());
                for (var destination : new GlFramebuffer[] {main, alt}) {
                    if (destination == main) flipped.clear();
                    else flipped.add(4);
                    destination.bind();
                    GLSMBlend.glClearColor(0, 0, 0, 0);
                    GLSMFramebuffer.glClear(GL11C.GL_COLOR_BUFFER_BIT);
                    program.use();
                    assertNoDriverError();
                    RenderSystem.dispatchCompute(width, height, 1);
                    RenderSystem.memoryBarrier(GL42C.GL_FRAMEBUFFER_BARRIER_BIT | GL42C.GL_TEXTURE_UPDATE_BARRIER_BIT);
                    assertEquals(0x00ffff00, readPixel(width - 1, height - 1));
                    inputRead.bindAsReadBuffer();
                    assertEquals(0x00ff00ff, readPixel(width - 1, height - 1));
                    RenderSystem.generateMipmaps(destination.getColorAttachment(0), GL11C.GL_TEXTURE_2D);
                    GLSMTextures.glBindTexture(GL11C.GL_TEXTURE_2D, destination.getColorAttachment(0));
                    assertEquals(GL30C.GL_RGBA16F, GL11C.glGetTexLevelParameteri(GL11C.GL_TEXTURE_2D, 0,
                        GL11C.GL_TEXTURE_INTERNAL_FORMAT));
                    assertEquals(width, GLSMTextures.glGetTexLevelParameteri(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_TEXTURE_WIDTH));
                    assertEquals(height, GLSMTextures.glGetTexLevelParameteri(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_TEXTURE_HEIGHT));
                    assertEquals(width / 2, GLSMTextures.glGetTexLevelParameteri(GL11C.GL_TEXTURE_2D, 1, GL11C.GL_TEXTURE_WIDTH));
                    assertNoDriverError();
                }
            }
        } finally {
            ComputeProgram.unbind();
            program.destroy();
            GLSMFramebuffer.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, framebuffer);
            targets.destroy();
            inputRead.destroy();
            input.delete();
            resizedDepth.destroy();
            depth.destroy();
        }
    }

    @Test
    void storageImagesPreserveValuesThroughGlesFormatConversion() {
        var tableFormat = InternalTextureFormat.RG32UI;
        var voxelFormat = InternalTextureFormat.RG16F;
        var table = new GlImage("table", null, TextureType.TEXTURE_1D, tableFormat.getPixelFormat(), tableFormat,
            PixelType.UNSIGNED_INT, true, 4, 1, 1);
        var voxels = new GlImage("voxels", null, TextureType.TEXTURE_3D, voxelFormat.getPixelFormat(), voxelFormat,
            PixelType.FLOAT, true, 2, 2, 2);
        var result = new GlImage("result", null, TextureType.TEXTURE_2D, InternalTextureFormat.RGBA8.getPixelFormat(),
            InternalTextureFormat.RGBA8, PixelType.UNSIGNED_BYTE, true, 1, 1, 1);
        var scalar = new GlImage("scalar", null, TextureType.TEXTURE_2D, InternalTextureFormat.R32F.getPixelFormat(),
            InternalTextureFormat.R32F, PixelType.FLOAT, true, 1, 1, 1);
        RwImageStoreExtractor.setActiveCustomImages(Map.of(voxels.getName(), new ImageInformation(voxels.getName(), null,
            voxels.getTarget(), voxelFormat.getPixelFormat(), voxelFormat, PixelType.FLOAT, 2, 2, 2, true, false, 1, 1)));
        try {
            String source = TransformPatcher.patchCompute("image_formats", """
                #version 430 core
                layout(local_size_x = 1) in;
                layout(rg32ui, binding = 2) coherent restrict uniform uimage1D table;
                layout(binding = 2) coherent uniform image3D voxels;
                layout(r32ui) uniform uimage2D scalar;
                layout(rgba8) writeonly uniform image2D result;
                void main() {
                    imageStore(table, 3, uvec4(4u, 7u, 14u, 0u));
                    imageStore(voxels, ivec3(1), vec4(0.25, 0.5, 0.75, 0.0));
                    memoryBarrierImage();
                    bool tableOk = all(equal(imageLoad(table, 3), uvec4(4u, 7u, 0u, 1u)));
                    bool voxelsOk = all(equal(imageLoad(voxels, ivec3(1)), vec4(0.25, 0.5, 0.0, 1.0)));
                    imageAtomicMax(scalar, ivec2(0), floatBitsToUint(0.75));
                    imageStore(result, ivec2(0), vec4(float(tableOk), float(voxelsOk), 0.0, 1.0));
                }
                """, TextureStage.SHADOWCOMP, null);
            var builder = ProgramBuilder.beginCompute("image_formats", source, IntSets.EMPTY_SET);
            IrisImages.addCustomImages(builder, Set.of(result, voxels, table, scalar));
            var program = builder.buildCompute();
            try (MemoryStack stack = MemoryStack.stackPush()) {
                program.use();
                assertNoDriverError();
                RenderSystem.dispatchCompute(1, 1, 1);
                RenderSystem.memoryBarrier(GL42C.GL_FRAMEBUFFER_BARRIER_BIT);
                GLSMTextures.glBindTexture(GL11C.GL_TEXTURE_2D, result.getId());
                ByteBuffer pixels = stack.malloc(4);
                GLSMTextures.glGetTexImage(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, pixels);
                assertEquals(255, Byte.toUnsignedInt(pixels.get(0)), "1D integer image");
                assertEquals(255, Byte.toUnsignedInt(pixels.get(1)), "3D floating-point image");
                GLSMTextures.glBindTexture(GL11C.GL_TEXTURE_2D, scalar.getId());
                GLSMTextures.glGetTexImage(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_RED, GL11C.GL_FLOAT, pixels);
                assertEquals(0.75f, pixels.getFloat(0), "atomic write through an unsigned view of a float image");
            } finally {
                ComputeProgram.unbind();
                program.destroy();
            }
        } finally {
            RwImageStoreExtractor.setActiveCustomImages(Map.of());
            scalar.delete();
            result.delete();
            voxels.delete();
            table.delete();
        }
    }

    @Test
    void readWriteImageAliasesLinkAcrossGraphicsStages() {
        var format = InternalTextureFormat.RGBA8;
        var image = new GlImage("joinedImage", null, TextureType.TEXTURE_2D, format.getPixelFormat(), format,
            PixelType.UNSIGNED_BYTE, true, 2, 1, 1);
        try {
            GlesTextureClearFixture.clearThroughFramebuffer(image.getId());
            var stages = TransformPatcher.patchComposite("""
                #version 430 core
                layout(rgba8, binding = 2) coherent readonly uniform image2D joinedImage;
                out vec4 fromVertex;
                void main() {
                    fromVertex = imageLoad((joinedImage), ivec2(0));
                    vec2 p = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
                    gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
                }
                """, null, """
                #version 430 core
                layout(rgba8) coherent uniform image2D joinedImage;
                in vec4 fromVertex;
                out vec4 color;
                void main() {
                    color = fromVertex + imageLoad(joinedImage, ivec2(0)) + vec4(1.0, 0.0, 0.0, 1.0);
                    if (all(equal(ivec2(gl_FragCoord.xy), ivec2(0)))) {
                        imageStore(joinedImage, ivec2(1, 0), color);
                    }
                }
                """);
            var builder = ProgramBuilder.begin("joined_image", stages.get(PatchShaderType.VERTEX), null,
                stages.get(PatchShaderType.FRAGMENT), IntSets.EMPTY_SET);
            IrisImages.addCustomImages(builder, Set.of(image));
            var program = builder.build();
            try (MemoryStack stack = MemoryStack.stackPush()) {
                clearTarget();
                program.use();
                GLSMDraws.glDrawArrays(GL11C.GL_TRIANGLES, 0, 3);
                assertEquals(0xff0000ff, readPixel(SIZE / 2, SIZE / 2));
                RenderSystem.memoryBarrier(GL42C.GL_FRAMEBUFFER_BARRIER_BIT);
                GLSMTextures.glBindTexture(GL11C.GL_TEXTURE_2D, image.getId());
                ByteBuffer pixels = stack.malloc(8);
                GLSMTextures.glGetTexImage(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, pixels);
                assertEquals(0xff, Byte.toUnsignedInt(pixels.get(4)));
                assertEquals(0xff, Byte.toUnsignedInt(pixels.get(7)));
                assertNoDriverError();
            } finally {
                Program.unbind();
                program.destroy();
            }
        } finally {
            image.delete();
        }
    }

    @Test
    void floatingPointColorClearsPreserveUnclampedValuesAndScissor() {
        var format = InternalTextureFormat.RGBA32F;
        var floating = new GlImage("floating", null, TextureType.TEXTURE_2D, format.getPixelFormat(), format,
            PixelType.FLOAT, false, 2, 1, 1);
        int normalized = createTexture(2, 1, null);
        var attachments = new GlFramebuffer();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            attachments.addColorAttachment(0, floating.getId());
            attachments.addColorAttachment(1, normalized);
            attachments.drawBuffers(new int[] {0, 1});
            attachments.bind();
            GLSMBlend.glClearColor(0.25f, 0.5f, 0.75f, 1.0f);
            GLSMFramebuffer.glClear(GL11C.GL_COLOR_BUFFER_BIT);
            GLSMRasterizer.glScissor(0, 0, 1, 1);
            GLSMEnable.glEnable(GL11C.GL_SCISSOR_TEST);
            GLSMBlend.glClearColor(-7.0f, 3.0f, 0.0f, 1.0f);
            GLSMFramebuffer.glClear(GL11C.GL_COLOR_BUFFER_BIT);

            GLSMFramebuffer.glReadBuffer(GL30C.GL_COLOR_ATTACHMENT0);
            var values = stack.mallocFloat(8);
            GLSMFramebuffer.glReadPixels(0, 0, 2, 1, GL11C.GL_RGBA, GL11C.GL_FLOAT, values);
            assertEquals(-7.0f, values.get(0));
            assertEquals(3.0f, values.get(1));
            assertEquals(0.25f, values.get(4));
            assertEquals(0.5f, values.get(5));
            GLSMFramebuffer.glReadBuffer(GL30C.GL_COLOR_ATTACHMENT1);
            assertEquals(0x00ff00ff, readPixel(0, 0));
            assertNoDriverError();
        } finally {
            GLSMEnable.glDisable(GL11C.GL_SCISSOR_TEST);
            GLSMBlend.glClearColor(0.0f, 0.0f, 0.0f, 1.0f);
            GLSMFramebuffer.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, framebuffer);
            attachments.destroy();
            GLSMTextures.glDeleteTextures(normalized);
            floating.delete();
        }
    }

    @Test
    void irisImageWritesAndClearsSurviveResize() {
        var format = InternalTextureFormat.RGBA8;
        var image = new GlImage.Relative("outputImage", null, format.getPixelFormat(), format,
            PixelType.UNSIGNED_BYTE, true, 0.5f, 1.0f, 4, 3);
        assertNoDriverError();
        var builder = ProgramBuilder.beginCompute("image_write", """
            #version 430 core
            layout(local_size_x = 1) in;
            layout(rgba8, binding = 2) uniform writeonly image2D outputImage;
            void main() {
                imageStore(outputImage, ivec2(gl_GlobalInvocationID.xy), vec4(1.0, 0.0, 1.0, 1.0));
            }
            """, IntSets.EMPTY_SET);
        builder.addTextureImage(image::getId, format, image.getName());
        var program = builder.buildCompute();
        try {
            assertImageWriteAndClear(program, image, 2, 3);
            image.updateNewSize(10, 6);
            assertImageWriteAndClear(program, image, 5, 6);
        } finally {
            ComputeProgram.unbind();
            RenderSystem.bindImageTexture(2, 0, 0, false, 0, GL15C.GL_READ_ONLY, GL11C.GL_RGBA8);
            program.destroy();
            image.delete();
        }
    }

    private static void assertImageWriteAndClear(ComputeProgram program, GlImage image, int width, int height) {
        GLSMTextures.glBindTexture(GL11C.GL_TEXTURE_2D, image.getId());
        assertEquals(width, GL11C.glGetTexLevelParameteri(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_TEXTURE_WIDTH));
        assertEquals(height, GL11C.glGetTexLevelParameteri(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_TEXTURE_HEIGHT));
        program.use();
        assertNoDriverError();
        RenderSystem.dispatchCompute(width, height, 1);
        RenderSystem.memoryBarrier(GL42C.GL_FRAMEBUFFER_BARRIER_BIT | GL42C.GL_TEXTURE_UPDATE_BARRIER_BIT);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var pixels = stack.malloc(width * height * 4);
            GLSMTextures.glGetTexImage(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, pixels);
            assertEquals(255, Byte.toUnsignedInt(pixels.get(pixels.limit() - 1)));
            GLSMBlend.glColorMask(false, true, true, false);
            GLSMEnable.glEnable(GL11C.GL_SCISSOR_TEST);
            GLSMRasterizer.glScissor(0, 0, 1, 1);
            try {
                image.clear();
                assertTrue(GL11C.glIsEnabled(GL11C.GL_SCISSOR_TEST));
                assertEquals(framebuffer, GL11C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING));
            } finally {
                GLSMEnable.glDisable(GL11C.GL_SCISSOR_TEST);
                GLSMBlend.glColorMask(true, true, true, true);
            }
            GLSMTextures.glGetTexImage(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, pixels);
            assertEquals(0, pixels.getInt(pixels.limit() - 4));
        }
    }

    @Test
    void irisComputeShaderWritesToItsExplicitStorageBinding() {
        int target = GL43C.GL_SHADER_STORAGE_BUFFER;
        int buffer = GLSMBuffers.glGenBuffers();
        int program = GLSMPrograms.glCreateProgram();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            RenderSystem.bindBuffer(target, buffer);
            RenderSystem.bufferStorage(target, 4 * Integer.BYTES, 0);
            RenderSystem.clearBufferSubData(target, GL30C.GL_R8, 0, 4 * Integer.BYTES, GL11C.GL_RED,
                GL11C.GL_UNSIGNED_BYTE, new int[] { 0 });
            RenderSystem.bindBufferBase(target, 2, buffer);
            GlShader compute = new GlShader(ShaderType.COMPUTE, "storage_write", """
                #version 430 core
                layout(local_size_x = 1) in;
                layout(std430, binding = 2) buffer Result { int values[]; };
                uniform int factor;
                void main() {
                    uint i = gl_GlobalInvocationID.x;
                    values[i] += factor * int(i + 1u);
                }
                """);
            try {
                GLSMPrograms.glAttachShader(program, compute.getHandle());
                GLSMPrograms.glLinkProgram(program);
                assertEquals(GL11C.GL_TRUE, GLSMPrograms.glGetProgrami(program, GL20C.GL_LINK_STATUS),
                    () -> GLSMPrograms.glGetProgramInfoLog(program));
            } finally {
                compute.destroy();
            }
            GLSMPrograms.glUseProgram(program);
            GLSMPrograms.glUniform1i(GLSMPrograms.glGetUniformLocation(program, "factor"), 7);
            GLSMPrograms.glDispatchCompute(4, 1, 1);
            GLSMBuffers.glMemoryBarrier(GL42C.GL_BUFFER_UPDATE_BARRIER_BIT);
            var output = stack.ints(-1, -1, -1, -1).position(1).limit(3);
            GLSMBuffers.glGetBufferSubData(target, Integer.BYTES, output);
            assertEquals(1, output.position());
            assertEquals(-1, output.get(0));
            assertEquals(14, output.get(1));
            assertEquals(21, output.get(2));
            assertThrows(IllegalArgumentException.class,
                () -> GLSMBuffers.glGetBufferSubData(target, 3L * Integer.BYTES, output));
            ByteBuffer mapped = GLSMBuffers.glMapBuffer(target, GL15C.GL_READ_ONLY);
            try {
                assertEquals(28, mapped.getInt(3 * Integer.BYTES));
            } finally {
                assertTrue(GLSMBuffers.glUnmapBuffer(target));
            }
        } finally {
            GLSMPrograms.glUseProgram(0);
            GLSMPrograms.glDeleteProgram(program);
            RenderSystem.bindBufferBase(target, 2, 0);
            GLSMBuffers.glDeleteBuffers(buffer);
        }
    }

    @Test
    void oneDimensionalLookupTableMatchesItsTranslatedSampler() {
        clearTarget();
        int lut = GLSMTextures.glGenTextures();
        var format = InternalTextureFormat.RGBA8;
        var image = new GlImage("lookup", null, TextureType.TEXTURE_1D, format.getPixelFormat(), format,
            PixelType.UNSIGNED_BYTE, true, 2, 0, 0);
        var program = ProgramBuilder.begin("lookup", FULLSCREEN_VERTEX, null, """
            #version 330 core
            uniform sampler1D table;
            out vec4 color;
            void main() {
                color = texelFetch(table, textureSize(table, 0) - 1, 0);
            }
            """, IntSets.EMPTY_SET).build();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var red = stack.bytes((byte) 255, (byte) 0, (byte) 0, (byte) 255);
            TextureType.TEXTURE_1D.apply(lut, 1, 0, 0, GL11C.GL_RGBA8, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, red);
            GLSMTextures.glTexParameteri(GL11C.GL_TEXTURE_1D, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_NEAREST);
            program.use();
            GLSMDraws.glDrawArrays(GL11C.GL_TRIANGLES, 0, 3);
            assertEquals(0xff0000ff, readPixel(0, 0));
            GLSMTextures.glBindTexture(GL11C.GL_TEXTURE_1D, image.getId());
            var green = stack.bytes((byte) 0, (byte) 255, (byte) 0, (byte) 255);
            GLSMTextures.glTexSubImage1D(GL11C.GL_TEXTURE_1D, 0, 1, 1, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, green);
            GLSMDraws.glDrawArrays(GL11C.GL_TRIANGLES, 0, 3);
            assertEquals(0x00ff00ff, readPixel(0, 0));
            GlesTextureClearFixture.clearThroughFramebuffer(image.getId());
            var pixels = stack.malloc(8);
            GLSMTextures.glGetTexImage(GL11C.GL_TEXTURE_1D, 0, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, pixels);
            assertEquals(stack.calloc(8), pixels);
        } finally {
            Program.unbind();
            program.destroy();
            GLSMTextures.glBindTexture(GL11C.GL_TEXTURE_1D, 0);
            GLSMTextures.glDeleteTextures(lut);
            image.delete();
        }
    }

    @Test
    void layeredImageClearPreservesMasksAndTransfersAllSlices() {
        var format = InternalTextureFormat.RGBA8;
        var image = new GlImage("volume", null, TextureType.TEXTURE_3D, format.getPixelFormat(), format,
            PixelType.UNSIGNED_BYTE, true, 2, 2, 2);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            GLSMTextures.glBindTexture(GL12C.GL_TEXTURE_3D, image.getId());
            var pixels = stack.malloc(8 * Integer.BYTES);
            for (int i = 0; i < 8; i++) pixels.putInt(4 * i, 0xff010203 + i);
            GLSMTextures.glTexSubImage3D(GL12C.GL_TEXTURE_3D, 0, 0, 0, 0, 2, 2, 2,
                GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, pixels);
            var result = stack.malloc(8 * Integer.BYTES);
            GLSMTextures.glGetTexImage(GL12C.GL_TEXTURE_3D, 0, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, result);
            assertEquals(pixels, result);
            GLSMBlend.glColorMask(false, true, true, false);
            GLSMEnable.glEnable(GL11C.GL_SCISSOR_TEST);
            GLSMRasterizer.glScissor(0, 0, 1, 1);
            GL11C.glEnable(GL30C.GL_RASTERIZER_DISCARD);
            GlesTextureClearFixture.clearThroughFramebuffer(image.getId());
            assertTrue(GL11C.glIsEnabled(GL30C.GL_RASTERIZER_DISCARD));
            assertEquals(framebuffer, GL11C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING));
            assertTrue(GL11C.glIsEnabled(GL11C.GL_SCISSOR_TEST));
            var mask = stack.malloc(4);
            GL11C.glGetBooleanv(GL11C.GL_COLOR_WRITEMASK, mask);
            assertEquals(stack.bytes((byte) 0, (byte) 1, (byte) 1, (byte) 0), mask);
            GLSMTextures.glGetTexImage(GL12C.GL_TEXTURE_3D, 0, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, result);
            assertEquals(stack.calloc(result.capacity()), result);
        } finally {
            GL11C.glDisable(GL30C.GL_RASTERIZER_DISCARD);
            GLSMEnable.glDisable(GL11C.GL_SCISSOR_TEST);
            GLSMBlend.glColorMask(true, true, true, true);
            GLSMTextures.glBindTexture(GL12C.GL_TEXTURE_3D, 0);
            image.delete();
        }
    }

    @Test
    void unpackOffsetsSurviveOneRowAndLayeredBgraConversion() {
        int row = GLStateManager.glGenTextures();
        int volume = GLStateManager.glGenTextures();
        int pbo = GLSMBuffers.glGenBuffers();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var source = stack.ints(0x88123def, 0x43ffa25e, 0xff783915, 0x55aaccee, 0x7f087542);
            GLSMBuffers.glBindBuffer(GL21C.GL_PIXEL_UNPACK_BUFFER, pbo);
            GLSMBuffers.glBufferData(GL21C.GL_PIXEL_UNPACK_BUFFER, source, GL15C.GL_STREAM_DRAW);
            int format = GL12C.GL_BGRA;
            int type = GL12C.GL_UNSIGNED_INT_8_8_8_8_REV;
            var result = stack.mallocInt(2);
            GLStateManager.glBindTexture(GL11C.GL_TEXTURE_1D, row);
            GLStateManager.glTexImage1D(GL11C.GL_TEXTURE_1D, 0, GL11C.GL_RGBA8, 2, 0, format, type, 0L);
            GLStateManager.glTexSubImage1D(GL11C.GL_TEXTURE_1D, 0, 1, 1, format, type, 4L * Integer.BYTES);
            GLStateManager.glGetTexImage(GL11C.GL_TEXTURE_1D, 0, format, type, result);
            assertEquals(stack.ints(source.get(0), source.get(4)), result);

            GLStateManager.glBindTexture(GL12C.GL_TEXTURE_3D, volume);
            GLSMTextures.glPixelStorei(GL12C.GL_UNPACK_SKIP_IMAGES, 1);
            GLSMTextures.glPixelStorei(GL12C.GL_UNPACK_IMAGE_HEIGHT, 2);
            GLStateManager.glTexImage3D(GL12C.GL_TEXTURE_3D, 0, GL11C.GL_RGBA8, 1, 1, 2, 0, format, type, 0L);
            GLStateManager.glGetTexImage(GL12C.GL_TEXTURE_3D, 0, format, type, result);
            assertEquals(stack.ints(source.get(2), source.get(4)), result);
            GLStateManager.glTexSubImage3D(GL12C.GL_TEXTURE_3D, 0, 0, 0, 1, 1, 1, 1, format, type, (long) Integer.BYTES);
            assertThrows(IllegalArgumentException.class, () -> GLStateManager.glTexSubImage3D(GL12C.GL_TEXTURE_3D,
                0, 0, 0, 0, 1, 1, 1, format, type, 3L * Integer.BYTES));
            GLStateManager.glGetTexImage(GL12C.GL_TEXTURE_3D, 0, format, type, result);
            assertEquals(stack.ints(source.get(2), source.get(3)), result);
            assertEquals(pbo, GL11C.glGetInteger(GL21C.GL_PIXEL_UNPACK_BUFFER_BINDING));
            assertEquals(1, GL11C.glGetInteger(GL12C.GL_UNPACK_SKIP_IMAGES));
            assertEquals(2, GL11C.glGetInteger(GL12C.GL_UNPACK_IMAGE_HEIGHT));
        } finally {
            GLSMTextures.glPixelStorei(GL12C.GL_UNPACK_SKIP_IMAGES, 0);
            GLSMTextures.glPixelStorei(GL12C.GL_UNPACK_IMAGE_HEIGHT, 0);
            GLSMBuffers.glBindBuffer(GL21C.GL_PIXEL_UNPACK_BUFFER, 0);
            GLSMBuffers.glDeleteBuffers(pbo);
            GLStateManager.glBindTexture(GL12C.GL_TEXTURE_3D, 0);
            GLStateManager.glBindTexture(GL11C.GL_TEXTURE_1D, 0);
            GLStateManager.glDeleteTextures(volume);
            GLStateManager.glDeleteTextures(row);
        }
    }

    @Test
    void volumeTransfersHonorSkippedSlicesAndBufferOffsets() {
        int texture = GLSMTextures.glGenTextures();
        int pbo = GLSMBuffers.glGenBuffers();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            GLSMTextures.glBindTexture(GL12C.GL_TEXTURE_3D, texture);
            GLSMTextures.glPixelStorei(GL12C.GL_UNPACK_SKIP_IMAGES, 1);
            GLSMTextures.glPixelStorei(GL12C.GL_UNPACK_IMAGE_HEIGHT, 2);
            int first = 0x88123def;
            int second = 0x43ffa25e;
            var source = stack.ints(0, 0, first, 0, second);
            GLSMTextures.glTexImage3D(GL12C.GL_TEXTURE_3D, 0, GL11C.GL_RGBA8, 1, 1, 2, 0,
                GL12C.GL_BGRA, GL12C.GL_UNSIGNED_INT_8_8_8_8_REV, source);
            assertEquals(2, GL11C.glGetInteger(GL12C.GL_UNPACK_IMAGE_HEIGHT));
            assertEquals(1, GL11C.glGetInteger(GL12C.GL_UNPACK_SKIP_IMAGES));
            GLSMBuffers.glBindBuffer(GL21C.GL_PIXEL_PACK_BUFFER, pbo);
            var result = stack.callocInt(8);
            GLSMBuffers.glBufferData(GL21C.GL_PIXEL_PACK_BUFFER, result, GL15C.GL_DYNAMIC_DRAW);
            GLSMTextures.glPixelStorei(GL12C.GL_PACK_SKIP_IMAGES, 1);
            GLSMTextures.glPixelStorei(GL12C.GL_PACK_IMAGE_HEIGHT, 3);
            GLSMTextures.glGetTexImage(GL12C.GL_TEXTURE_3D, 0, GL12C.GL_BGRA,
                GL12C.GL_UNSIGNED_INT_8_8_8_8_REV, (long) Integer.BYTES);
            GLSMBuffers.glGetBufferSubData(GL21C.GL_PIXEL_PACK_BUFFER, 0, result);
            assertEquals(stack.ints(0, 0, 0, 0, first, 0, 0, second), result);
        } finally {
            GLSMTextures.glPixelStorei(GL12C.GL_UNPACK_IMAGE_HEIGHT, 0);
            GLSMTextures.glPixelStorei(GL12C.GL_UNPACK_SKIP_IMAGES, 0);
            GLSMTextures.glPixelStorei(GL12C.GL_PACK_IMAGE_HEIGHT, 0);
            GLSMTextures.glPixelStorei(GL12C.GL_PACK_SKIP_IMAGES, 0);
            GLSMBuffers.glBindBuffer(GL21C.GL_PIXEL_PACK_BUFFER, 0);
            GLSMBuffers.glDeleteBuffers(pbo);
            GLSMTextures.glBindTexture(GL12C.GL_TEXTURE_3D, 0);
            GLSMTextures.glDeleteTextures(texture);
        }
    }

    @Test
    void pixelUploadsMatchNormalizedAndFloatTextureStorage() {
        int texture = GLSMTextures.glGenTextures();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            GLSMTextures.glBindTexture(GL11C.GL_TEXTURE_2D, texture);
            var pixels = stack.ints(0x9a7f12ff);
            GLSMTextures.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_RGB8, 1, 1, 0,
                GL12C.GL_BGRA, GL12C.GL_UNSIGNED_INT_8_8_8_8_REV, pixels);
            assertNoDriverError();
            var output = stack.mallocInt(1);
            GLSMTextures.glGetTexImage(GL11C.GL_TEXTURE_2D, 0, GL12C.GL_BGRA, GL11C.GL_UNSIGNED_BYTE, output);
            assertEquals(0xff7f12ff, output.get(0));
            var normalized = stack.calloc(Float.BYTES);
            GLSMTextures.glGetTexImage(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_RED, GL11C.GL_FLOAT, normalized);
            assertNoDriverError();
            assertEquals(0x7f / 255.0f, normalized.getFloat(0), 0.00001f);
            GLSMTextures.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_RGBA16, 1, 1, 0,
                GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, pixels);
            assertNoDriverError();
            var floats = stack.malloc(4 * Float.BYTES);
            GLSMTextures.glGetTexImage(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_RGBA, GL11C.GL_FLOAT, floats);
            assertEquals(1.0f, floats.getFloat(0));
            assertEquals(0x9a / 255.0f, floats.getFloat(12), 0.001f);
            GLSMTextures.glTexSubImage2D(GL11C.GL_TEXTURE_2D, 0, 0, 0, 1, 1,
                GL12C.GL_BGRA, GL12C.GL_UNSIGNED_INT_8_8_8_8_REV, pixels);
            GLSMTextures.glGetTexImage(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_RGBA, GL11C.GL_FLOAT, floats);
            assertEquals(0x7f / 255.0f, floats.getFloat(0), 0.001f);
            assertEquals(1.0f, floats.getFloat(8));
        } finally {
            GLSMTextures.glDeleteTextures(texture);
        }
    }

    @Test
    void packedColorComponentsSurviveChannelOrderChangesAndReadback() {
        int texture = GLSMTextures.glGenTextures();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            GLSMTextures.glBindTexture(GL11C.GL_TEXTURE_2D, texture);
            var rgb = stack.malloc(2 * Short.BYTES);
            rgb.putShort(0, (short) 0xf800).putShort(2, (short) 0x001f);
            GLSMTextures.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_RGBA8, 2, 1, 0,
                GL11C.GL_RGB, GL12C.GL_UNSIGNED_SHORT_5_6_5, rgb);
            var reversed = stack.calloc(2 * Short.BYTES);
            GLSMTextures.glGetTexImage(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_RGB, GL12C.GL_UNSIGNED_SHORT_5_6_5_REV, reversed);
            assertNoDriverError();
            assertEquals(rgb.getShort(0), reversed.getShort(2));
            assertEquals(rgb.getShort(2), reversed.getShort(0));

            var packed = stack.ints(0xc02fffff, 0x7ff00001);
            GLSMTextures.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_RGB10_A2, 2, 1, 0,
                GL11C.GL_RGBA, GL12C.GL_UNSIGNED_INT_2_10_10_10_REV, packed);
            var result = stack.callocInt(2);
            GLSMTextures.glGetTexImage(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_RGBA, GL12C.GL_UNSIGNED_INT_2_10_10_10_REV, result);
            assertNoDriverError();
            assertEquals(packed, result);
        } finally {
            GLSMTextures.glDeleteTextures(texture);
        }
    }

    @Test
    void integerMipmapsSelectTheCenterTexelThroughARectangularTail() {
        clearTarget();
        var target = RenderTarget.builder().setDimensions(7, 3).setGlesImageFormat(InternalTextureFormat.R32UI).build();
        GLSMAttribStack.glPushAttrib(GL11.GL_SCISSOR_BIT);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            int texture = target.getAltTexture();
            var values = stack.mallocInt(21);
            for (int i = 0; i < values.capacity(); i++) values.put(i, 0x81000000 + i);
            GLSMTextures.glBindTexture(GL11C.GL_TEXTURE_2D, texture);
            GLSMTextures.glTexSubImage2D(GL11C.GL_TEXTURE_2D, 0, 0, 0, 7, 3, GL30C.GL_RED_INTEGER, GL11C.GL_UNSIGNED_INT, values);
            GLSMTextures.glBindTexture(GL11C.GL_TEXTURE_2D, target.getMainTexture());
            GLSMFramebuffer.glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, 0);
            GLSMRasterizer.glScissor(2, 2, 1, 1);
            GLSMEnable.glEnable(GL11C.GL_SCISSOR_TEST);
            target.setupMipmapping(true);
            assertTrue(GL11C.glIsEnabled(GL11C.GL_SCISSOR_TEST));
            var scissor = new int[4];
            GL11C.glGetIntegerv(GL11C.GL_SCISSOR_BOX, scissor);
            assertArrayEquals(new int[]{2, 2, 1, 1}, scissor);
            assertEquals(0, GL11C.glGetInteger(GL30C.GL_READ_FRAMEBUFFER_BINDING));
            assertEquals(framebuffer, GL11C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING));
            assertEquals(target.getMainTexture(), GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D));
            GLSMTextures.glBindTexture(GL11C.GL_TEXTURE_2D, texture);
            var pixel = stack.mallocInt(1);
            GLSMTextures.glGetTexImage(GL11C.GL_TEXTURE_2D, 2, GL30C.GL_RED_INTEGER, GL11C.GL_UNSIGNED_INT, pixel);
            assertNoDriverError();
            assertEquals(values.get(10), pixel.get(0));
        } finally {
            GLSMAttribStack.glPopAttrib();
            GLSMFramebuffer.glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, framebuffer);
            target.destroy();
        }
    }

    @Test
    void integerSamplerFetchesTheUploadedTexelAfterGlesTranslation() {
        var format = InternalTextureFormat.R32UI;
        var image = new ImageInformation("idImage", "idSampler", TextureType.TEXTURE_2D, format.getPixelFormat(),
            format, PixelType.UNSIGNED_INT, 2, 1, 1, true, false, 0, 0);
        var previous = SamplerToStorageImageRewriter.activeCandidates();
        SamplerToStorageImageRewriter.setActiveCandidates(SamplerToStorageImageRewriter.buildCandidates(List.of(image)));
        try {
            var stages = TransformPatcher.patchComposite(FULLSCREEN_VERTEX, null, """
                #version 430 core
                uniform usampler2D idSampler;
                out vec4 color;
                void main() {
                    uint id = texelFetch(idSampler, ivec2(1, 0), 0).r;
                    color = vec4(0.0, float(id == 17u), 0.0, 1.0);
                }
                """);
            var program = ProgramBuilder.begin("integer_lookup", stages.get(PatchShaderType.VERTEX), null,
                stages.get(PatchShaderType.FRAGMENT), IntSets.EMPTY_SET).build();
            clearTarget();
            int texture = GLSMTextures.glGenTextures();
            try (MemoryStack stack = MemoryStack.stackPush()) {
                GLSMTextures.glBindTexture(GL11C.GL_TEXTURE_2D, texture);
                GLSMTextures.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_NEAREST);
                GLSMTextures.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_NEAREST);
                GLSMTextures.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL30C.GL_R32UI, 2, 1, 0,
                    GL30C.GL_RED_INTEGER, GL11C.GL_UNSIGNED_INT, stack.ints(3, 17));
                program.use();
                GLSMPrograms.glUniform1i(GLSMPrograms.glGetUniformLocation(program.getProgramId(), image.samplerName()), 0);
                GLSMDraws.glDrawArrays(GL11C.GL_TRIANGLES, 0, 3);
                assertEquals(0x00ff00ff, readPixel(0, 0));
            } finally {
                Program.unbind();
                program.destroy();
                GLSMTextures.glDeleteTextures(texture);
            }
        } finally {
            SamplerToStorageImageRewriter.setActiveCandidates(previous);
        }
    }

    @Test
    void integerTextureTransfersPreserveValuesAndClampNarrowComponents() {
        int texture = GLSMTextures.glGenTextures();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            GLSMTextures.glBindTexture(GL11C.GL_TEXTURE_2D, texture);
            var ids = stack.ints(7, -1, 0x7f00ff01);
            GLSMTextures.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL30C.GL_R32UI, 3, 1, 0,
                GL30C.GL_RED_INTEGER, GL11C.GL_UNSIGNED_INT, ids);
            var result = stack.callocInt(3);
            GLSMTextures.glGetTexImage(GL11C.GL_TEXTURE_2D, 0, GL30C.GL_RED_INTEGER, GL11C.GL_UNSIGNED_INT, result);
            assertNoDriverError();
            assertEquals(ids, result);

            GLSMTextures.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL30C.GL_RG16I, 2, 1, 0,
                GL30C.GL_RG_INTEGER, GL11C.GL_INT, stack.ints(-17, 42, -40000, 50000));
            var pairs = stack.callocInt(4);
            GLSMTextures.glGetTexImage(GL11C.GL_TEXTURE_2D, 0, GL30C.GL_RG_INTEGER, GL11C.GL_INT, pairs);
            assertNoDriverError();
            assertEquals(stack.ints(-17, 42, Short.MIN_VALUE, Short.MAX_VALUE), pairs);
        } finally {
            GLSMTextures.glDeleteTextures(texture);
        }
    }

    @Test
    void floatReadbackUsesAttachmentPrecisionAndRequestedChannels() {
        int texture = GLSMTextures.glGenTextures();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            GLSMTextures.glBindTexture(GL11C.GL_TEXTURE_2D, texture);
            var data = stack.floats(-0.5f, 1.25f, 0.25f, 0.5f);
            GLSMTextures.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL30C.GL_RG16F, 2, 1, 0,
                GL30C.GL_RG, GL11C.GL_FLOAT, data);
            var result = stack.calloc(4 * Float.BYTES);
            GLSMTextures.glGetTexImage(GL11C.GL_TEXTURE_2D, 0, GL30C.GL_RG, GL11C.GL_FLOAT, result);
            assertNoDriverError();
            assertEquals(data, result.asFloatBuffer());
            var bytes = stack.calloc(4);
            GLSMTextures.glGetTexImage(GL11C.GL_TEXTURE_2D, 0, GL30C.GL_RG, GL11C.GL_UNSIGNED_BYTE, bytes);
            assertNoDriverError();
            assertEquals(stack.bytes((byte) 0, (byte) 255, (byte) 64, (byte) 128), bytes);
        } finally {
            GLSMTextures.glDeleteTextures(texture);
        }
    }

    @Test
    void packedMinecraftPixelsPreserveRowSkipsBufferPositionsAndFramebufferBindings() {
        int texture = createTexture(2, 2, null);
        int readFbo = GLSMFramebuffer.glGenFramebuffers();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            GLSMFramebuffer.glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, readFbo);
            int red = 0xabff0000;
            int blue = 0x910000ff;
            var input = stack.ints(0, 0, red, blue, 0, blue, red).position(1);
            GLSMTextures.glPixelStorei(GL11C.GL_UNPACK_ROW_LENGTH, 3);
            GLSMTextures.glPixelStorei(GL11C.GL_UNPACK_SKIP_PIXELS, 1);
            GLSMTextures.glTexSubImage2D(GL11C.GL_TEXTURE_2D, 0, 0, 0, 2, 2,
                GL12C.GL_BGRA, GL12C.GL_UNSIGNED_INT_8_8_8_8_REV, input);
            assertEquals(1, input.position());
            assertEquals(3, GL11C.glGetInteger(GL11C.GL_UNPACK_ROW_LENGTH));
            GLSMTextures.glPixelStorei(GL11C.GL_PACK_SKIP_ROWS, 1);
            var output = stack.ints(-1, -1, -1, -1, -1, -1, -1).position(1);
            GLSMTextures.glGetTexImage(GL11C.GL_TEXTURE_2D, 0, GL12C.GL_BGRA,
                GL12C.GL_UNSIGNED_INT_8_8_8_8_REV, output);
            assertEquals(1, output.position());
            assertEquals(-1, output.get(2));
            assertEquals(red, output.get(3));
            assertEquals(blue, output.get(4));
            assertEquals(blue, output.get(5));
            assertEquals(red, output.get(6));
            assertEquals(1, GL11C.glGetInteger(GL11C.GL_PACK_SKIP_ROWS));
            assertEquals(readFbo, GL11C.glGetInteger(GL30C.GL_READ_FRAMEBUFFER_BINDING));
            assertEquals(framebuffer, GL11C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING));
        } finally {
            GLSMTextures.glPixelStorei(GL11C.GL_UNPACK_ROW_LENGTH, 0);
            GLSMTextures.glPixelStorei(GL11C.GL_UNPACK_SKIP_PIXELS, 0);
            GLSMTextures.glPixelStorei(GL11C.GL_PACK_SKIP_ROWS, 0);
            GLSMFramebuffer.glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, framebuffer);
            GLSMFramebuffer.glDeleteFramebuffers(readFbo);
            GLSMTextures.glDeleteTextures(texture);
        }
    }

    @Test
    void pixelBufferOffsetsAndClientMemoryUseTheCorrectBindingsAfterFailures() {
        int texture = GLSMTextures.glGenTextures();
        int pbo = GLSMBuffers.glGenBuffers();
        int pixel = 0x89234abc;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            GLSMTextures.glBindTexture(GL11C.GL_TEXTURE_2D, texture);
            GLSMBuffers.glBindBuffer(GL21C.GL_PIXEL_UNPACK_BUFFER, pbo);
            GLSMBuffers.glBufferData(GL21C.GL_PIXEL_UNPACK_BUFFER, stack.ints(pixel, 0), GL15C.GL_DYNAMIC_DRAW);
            GLSMTextures.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_RGBA, 1, 1, 0,
                GL12C.GL_BGRA, GL12C.GL_UNSIGNED_INT_8_8_8_8_REV, 0L);
            assertThrows(IllegalArgumentException.class, () -> GLSMTextures.glTexSubImage2D(GL11C.GL_TEXTURE_2D,
                0, 0, 0, 1, 1, GL12C.GL_BGRA, GL11C.GL_UNSIGNED_BYTE, stack.malloc(3)));
            assertEquals(pbo, GL11C.glGetInteger(GL21C.GL_PIXEL_UNPACK_BUFFER_BINDING));
            GLSMBuffers.glBindBuffer(GL21C.GL_PIXEL_PACK_BUFFER, pbo);
            GLSMTextures.glGetTexImage(GL11C.GL_TEXTURE_2D, 0, GL12C.GL_BGRA,
                GL12C.GL_UNSIGNED_INT_8_8_8_8_REV, (long) Integer.BYTES);
            assertThrows(IllegalArgumentException.class, () -> GLSMTextures.glGetTexImage(GL11C.GL_TEXTURE_2D,
                0, GL12C.GL_BGRA, GL11C.GL_UNSIGNED_BYTE, stack.malloc(3)));
            assertEquals(pbo, GL11C.glGetInteger(GL21C.GL_PIXEL_PACK_BUFFER_BINDING));
            var result = stack.mallocInt(1);
            GLSMBuffers.glGetBufferSubData(GL21C.GL_PIXEL_PACK_BUFFER, Integer.BYTES, result);
            assertEquals(pixel, result.get(0));
        } finally {
            GLSMBuffers.glBindBuffer(GL21C.GL_PIXEL_UNPACK_BUFFER, 0);
            GLSMBuffers.glBindBuffer(GL21C.GL_PIXEL_PACK_BUFFER, 0);
            GLSMBuffers.glDeleteBuffers(pbo);
            GLSMTextures.glDeleteTextures(texture);
        }
    }

    @Test
    void proxyTextureReportsDriverLimitAndClearsRejectedDimensions() {
        int maxSize = GL11C.glGetInteger(GL11C.GL_MAX_TEXTURE_SIZE);
        assertTrue(maxSize > 0);
        probeProxyTexture(maxSize);
        assertEquals(maxSize, proxyDimension(GL11C.GL_TEXTURE_WIDTH));
        assertEquals(1, proxyDimension(GL11C.GL_TEXTURE_HEIGHT));
        GLSMTextures.glTexImage2D(GL11C.GL_PROXY_TEXTURE_2D, 1, GL11C.GL_RGBA8, 7, 2, 0,
            GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, (ByteBuffer) null);
        GLSMTextures.glTexImage3D(GL12C.GL_PROXY_TEXTURE_3D, 0, GL11C.GL_RGBA8, 2, 2, 3, 0,
            GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, (ByteBuffer) null);
        assertEquals(3, GLSMTextures.glGetTexLevelParameteri(GL12C.GL_PROXY_TEXTURE_3D, 0, GL12C.GL_TEXTURE_DEPTH));
        assertEquals(maxSize, proxyDimension(GL11C.GL_TEXTURE_WIDTH));
        assertEquals(7, GLSMTextures.glGetTexLevelParameteri(GL11C.GL_PROXY_TEXTURE_2D, 1, GL11C.GL_TEXTURE_WIDTH));
        probeProxyTexture(maxSize + 1);
        assertEquals(0, proxyDimension(GL11C.GL_TEXTURE_WIDTH));
        assertEquals(0, proxyDimension(GL11C.GL_TEXTURE_HEIGHT));
        assertEquals(7, GLSMTextures.glGetTexLevelParameteri(GL11C.GL_PROXY_TEXTURE_2D, 1, GL11C.GL_TEXTURE_WIDTH));
    }

    private static void probeProxyTexture(int width) {
        GLSMTextures.glTexImage2D(GL11C.GL_PROXY_TEXTURE_2D, 0, GL11C.GL_RGBA8, width, 1, 0,
            GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, (ByteBuffer) null);
    }

    private static int proxyDimension(int pname) {
        return GLSMTextures.glGetTexLevelParameteri(GL11C.GL_PROXY_TEXTURE_2D, 0, pname);
    }

    private static int createTexture(int width, int height, ByteBuffer pixels) {
        int texture = GLSMTextures.glGenTextures();
        GLSMTextures.glBindTexture(GL11C.GL_TEXTURE_2D, texture);
        GLSMTextures.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_NEAREST);
        GLSMTextures.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_NEAREST);
        GLSMTextures.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_RGBA8, width, height, 0,
            GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, pixels);
        return texture;
    }

    private static void clearTarget() {
        GLSMFramebuffer.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, framebuffer);
        GLSMRasterizer.glViewport(0, 0, SIZE, SIZE);
        GLSMTextures.glActiveTexture(GL13C.GL_TEXTURE0);
        GLSMEnable.glDisable(GL11C.GL_TEXTURE_2D);
        GLSMBlend.glClearColor(0.0f, 0.0f, 0.0f, 1.0f);
        GLSMFramebuffer.glClear(GL11C.GL_COLOR_BUFFER_BIT);
    }

    private static void drawQuad(float red, float green, float blue) {
        GLSMDraws.glBegin(GL11C.GL_QUADS);
        GLSMCurrentAttribs.glColor4f(red, green, blue, 1.0f);
        quadVertex(-1.0f, -1.0f, 0.0f, 0.0f);
        quadVertex(1.0f, -1.0f, 1.0f, 0.0f);
        quadVertex(1.0f, 1.0f, 1.0f, 1.0f);
        quadVertex(-1.0f, 1.0f, 0.0f, 1.0f);
        GLSMDraws.glEnd();
    }

    private static void quadVertex(float x, float y, float u, float v) {
        GLSMCurrentAttribs.glTexCoord2f(u, v);
        GLSMDraws.glVertex3f(x, y, 0.0f);
    }

    private static int readPixel(int x, int y) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            ByteBuffer pixel = stack.malloc(4);
            GLSMFramebuffer.glReadPixels(x, y, 1, 1, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, pixel);
            return (Byte.toUnsignedInt(pixel.get(0)) << 24) | (Byte.toUnsignedInt(pixel.get(1)) << 16)
                | (Byte.toUnsignedInt(pixel.get(2)) << 8) | Byte.toUnsignedInt(pixel.get(3));
        }
    }

    private static void assertNoDriverError() {
        int error = GL11C.glGetError();
        assertEquals(GL11C.GL_NO_ERROR, error, () -> "GLES driver error 0x" + Integer.toHexString(error));
    }
}

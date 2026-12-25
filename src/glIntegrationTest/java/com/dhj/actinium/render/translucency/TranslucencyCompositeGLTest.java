package com.dhj.actinium.render.translucency;

import com.dhj.actinium.render.RenderWorldRecursionGuard;
import com.gtnewhorizons.angelica.glsm.DepthEcho;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;

import net.coderbot.iris.gl.framebuffer.GlFramebuffer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL33;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TranslucencyCompositeGLTest extends GLStateManagerIntegrationFixture {

    private static final int WIDTH = 4;
    private static final String QUAD_VS = """
        #version 330 core
        uniform float u_Depth;
        void main() {
            vec2 p = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
            gl_Position = vec4(p * 2.0 - 1.0, u_Depth * 2.0 - 1.0, 1.0);
        }
        """;
    private static final String QUAD_FS = """
        #version 330 core
        uniform vec4 u_Color;
        out vec4 color;
        void main() { color = u_Color; }
        """;
    private static final String SPLIT_FS = """
        #version 330 core
        uniform vec4 u_Color;
        uniform bool u_Layered;
        uniform bool u_SplitEnabled;
        uniform sampler2D u_SplitDepth;
        layout(location = 0) out vec4 front;
        layout(location = 1) out vec4 behind;
        void main() {
            bool back = u_Layered && u_SplitEnabled && gl_FragCoord.z > texelFetch(u_SplitDepth, ivec2(gl_FragCoord.xy), 0).r;
            front = back ? vec4(0.0) : u_Color;
            behind = back ? u_Color : vec4(0.0);
        }
        """;

    private int colorTex;
    private int depthTex;
    private GlFramebuffer main;
    private GlFramebuffer scene;
    private GlFramebuffer composite;
    private int sceneDepthTex;
    private int sceneWidth;
    private int quadProgram;
    private int splitProgram;
    private int vao;
    private TranslucencyLayers layers;

    @BeforeAll
    static void initializeGlsm() {
        initializeDisplaySupport();
        installDefaultGlsmConfig();
    }

    @BeforeEach
    void setUp() {
        RenderWorldRecursionGuard.enter();
        colorTex = texture(GL11.GL_RGBA8, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE);
        depthTex = texture(GL30.GL_DEPTH24_STENCIL8, GL30.GL_DEPTH_STENCIL, GL30.GL_UNSIGNED_INT_24_8);
        main = new GlFramebuffer();
        main.addColorAttachment(0, colorTex);
        main.addDepthAttachment(depthTex);
        main.drawBuffers(new int[] { 0 });
        main.readBuffer(0);
        main.bind();
        scene = main;
        sceneDepthTex = depthTex;
        sceneWidth = WIDTH;
        GLSMRasterizer.glViewport(0, 0, WIDTH, 1);
        quadProgram = linkProgram(QUAD_VS, QUAD_FS);
        splitProgram = linkProgram(QUAD_VS, SPLIT_FS);
        vao = GLSMVertexInput.glGenVertexArrays();
        layers = new TranslucencyLayers(new TranslucencyLayers.MainTarget() {
            @Override public int framebuffer() { return scene.getId(); }
            @Override public int compositeFramebuffer() { return composite == null ? framebuffer() : composite.getId(); }
            @Override public int depthTexture() { return sceneDepthTex; }
            @Override public int width() { return sceneWidth; }
            @Override public int height() { return 1; }
            @Override public int depthVersion() { return 0; }
        }, () -> true);
        GLSMDepthStencilAlpha.enableDepthTest();
        GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_LEQUAL);
        GLSMDepthStencilAlpha.glDepthMask(true);
        GLSMBlend.glClearColor(1f, 0f, 0f, 1f);
        GLSMDepthStencilAlpha.glClearDepth(0.9);
        GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
    }

    @AfterEach
    void tearDown() {
        layers.destroy();
        RenderWorldRecursionGuard.exit();
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        main.destroy();
        GLSMTextures.glDeleteTextures(colorTex);
        GLSMTextures.glDeleteTextures(depthTex);
        GLSMPrograms.glUseProgram(0);
        GLSMPrograms.glDeleteProgram(quadProgram);
        GLSMPrograms.glDeleteProgram(splitProgram);
        GLSMVertexInput.glDeleteVertexArrays(vao);
        GLSMBlend.disableBlend();
        GLSMDepthStencilAlpha.disableDepthTest();
        GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_LESS);
        GLSMBlend.glClearColor(0f, 0f, 0f, 0f);
        GLSMDepthStencilAlpha.glClearDepth(1.0);
    }

    private static int texture(int internalFormat, int format, int type) {
        return texture(internalFormat, format, type, WIDTH);
    }

    private static int texture(int internalFormat, int format, int type, int width) {
        final int tex = GLSMTextures.glGenTextures();
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, tex);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, internalFormat, width, 1, 0, format, type, (ByteBuffer) null);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        return tex;
    }

    private void drawInto(TranslucentLayer layer, int column, float depth, float r, float g, float b, float a) {
        drawInto(layer, column, depth, r, g, b, a, GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
    }

    private void drawInto(TranslucentLayer layer, int column, float depth, float r, float g, float b, float a, int srcRgb, int dstRgb) {
        layers.begin(layer);
        drawBlended(quadProgram, column, depth, r, g, b, a, srcRgb, dstRgb);
        layers.end();
    }

    private void drawBlended(int program, int column, float depth, float r, float g, float b, float a, int srcRgb, int dstRgb) {
        GLSMBlend.enableBlend();
        GLSMBlend.glBlendFunc(srcRgb, dstRgb);
        draw(program, column, depth, r, g, b, a);
        GLSMBlend.disableBlend();
    }

    private void drawTerrain(int column, float depth, float r, float g, float b, float a) {
        drawBlended(splitProgram, column, depth, r, g, b, a, GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
    }

    private void draw(int column, float depth, float r, float g, float b, float a) {
        draw(quadProgram, column, depth, r, g, b, a);
    }

    private void draw(int program, int column, float depth, float r, float g, float b, float a) {
        GLSMRasterizer.glViewport(column, 0, 1, 1);
        GLSMPrograms.glUseProgram(program);
        GLSMPrograms.glUniform1f(GLSMPrograms.glGetUniformLocation(program, "u_Depth"), depth);
        GLSMPrograms.glUniform4f(GLSMPrograms.glGetUniformLocation(program, "u_Color"), r, g, b, a);
        GLSMVertexInput.glBindVertexArray(vao);
        GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        GLSMVertexInput.glBindVertexArray(0);
        GLSMPrograms.glUseProgram(0);
        GLSMRasterizer.glViewport(0, 0, sceneWidth, 1);
    }

    private static void assertColumn(ByteBuffer rgba, int column, int r, int g, int b) {
        final int at = column * 4;
        assertEquals(r, rgba.get(at) & 0xFF, 2, "column " + column + " red");
        assertEquals(g, rgba.get(at + 1) & 0xFF, 2, "column " + column + " green");
        assertEquals(b, rgba.get(at + 2) & 0xFF, 2, "column " + column + " blue");
    }

    private static ByteBuffer readColor() {
        return readColor(WIDTH);
    }

    private static ByteBuffer readColor(int width) {
        final ByteBuffer rgba = BufferUtils.createByteBuffer(width * 4);
        GLSMFramebuffer.glReadPixels(0, 0, width, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, rgba);
        return rgba;
    }

    private static FloatBuffer readDepth() {
        return readDepth(WIDTH);
    }

    private static FloatBuffer readDepth(int width) {
        final FloatBuffer depth = BufferUtils.createFloatBuffer(width);
        GLSMFramebuffer.glReadPixels(0, 0, width, 1, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, depth);
        return depth;
    }

    @Test
    void captureRestoresFramebufferViewportAndBlendModeAndExpiresAtFrameEnd() {
        layers.beginFrame();
        GLSMRasterizer.glViewport(1, 2, 3, 4);
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, 0);
        layers.begin(TranslucentLayer.TERRAIN);
        assertTrue(layers.isOpenLayer(TranslucentLayer.TERRAIN));
        assertTrue(GLSMBlend.isLayerBlending());
        GLSMRasterizer.glViewport(0, 0, WIDTH, 1);
        int layerFramebuffer = GLSMFramebuffer.getDrawFramebuffer();
        layers.renderNested(null, () -> {
            assertTrue(RenderWorldRecursionGuard.isNested());
            assertFalse(layers.active());
            assertFalse(layers.redirectsMainBind());
            assertFalse(GLSMBlend.isLayerBlending());
            assertEquals(main.getId(), GLSMFramebuffer.getDrawFramebuffer());
            GLSMRasterizer.glViewport(0, 0, 1, 1);
        });
        assertEquals(layerFramebuffer, GLSMFramebuffer.getDrawFramebuffer());
        assertTrue(GLSMBlend.isLayerBlending());
        assertArrayEquals(new int[] { 0, 0, WIDTH, 1 }, viewport());
        layers.endFrame();
        assertFalse(layers.active());
        assertFalse(layers.isOpenLayer(TranslucentLayer.TERRAIN));
        assertFalse(GLSMBlend.isLayerBlending());
        assertEquals(main.getId(), GLSMFramebuffer.getDrawFramebuffer());
        assertEquals(0, GLSMFramebuffer.getReadFramebuffer());
        assertArrayEquals(new int[] { 1, 2, 3, 4 }, viewport());
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void recursiveFailureRestoresOuterWorldBindingsAndViewport(boolean captureOpen) {
        layers.beginFrame();
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, 0);
        int[] worldViewport = { 1, 2, WIDTH - 1, 1 };
        GLSMRasterizer.glViewport(worldViewport[0], worldViewport[1], worldViewport[2], worldViewport[3]);
        GLSMPrograms.glUseProgram(quadProgram);
        long outerPass = RenderWorldRecursionGuard.outerPassId();
        if (captureOpen) layers.begin(TranslucentLayer.TERRAIN);
        int outerDraw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        int outerRead = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int[] outerViewport = viewport();
        var failure = new IllegalStateException("nested world render failed");
        assertSame(failure, assertThrows(IllegalStateException.class, () -> layers.renderNested(null, () -> {
            assertTrue(RenderWorldRecursionGuard.isNested());
            assertEquals(main.getId(), GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, 0);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, main.getId());
            GLSMPrograms.glUseProgram(splitProgram);
            GLSMRasterizer.glViewport(1, 2, 2, 3);
            throw failure;
        })));
        assertEquals(outerPass, RenderWorldRecursionGuard.outerPassId());
        assertTrue(layers.active());
        assertEquals(captureOpen, layers.isOpenLayer(TranslucentLayer.TERRAIN));
        assertEquals(outerDraw, GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
        assertEquals(outerRead, GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING));
        assertArrayEquals(outerViewport, viewport());
        assertEquals(quadProgram, GLSMPrograms.getActiveProgram());

        layers.endFrame();
        assertEquals(main.getId(), GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
        assertEquals(0, GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING));
        assertArrayEquals(worldViewport, viewport());
    }

    @Test
    void switchingToASmallerSceneCompositesOnlyIntoTheNewTarget() {
        layers.beginFrame();
        drawInto(TranslucentLayer.TERRAIN, 0, 0.3f, 0f, 1f, 0f, 0.5f);
        layers.endFrame();

        sceneWidth = WIDTH - 1;
        int scaledColor = texture(GL11.GL_RGBA8, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, sceneWidth);
        sceneDepthTex = texture(GL30.GL_DEPTH24_STENCIL8, GL30.GL_DEPTH_STENCIL, GL30.GL_UNSIGNED_INT_24_8, sceneWidth);
        scene = new GlFramebuffer();
        try {
            scene.addColorAttachment(0, scaledColor);
            scene.addDepthAttachment(sceneDepthTex);
            scene.drawBuffers(new int[] { 0 });
            scene.readBuffer(0);
            scene.bind();
            GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
            layers.beginFrame();
            layers.begin(TranslucentLayer.TERRAIN);
            try {
                assertArrayEquals(new int[] { 0, 0, sceneWidth, 1 }, viewport());
                GLSMRasterizer.glViewport(0, 0, WIDTH, 1);
                layers.bindOpenLayer(true);
                assertArrayEquals(new int[] { 0, 0, sceneWidth, 1 }, viewport());
                drawBlended(quadProgram, sceneWidth - 1, 0.4f, 0f, 0f, 1f, 0.5f,
                    GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
            } finally {
                layers.end();
            }

            main.bind();
            layers.composite();
            assertEquals(main.getId(), GLSMFramebuffer.getDrawFramebuffer());
            assertEquals(main.getId(), GLSMFramebuffer.getReadFramebuffer());
            assertArrayEquals(new int[] { 0, 0, WIDTH, 1 }, viewport());
            assertColumn(readColor(), sceneWidth - 1, 255, 0, 0);
            assertEquals(0.9f, readDepth().get(sceneWidth - 1), 1e-4f);

            scene.bind();
            ByteBuffer color = readColor(sceneWidth);
            assertColumn(color, 0, 255, 0, 0);
            assertColumn(color, sceneWidth - 1, 127, 0, 128);
            assertEquals(0.4f, readDepth(sceneWidth).get(sceneWidth - 1), 1e-4f);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            layers.endFrame();
            main.bind();
            scene.destroy();
            GLSMTextures.glDeleteTextures(scaledColor);
            GLSMTextures.glDeleteTextures(sceneDepthTex);
        }
    }

    @Test
    void aNewFrameClearsLayerPixelsFromAnAbortedFrame() {
        layers.beginFrame();
        drawInto(TranslucentLayer.TERRAIN, 0, 0.3f, 0f, 1f, 0f, 0.5f);
        layers.endFrame();
        layers.beginFrame();
        drawInto(TranslucentLayer.TERRAIN, 1, 0.3f, 0f, 0f, 1f, 0.5f);
        layers.composite();
        final ByteBuffer color = readColor();
        assertColumn(color, 0, 255, 0, 0);
        assertColumn(color, 1, 127, 0, 128);
    }

    private static int[] viewport() {
        final int[] viewport = new int[4];
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
        return viewport;
    }

    private static int linkProgram(String vertexSource, String fragmentSource) {
        final int vertex = compileShader(GL20.GL_VERTEX_SHADER, vertexSource);
        final int fragment = compileShader(GL20.GL_FRAGMENT_SHADER, fragmentSource);
        final int program = GL20.glCreateProgram();
        GL20.glAttachShader(program, vertex);
        GL20.glAttachShader(program, fragment);
        GL20.glLinkProgram(program);
        GL20.glDeleteShader(vertex);
        GL20.glDeleteShader(fragment);
        assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(program, GL20.GL_LINK_STATUS), () -> GL20.glGetProgramInfoLog(program));
        return program;
    }

    private static int compileShader(int type, String source) {
        final int shader = GL20.glCreateShader(type);
        GL20.glShaderSource(shader, source);
        GL20.glCompileShader(shader);
        assertEquals(GL11.GL_TRUE, GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS), () -> GL20.glGetShaderInfoLog(shader));
        return shader;
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void compositesLayersByDepthAndWritesNearestDepth(boolean stencil) {
        if (!stencil) {
            main.destroy();
            GLSMTextures.glDeleteTextures(depthTex);
            depthTex = texture(GL11.GL_DEPTH_COMPONENT, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT);
            main = new GlFramebuffer();
            main.addColorAttachment(0, colorTex);
            main.addDepthAttachment(depthTex);
            main.drawBuffers(new int[] { 0 });
            main.readBuffer(0);
            main.bind();
            scene = main;
            sceneDepthTex = depthTex;
            GLSMFramebuffer.glClear(GL11.GL_DEPTH_BUFFER_BIT);
        } else {
            GLSMDepthStencilAlpha.glClearStencil(0x35);
            GLSMFramebuffer.glClear(GL11.GL_STENCIL_BUFFER_BIT);
            GLSMDepthStencilAlpha.glClearStencil(0);
        }
        layers.beginFrame();
        if (stencil) {
            layers.begin(TranslucentLayer.TERRAIN);
            try {
                final ByteBuffer value = BufferUtils.createByteBuffer(4);
                GLSMFramebuffer.glReadPixels(0, 0, 1, 1, GL11.GL_STENCIL_INDEX, GL11.GL_UNSIGNED_BYTE, value);
                assertEquals(0x35, value.get(0) & 0xFF, "the layer receives the scene stencil value");
            } finally {
                layers.end();
            }
        }
        drawInto(TranslucentLayer.TERRAIN, 0, 0.3f, 0f, 1f, 0f, 0.5f);
        drawInto(TranslucentLayer.PARTICLES, 0, 0.5f, 0f, 0f, 1f, 0.5f);
        drawInto(TranslucentLayer.TERRAIN, 1, 0.95f, 0f, 0f, 1f, 0.5f);
        drawInto(TranslucentLayer.CLOUDS, 2, 0.5f, 0f, 0.4f, 0f, 0f, GL11.GL_ONE, GL11.GL_ONE);
        drawInto(TranslucentLayer.TERRAIN, 3, 0.5f, 0f, 1f, 0f, 0.5f);
        draw(3, 0.2f, 0f, 0f, 1f, 1f);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE7);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, colorTex);
        GLSMPrograms.glUseProgram(quadProgram);
        GLSMVertexInput.glBindVertexArray(vao);
        final int sampler = GL33.glGenSamplers();
        try {
            GLSMTextures.glBindSampler(7, sampler);
            layers.composite();
            assertEquals(7, GLSMTextures.getActiveTextureUnit());
            assertEquals(colorTex, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
            assertEquals(sampler, GL11.glGetInteger(GL33.GL_SAMPLER_BINDING));
            assertEquals(quadProgram, GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM));
            assertEquals(vao, GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLSMTextures.glBindSampler(7, 0);
            GL33.glDeleteSamplers(sampler);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        }

        final ByteBuffer color = readColor();
        assertColumn(color, 0, 64, 128, 64);
        assertColumn(color, 1, 255, 0, 0);
        assertColumn(color, 2, 255, 102, 0);
        assertColumn(color, 3, 0, 0, 255);
        final FloatBuffer depth = readDepth();
        final float[] expected = { 0.3f, 0.9f, 0.5f, 0.2f };
        for (int i = 0; i < WIDTH; i++) assertEquals(expected[i], depth.get(i), 1e-4f, "column " + i + " depth");

        layers.composite();
        final ByteBuffer again = readColor();
        for (int i = 0; i < WIDTH * 4; i++) assertEquals(color.get(i), again.get(i), "a composite with no new layer draws changes nothing");
    }

    @Test
    void maskedCompositeAccumulatesVisibleAlphaAndSeparatesAdditiveLight() {
        int reactive = texture(GL30.GL_R8, GL11.GL_RED, GL11.GL_UNSIGNED_BYTE);
        int transparency = texture(GL30.GL_R8, GL11.GL_RED, GL11.GL_UNSIGNED_BYTE);
        composite = new GlFramebuffer();
        try {
            composite.addColorAttachment(0, colorTex);
            composite.addColorAttachment(1, reactive);
            composite.addColorAttachment(2, transparency);
            composite.addDepthAttachment(depthTex);
            composite.drawBuffers(new int[]{1, 2});
            composite.bind();
            GLSMBlend.glClearColor(0, 0, 0, 0);
            GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
            composite.drawBuffers(new int[]{0, 1, 2});
            main.bind();
            layers.beginFrame();
            drawInto(TranslucentLayer.TERRAIN, 0, 0.3f, 0, 1, 0, 0.5f);
            drawInto(TranslucentLayer.PARTICLES, 0, 0.5f, 0, 0, 1, 0.5f);
            drawInto(TranslucentLayer.WEATHER, 1, 0.4f, 0, 0.4f, 0, 0, GL11.GL_ONE, GL11.GL_ONE);
            drawInto(TranslucentLayer.TERRAIN, 2, 0.3f, 0, 1, 0, 0.5f);
            draw(2, 0.2f, 0, 0, 1, 1);
            layers.composite();

            assertEquals(main.getId(), GLSMFramebuffer.getDrawFramebuffer());
            assertColumn(readColor(), 0, 64, 128, 64);
            assertColumn(readColor(), 2, 0, 0, 255);
            assertEquals(0.3f, readDepth().get(0), 1e-4f);
            composite.bindAsReadBuffer();
            GLSMFramebuffer.glReadBuffer(GL30.GL_COLOR_ATTACHMENT1);
            ByteBuffer reactions = readColor();
            assertColumn(reactions, 0, 191, 0, 0);
            assertColumn(reactions, 1, 102, 0, 0);
            assertColumn(reactions, 2, 0, 0, 0);
            GLSMFramebuffer.glReadBuffer(GL30.GL_COLOR_ATTACHMENT2);
            ByteBuffer coverage = readColor();
            assertColumn(coverage, 0, 191, 0, 0);
            assertColumn(coverage, 1, 0, 0, 0);
            assertColumn(coverage, 2, 0, 0, 0);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            main.bind();
            composite.destroy();
            composite = null;
            GLSMTextures.glDeleteTextures(reactive);
            GLSMTextures.glDeleteTextures(transparency);
        }
    }

    @Test
    void terrainBehindTheBlockEntityLayerCompositesBehindIt() {
        layers.beginFrame();
        drawInto(TranslucentLayer.BLOCK_ENTITIES, 0, 0.5f, 0f, 0f, 1f, 0.5f);
        drawInto(TranslucentLayer.BLOCK_ENTITIES, 1, 0.5f, 0f, 0f, 1f, 0.5f);
        drawInto(TranslucentLayer.PARTICLES, 1, 0.55f, 0f, 1f, 0f, 0.5f);
        layers.begin(TranslucentLayer.TERRAIN);
        GLSMPrograms.glUseProgram(splitProgram);
        layers.beginTerrainSplit(splitProgram);
        drawTerrain(0, 0.6f, 0f, 1f, 0f, 0.5f);
        drawTerrain(0, 0.3f, 1f, 1f, 1f, 0.5f);
        drawTerrain(1, 0.6f, 1f, 1f, 1f, 0.5f);
        layers.endTerrainSplit();
        assertEquals(0, GL20.glGetUniformi(splitProgram, GL20.glGetUniformLocation(splitProgram, "u_Layered")));
        assertEquals(0, GL20.glGetUniformi(splitProgram, GL20.glGetUniformLocation(splitProgram, "u_SplitEnabled")));
        layers.end();
        layers.composite();

        final ByteBuffer color = readColor();
        assertColumn(color, 0, 159, 159, 191);
        assertColumn(color, 1, 64, 96, 159);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void glowDepthOrdersAdditiveTesrsAgainstOtherLayers(boolean replay) {
        layers.beginFrame();
        drawInto(TranslucentLayer.PARTICLES, 0, 0.5f, 0f, 1f, 0f, 0.5f);
        layers.begin(TranslucentLayer.BLOCK_ENTITIES);
        try {
            if (replay) DepthEcho.beginTracking();
            GLSMDepthStencilAlpha.glDepthMask(false);
            drawBlended(quadProgram, 0, 0.3f, 0f, 0f, 0.4f, 0f, GL11.GL_ONE, GL11.GL_ONE);
            if (replay) {
                assertTrue(DepthEcho.endTracking());
                assertTrue(layers.beginGlowReplay());
                try {
                    drawBlended(quadProgram, 0, 0.3f, 0f, 0f, 0.4f, 0f, GL11.GL_ONE, GL11.GL_ONE);
                } finally {
                    layers.endGlowReplay();
                }
            }
            assertFalse(GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK));
        } finally {
            GLSMDepthStencilAlpha.glDepthMask(true);
            layers.end();
        }
        layers.composite();
        assertColumn(readColor(), 0, 127, 128, 102);
        assertEquals(0.3f, readDepth().get(0), 1e-4f);
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }
}

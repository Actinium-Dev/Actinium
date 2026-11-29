package com.dhj.actinium.render.terrain;

import java.nio.ByteBuffer;
import java.util.Properties;

import com.dhj.actinium.resourcepack.ctm.BetterGlass;
import com.dhj.actinium.resourcepack.ctm.BetterGlass.Pass;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.states.BlendState;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkMeshFormats;
import net.coderbot.iris.gl.blending.BlendModeOverride;
import net.coderbot.iris.samplers.IrisSamplers;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import static org.junit.jupiter.api.Assertions.*;

class BetterGlassPipelineGLTest extends GLStateManagerIntegrationFixture {
    @BeforeAll
    static void initializeGlsm() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
    }

    @Test
    void backfaceDisablesGpuAndCpuCullingAndRestoresCallerDepth() {
        GLSMEnable.glEnable(GL11.GL_CULL_FACE);
        GLSMDepthStencilAlpha.glDepthMask(false);
        var pass = pass(Pass.BACKFACE, BetterGlass.Settings.DEFAULT);
        pass.startDrawing();
        try {
            pass.setupDrawingState();
            assertFalse(GL11.glIsEnabled(GL11.GL_CULL_FACE));
            assertFalse(pass.allowsBlockFaceCulling());
            assertTrue(GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK));
        } finally {
            pass.endDrawing();
        }
        assertTrue(GL11.glIsEnabled(GL11.GL_CULL_FACE));
        assertFalse(GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK));
    }

    @ParameterizedTest
    @CsvSource({"alpha,0.5", "add,0.625", "subtract,0.5625", "multiply,0.3125", "dodge,1.0",
            "burn,0.0625", "screen,0.8125", "overlay,0.375", "color,0.375", "replace,0.75", "none,0.75",
            "1 1,1.0"})
    void overlayBlendDrawsExpectedPixelsAfterShaderOverrideAndRestoresState(String blend, float expected) {
        int framebuffer = GL30.glGenFramebuffers();
        int texture = GL11.glGenTextures();
        int vao = GL30.glGenVertexArrays();
        int program = program();
        var properties = new Properties();
        properties.setProperty("blend.overlay", blend);
        properties.setProperty("enableLightmap.overlay", "true");
        var pass = pass(Pass.OVERLAY, BetterGlass.Settings.parse(properties));
        try {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 4, 4, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
            GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, texture, 0);
            GL11.glDrawBuffer(GL30.GL_COLOR_ATTACHMENT0);
            assertEquals(GL30.GL_FRAMEBUFFER_COMPLETE, GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER));
            GLSMRasterizer.glViewport(0, 0, 4, 4);
            GLSMEnable.glDisable(GL11.GL_DEPTH_TEST);
            GLSMEnable.glDisable(GL11.GL_CULL_FACE);
            GLSMEnable.glDisable(GL11.GL_BLEND);
            GLSMBlend.glBlendFuncSeparate(GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE, GL11.GL_ZERO);
            GLSMBlend.glClearColor(0.25f, 0.25f, 0.25f, 1f);
            GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
            GLSMVertexInput.glBindVertexArray(vao);
            GLSMPrograms.glUseProgram(program);
            pass.startDrawing();
            try {
                new BlendModeOverride(new BlendState(GL11.GL_ZERO, GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE)).apply();
                pass.setupDrawingState();
                assertTrue(GL11.glIsEnabled(GL11.GL_POLYGON_OFFSET_FILL));
                assertEquals(-2.0f, GL11.glGetFloat(GL11.GL_POLYGON_OFFSET_FACTOR));
                GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
                var pixel = BufferUtils.createByteBuffer(4);
                GL11.glReadPixels(1, 1, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
                assertEquals(expected, (pixel.get(0) & 255) / 255f, 0.01f);
            } finally {
                BlendModeOverride.restore();
                pass.endDrawing();
            }
            assertFalse(GL11.glIsEnabled(GL11.GL_CULL_FACE));
            assertFalse(GL11.glIsEnabled(GL11.GL_POLYGON_OFFSET_FILL));
            assertFalse(GL11.glIsEnabled(GL11.GL_BLEND));
            assertEquals(GL11.GL_ONE, GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB));
            assertEquals(GL11.GL_ZERO, GL11.glGetInteger(GL14.GL_BLEND_DST_RGB));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            pass.delete();
            GLSMPrograms.glUseProgram(0);
            GL20.glDeleteProgram(program);
            GLSMVertexInput.glBindVertexArray(0);
            GL30.glDeleteVertexArrays(vao);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            GL30.glDeleteFramebuffers(framebuffer);
            GLSMTextures.glDeleteTextures(texture);
        }
    }

    @Test
    void disabledLightmapUsesWhiteTextureAndRestoresOriginalBinding() {
        int original = GL11.glGenTextures();
        int lightmapUnit = GL13.GL_TEXTURE0 + IrisSamplers.LIGHTMAP_TEXTURE_UNIT;
        GLSMTextures.glActiveTexture(lightmapUnit);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, original);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        var properties = new Properties();
        properties.setProperty("enableLightmap.overlay", "false");
        var pass = pass(Pass.OVERLAY, BetterGlass.Settings.parse(properties));
        int white;
        pass.startDrawing();
        try {
            pass.setupDrawingState();
            GLSMTextures.glActiveTexture(lightmapUnit);
            white = GLSMQueries.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
            assertNotEquals(original, white);
            var pixel = BufferUtils.createByteBuffer(4);
            GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
            for (int channel = 0; channel < 4; channel++) assertEquals(255, pixel.get(channel) & 255);
        } finally {
            pass.endDrawing();
        }
        GLSMTextures.glActiveTexture(lightmapUnit);
        assertEquals(original, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
        pass.delete();
        assertFalse(GLSMTextures.glIsTexture(white));
        GLSMTextures.glDeleteTextures(original);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
    }

    private static TerrainRenderPass pass(Pass pass, BetterGlass.Settings settings) {
        return TerrainRenderPass.builder().name(pass.key()).vertexType(ChunkMeshFormats.COMPACT)
                .primitiveType(QuadPrimitiveType.TRIANGULATED).writesDepth(pass == Pass.BACKFACE)
                .pipelineState(new BetterGlassPipeline(TerrainRenderPass.PipelineState.DEFAULT, pass, settings)).build();
    }

    private static int program() {
        int vertex = shader(GL20.GL_VERTEX_SHADER, """
                #version 330 core
                void main() {
                    vec2 p = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
                    gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
                }
                """);
        int fragment = shader(GL20.GL_FRAGMENT_SHADER, """
                #version 330 core
                out vec4 color;
                void main() { color = vec4(0.75, 0.75, 0.75, 0.5); }
                """);
        int program = GL20.glCreateProgram();
        GL20.glAttachShader(program, vertex);
        GL20.glAttachShader(program, fragment);
        GL20.glLinkProgram(program);
        assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(program, GL20.GL_LINK_STATUS), GL20.glGetProgramInfoLog(program));
        GL20.glDeleteShader(vertex);
        GL20.glDeleteShader(fragment);
        return program;
    }

    private static int shader(int type, String source) {
        int shader = GL20.glCreateShader(type);
        GL20.glShaderSource(shader, source);
        GL20.glCompileShader(shader);
        assertEquals(GL11.GL_TRUE, GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS), GL20.glGetShaderInfoLog(shader));
        return shader;
    }
}

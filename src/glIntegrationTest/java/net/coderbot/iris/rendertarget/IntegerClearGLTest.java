package net.coderbot.iris.rendertarget;

import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import net.coderbot.iris.gl.texture.DepthBufferFormat;
import net.coderbot.iris.pipeline.ClearPassCreator;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.coderbot.iris.shaderpack.PackDirectives;
import net.coderbot.iris.shaderpack.ProgramSet;
import net.coderbot.iris.shaderpack.ShaderPack;
import net.coderbot.iris.shaderpack.ShaderProperties;
import net.coderbot.iris.shaderpack.include.AbsolutePackPath;
import net.coderbot.iris.shadows.ShadowRenderTargets;
import org.joml.Vector4f;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.mockito.MockMakers;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.withSettings;

class IntegerClearGLTest extends GLStateManagerIntegrationFixture {
    @BeforeAll
    static void initialize() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.markSplashComplete("IntegerClearGLTest");
        var caps = GL.getCapabilities();
        RenderSystem.initializeGlslCapabilityForTesting(caps.OpenGL43 ? 430 : 150);
        RenderSystem.initializeFormatFallbackSupportForTesting(caps.OpenGL31, caps.OpenGL30);
    }

    private static PackDirectives directives(String fragment) {
        return new ProgramSet(AbsolutePackPath.fromAbsolutePath("/"), path -> switch (path.getPathString()) {
            case "/composite.vsh" -> "void main() {}";
            case "/composite.fsh" -> fragment + "void main() {}";
            default -> null;
        }, ShaderProperties.empty(), mock(ShaderPack.class, withSettings().mockMaker(MockMakers.SUBCLASS))).getPackDirectives();
    }

    @Test
    void mixedWorldTargetsPreserveFloatsAndTruncateSignedAndUnsignedValues() {
        var pack = directives("""
            const int colortex2Format = RGBA32I;
            const int colortex7Format = RGBA32UI;
            const int colortex15Format = RGBA16F;
            const vec4 colortex2ClearColor = vec4(-2.75, 17.5, 3.0, 1.0);
            const vec4 colortex7ClearColor = vec4(-2.75, 17.5, 3.0, 1.0);
            const vec4 colortex15ClearColor = vec4(-2.75, 17.5, 3.0, 1.0);
            """);
        var depth = new DepthTexture(4, 4, DepthBufferFormat.DEPTH24);
        var targets = new RenderTargets(depth, 4, 4, depth.getTextureId(), 0, DepthBufferFormat.DEPTH24, pack);
        try {
            for (int index : new int[]{2, 7, 15}) targets.getOrCreate(index);
            var passes = ClearPassCreator.createClearPasses(targets, false, pack.getRenderTargetDirectives());
            for (var clear : passes) clear.execute(new Vector4f());
            for (boolean alt : new boolean[]{false, true}) {
                targets.createClearFramebuffer(alt, new int[]{2}).bind();
                assertPixel(GL11.GL_INT, -2, 17, 3, 1);
                targets.createClearFramebuffer(alt, new int[]{7}).bind();
                assertPixel(GL11.GL_UNSIGNED_INT, 0, 17, 3, 1);
                targets.createClearFramebuffer(alt, new int[]{15}).bind();
                var pixel = BufferUtils.createFloatBuffer(4);
                GLSMFramebuffer.glReadPixels(0, 0, 1, 1, GL11.GL_RGBA, GL11.GL_FLOAT, pixel);
                float[] actual = new float[4];
                pixel.get(actual);
                assertArrayEquals(new float[]{-2.75f, 17.5f, 3f, 1f}, actual);
            }
        } finally {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            targets.destroy();
            depth.destroy();
        }
    }

    @Test
    void lateHistoryTargetsUseTheWholeUnsignedRange() {
        var pack = directives("""
            const int colortex18Format = RGB10_A2UI;
            const bool colortex18Clear = false;
            const vec4 colortex18ClearColor = vec4(2048.0, 650.5, -1.0, 4.0);
            const int colortex19Format = RGBA32UI;
            const bool colortex19Clear = false;
            const vec4 colortex19ClearColor = vec4(2147483648.0, 4294967296.0, -1.0, 1.25);
            """);
        var depth = new DepthTexture(4, 4, DepthBufferFormat.DEPTH24);
        var targets = new RenderTargets(depth, 4, 4, depth.getTextureId(), 0, DepthBufferFormat.DEPTH24, pack);
        try {
            targets.onFullClear();
            targets.getOrCreate(18);
            targets.getOrCreate(19);
            for (boolean alt : new boolean[]{false, true}) {
                targets.createClearFramebuffer(alt, new int[]{18}).bind();
                assertPixel(GL11.GL_UNSIGNED_INT, 1023, 650, 0, 3);
                targets.createClearFramebuffer(alt, new int[]{19}).bind();
                assertPixel(GL11.GL_UNSIGNED_INT, 0x80000000, 0xffffffff, 0, 1);
            }
        } finally {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            targets.destroy();
            depth.destroy();
        }
    }

    @Test
    void shadowAttachmentsRespectSignednessAndStorageWidth() {
        var settings = directives("""
            const int shadowcolor0Format = RGBA8I;
            const int shadowcolor1Format = RGBA8UI;
            const vec4 shadowcolor0ClearColor = vec4(-2.75, 17.5, 300.0, 1.0);
            const vec4 shadowcolor1ClearColor = vec4(-2.75, 17.5, 300.0, 1.0);
            """).getShadowDirectives();
        var pipeline = mock(WorldRenderingPipeline.class, withSettings().mockMaker(MockMakers.PROXY));
        var targets = new ShadowRenderTargets(pipeline, 4, settings);
        try {
            targets.getOrCreate(0);
            targets.getOrCreate(1);
            var passes = ClearPassCreator.createShadowClearPasses(targets, true, settings);
            for (var clear : passes) clear.execute(new Vector4f());
            for (int index : new int[]{0, 1}) {
                int type = index == 0 ? GL11.GL_INT : GL11.GL_UNSIGNED_INT;
                int[] expected = index == 0 ? new int[]{-2, 17, 127, 1} : new int[]{0, 17, 255, 1};
                targets.createFramebufferWritingToMain(new int[]{index}).bind();
                assertPixel(type, expected);
                targets.createFramebufferWritingToAlt(new int[]{index}).bind();
                assertPixel(type, expected);
            }
        } finally {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            targets.destroy();
        }
    }

    private static void assertPixel(int type, int... expected) {
        var pixel = BufferUtils.createIntBuffer(4);
        GLSMFramebuffer.glReadPixels(0, 0, 1, 1, GL30.GL_RGBA_INTEGER, type, pixel);
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        int[] actual = new int[4];
        pixel.get(actual);
        assertArrayEquals(expected, actual);
    }
}

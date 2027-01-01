package net.coderbot.iris.postprocess;

import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import net.coderbot.iris.gl.framebuffer.GlFramebuffer;
import net.coderbot.iris.gl.program.ProgramBuilder;
import net.coderbot.iris.gl.shader.ProgramCreator;
import net.coderbot.iris.gui.option.DisplayColorSpace;
import net.coderbot.iris.rendertarget.RenderTarget;
import net.minecraft.client.shader.Framebuffer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.mockito.MockMakers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.withSettings;

class ColorSpaceConverterGLTest extends GLStateManagerIntegrationFixture {
    @BeforeAll
    static void initializeGlsm() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.markSplashComplete("ColorSpaceConverterGLTest");
        GLStateManager.recreateDefaultVertexArray();
        RenderSystem.initializeGlslCapabilityForTesting(150);
    }

    @ParameterizedTest
    @CsvSource({
        "SRGB,       210, 82, 34,  3,  7, 10",
        "DCI_P3,     204,111, 73, 19, 24, 28",
        "DISPLAY_P3, 195, 90, 50,  4,  7, 10",
        "REC2020,    167, 84, 35,  2,  2,  3",
        "ADOBE_RGB,  184, 83, 42, 12, 16, 18"
    })
    void convertsBrightAndDarkTexelsAndPreservesAlpha(DisplayColorSpace space, int red, int green, int blue,
                                                      int darkRed, int darkGreen, int darkBlue) {
        try (var display = new Display(3, 2); var converter = new ColorSpaceConverter(false)) {
            converter.process(display.target, space);
            display.assertPixel(0, 0, red, green, blue, 93);
            display.assertPixel(2, 1, darkRed, darkGreen, darkBlue, 211);
        }
    }

    @Test
    void switchingOutputSizeAndGamutDoesNotTouchHistoryOrDoubleConvertPackOutput() {
        try (var small = new Display(3, 2); var nativeSize = new Display(7, 5);
             var converter = new ColorSpaceConverter(false); var corrected = new ColorSpaceConverter(true)) {
            converter.process(small.target, DisplayColorSpace.REC2020);
            converter.process(nativeSize.target, DisplayColorSpace.DISPLAY_P3);
            nativeSize.assertPixel(0, 0, 195, 90, 50, 93);
            nativeSize.assertPixel(6, 4, 4, 7, 10, 211);
            small.assertPixel(0, 0, 167, 84, 35, 93);
            corrected.process(nativeSize.target, DisplayColorSpace.ADOBE_RGB);
            converter.process(nativeSize.target, DisplayColorSpace.SRGB);
            nativeSize.assertPixel(0, 0, 195, 90, 50, 93);
            small.assertPixel(0, 0, 167, 84, 35, 93);
        }
    }

    @Test
    void isolatesTheFullscreenDrawFromTheVanillaPostChain() {
        int program = ProgramBuilder.compileGraphics("post_chain", null,
            "#version 150\nvoid main() { gl_Position = vec4(0); }", null, null, null,
            "#version 150\nout vec4 color; void main() { color = vec4(0.0); }",
            GLSMPrograms::glShaderSource, ProgramCreator::bindDefaultAttributes);
        int vao = GLSMVertexInput.glGenVertexArrays();
        try (var display = new Display(5, 3); var other = new Display(2, 2); var converter = new ColorSpaceConverter(false)) {
            GLSMAttribStack.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
            try {
                GLSMPrograms.glUseProgram(program);
                GLSMVertexInput.glBindVertexArray(vao);
                other.framebuffer.bindAsDrawBuffer();
                display.framebuffer.bindAsReadBuffer();
                GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
                GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, other.target.framebufferTexture);
                GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
                GLSMRasterizer.glViewport(1, 2, 3, 4);
                GLSMRasterizer.enableScissorTest();
                GLSMRasterizer.glScissor(1, 1, 1, 1);
                GLSMBlend.glColorMask(false, false, false, false);
                GLSMBlend.enableBlend();
                GLSMDepthStencilAlpha.enableDepthTest();
                GLSMEnable.glEnable(GL30.GL_RASTERIZER_DISCARD);
                converter.process(display.target, DisplayColorSpace.DISPLAY_P3);

                assertEquals(program, GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM));
                assertEquals(vao, GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING));
                assertEquals(display.framebuffer.getId(), GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING));
                assertEquals(other.framebuffer.getId(), GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
                assertEquals(GL13.GL_TEXTURE1, GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE));
                GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
                assertEquals(other.target.framebufferTexture, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
                assertTrue(GL11.glIsEnabled(GL11.GL_SCISSOR_TEST));
                assertTrue(GL11.glIsEnabled(GL11.GL_BLEND));
                assertTrue(GL11.glIsEnabled(GL11.GL_DEPTH_TEST));
                assertTrue(GL11.glIsEnabled(GL30.GL_RASTERIZER_DISCARD));
                assertFalse(GLStateManager.getColorMask().red);
                var viewport = BufferUtils.createIntBuffer(4);
                GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
                assertEquals(1, viewport.get(0));
                assertEquals(2, viewport.get(1));
                assertEquals(3, viewport.get(2));
                assertEquals(4, viewport.get(3));
            } finally {
                GLSMEnable.glDisable(GL30.GL_RASTERIZER_DISCARD);
                GLSMPrograms.glUseProgram(0);
                GLSMVertexInput.glBindVertexArray(0);
                GLSMAttribStack.glPopAttrib();
            }
            display.assertPixel(0, 0, 195, 90, 50, 93);
            other.assertPixel(0, 0, 210, 82, 34, 93);
        } finally {
            GLSMVertexInput.glDeleteVertexArrays(vao);
            GLSMPrograms.glDeleteProgram(program);
        }
    }

    private static final class Display implements AutoCloseable {
        private final Framebuffer target = mock(Framebuffer.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        private final GlFramebuffer framebuffer = new GlFramebuffer();
        private final RenderTarget color;

        Display(int width, int height) {
            color = RenderTarget.builder().setDimensions(width, height).build();
            framebuffer.addColorAttachment(0, color.getMainTexture());
            target.framebufferObject = framebuffer.getId();
            target.framebufferTexture = color.getMainTexture();
            target.framebufferWidth = width;
            target.framebufferHeight = height;
            var pixels = BufferUtils.createByteBuffer(width * height * 4);
            pixels.put((byte) 210).put((byte) 82).put((byte) 34).put((byte) 93);
            while (pixels.hasRemaining()) pixels.put((byte) 3).put((byte) 7).put((byte) 10).put((byte) 211);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, target.framebufferTexture);
            GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, width, height, GL11.GL_RGBA,
                GL11.GL_UNSIGNED_BYTE, pixels.flip());
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        }

        void assertPixel(int x, int y, int red, int green, int blue, int alpha) {
            framebuffer.bindAsReadBuffer();
            var pixel = BufferUtils.createByteBuffer(4);
            GLSMFramebuffer.glReadPixels(x, y, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            assertEquals(red, Byte.toUnsignedInt(pixel.get(0)), 1.0);
            assertEquals(green, Byte.toUnsignedInt(pixel.get(1)), 1.0);
            assertEquals(blue, Byte.toUnsignedInt(pixel.get(2)), 1.0);
            assertEquals(alpha, Byte.toUnsignedInt(pixel.get(3)));
        }

        @Override
        public void close() {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            framebuffer.destroy();
            color.destroy();
        }
    }
}

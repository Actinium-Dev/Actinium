package net.coderbot.iris.rendertarget;

import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import it.unimi.dsi.fastutil.ints.IntSets;
import it.unimi.dsi.fastutil.objects.Object2ObjectMaps;
import net.coderbot.iris.gl.framebuffer.GlFramebuffer;
import net.coderbot.iris.gl.image.ImageHolder;
import net.coderbot.iris.gl.program.ProgramBuilder;
import net.coderbot.iris.gl.program.ProgramSamplers;
import net.coderbot.iris.gl.shader.ProgramCreator;
import net.coderbot.iris.gl.texture.DepthBufferFormat;
import net.coderbot.iris.gl.texture.InternalTextureFormat;
import net.coderbot.iris.gl.texture.TextureAccess;
import net.coderbot.iris.gl.texture.TextureScaleOverride;
import net.coderbot.iris.pipeline.ClearPassCreator;
import net.coderbot.iris.samplers.IrisImages;
import net.coderbot.iris.samplers.IrisSamplers;
import net.coderbot.iris.shaderpack.PackDirectives;
import net.coderbot.iris.shaderpack.ProgramSet;
import net.coderbot.iris.shaderpack.ShaderPack;
import net.coderbot.iris.shaderpack.ShaderProperties;
import net.coderbot.iris.shaderpack.include.AbsolutePackPath;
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

import java.util.function.IntSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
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

    private static float readRed(GlFramebuffer framebuffer) {
        framebuffer.bindAsReadBuffer();
        var pixel = BufferUtils.createFloatBuffer(4);
        GLSMFramebuffer.glReadPixels(0, 0, 1, 1, GL11.GL_RGBA, GL11.GL_FLOAT, pixel);
        return pixel.get(0);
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
            var custom = mock(TextureAccess.class, withSettings().mockMaker(MockMakers.PROXY));
            when(custom.getTextureId()).thenReturn(depth::getTextureId);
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

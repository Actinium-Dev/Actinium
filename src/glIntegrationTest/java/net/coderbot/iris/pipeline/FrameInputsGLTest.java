package net.coderbot.iris.pipeline;

import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMInitConfig;
import it.unimi.dsi.fastutil.ints.IntSets;
import net.coderbot.iris.gl.image.GlImage;
import net.coderbot.iris.gl.program.ComputeProgram;
import net.coderbot.iris.gl.program.ProgramBuilder;
import net.coderbot.iris.gl.texture.InternalTextureFormat;
import net.coderbot.iris.gl.texture.PixelFormat;
import net.coderbot.iris.gl.texture.PixelType;
import net.coderbot.iris.gl.texture.TextureType;
import net.coderbot.iris.shaderpack.PackShadowDirectives;
import net.coderbot.iris.shaderpack.ShaderProperties;
import net.coderbot.iris.shadows.ShadowRenderTargets;
import net.coderbot.iris.uniforms.custom.CustomUniforms;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GLCapabilitiesOverride;
import org.mockito.MockMakers;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.withSettings;

class FrameInputsGLTest extends GLStateManagerIntegrationFixture.WithDisplay {
    @BeforeAll
    static void initialize() {
        assumeTrue(GL.getCapabilities().OpenGL44);
        GLStateManager.bindDisplayContext(new Object(), context);
        var previous = GLCapabilitiesOverride.get();
        GLCapabilitiesOverride.set(Set.of("OpenGL33", "OpenGL40", "OpenGL42", "OpenGL43", "OpenGL44"));
        try {
            GLStateManager.initialize(GLSMInitConfig.builder().displaySize(WINDOW_WIDTH, WINDOW_HEIGHT).build());
        } finally {
            GLCapabilitiesOverride.set(previous);
        }
        RenderSystem.initializeGlslCapabilityForTesting(430);
        RenderSystem.initializeImageLoadStoreSupportForTesting(true);
        GLStateManager.markSplashComplete("FrameInputsGLTest");
    }

    @Test
    void shadowWritesSurviveFrameClearsAndPersistentImagesAccumulate() {
        var pipeline = mock(WorldRenderingPipeline.class, withSettings().mockMaker(MockMakers.PROXY));
        var uniforms = mock(CustomUniforms.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        var shadows = new ShadowRenderTargets(pipeline, 1, new PackShadowDirectives(ShaderProperties.empty()));
        var frame = image("frameCount", true);
        var history = image("history", false);
        try (var builder = ProgramBuilder.beginCompute("shadow", """
            #version 430
            layout(local_size_x = 1) in;
            layout(r32ui) uniform uimage2D frameCount, history;
            void main() {
                imageAtomicAdd(frameCount, ivec2(0), 1u);
                imageAtomicAdd(history, ivec2(0), 1u);
            }
            """, IntSets.EMPTY_SET)) {
            builder.addTextureImage(frame::getId, InternalTextureFormat.R32UI, frame.getName());
            builder.addTextureImage(history::getId, InternalTextureFormat.R32UI, history.getName());
            ComputeProgram program = builder.buildCompute();
            try {
                GlImage[] clear = {frame};
                ComputeProgram[] computes = {program};
                for (int i = 1; i <= 2; i++) {
                    DeferredWorldRenderingPipeline.prepareFrameInputs(clear, shadows, true, computes, uniforms);
                    assertEquals(1, read(frame));
                    assertEquals(i, read(history));
                }
                DeferredWorldRenderingPipeline.prepareFrameInputs(clear, null, false, computes, uniforms);
                assertEquals(0, read(frame));
                assertEquals(2, read(history));
            } finally {
                ComputeProgram.unbind();
                program.destroy();
            }
        } finally {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            shadows.destroy();
            frame.destroy();
            history.destroy();
        }
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    private static GlImage image(String name, boolean clear) {
        return new GlImage(name, null, TextureType.TEXTURE_2D, PixelFormat.RED_INTEGER,
            InternalTextureFormat.R32UI, PixelType.UNSIGNED_INT, clear, 1, 1, 0);
    }

    private static int read(GlImage image) {
        GL42.glMemoryBarrier(GL42.GL_TEXTURE_UPDATE_BARRIER_BIT);
        var value = BufferUtils.createByteBuffer(4);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, image.getId());
        GLSMTextures.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT, value);
        return value.getInt(0);
    }
}

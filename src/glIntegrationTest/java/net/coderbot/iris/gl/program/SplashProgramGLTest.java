package net.coderbot.iris.gl.program;

import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import it.unimi.dsi.fastutil.ints.IntSets;
import net.coderbot.iris.gl.framebuffer.MinecraftFramebufferHelper;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.sdl.SDLVideo.SDL_GL_CreateContext;
import static org.lwjgl.sdl.SDLVideo.SDL_GL_DestroyContext;
import static org.lwjgl.sdl.SDLVideo.SDL_GL_MakeCurrent;
import static org.lwjgl.sdl.SDLVideo.SDL_GL_SHARE_WITH_CURRENT_CONTEXT;
import static org.lwjgl.sdl.SDLVideo.SDL_GL_SetAttribute;

class SplashProgramGLTest extends GLStateManagerIntegrationFixture.WithDisplay {
    private static ProgramBuilder shader() {
        return ProgramBuilder.begin("splash",
            """
            #version 330 core
            void main() { gl_Position = vec4(0.0); }
            """, null, """
            #version 330 core
            uniform float intensity;
            uniform vec4 iris_CurrentColor;
            uniform float sample[2];
            out vec4 color;
            void main() { color = iris_CurrentColor * (intensity + sample[1]); }
            """, IntSets.EMPTY_SET);
    }

    @Test
    void displayReusesProgramAfterTheCompilingDrawableIsDestroyed() {
        installDefaultGlsmConfig();
        Object display = new Object();
        Object drawable = new Object();
        GLStateManager.bindDisplayContext(display, context);
        assertTrue(SDL_GL_SetAttribute(SDL_GL_SHARE_WITH_CURRENT_CONTEXT, 1));
        long shared = SDL_GL_CreateContext(window);
        assertTrue(SDL_GL_SetAttribute(SDL_GL_SHARE_WITH_CURRENT_CONTEXT, 0));
        assertNotEquals(0L, shared);
        int linked;
        int colorGeneration;
        int alias;
        try {
            assertTrue(SDL_GL_MakeCurrent(window, shared));
            GL.createCapabilities();
            GLStateManager.bindDrawableContext(drawable, shared);
            GLSMCurrentAttribs.glColor4f(1, 0, 0, 1);
            colorGeneration = GLStateManager.getColorGeneration();
            int fbo = GLSMFramebuffer.glGenFramebuffers();
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
            try (var builder = shader()) {
                linked = builder.getProgramId();
                alias = GLSMPrograms.glGetUniformLocation(linked, "sample[1]");
                assertNotEquals(-1, alias);
                float[] color = new float[4];
                GL20.glGetUniformfv(linked, GLSMPrograms.glGetUniformLocation(linked, "iris_CurrentColor"), color);
                assertArrayEquals(new float[]{1, 0, 0, 1}, color);
                builder.build().destroy();
                RetainedPrograms.afterPipelineBuilt();
                MinecraftFramebufferHelper.restoreMainFramebuffer(true);
                assertEquals(0, GL11.glGetInteger(GL30.GL_FRAMEBUFFER_BINDING));
            } finally {
                GLSMFramebuffer.glDeleteFramebuffers(fbo);
            }
            GLSMDraws.glFlush();
        } finally {
            GLStateManager.retireDrawableContext(drawable);
            assertTrue(SDL_GL_MakeCurrent(window, context));
            GL.createCapabilities();
            GLStateManager.bindDisplayContext(display, context);
            assertTrue(SDL_GL_DestroyContext(shared));
        }
        GLSMCurrentAttribs.glColor4f(0, 1, 0, 1);
        try (var builder = shader()) {
            assertEquals(colorGeneration, GLStateManager.getColorGeneration());
            assertEquals(linked, builder.getProgramId());
            assertEquals(alias, GLSMPrograms.glGetUniformLocation(linked, "sample[1]"));
            float[] color = new float[4];
            GL20.glGetUniformfv(linked, GLSMPrograms.glGetUniformLocation(linked, "iris_CurrentColor"), color);
            assertArrayEquals(new float[]{0, 1, 0, 1}, color);
            GLSMPrograms.glUseProgram(linked);
            try {
                int location = GLSMPrograms.glGetUniformLocation(linked, "intensity");
                assertNotEquals(-1, location);
                GLSMPrograms.glUniform1f(location, 0.5f);
                assertEquals(0.5f, GL20.glGetUniformf(linked, location));
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            } finally {
                GLSMPrograms.glUseProgram(0);
            }
        } finally {
            GLSMCurrentAttribs.glColor4f(1, 1, 1, 1);
            RetainedPrograms.useConfiguration(null);
        }
    }
}

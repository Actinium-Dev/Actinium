package com.gtnewhorizons.angelica.glsm;

import net.coderbot.iris.gl.framebuffer.MinecraftFramebufferHelper;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DefaultFramebufferIntegrationTest extends GLStateManagerIntegrationFixture {
    @Test
    void restoresTheDisplaySelectionsAfterOffscreenRendering() {
        checkDisplayBuffers(false, false);
    }

    @Test
    void ignoresAPreboundReadAttachment() {
        checkDisplayBuffers(false, true);
    }

    @Test
    void preservesDistinctReadAndDrawFramebuffersDuringInitialization() {
        checkDisplayBuffers(true, true);
    }

    private static void checkDisplayBuffers(boolean bindDraw, boolean bindRead) {
        final int previousDraw = GLStateManager.DEFAULT_DRAW_BUFFER;
        final int previousRead = GLStateManager.DEFAULT_READ_BUFFER;
        final int draw = GL11.glGetInteger(GL11.GL_DRAW_BUFFER);
        final int read = GL11.glGetInteger(GL11.GL_READ_BUFFER);
        // Selecting the visible front surface on a hidden double-buffered SDL window can
        // terminate the driver at context teardown. BACK_LEFT still detects a hardcoded BACK.
        final int displayDraw = GL11.glGetBoolean(GL11.GL_DOUBLEBUFFER) ? GL11.GL_BACK_LEFT : GL11.GL_FRONT;
        final int drawFbo = bindDraw ? GL30.glGenFramebuffers() : 0;
        final int readFbo = bindRead ? GL30.glGenFramebuffers() : 0;
        try {
            GL11.glDrawBuffer(displayDraw);
            GL11.glReadBuffer(GL11.GL_NONE);
            // A mod can bind its own targets before GLSM starts tracking the context.
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, drawFbo);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, readFbo);
            GLStateManager.captureDefaultFramebufferBuffers();

            assertEquals(displayDraw, GLStateManager.DEFAULT_DRAW_BUFFER);
            assertEquals(GL11.GL_NONE, GLStateManager.DEFAULT_READ_BUFFER);
            assertEquals(drawFbo, GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
            assertEquals(readFbo, GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING));
            assertEquals(drawFbo, GLSMFramebuffer.getDrawFramebuffer());
            assertEquals(readFbo, GLSMFramebuffer.getReadFramebuffer());
            final int boundDraw = bindDraw ? GL30.GL_COLOR_ATTACHMENT0 : displayDraw;
            assertEquals(boundDraw, GL11.glGetInteger(GL11.GL_DRAW_BUFFER));
            assertEquals(boundDraw, GLSMFramebuffer.getDrawBuffer().getValue());
            assertEquals(bindRead ? GL30.GL_COLOR_ATTACHMENT0 : GL11.GL_NONE, GL11.glGetInteger(GL11.GL_READ_BUFFER));

            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            GL11.glDrawBuffer(GL11.GL_NONE);
            GL11.glReadBuffer(GL11.GL_FRONT);
            MinecraftFramebufferHelper.bindDefaultFramebuffer();
            assertEquals(0, GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
            assertEquals(0, GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING));
            assertEquals(displayDraw, GL11.glGetInteger(GL11.GL_DRAW_BUFFER));
            assertEquals(GL11.GL_NONE, GL11.glGetInteger(GL11.GL_READ_BUFFER));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            if (bindDraw) GL30.glDeleteFramebuffers(drawFbo);
            if (bindRead) GL30.glDeleteFramebuffers(readFbo);
            GLStateManager.DEFAULT_DRAW_BUFFER = previousDraw;
            GLStateManager.DEFAULT_READ_BUFFER = previousRead;
            GLSMFramebuffer.glDrawBuffer(draw);
            GLSMFramebuffer.glReadBuffer(read);
        }
    }
}

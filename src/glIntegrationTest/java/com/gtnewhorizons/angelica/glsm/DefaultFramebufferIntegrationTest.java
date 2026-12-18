package com.gtnewhorizons.angelica.glsm;

import net.coderbot.iris.gl.framebuffer.MinecraftFramebufferHelper;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DefaultFramebufferIntegrationTest extends GLStateManagerIntegrationFixture {
    @Test
    void restoresTheDisplaySelectionsAfterOffscreenRendering() {
        final int previousDraw = GLStateManager.DEFAULT_DRAW_BUFFER;
        final int previousRead = GLStateManager.DEFAULT_READ_BUFFER;
        final int draw = GL11.glGetInteger(GL11.GL_DRAW_BUFFER);
        final int read = GL11.glGetInteger(GL11.GL_READ_BUFFER);
        try {
            GLStateManager.DEFAULT_DRAW_BUFFER = GL11.GL_FRONT;
            GLStateManager.DEFAULT_READ_BUFFER = GL11.GL_NONE;
            GLSMFramebuffer.glDrawBuffer(GL11.GL_NONE);
            GLSMFramebuffer.glReadBuffer(GL11.GL_FRONT);
            MinecraftFramebufferHelper.restoreDefaultFramebufferBuffers();
            assertEquals(GL11.GL_FRONT, GL11.glGetInteger(GL11.GL_DRAW_BUFFER));
            assertEquals(GL11.GL_NONE, GL11.glGetInteger(GL11.GL_READ_BUFFER));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLStateManager.DEFAULT_DRAW_BUFFER = previousDraw;
            GLStateManager.DEFAULT_READ_BUFFER = previousRead;
            GLSMFramebuffer.glDrawBuffer(draw);
            GLSMFramebuffer.glReadBuffer(read);
        }
    }
}

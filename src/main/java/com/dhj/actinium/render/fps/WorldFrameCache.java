package com.dhj.actinium.render.fps;

import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;

/** A color-only render target owned by the GUI background scheduler. */
final class WorldFrameCache implements AutoCloseable {
    final int width;
    final int height;
    private final int texture;
    private final int framebuffer;

    WorldFrameCache(int width, int height) {
        this.width = width;
        this.height = height;
        int read = GLSMFramebuffer.getReadFramebuffer();
        int draw = GLSMFramebuffer.getDrawFramebuffer();
        int boundTexture = GLSMQueries.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        texture = GLSMTextures.glGenTextures();
        framebuffer = GLSMFramebuffer.glGenFramebuffers();
        try {
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
            GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, width, height, 0,
                GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
            GLSMFramebuffer.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, texture, 0);
            GLSMFramebuffer.glReadBuffer(GL30.GL_COLOR_ATTACHMENT0);
            GLSMFramebuffer.glDrawBuffer(GL30.GL_COLOR_ATTACHMENT0);
            int status = GLSMFramebuffer.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER);
            if (status != GL30.GL_FRAMEBUFFER_COMPLETE) {
                throw new IllegalStateException("Incomplete GUI background framebuffer: " + Integer.toHexString(status));
            }
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        } finally {
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, boundTexture);
            restoreBindings(read, draw);
        }
    }

    void capture(int main) {
        blit(main, framebuffer);
    }

    void restore(int main) {
        blit(framebuffer, main);
    }

    private void blit(int source, int target) {
        int read = GLSMFramebuffer.getReadFramebuffer();
        int draw = GLSMFramebuffer.getDrawFramebuffer();
        boolean scissor = GLSMEnable.glIsEnabled(GL11.GL_SCISSOR_TEST);
        try {
            if (scissor) GLSMEnable.glDisable(GL11.GL_SCISSOR_TEST);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, source);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, target);
            GLSMFramebuffer.glBlitFramebuffer(0, 0, width, height, 0, 0, width, height, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
        } finally {
            restoreBindings(read, draw);
            if (scissor) GLSMEnable.glEnable(GL11.GL_SCISSOR_TEST);
        }
    }

    private static void restoreBindings(int read, int draw) {
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw);
    }

    @Override
    public void close() {
        GLSMFramebuffer.glDeleteFramebuffers(framebuffer);
        GLSMTextures.glDeleteTextures(texture);
    }
}

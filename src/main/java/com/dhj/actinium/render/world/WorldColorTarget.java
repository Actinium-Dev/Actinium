package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.world.RenderSize;
import com.dhj.actinium.api.render.world.WorldRenderTarget;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;

/** A single reusable color attachment. The caller owns the surrounding framebuffer and texture state. */
final class WorldColorTarget implements AutoCloseable {
    private final int filter;
    private int framebuffer;
    private int texture;
    private WorldRenderTarget description;

    WorldColorTarget() {
        this(GL11.GL_NEAREST);
    }

    WorldColorTarget(int filter) {
        this.filter = filter;
    }

    void bind(RenderSize size, int format) {
        if (framebuffer == 0) {
            framebuffer = GLSMFramebuffer.glGenFramebuffers();
            texture = GLSMTextures.glGenTextures();
        }
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
        if (description == null || !size.equals(description.size()) || format != description.internalFormat()) {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            WorldFramebufferAttachments.defineTexture(texture, size, format, GL11.GL_RGBA,
                format == GL11.GL_RGBA8 ? GL11.GL_UNSIGNED_BYTE : GL11.GL_FLOAT);
            if (filter != GL11.GL_NEAREST) {
                GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, filter);
                GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, filter);
            }
            WorldFramebufferAttachments.attach(GL30.GL_COLOR_ATTACHMENT0, texture);
            WorldFramebufferAttachments.checkComplete();
            description = new WorldRenderTarget(size, size, format);
        }
        GLSMRasterizer.glViewport(0, 0, size.width(), size.height());
    }

    int texture() {
        return texture;
    }

    int framebuffer() {
        return framebuffer;
    }

    WorldRenderTarget description() {
        return description;
    }

    @Override
    public void close() {
        if (framebuffer != 0) GLSMFramebuffer.glDeleteFramebuffers(framebuffer);
        if (texture != 0) GLSMTextures.glDeleteTextures(texture);
        framebuffer = texture = 0;
        description = null;
    }
}

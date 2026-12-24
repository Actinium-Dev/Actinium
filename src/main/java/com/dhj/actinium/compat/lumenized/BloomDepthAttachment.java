package com.dhj.actinium.compat.lumenized;

import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

/** A view borrows the scene's depth image only while its bloom target is in use. */
final class BloomDepthAttachment {
    private static final Logger LOGGER = LogManager.getLogger("ActiniumBloom");
    private int type;
    private int name;
    private int level;
    private boolean combined;
    private int warnedStatus;

    void capture() {
        type = GLSMFramebuffer.getDrawFramebuffer() == 0 ? GL11.GL_NONE
            : query(GL30.GL_DEPTH_ATTACHMENT, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE);
        if (type != GL11.GL_TEXTURE && type != GL30.GL_RENDERBUFFER) {
            name = 0;
            combined = false;
            return;
        }
        name = query(GL30.GL_DEPTH_ATTACHMENT, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME);
        level = type == GL11.GL_TEXTURE ? query(GL30.GL_DEPTH_ATTACHMENT, GL30.GL_FRAMEBUFFER_ATTACHMENT_TEXTURE_LEVEL) : 0;
        combined = query(GL30.GL_STENCIL_ATTACHMENT, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE) == type
            && query(GL30.GL_STENCIL_ATTACHMENT, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME) == name
            && (type != GL11.GL_TEXTURE || query(GL30.GL_STENCIL_ATTACHMENT, GL30.GL_FRAMEBUFFER_ATTACHMENT_TEXTURE_LEVEL) == level);
    }

    private static int query(int attachment, int parameter) {
        return GLSMFramebuffer.glGetFramebufferAttachmentParameteri(GL30.GL_DRAW_FRAMEBUFFER, attachment, parameter);
    }

    /** The caller has bound the bloom FBO, which can still reference a previous view's stencil. */
    void install() {
        if (name == 0) {
            detach();
        } else {
            int attachment = combined ? GL30.GL_DEPTH_STENCIL_ATTACHMENT : GL30.GL_DEPTH_ATTACHMENT;
            if (!combined) {
                GLSMFramebuffer.glFramebufferRenderbuffer(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_STENCIL_ATTACHMENT,
                    GL30.GL_RENDERBUFFER, 0);
            }
            if (type == GL11.GL_TEXTURE) {
                GLSMFramebuffer.glFramebufferTexture(GL30.GL_DRAW_FRAMEBUFFER, attachment, name, level);
            } else {
                GLSMFramebuffer.glFramebufferRenderbuffer(GL30.GL_DRAW_FRAMEBUFFER, attachment, GL30.GL_RENDERBUFFER, name);
            }
        }
        int status = GLSMFramebuffer.glCheckFramebufferStatus(GL30.GL_DRAW_FRAMEBUFFER);
        if (status == GL30.GL_FRAMEBUFFER_COMPLETE) {
            warnedStatus = 0;
            return;
        }
        if (name != 0) {
            detach();
            if (warnedStatus != status) {
                LOGGER.warn("Bloom FBO {} rejected scene depth {} (type 0x{}, status 0x{}), using color only",
                    GLSMFramebuffer.getDrawFramebuffer(), name, Integer.toHexString(type), Integer.toHexString(status));
                warnedStatus = status;
            }
            name = 0;
            status = GLSMFramebuffer.glCheckFramebufferStatus(GL30.GL_DRAW_FRAMEBUFFER);
        }
        if (status != GL30.GL_FRAMEBUFFER_COMPLETE) {
            throw new IllegalStateException("Incomplete color-only bloom framebuffer " + GLSMFramebuffer.getDrawFramebuffer()
                + " (status 0x" + Integer.toHexString(status) + ")");
        }
    }

    static void detach() {
        GLSMFramebuffer.glFramebufferRenderbuffer(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_DEPTH_STENCIL_ATTACHMENT,
            GL30.GL_RENDERBUFFER, 0);
    }
}

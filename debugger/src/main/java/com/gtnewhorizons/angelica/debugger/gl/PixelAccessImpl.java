package com.gtnewhorizons.angelica.debugger.gl;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;

/** Executes pixel probes through GLSM so backend and tracked bindings agree. */
public final class PixelAccessImpl implements PixelAccess {
    @Override
    public int integer(int parameter) { return GLStateManager.glGetInteger(parameter); }
    @Override
    public void bindFramebuffer(int target, int framebuffer) { GLStateManager.glBindFramebuffer(target, framebuffer); }
    @Override
    public int createFramebuffer() { return GLStateManager.glGenFramebuffers(); }
    @Override
    public void deleteFramebuffer(int framebuffer) { GLStateManager.glDeleteFramebuffers(framebuffer); }
    @Override
    public void disableDrawOutputs() { GLStateManager.glDrawBuffers(GL11.GL_NONE); }
    @Override
    public void readBuffer(int buffer) { GLStateManager.glReadBuffer(buffer); }
    @Override
    public void attach(int attachment, int texture) {
        GLStateManager.glFramebufferTexture2D(GL30.GL_READ_FRAMEBUFFER, attachment, GL11.GL_TEXTURE_2D, texture, 0);
    }
    @Override
    public int framebufferStatus() { return GLStateManager.glCheckFramebufferStatus(GL30.GL_READ_FRAMEBUFFER); }
    @Override
    public int attachmentType(int attachment) {
        return GLStateManager.glGetFramebufferAttachmentParameteri(GL30.GL_READ_FRAMEBUFFER, attachment,
            GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE);
    }
    @Override
    public void bindTexture(int texture) { GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture); }
    @Override
    public int textureParameter(int parameter) { return GLStateManager.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, parameter); }
    @Override
    public void pixelStore(int parameter, int value) { GLStateManager.glPixelStorei(parameter, value); }
    @Override
    public void packBuffer(int buffer) { GLStateManager.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, buffer); }
    @Override
    public void readBytes(int x, int y, ByteBuffer target) {
        GLStateManager.glReadPixels(x, y, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, target);
    }
    @Override
    public void readFloats(int x, int y, int format, FloatBuffer target) {
        GLStateManager.glReadPixels(x, y, 1, 1, format, GL11.GL_FLOAT, target);
    }
}

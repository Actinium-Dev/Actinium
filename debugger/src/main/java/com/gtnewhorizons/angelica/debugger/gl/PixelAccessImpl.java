package com.gtnewhorizons.angelica.debugger.gl;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.List;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

/** Reads backend state without recording diagnostic bindings as game rendering changes. */
public final class PixelAccessImpl implements PixelAccess {
    @Override
    public List<Sampler> samplers(int program) {
        if (program <= 0) return List.of();
        int count = RENDER_BACKEND.getProgrami(program, GL20.GL_ACTIVE_UNIFORMS);
        int maxLength = RENDER_BACKEND.getProgrami(program, GL20.GL_ACTIVE_UNIFORM_MAX_LENGTH);
        IntBuffer sizeType = BufferUtils.createIntBuffer(2);
        IntBuffer value = BufferUtils.createIntBuffer(1);
        int active = RENDER_BACKEND.getInteger(GL13.GL_ACTIVE_TEXTURE);
        List<Sampler> result = new ArrayList<>();
        try {
            for (int i = 0; i < count; i++) {
                sizeType.clear();
                String name = RENDER_BACKEND.getActiveUniform(program, i, maxLength, sizeType);
                int type = sizeType.get(1);
                if (type != GL20.GL_SAMPLER_2D && type != GL20.GL_SAMPLER_2D_SHADOW
                        && type != GL30.GL_INT_SAMPLER_2D && type != GL30.GL_UNSIGNED_INT_SAMPLER_2D) continue;
                for (int element = 0; element < sizeType.get(0); element++) {
                    String uniform = name.contains("[0]") ? name.replace("[0]", "[" + element + "]") : name;
                    int location = RENDER_BACKEND.getUniformLocation(program, uniform);
                    if (location < 0) continue;
                    value.clear();
                    RENDER_BACKEND.getUniformiv(program, location, value);
                    int unit = value.get(0);
                    RENDER_BACKEND.activeTexture(GL13.GL_TEXTURE0 + unit);
                    result.add(new Sampler(uniform, type, unit, RENDER_BACKEND.getInteger(GL11.GL_TEXTURE_BINDING_2D)));
                }
            }
        } finally { RENDER_BACKEND.activeTexture(active); }
        return List.copyOf(result);
    }
    @Override public boolean isAvailable() { return RENDER_BACKEND.hasContextOnThread() && !RENDER_BACKEND.isSDLGPU(); }
    @Override public int integer(int parameter) { return RENDER_BACKEND.getInteger(parameter); }
    @Override public void integers(int parameter, IntBuffer values) { RENDER_BACKEND.getInteger(parameter, values); }
    @Override public void bindFramebuffer(int target, int framebuffer) { RENDER_BACKEND.bindFramebuffer(target, framebuffer); }
    @Override public int createFramebuffer() { return RENDER_BACKEND.genFramebuffers(); }
    @Override public void deleteFramebuffer(int framebuffer) { RENDER_BACKEND.deleteFramebuffers(framebuffer); }
    @Override public void disableDrawOutputs() { RENDER_BACKEND.drawBuffers(GL11.GL_NONE); }
    @Override public void readBuffer(int buffer) { RENDER_BACKEND.readBuffer(buffer); }
    @Override public void attach(int attachment, int texture) {
        RENDER_BACKEND.framebufferTexture2D(GL30.GL_READ_FRAMEBUFFER, attachment, GL11.GL_TEXTURE_2D, texture, 0);
    }
    @Override public int framebufferStatus() { return RENDER_BACKEND.checkFramebufferStatus(GL30.GL_READ_FRAMEBUFFER); }
    @Override public int attachmentType(int attachment) {
        return RENDER_BACKEND.getFramebufferAttachmentParameteri(GL30.GL_READ_FRAMEBUFFER, attachment,
            GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE);
    }
    @Override public void bindTexture(int texture) { RENDER_BACKEND.bindTexture(GL11.GL_TEXTURE_2D, texture); }
    @Override public int attachmentComponentType(int attachment) {
        return RENDER_BACKEND.getFramebufferAttachmentParameteri(GL30.GL_READ_FRAMEBUFFER, attachment,
            GL30.GL_FRAMEBUFFER_ATTACHMENT_COMPONENT_TYPE);
    }
    @Override public int textureParameter(int parameter) { return textureParameter(0, parameter); }
    @Override public int textureParameter(int level, int parameter) {
        return RENDER_BACKEND.getTexLevelParameteri(GL11.GL_TEXTURE_2D, level, parameter);
    }
    @Override public void textureImage(int level, ByteBuffer pixels) {
        RENDER_BACKEND.getTexImage(GL11.GL_TEXTURE_2D, level, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
    }
    @Override public void pixelStore(int parameter, int value) { RENDER_BACKEND.pixelStorei(parameter, value); }
    @Override public void packBuffer(int buffer) { RENDER_BACKEND.bindBuffer(GL21.GL_PIXEL_PACK_BUFFER, buffer); }
    @Override public void readFloats(int x, int y, int format, FloatBuffer target) {
        RENDER_BACKEND.readPixels(x, y, 1, 1, format, GL11.GL_FLOAT, target);
    }
    @Override public void readIntegers(int x, int y, int type, IntBuffer target) {
        RENDER_BACKEND.readPixels(x, y, 1, 1, GL30.GL_RGBA_INTEGER, type, target);
    }
}

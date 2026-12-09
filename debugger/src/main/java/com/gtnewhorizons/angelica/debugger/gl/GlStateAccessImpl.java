package com.gtnewhorizons.angelica.debugger.gl;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.ByteBuffer;

/** Uses GLSM explicitly so debug queries share the state seen by all rendering backends. */
public final class GlStateAccessImpl implements GlStateAccess {
    public int error() { return GLStateManager.glGetError(); }
    public int integer(int parameter) { return GLStateManager.glGetInteger(parameter); }
    public void integers(int parameter, IntBuffer values) { GLStateManager.glGetInteger(parameter, values); }
    public boolean bool(int parameter) { return GLStateManager.glGetBoolean(parameter); }
    public void booleans(int parameter, ByteBuffer values) { GLStateManager.glGetBoolean(parameter, values); }
    public boolean enabled(int capability) { return GLStateManager.glIsEnabled(capability); }
    public int uniformLocation(int program, String name) { return GLStateManager.glGetUniformLocation(program, name); }
    public int uniformInt(int program, int location) { return GLStateManager.glGetUniformi(program, location); }
    public float uniformFloat(int program, int location) { return GLStateManager.glGetUniformf(program, location); }
    public void uniformFloats(int program, int location, FloatBuffer values) { GLStateManager.glGetUniform(program, location, values); }
    public void floats(int parameter, FloatBuffer values) { GLStateManager.glGetFloat(parameter, values); }
    public int attributeLocation(int program, String name) { return GLStateManager.glGetAttribLocation(program, name); }
    public int framebufferAttachment(int target, int attachment, int parameter) {
        return GLStateManager.glGetFramebufferAttachmentParameteri(target, attachment, parameter);
    }
    public void activeTexture(int texture) { GLSMTextures.glActiveTexture(texture); }
}

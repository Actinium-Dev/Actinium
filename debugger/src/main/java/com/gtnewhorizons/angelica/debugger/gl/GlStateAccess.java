package com.gtnewhorizons.angelica.debugger.gl;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.ByteBuffer;

/** Queries tracked GL state and temporarily selects texture units for diagnostics. */
public interface GlStateAccess {
    /** Consumes the next GL error at an explicitly enabled diagnostic checkpoint. */
    int error();
    /** Reads one tracked integer state value. */
    int integer(int parameter);
    /** Copies a vector of tracked integer state, such as the viewport. */
    void integers(int parameter, IntBuffer values);
    /** Reads one tracked boolean state value. */
    boolean bool(int parameter);
    /** Copies a boolean vector, such as the color write mask. */
    void booleans(int parameter, ByteBuffer values);
    /** Reads the effective enable state of a GL capability. */
    boolean enabled(int capability);
    /** Finds a uniform, returning the GL missing-location value when absent. */
    int uniformLocation(int program, String name);
    /** Reads an integer uniform or sampler assignment. */
    int uniformInt(int program, int location);
    /** Reads a floating-point uniform. */
    float uniformFloat(int program, int location);
    /** Copies a matrix uniform into the caller's buffer. */
    void uniformFloats(int program, int location, FloatBuffer values);
    /** Copies tracked fixed-function matrix state. */
    void floats(int parameter, FloatBuffer values);
    /** Finds a vertex attribute location. */
    int attributeLocation(int program, String name);
    /** Reads attachment metadata from the selected framebuffer. */
    int framebufferAttachment(int target, int attachment, int parameter);
    /** Selects a texture unit; the caller must restore the original unit in finally. */
    void activeTexture(int texture);
}

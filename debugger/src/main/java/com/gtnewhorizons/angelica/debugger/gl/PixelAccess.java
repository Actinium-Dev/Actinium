package com.gtnewhorizons.angelica.debugger.gl;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.List;

/** Provides the GL operations required by one synchronous pixel probe. */
public interface PixelAccess {
    /** Copies one active 2D sampler assignment without retaining shader objects. */
    record Sampler(String name, int type, int unit, int texture) {}
    /** Reads active 2D sampler assignments and restores the active unit. */
    List<Sampler> samplers(int program);
    /** Reports whether this backend can perform synchronous OpenGL image readback. */
    boolean isAvailable();
    /** Reads binding and pixel-pack state before temporary changes. */
    int integer(int parameter);
    /** Reads backend viewport coordinates without consulting the rendering cache. */
    void integers(int parameter, IntBuffer values);
    /** Binds a framebuffer for reading or temporary draw-buffer initialization. */
    void bindFramebuffer(int target, int framebuffer);
    /** Allocates a framebuffer owned by the current probe. */
    int createFramebuffer();
    /** Releases the probe framebuffer before its context can be destroyed. */
    void deleteFramebuffer(int framebuffer);
    /** Configures the probe framebuffer to have no draw outputs. */
    void disableDrawOutputs();
    /** Selects the color attachment used by readPixels. */
    void readBuffer(int buffer);
    /** Attaches a level-zero 2D texture to the current read framebuffer. */
    void attach(int attachment, int texture);
    /** Reports whether the selected read framebuffer can be sampled. */
    int framebufferStatus();
    /** Determines whether the selected read framebuffer has depth storage. */
    int attachmentType(int attachment);
    /** Reads the component type of a color attachment to select integer or floating-point reads. */
    int attachmentComponentType(int attachment);
    /** Binds a 2D texture on the active unit for metadata queries. */
    void bindTexture(int texture);
    /** Reads level-zero dimensions, format or depth precision. */
    int textureParameter(int parameter);
    /** Reads dimensions of a requested mip level for image export. */
    int textureParameter(int level, int parameter);
    /** Copies one mip level as unsigned-byte RGBA with the current pixel-pack state. */
    void textureImage(int level, ByteBuffer pixels);
    /** Sets pixel-pack state for a tightly packed CPU destination. */
    void pixelStore(int parameter, int value);
    /** Selects a pixel-pack buffer, with zero enabling a CPU destination. */
    void packBuffer(int buffer);
    /** Reads one floating-point color or depth pixel. */
    void readFloats(int x, int y, int format, FloatBuffer target);
    /** Reads raw signed or unsigned integer RGBA components. */
    void readIntegers(int x, int y, int type, IntBuffer target);
}

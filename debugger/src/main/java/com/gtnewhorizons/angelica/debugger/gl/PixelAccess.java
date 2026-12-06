package com.gtnewhorizons.angelica.debugger.gl;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;

/** Provides the GL operations required by one synchronous pixel probe. */
public interface PixelAccess {
    /** Reads binding and pixel-pack state before temporary changes. */
    int integer(int parameter);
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
    /** Binds a 2D texture on the active unit for metadata queries. */
    void bindTexture(int texture);
    /** Reads level-zero dimensions, format or depth precision. */
    int textureParameter(int parameter);
    /** Sets pixel-pack state for a tightly packed CPU destination. */
    void pixelStore(int parameter, int value);
    /** Selects a pixel-pack buffer, with zero enabling a CPU destination. */
    void packBuffer(int buffer);
    /** Reads one unsigned-byte RGBA pixel. */
    void readBytes(int x, int y, ByteBuffer target);
    /** Reads one floating-point color or depth pixel. */
    void readFloats(int x, int y, int format, FloatBuffer target);
}

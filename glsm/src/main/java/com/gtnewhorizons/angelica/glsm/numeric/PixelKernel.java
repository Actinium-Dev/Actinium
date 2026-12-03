package com.gtnewhorizons.angelica.glsm.numeric;

import java.nio.ByteBuffer;

/** Converts existing pixel rows into caller-owned storage without intermediate pixel arrays. */
public interface PixelKernel {
    /** Exchanges red and blue in four-byte texels; identical input and output ranges are supported. */
    void swapRedBlue(ByteBuffer source, int sourceOffset, int sourceStride, ByteBuffer destination,
                     int destinationOffset, int width, int height);

    /** Expands one-channel alpha/luminance or two-channel luminance-alpha into RGBA texels. */
    void expandRgba(ByteBuffer source, int sourceOffset, int sourceStride, ByteBuffer destination,
                    int destinationOffset, int width, int height, int channels, boolean alphaOnly);

    /** Quantizes unsigned-byte RGBA or BGRA into the destination buffer's RGB10_A2 byte order. */
    void packRgb10A2(ByteBuffer source, int sourceOffset, int sourceStride, ByteBuffer destination,
                     int destinationOffset, int width, int height, boolean sourceBgra);

    /** Copies rows while removing source padding and preserving buffer positions. */
    void copyRows(ByteBuffer source, int sourceOffset, int sourceStride, ByteBuffer destination,
                  int destinationOffset, int rowBytes, int height);

    /** Exchanges channels using views retained by the source and destination owners. */
    default void swapRedBlue(NumericBuffer source, int sourceOffset, int sourceStride, NumericBuffer destination,
                             int destinationOffset, int width, int height) {
        swapRedBlue(source.buffer(), sourceOffset, sourceStride, destination.buffer(), destinationOffset, width, height);
    }

    /** Expands texels using owner-retained views. */
    default void expandRgba(NumericBuffer source, int sourceOffset, int sourceStride, NumericBuffer destination,
                            int destinationOffset, int width, int height, int channels, boolean alphaOnly) {
        expandRgba(source.buffer(), sourceOffset, sourceStride, destination.buffer(), destinationOffset,
            width, height, channels, alphaOnly);
    }

    /** Quantizes texels using owner-retained views and the destination's byte order. */
    default void packRgb10A2(NumericBuffer source, int sourceOffset, int sourceStride, NumericBuffer destination,
                             int destinationOffset, int width, int height, boolean sourceBgra) {
        packRgb10A2(source.buffer(), sourceOffset, sourceStride, destination.buffer(), destinationOffset,
            width, height, sourceBgra);
    }

    /** Removes row padding through the original bulk-copy implementation. */
    default void copyRows(NumericBuffer source, int sourceOffset, int sourceStride, NumericBuffer destination,
                          int destinationOffset, int rowBytes, int height) {
        copyRows(source.buffer(), sourceOffset, sourceStride, destination.buffer(), destinationOffset, rowBytes, height);
    }
}

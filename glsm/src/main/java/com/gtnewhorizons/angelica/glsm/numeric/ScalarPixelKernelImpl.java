package com.gtnewhorizons.angelica.glsm.numeric;

import java.nio.ByteBuffer;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress0;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memCopy;

/** Provides the existing byte conversion rules without requiring optional runtime modules. */
public final class ScalarPixelKernelImpl implements PixelKernel {
    @Override
    public void swapRedBlue(ByteBuffer source, int sourceOffset, int sourceStride, ByteBuffer destination,
                            int destinationOffset, int width, int height) {
        for (int row = 0; row < height; row++) {
            int src = sourceOffset + row * sourceStride;
            int dst = destinationOffset + row * width * 4;
            for (int x = 0; x < width; x++, src += 4, dst += 4) {
                final byte r = source.get(src);
                final byte b = source.get(src + 2);
                destination.put(dst, b);
                destination.put(dst + 1, source.get(src + 1));
                destination.put(dst + 2, r);
                destination.put(dst + 3, source.get(src + 3));
            }
        }
    }

    @Override
    public void expandRgba(ByteBuffer source, int sourceOffset, int sourceStride, ByteBuffer destination,
                           int destinationOffset, int width, int height, int channels, boolean alphaOnly) {
        for (int row = 0; row < height; row++) {
            int src = sourceOffset + row * sourceStride;
            int dst = destinationOffset + row * width * 4;
            for (int x = 0; x < width; x++, src += channels, dst += 4) {
                final byte first = source.get(src);
                final byte l = alphaOnly ? (byte) 255 : first;
                destination.put(dst, l);
                destination.put(dst + 1, l);
                destination.put(dst + 2, l);
                destination.put(dst + 3, channels == 2 ? source.get(src + 1) : alphaOnly ? first : (byte) 255);
            }
        }
    }

    @Override
    public void packRgb10A2(ByteBuffer source, int sourceOffset, int sourceStride, ByteBuffer destination,
                            int destinationOffset, int width, int height, boolean sourceBgra) {
        final int red = sourceBgra ? 2 : 0;
        final int blue = 2 - red;
        for (int row = 0; row < height; row++) {
            int src = sourceOffset + row * sourceStride;
            int dst = destinationOffset + row * width * 4;
            for (int x = 0; x < width; x++, src += 4, dst += 4) {
                destination.putInt(dst, unorm8ToBits(source.get(src + red) & 255, 1023)
                    | unorm8ToBits(source.get(src + 1) & 255, 1023) << 10
                    | unorm8ToBits(source.get(src + blue) & 255, 1023) << 20
                    | unorm8ToBits(source.get(src + 3) & 255, 3) << 30);
            }
        }
    }

    private static int unorm8ToBits(int value, int max) {
        return (value * max + 127) / 255;
    }

    @Override
    public void copyRows(ByteBuffer source, int sourceOffset, int sourceStride, ByteBuffer destination,
                         int destinationOffset, int rowBytes, int height) {
        if (source.isDirect() && destination.isDirect()) {
            final long src = memAddress0(source) + sourceOffset;
            final long dst = memAddress0(destination) + destinationOffset;
            for (int row = 0; row < height; row++) {
                memCopy(src + (long) row * sourceStride, dst + (long) row * rowBytes, rowBytes);
            }
            return;
        }
        for (int row = 0; row < height; row++) {
            final int src = sourceOffset + row * sourceStride;
            final int dst = destinationOffset + row * rowBytes;
            for (int x = 0; x < rowBytes; x++) destination.put(dst + x, source.get(src + x));
        }
    }
}

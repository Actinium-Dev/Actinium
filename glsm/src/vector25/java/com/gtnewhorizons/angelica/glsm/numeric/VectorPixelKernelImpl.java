package com.gtnewhorizons.angelica.glsm.numeric;

import jdk.incubator.vector.ByteVector;
import jdk.incubator.vector.IntVector;
import jdk.incubator.vector.ShortVector;
import jdk.incubator.vector.VectorOperators;
import jdk.incubator.vector.VectorSpecies;

import java.lang.foreign.MemorySegment;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Converts continuous pixel rows using local vector values and caller-owned buffers. */
final class VectorPixelKernelImpl implements PixelKernel {
    private static final VectorSpecies<Byte> BYTES = ByteVector.SPECIES_PREFERRED;
    private static final VectorSpecies<Short> SHORTS = VectorSpecies.of(short.class, BYTES.vectorShape());
    private static final VectorSpecies<Integer> INTS = VectorSpecies.of(int.class, BYTES.vectorShape());
    private static final PixelKernel SCALAR = new ScalarPixelKernelImpl();

    static int vectorBits() { return BYTES.vectorBitSize(); }

    @Override
    public void swapRedBlue(ByteBuffer source, int sourceOffset, int sourceStride, ByteBuffer destination,
                            int destinationOffset, int width, int height) {
        SCALAR.swapRedBlue(source, sourceOffset, sourceStride, destination, destinationOffset, width, height);
    }

    @Override
    public void swapRedBlue(NumericBuffer sourceView, int sourceOffset, int sourceStride, NumericBuffer destinationView,
                            int destinationOffset, int width, int height) {
        final ByteBuffer source = sourceView.buffer();
        final ByteBuffer destination = destinationView.buffer();
        if (width < INTS.length()) {
            SCALAR.swapRedBlue(source, sourceOffset, sourceStride, destination, destinationOffset, width, height);
            return;
        }
        final MemorySegment input = sourceView.segment();
        final MemorySegment output = destinationView.segment();
        final int bound = INTS.loopBound(width);
        for (int row = 0; row < height; row++) {
            final int src = sourceOffset + row * sourceStride;
            final int dst = destinationOffset + row * width * 4;
            int x = 0;
            for (; x < bound; x += INTS.length()) {
                final IntVector value = IntVector.fromMemorySegment(INTS, input, src + x * 4L, ByteOrder.LITTLE_ENDIAN);
                value.and(0xFF00FF00).or(value.lanewise(VectorOperators.LSHR, 16).and(255))
                    .or(value.and(255).lanewise(VectorOperators.LSHL, 16))
                    .intoMemorySegment(output, dst + x * 4L, ByteOrder.LITTLE_ENDIAN);
            }
            SCALAR.swapRedBlue(source, src + x * 4, sourceStride, destination, dst + x * 4, width - x, 1);
        }
    }

    @Override
    public void expandRgba(ByteBuffer source, int sourceOffset, int sourceStride, ByteBuffer destination,
                           int destinationOffset, int width, int height, int channels, boolean alphaOnly) {
        SCALAR.expandRgba(source, sourceOffset, sourceStride, destination, destinationOffset, width, height, channels, alphaOnly);
    }

    @Override
    public void expandRgba(NumericBuffer sourceView, int sourceOffset, int sourceStride, NumericBuffer destinationView,
                           int destinationOffset, int width, int height, int channels, boolean alphaOnly) {
        final ByteBuffer source = sourceView.buffer();
        final ByteBuffer destination = destinationView.buffer();
        final int lanes = channels == 1 ? BYTES.length() : SHORTS.length();
        if (width < lanes) {
            SCALAR.expandRgba(source, sourceOffset, sourceStride, destination, destinationOffset, width, height, channels, alphaOnly);
            return;
        }
        final MemorySegment input = sourceView.segment();
        final MemorySegment output = destinationView.segment();
        final int bound = width - width % lanes;
        for (int row = 0; row < height; row++) {
            final int src = sourceOffset + row * sourceStride;
            final int dst = destinationOffset + row * width * 4;
            int x = 0;
            for (; x < bound; x += lanes) {
                if (channels == 1) {
                    final ByteVector values = ByteVector.fromMemorySegment(BYTES, input, src + x, ByteOrder.LITTLE_ENDIAN);
                    for (int part = 0; part < 4; part++) {
                        final IntVector value = ((IntVector) values.convertShape(VectorOperators.B2I, INTS, part)).and(255);
                        final IntVector rgba = alphaOnly ? value.lanewise(VectorOperators.LSHL, 24).or(0xFFFFFF)
                            : value.mul(0x010101).or(0xFF000000);
                        rgba.intoMemorySegment(output, dst + (x + part * INTS.length()) * 4L, ByteOrder.LITTLE_ENDIAN);
                    }
                } else {
                    final ShortVector values = ShortVector.fromMemorySegment(SHORTS, input, src + x * 2L, ByteOrder.LITTLE_ENDIAN);
                    for (int part = 0; part < 2; part++) {
                        final IntVector value = (IntVector) values.convertShape(VectorOperators.S2I, INTS, part);
                        final IntVector rgb = alphaOnly ? IntVector.broadcast(INTS, 0xFFFFFF) : value.and(255).mul(0x010101);
                        rgb.or(value.lanewise(VectorOperators.LSHL, 16).and(0xFF000000))
                            .intoMemorySegment(output, dst + (x + part * INTS.length()) * 4L, ByteOrder.LITTLE_ENDIAN);
                    }
                }
            }
            SCALAR.expandRgba(source, src + x * channels, sourceStride, destination, dst + x * 4, width - x, 1, channels, alphaOnly);
        }
    }

    @Override
    public void packRgb10A2(ByteBuffer source, int sourceOffset, int sourceStride, ByteBuffer destination,
                            int destinationOffset, int width, int height, boolean sourceBgra) {
        SCALAR.packRgb10A2(source, sourceOffset, sourceStride, destination, destinationOffset, width, height, sourceBgra);
    }

    @Override
    public void packRgb10A2(NumericBuffer sourceView, int sourceOffset, int sourceStride, NumericBuffer destinationView,
                            int destinationOffset, int width, int height, boolean sourceBgra) {
        final ByteBuffer source = sourceView.buffer();
        final ByteBuffer destination = destinationView.buffer();
        if (width < INTS.length()) {
            SCALAR.packRgb10A2(source, sourceOffset, sourceStride, destination, destinationOffset, width, height, sourceBgra);
            return;
        }
        final MemorySegment input = sourceView.segment();
        final MemorySegment output = destinationView.segment();
        final int bound = INTS.loopBound(width);
        final int redShift = sourceBgra ? 16 : 0;
        final int blueShift = 16 - redShift;
        for (int row = 0; row < height; row++) {
            final int src = sourceOffset + row * sourceStride;
            final int dst = destinationOffset + row * width * 4;
            int x = 0;
            for (; x < bound; x += INTS.length()) {
                final IntVector value = IntVector.fromMemorySegment(INTS, input, src + x * 4L, ByteOrder.LITTLE_ENDIAN);
                final IntVector red = quantize(value.lanewise(VectorOperators.LSHR, redShift).and(255), 1023);
                final IntVector green = quantize(value.lanewise(VectorOperators.LSHR, 8).and(255), 1023);
                final IntVector blue = quantize(value.lanewise(VectorOperators.LSHR, blueShift).and(255), 1023);
                final IntVector alpha = quantize(value.lanewise(VectorOperators.LSHR, 24), 3);
                red.or(green.lanewise(VectorOperators.LSHL, 10)).or(blue.lanewise(VectorOperators.LSHL, 20))
                    .or(alpha.lanewise(VectorOperators.LSHL, 30))
                    .intoMemorySegment(output, dst + x * 4L, destination.order());
            }
            SCALAR.packRgb10A2(source, src + x * 4, sourceStride, destination, dst + x * 4, width - x, 1, sourceBgra);
        }
    }

    private static IntVector quantize(IntVector value, int max) {
        final IntVector numerator = value.mul(3).add(127);
        final IntVector rounded = numerator.add(1).add(numerator.lanewise(VectorOperators.LSHR, 8))
            .lanewise(VectorOperators.LSHR, 8);
        return max == 3 ? rounded : value.lanewise(VectorOperators.LSHL, 2).add(rounded);
    }

    @Override
    public void copyRows(ByteBuffer source, int sourceOffset, int sourceStride, ByteBuffer destination,
                         int destinationOffset, int rowBytes, int height) {
        SCALAR.copyRows(source, sourceOffset, sourceStride, destination, destinationOffset, rowBytes, height);
    }
}

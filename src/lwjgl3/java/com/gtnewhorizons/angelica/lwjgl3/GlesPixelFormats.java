package com.gtnewhorizons.angelica.lwjgl3;

import com.gtnewhorizons.angelica.glsm.GLESFormatRemap;
import com.gtnewhorizons.angelica.glsm.GLTypes;
import com.gtnewhorizons.angelica.glsm.numeric.NumericKernels;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL14C;
import org.lwjgl.opengl.GL21C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL31C;
import org.lwjgl.opengl.GL33C;
import org.lwjgl.opengl.GL41C;

import java.nio.ByteBuffer;

/** Pixel encodings shared by texture uploads, framebuffer reads and texture downloads. */
final class GlesPixelFormats {
    private GlesPixelFormats() {}

    static int allocationFormat(int storage, int format) {
        return switch (storage) {
            case GL11C.GL_RGBA, GL11C.GL_RGBA8, GL11C.GL_RGBA4, GL11C.GL_RGB5_A1, GL11C.GL_RGB10_A2, GL31C.GL_RGBA8_SNORM,
                 GL21C.GL_SRGB8_ALPHA8, GL30C.GL_RGBA16F, GL30C.GL_RGBA32F -> GL11C.GL_RGBA;
            case GL11C.GL_RGB, GL11C.GL_RGB8, GL41C.GL_RGB565, GL31C.GL_RGB8_SNORM, GL21C.GL_SRGB8, GL30C.GL_RGB16F, GL30C.GL_RGB32F,
                 GL30C.GL_R11F_G11F_B10F, GL30C.GL_RGB9_E5 -> GL11C.GL_RGB;
            case GL30C.GL_R8, GL31C.GL_R8_SNORM, GL30C.GL_R16F, GL30C.GL_R32F -> GL11C.GL_RED;
            case GL30C.GL_RG8, GL31C.GL_RG8_SNORM, GL30C.GL_RG16F, GL30C.GL_RG32F -> GL30C.GL_RG;
            case GL30C.GL_R8I, GL30C.GL_R8UI, GL30C.GL_R16I, GL30C.GL_R16UI,
                 GL30C.GL_R32I, GL30C.GL_R32UI -> GL30C.GL_RED_INTEGER;
            case GL30C.GL_RG8I, GL30C.GL_RG8UI, GL30C.GL_RG16I, GL30C.GL_RG16UI,
                 GL30C.GL_RG32I, GL30C.GL_RG32UI -> GL30C.GL_RG_INTEGER;
            case GL30C.GL_RGB8I, GL30C.GL_RGB8UI, GL30C.GL_RGB16I, GL30C.GL_RGB16UI,
                 GL30C.GL_RGB32I, GL30C.GL_RGB32UI -> GL30C.GL_RGB_INTEGER;
            case GL30C.GL_RGBA8I, GL30C.GL_RGBA8UI, GL30C.GL_RGBA16I, GL30C.GL_RGBA16UI,
                 GL30C.GL_RGBA32I, GL30C.GL_RGBA32UI, GL33C.GL_RGB10_A2UI -> GL30C.GL_RGBA_INTEGER;
            case GL14C.GL_DEPTH_COMPONENT16, GL14C.GL_DEPTH_COMPONENT24, GL30C.GL_DEPTH_COMPONENT32F -> GL11C.GL_DEPTH_COMPONENT;
            case GL30C.GL_DEPTH24_STENCIL8, GL30C.GL_DEPTH32F_STENCIL8 -> GL30C.GL_DEPTH_STENCIL;
            default -> format == GL12C.GL_BGRA ? GL11C.GL_RGBA : format;
        };
    }

    /** Only allocations can change component widths without converting the source bytes. */
    static int allocationType(int storage, int type) {
        return switch (storage) {
            case GL11C.GL_RGBA8, GL11C.GL_RGB8, GL41C.GL_RGB565, GL11C.GL_RGBA4, GL11C.GL_RGB5_A1,
                 GL21C.GL_SRGB8_ALPHA8, GL21C.GL_SRGB8, GL30C.GL_R8, GL30C.GL_RG8,
                 GL30C.GL_R8UI, GL30C.GL_RG8UI, GL30C.GL_RGB8UI, GL30C.GL_RGBA8UI -> GL11C.GL_UNSIGNED_BYTE;
            case GL30C.GL_R8I, GL30C.GL_RG8I, GL30C.GL_RGB8I, GL30C.GL_RGBA8I -> GL11C.GL_BYTE;
            case GL30C.GL_R16I, GL30C.GL_RG16I, GL30C.GL_RGB16I, GL30C.GL_RGBA16I -> GL11C.GL_SHORT;
            case GL30C.GL_R16UI, GL30C.GL_RG16UI, GL30C.GL_RGB16UI, GL30C.GL_RGBA16UI,
                 GL14C.GL_DEPTH_COMPONENT16 -> GL11C.GL_UNSIGNED_SHORT;
            case GL33C.GL_RGB10_A2UI -> GL12C.GL_UNSIGNED_INT_2_10_10_10_REV;
            default -> GLESFormatRemap.typeForInternalFormatES32(storage, type);
        };
    }

    static int uploadType(int storage, int type) {
        if (switch (storage) {
            case GL11C.GL_RGBA4 -> type == GL12C.GL_UNSIGNED_SHORT_4_4_4_4;
            case GL11C.GL_RGB5_A1 -> type == GL12C.GL_UNSIGNED_SHORT_5_5_5_1 || type == GL12C.GL_UNSIGNED_INT_2_10_10_10_REV;
            case GL41C.GL_RGB565 -> type == GL12C.GL_UNSIGNED_SHORT_5_6_5;
            case GL30C.GL_RGB9_E5 -> type == GL30C.GL_UNSIGNED_INT_5_9_9_9_REV;
            case GL30C.GL_R11F_G11F_B10F -> type == GL30C.GL_UNSIGNED_INT_10F_11F_11F_REV;
            case GL14C.GL_DEPTH_COMPONENT16 -> type == GL11C.GL_UNSIGNED_INT;
            default -> false;
        }) return type;
        int target = allocationType(storage, type);
        return target == GL30C.GL_HALF_FLOAT && type != GL30C.GL_HALF_FLOAT ? GL11C.GL_FLOAT : target;
    }

    static void convert(int format, int type, ByteBuffer source, int start, long sourceStride,
                        int external, int externalType, ByteBuffer output, int destination, long destinationStride,
                        int width, int height) {
        int stride = height == 1 ? 0 : Math.toIntExact(sourceStride);
        if (type == GL11C.GL_UNSIGNED_BYTE && destinationStride == (long) width * 4) {
            if (external == GL11C.GL_RGBA && externalType == GL12C.GL_UNSIGNED_INT_2_10_10_10_REV
                && (format == GL11C.GL_RGBA || format == GL12C.GL_BGRA)) {
                NumericKernels.pixels().packRgb10A2(source, start, stride, output, destination, width, height, format == GL12C.GL_BGRA);
                return;
            }
            if (externalType == GL11C.GL_UNSIGNED_BYTE && ((format == GL12C.GL_BGRA && external == GL11C.GL_RGBA)
                || (format == GL11C.GL_RGBA && external == GL12C.GL_BGRA))) {
                NumericKernels.pixels().swapRedBlue(source, start, stride, output, destination, width, height);
                return;
            }
            if (external == GL11C.GL_RGBA && externalType == GL11C.GL_UNSIGNED_BYTE
                && (format == GL11.GL_ALPHA || format == GL11.GL_LUMINANCE || format == GL11.GL_LUMINANCE_ALPHA)) {
                int channels = format == GL11.GL_LUMINANCE_ALPHA ? 2 : 1;
                NumericKernels.pixels().expandRgba(source, start, stride, output, destination, width, height, channels, format == GL11.GL_ALPHA);
                return;
            }
        }
        final boolean integer = GLTypes.isIntegerFormat(format);
        if (integer != GLTypes.isIntegerFormat(external)) {
            throw new IllegalArgumentException("Integer transfers require an integer color format");
        }
        final int inChannels = GlesPixelStore.components(format);
        final int inBytes = GlesPixelStore.pixelBytes(format, type);
        final int outChannels = GlesPixelStore.components(external);
        final int outBytes = GlesPixelStore.pixelBytes(external, externalType);
        final boolean packed = GLTypes.packedTexelBytes(externalType) != 0;
        for (int row = 0; row < height; row++) {
            int src = start + row * stride;
            int dst = destination + Math.toIntExact(row * destinationStride);
            for (int x = 0; x < width; x++, src += inBytes, dst += outBytes) {
                int word = 0;
                for (int c = 0; c < outChannels; c++) {
                    int color = colorIndex(external, c);
                    int channel = sourceIndex(format, color);
                    double value;
                    if (channel < 0) value = 1;
                    else if (channel >= inChannels) value = color == 3 ? 1 : 0;
                    else value = component(source, src, channel, type, integer);
                    if (packed) {
                        int mask = (1 << GLTypes.packedBits(externalType, c)) - 1;
                        word |= (int) encode(value, integer, 0, mask) << GLTypes.packedShift(externalType, c);
                    } else {
                        writeComponent(output, dst + c * (outBytes / outChannels), externalType, value, integer);
                    }
                }
                if (packed) {
                    switch (outBytes) {
                        case 1 -> output.put(dst, (byte) word);
                        case 2 -> output.putShort(dst, (short) word);
                        case 4 -> output.putInt(dst, word);
                        default -> throw new IllegalArgumentException("Unsupported packed pixel size " + outBytes);
                    }
                }
            }
        }
    }

    private static int colorIndex(int format, int channel) {
        return switch (format) {
            case GL12C.GL_BGRA, GL12C.GL_BGR, GL30C.GL_BGR_INTEGER, GL30C.GL_BGRA_INTEGER -> channel < 3 ? 2 - channel : channel;
            case GL11.GL_ALPHA -> 3;
            case GL11.GL_LUMINANCE_ALPHA -> channel == 1 ? 3 : 0;
            default -> channel;
        };
    }

    private static int sourceIndex(int format, int color) {
        return switch (format) {
            case GL11.GL_LUMINANCE, GL11.GL_LUMINANCE_ALPHA -> color == 3 ? 1 : 0;
            case GL11.GL_ALPHA -> color == 3 ? 0 : -1;
            default -> colorIndex(format, color);
        };
    }

    // Doubles preserve every bit of an unsigned 32-bit integer, including IDs above 2^24.
    private static double component(ByteBuffer source, int pixel, int channel, int type, boolean integer) {
        return switch (type) {
            case GL11C.GL_UNSIGNED_BYTE -> decode(Byte.toUnsignedInt(source.get(pixel + channel)), integer, 255);
            case GL11C.GL_BYTE -> decode(source.get(pixel + channel), integer, Byte.MAX_VALUE);
            case GL11C.GL_UNSIGNED_SHORT -> decode(Short.toUnsignedInt(source.getShort(pixel + channel * 2)), integer, 65535);
            case GL11C.GL_SHORT -> decode(source.getShort(pixel + channel * 2), integer, Short.MAX_VALUE);
            case GL11C.GL_UNSIGNED_INT -> decode(Integer.toUnsignedLong(source.getInt(pixel + channel * 4)), integer, 0xffffffffL);
            case GL11C.GL_INT -> decode(source.getInt(pixel + channel * 4), integer, Integer.MAX_VALUE);
            case GL30C.GL_HALF_FLOAT -> Float.float16ToFloat(source.getShort(pixel + channel * 2));
            case GL11C.GL_FLOAT -> source.getFloat(pixel + channel * 4);
            case GL11C.GL_DOUBLE -> source.getDouble(pixel + channel * 8);
            case GL30C.GL_UNSIGNED_INT_10F_11F_11F_REV -> {
                // The unsigned fields use the half-float exponent and a shorter mantissa.
                int bits = source.getInt(pixel) >>> (11 * channel);
                yield Float.float16ToFloat((short) (channel == 2 ? bits << 5 : (bits & 2047) << 4));
            }
            case GL30C.GL_UNSIGNED_INT_5_9_9_9_REV -> {
                int bits = source.getInt(pixel);
                yield Math.scalb((float) ((bits >>> (9 * channel)) & 511), (bits >>> 27) - 24);
            }
            default -> {
                int word = switch (GLTypes.packedTexelBytes(type)) {
                    case 1 -> Byte.toUnsignedInt(source.get(pixel));
                    case 2 -> Short.toUnsignedInt(source.getShort(pixel));
                    case 4 -> source.getInt(pixel);
                    default -> throw new IllegalArgumentException("Invalid packed component type 0x" + Integer.toHexString(type));
                };
                int mask = (1 << GLTypes.packedBits(type, channel)) - 1;
                yield decode((word >>> GLTypes.packedShift(type, channel)) & mask, integer, mask);
            }
        };
    }

    private static double decode(long value, boolean integer, long max) {
        return integer ? value : Math.max(-1.0, value / (double) max);
    }

    private static long encode(double value, boolean integer, long min, long max) {
        if (integer) return Math.clamp((long) value, min, max);
        return Math.round(Math.clamp(value, min < 0 ? -1.0 : 0.0, 1.0) * max);
    }

    private static void writeComponent(ByteBuffer dst, int offset, int type, double value, boolean integer) {
        switch (type) {
            case GL11C.GL_UNSIGNED_BYTE -> dst.put(offset, (byte) encode(value, integer, 0, 255));
            case GL11C.GL_BYTE -> dst.put(offset, (byte) encode(value, integer, Byte.MIN_VALUE, Byte.MAX_VALUE));
            case GL11C.GL_UNSIGNED_SHORT -> dst.putShort(offset, (short) encode(value, integer, 0, 65535));
            case GL11C.GL_SHORT -> dst.putShort(offset, (short) encode(value, integer, Short.MIN_VALUE, Short.MAX_VALUE));
            case GL11C.GL_UNSIGNED_INT -> dst.putInt(offset, (int) encode(value, integer, 0, 0xffffffffL));
            case GL11C.GL_INT -> dst.putInt(offset, (int) encode(value, integer, Integer.MIN_VALUE, Integer.MAX_VALUE));
            case GL30C.GL_HALF_FLOAT -> dst.putShort(offset, Float.floatToFloat16((float) value));
            case GL11C.GL_FLOAT -> dst.putFloat(offset, (float) value);
            case GL11C.GL_DOUBLE -> dst.putDouble(offset, value);
            default -> throw new IllegalArgumentException("Invalid component type 0x" + Integer.toHexString(type));
        }
    }
}

package com.gtnewhorizons.angelica.sdlgpu.resource;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.GLTypes;
import com.gtnewhorizons.angelica.glsm.numeric.NumericBuffer;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.function.IntFunction;

import static org.lwjgl.sdl.SDLGPU.SDL_GPU_TEXTUREFORMAT_R11G11B10_UFLOAT;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_TEXTUREFORMAT_R16G16B16A16_FLOAT;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_TEXTUREFORMAT_R16G16B16A16_SNORM;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_TEXTUREFORMAT_R16G16B16A16_UNORM;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_TEXTUREFORMAT_R16G16_UNORM;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_TEXTUREFORMAT_R16_UNORM;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_TEXTUREFORMAT_R32G32B32A32_FLOAT;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_TEXTUREFORMAT_R8G8B8A8_SNORM;

/** Encodes client color components into the SDL texture layout. */
final class ColorUpload {
    private static final ByteOrder NATIVE = ByteOrder.nativeOrder();
    private static final ByteOrder SWAPPED = NATIVE == ByteOrder.LITTLE_ENDIAN ? ByteOrder.BIG_ENDIAN : ByteOrder.LITTLE_ENDIAN;

    private ColorUpload() {}

    static boolean supports(int storage, int format, int type, ContextState.PixelStoreState store) {
        if (storage == SDL_GPU_TEXTUREFORMAT_R16_UNORM || storage == SDL_GPU_TEXTUREFORMAT_R16G16B16A16_UNORM) return true;
        if (PixelPack.isUnorm8x4(storage)) {
            // Keep the byte copy, swizzle and legacy expansion kernels for byte-aligned components.
            if (type == GL11.GL_UNSIGNED_BYTE) {
                return format != GL11.GL_RGBA && format != GL12.GL_BGRA && format != GL11.GL_ALPHA
                    && format != GL11.GL_LUMINANCE && format != GL11.GL_LUMINANCE_ALPHA;
            }
            return type != GL12.GL_UNSIGNED_INT_8_8_8_8_REV || NATIVE != ByteOrder.LITTLE_ENDIAN
                || store != null && store.unpackSwapBytes;
        }
        return storage == SDL_GPU_TEXTUREFORMAT_R16G16_UNORM || storage == SDL_GPU_TEXTUREFORMAT_R16G16B16A16_FLOAT
            || storage == SDL_GPU_TEXTUREFORMAT_R11G11B10_UFLOAT || storage == SDL_GPU_TEXTUREFORMAT_R32G32B32A32_FLOAT;
    }

    static ByteBuffer convert(int format, int type, int storage, int internalFormat, ByteBuffer source,
        int width, int height, int depth, boolean volume, ContextState.PixelStoreState store, IntFunction<NumericBuffer> workspace) {
        PixelPack.validate(format, type);
        final boolean rgb10ui = internalFormat == GL33.GL_RGB10_A2UI;
        if (rgb10ui != GLTypes.isIntegerFormat(format))
            throw new IllegalArgumentException("Incompatible color upload format 0x" + Integer.toHexString(format));
        final int[] channels = switch (format) {
            case GL11.GL_RED, GL30.GL_RED_INTEGER -> RED;
            case GL11.GL_GREEN, GL30.GL_GREEN_INTEGER -> GREEN;
            case GL11.GL_BLUE, GL30.GL_BLUE_INTEGER -> BLUE;
            case GL11.GL_ALPHA, GL30.GL_ALPHA_INTEGER -> ALPHA;
            case GL11.GL_LUMINANCE -> LUMINANCE;
            case GL11.GL_LUMINANCE_ALPHA -> LUMINANCE_ALPHA;
            case GL30.GL_RG, GL30.GL_RG_INTEGER -> RG;
            case GL11.GL_RGB, GL30.GL_RGB_INTEGER -> RGB;
            case GL12.GL_BGR, GL30.GL_BGR_INTEGER -> BGR;
            case GL11.GL_RGBA, GL30.GL_RGBA_INTEGER -> RGBA;
            case GL12.GL_BGRA, GL30.GL_BGRA_INTEGER -> BGRA;
            default -> throw new IllegalArgumentException("Invalid color upload format 0x" + Integer.toHexString(format));
        };
        final boolean unorm8 = PixelPack.isUnorm8x4(storage);
        final boolean bgra = PixelOps.isBgraSdlFormat(storage);
        final boolean half = storage == SDL_GPU_TEXTUREFORMAT_R16G16B16A16_FLOAT;
        final boolean r11 = storage == SDL_GPU_TEXTUREFORMAT_R11G11B10_UFLOAT;
        final boolean float32 = storage == SDL_GPU_TEXTUREFORMAT_R32G32B32A32_FLOAT;
        final boolean rgb9 = internalFormat == GL30.GL_RGB9_E5;
        final boolean opaque = PixelOps.hasImplicitAlpha(internalFormat, storage);
        final boolean snorm8 = storage == SDL_GPU_TEXTUREFORMAT_R8G8B8A8_SNORM;
        final boolean snorm16 = storage == SDL_GPU_TEXTUREFORMAT_R16G16B16A16_SNORM;
        final int outputTexelBytes = PixelOps.sdlFormatTexelBytes(storage);
        final int pixelBytes = PixelOps.glPixelSize(format, type);
        final int alignment = store != null ? store.unpackAlignment : unorm8 ? 1 : 4;
        final int rowLength = store != null && store.unpackRowLength > 0 ? store.unpackRowLength : width;
        final int stride = PixelOps.alignedRowStride(rowLength, pixelBytes, alignment);
        final int imageHeight = volume && store != null && store.unpackImageHeight > 0 ? store.unpackImageHeight : height;
        final long sliceBytes = (long) stride * imageHeight;
        final long rowOffset = store == null ? 0L : (long) store.unpackSkipRows * stride + (long) store.unpackSkipPixels * pixelBytes;
        final long imageOffset = volume && store != null ? Math.multiplyExact((long) store.unpackSkipImages, sliceBytes) : 0L;
        final long base = Math.addExact(source.position() + rowOffset, imageOffset);
        final int bytes = Math.multiplyExact(Math.multiplyExact(width, height), Math.multiplyExact(depth, outputTexelBytes));
        if (bytes > 0 && Math.addExact(base, Math.addExact(Math.multiplyExact(depth - 1L, sliceBytes),
            (height - 1L) * stride + (long) width * pixelBytes)) > source.limit())
            throw new IllegalArgumentException("Pixel unpack layout exceeds source buffer");
        final boolean swapped = store != null && store.unpackSwapBytes;
        final boolean copy = !opaque && !swapped && !rgb10ui && PixelPack.layoutMatches(storage, format, type);
        final int rowBytes = width * pixelBytes;
        if (copy && base == source.position() && bytes == source.remaining()
            && stride == rowBytes && (depth == 1 || imageHeight == height)) return source;
        final ByteBuffer input = source.duplicate().order(swapped ? SWAPPED : NATIVE);
        final ByteBuffer output = workspace == null ? MemoryUtilities.memAlloc(bytes) : workspace.apply(bytes).buffer();
        output.position(0).limit(bytes);
        int destination = 0;
        for (int z = 0; z < depth; z++) {
            for (int y = 0; y < height; y++) {
                int pixel = Math.toIntExact(base + z * sliceBytes + (long) y * stride);
                for (int x = 0; x < width; x++, pixel += pixelBytes, destination += outputTexelBytes) {
                    if (unorm8) {
                        for (int c = 0; c < 4; c++) {
                            final int index = opaque && c == 3 ? ONE : channels[bgra ? BGRA[c] : c];
                            final double value = component(input, pixel, type, index);
                            output.put(destination + c, (byte) Math.round(Math.max(0.0, Math.min(value, 1.0)) * 255.0));
                        }
                    } else if (snorm8 || snorm16) {
                        for (int c = 0; c < 4; c++) {
                            final int index = opaque && c == 3 ? ONE : channels[c];
                            final double value = Math.clamp(component(input, pixel, type, index), -1.0, 1.0);
                            if (snorm8) output.put(destination + c, (byte) Math.round(value * Byte.MAX_VALUE));
                            else output.putShort(destination + c * Short.BYTES, (short) Math.round(value * Short.MAX_VALUE));
                        }
                    } else if (rgb10ui) {
                        for (int c = 0; c < 4; c++) {
                            long value = integerComponent(input, pixel, type, channels[c]);
                            output.putShort(destination + c * Short.BYTES, (short) Math.clamp(value, 0, c == 3 ? 3 : 1023));
                        }
                    } else if (r11) {
                        int texel = type == GL30.GL_UNSIGNED_INT_10F_11F_11F_REV ? input.getInt(pixel) : PixelPack.floatToR11G11B10(
                            (float) component(input, pixel, type, channels[0]),
                            (float) component(input, pixel, type, channels[1]),
                            (float) component(input, pixel, type, channels[2]));
                        output.putInt(destination, texel);
                    } else if (rgb9) {
                        int texel = type == GL30.GL_UNSIGNED_INT_5_9_9_9_REV ? input.getInt(pixel) : PixelPack.floatToRgb9e5(
                            (float) component(input, pixel, type, channels[0]),
                            (float) component(input, pixel, type, channels[1]),
                            (float) component(input, pixel, type, channels[2]));
                        for (int c = 0; c < 3; c++) {
                            output.putShort(destination + c * Short.BYTES, (short) PixelPack.floatToHalf(PixelPack.rgb9e5Component(texel, c)));
                        }
                        output.putShort(destination + 3 * Short.BYTES, (short) PixelPack.floatToHalf(1f));
                    } else if (float32) {
                        for (int c = 0; c < 4; c++) {
                            final int index = opaque && c == 3 ? ONE : channels[c];
                            output.putFloat(destination + c * Float.BYTES, (float) component(input, pixel, type, index));
                        }
                    } else {
                        for (int c = 0; c < outputTexelBytes / Short.BYTES; c++) {
                            final int index = opaque && c == 3 ? ONE : channels[c];
                            output.putShort(destination + c * Short.BYTES, encode(input, pixel, type, index, half));
                        }
                    }
                }
            }
        }
        return output;
    }

    private static final int ZERO = -1;
    private static final int ONE = -2;
    private static final int[] RED = {0, ZERO, ZERO, ONE}, GREEN = {ZERO, 0, ZERO, ONE}, BLUE = {ZERO, ZERO, 0, ONE};
    private static final int[] ALPHA = {ZERO, ZERO, ZERO, 0}, LUMINANCE = {0, 0, 0, ONE}, LUMINANCE_ALPHA = {0, 0, 0, 1};
    private static final int[] RG = {0, 1, ZERO, ONE}, RGB = {0, 1, 2, ONE}, BGR = {2, 1, 0, ONE};
    private static final int[] RGBA = {0, 1, 2, 3}, BGRA = {2, 1, 0, 3};

    private static short encode(ByteBuffer src, int pixel, int type, int index, boolean half) {
        if (index == ZERO) return 0;
        if (index == ONE) return (short) (half ? 0x3c00 : 0xffff);
        if (half && type == GL30.GL_HALF_FLOAT || !half && type == GL11.GL_UNSIGNED_SHORT)
            return src.getShort(pixel + index * 2);

        final double value = component(src, pixel, type, index);
        return (short) (half ? PixelPack.floatToHalf((float) value) : Math.round(Math.max(0.0, Math.min(value, 1.0)) * 65535.0));
    }

    private static long integerComponent(ByteBuffer src, int pixel, int type, int index) {
        if (index < 0) return index == ONE ? 1 : 0;
        return switch (type) {
            case GL11.GL_BYTE -> src.get(pixel + index);
            case GL11.GL_UNSIGNED_BYTE -> Byte.toUnsignedInt(src.get(pixel + index));
            case GL11.GL_SHORT -> src.getShort(pixel + index * 2);
            case GL11.GL_UNSIGNED_SHORT -> Short.toUnsignedInt(src.getShort(pixel + index * 2));
            case GL11.GL_INT -> src.getInt(pixel + index * 4);
            case GL11.GL_UNSIGNED_INT -> Integer.toUnsignedLong(src.getInt(pixel + index * 4));
            default -> {
                final int word = switch (GLTypes.packedTexelBytes(type)) {
                    case 1 -> Byte.toUnsignedInt(src.get(pixel));
                    case 2 -> Short.toUnsignedInt(src.getShort(pixel));
                    case 4 -> src.getInt(pixel);
                    default -> throw new IllegalArgumentException("Invalid color upload type 0x" + Integer.toHexString(type));
                };
                yield (word >>> GLTypes.packedShift(type, index)) & ((1 << GLTypes.packedBits(type, index)) - 1);
            }
        };
    }

    private static double component(ByteBuffer src, int pixel, int type, int index) {
        if (index < 0) return index == ONE ? 1.0 : 0.0;
        return switch (type) {
            case GL11.GL_BYTE -> Math.max(-1.0, src.get(pixel + index) / 127.0);
            case GL11.GL_UNSIGNED_BYTE -> Byte.toUnsignedInt(src.get(pixel + index)) / 255.0;
            case GL11.GL_SHORT -> Math.max(-1.0, src.getShort(pixel + index * 2) / 32767.0);
            case GL11.GL_UNSIGNED_SHORT -> Short.toUnsignedInt(src.getShort(pixel + index * 2)) / 65535.0;
            case GL11.GL_INT -> Math.max(-1.0, src.getInt(pixel + index * 4) / 2147483647.0);
            case GL11.GL_UNSIGNED_INT -> Integer.toUnsignedLong(src.getInt(pixel + index * 4)) / 4294967295.0;
            case GL11.GL_FLOAT -> src.getFloat(pixel + index * 4);
            case GL30.GL_HALF_FLOAT -> PixelPack.halfToFloat(Short.toUnsignedInt(src.getShort(pixel + index * 2)));
            case GL30.GL_UNSIGNED_INT_10F_11F_11F_REV -> {
                final int bits = src.getInt(pixel);
                yield index == 2 ? PixelPack.uf10ToFloat(bits >>> 22) : PixelPack.uf11ToFloat((bits >>> (11 * index)) & 2047);
            }
            case GL30.GL_UNSIGNED_INT_5_9_9_9_REV -> PixelPack.rgb9e5Component(src.getInt(pixel), index);
            default -> integerComponent(src, pixel, type, index) / (double) ((1 << GLTypes.packedBits(type, index)) - 1);
        };
    }
}

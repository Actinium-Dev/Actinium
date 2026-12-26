package com.gtnewhorizons.angelica.sdlgpu.resource;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.GLTypes;
import com.gtnewhorizons.angelica.glsm.numeric.NumericBuffer;
import com.gtnewhorizons.angelica.glsm.numeric.NumericKernels;
import com.gtnewhorizons.angelica.glsm.texture.ProxyTexture;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.function.IntFunction;

import static org.lwjgl.sdl.SDLGPU.*;

public final class PixelOps {
    private static final boolean NATIVE_LITTLE_ENDIAN = ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN;
    private PixelOps() {}

    public static int mipLevelSize(int base, int level) {
        return ProxyTexture.mipLevelSize(base, level);
    }

    public static int defaultMipLevels(int width, int height) {
        final int max = Math.max(1, Math.max(width, height));
        return Math.max(1, 32 - Integer.numberOfLeadingZeros(max));
    }

    public static boolean isBgraSdlFormat(int sdlFormat) {
        return sdlFormat == SDL_GPU_TEXTUREFORMAT_B8G8R8A8_UNORM || sdlFormat == SDL_GPU_TEXTUREFORMAT_B8G8R8A8_UNORM_SRGB;
    }

    public static boolean isDepthFormat(int sdlFormat) {
        return sdlFormat == SDL_GPU_TEXTUREFORMAT_D16_UNORM
            || sdlFormat == SDL_GPU_TEXTUREFORMAT_D24_UNORM
            || sdlFormat == SDL_GPU_TEXTUREFORMAT_D32_FLOAT
            || sdlFormat == SDL_GPU_TEXTUREFORMAT_D24_UNORM_S8_UINT
            || sdlFormat == SDL_GPU_TEXTUREFORMAT_D32_FLOAT_S8_UINT;
    }

    public static boolean isDepthStencilFormat(int sdlFormat) {
        return sdlFormat == SDL_GPU_TEXTUREFORMAT_D24_UNORM_S8_UINT || sdlFormat == SDL_GPU_TEXTUREFORMAT_D32_FLOAT_S8_UINT;
    }

    public record DepthStencilClear(float depth, int stencil) {}

    /** GL supplies one native-order pixel, independent of the unpack row and image strides. */
    public static DepthStencilClear depthStencilClear(int format, int type, ByteBuffer data) {
        if (data == null) return new DepthStencilClear(0, 0);
        final ByteBuffer pixel = data.slice().order(ByteOrder.nativeOrder());
        if (format == GL11.GL_STENCIL_INDEX) {
            final long index = type == GL11.GL_FLOAT || type == GL30.GL_HALF_FLOAT
                ? Math.round(ColorUpload.component(pixel, 0, type, 0))
                : ColorUpload.integerComponent(pixel, 0, type, 0);
            return new DepthStencilClear(0, (int) index & 0xff);
        }
        if (type == GL30.GL_UNSIGNED_INT_24_8) {
            final int packed = pixel.getInt(0);
            return new DepthStencilClear((packed >>> 8) / 16777215f, packed & 0xff);
        }
        final boolean packedFloat = type == GL30.GL_FLOAT_32_UNSIGNED_INT_24_8_REV;
        final double depth = packedFloat ? pixel.getFloat(0) : ColorUpload.component(pixel, 0, type, 0);
        return new DepthStencilClear((float) Math.clamp(depth, 0.0, 1.0), packedFloat ? pixel.getInt(4) & 0xff : 0);
    }

    public static int depthBits(int sdlFormat) {
        return switch (sdlFormat) {
            case SDL_GPU_TEXTUREFORMAT_D16_UNORM -> 16;
            case SDL_GPU_TEXTUREFORMAT_D24_UNORM, SDL_GPU_TEXTUREFORMAT_D24_UNORM_S8_UINT -> 24;
            case SDL_GPU_TEXTUREFORMAT_D32_FLOAT, SDL_GPU_TEXTUREFORMAT_D32_FLOAT_S8_UINT -> 32;
            default -> 0;
        };
    }

    public static int stencilBits(int sdlFormat) {
        return isDepthStencilFormat(sdlFormat) ? 8 : 0;
    }

    public static int colorChannelBits(int sdlFormat, int channel) {
        if (channel < 0 || channel > 3) return 0;
        return switch (sdlFormat) {
            case SDL_GPU_TEXTUREFORMAT_A8_UNORM -> channel == 3 ? 8 : 0;
            case SDL_GPU_TEXTUREFORMAT_R10G10B10A2_UNORM -> channel == 3 ? 2 : 10;
            case SDL_GPU_TEXTUREFORMAT_R11G11B10_UFLOAT -> switch (channel) {
                case 0, 1 -> 11;
                case 2 -> 10;
                default -> 0;
            };
            case SDL_GPU_TEXTUREFORMAT_B5G6R5_UNORM -> switch (channel) {
                case 0, 2 -> 5;
                case 1 -> 6;
                default -> 0;
            };
            case SDL_GPU_TEXTUREFORMAT_B5G5R5A1_UNORM -> channel == 3 ? 1 : 5;
            case SDL_GPU_TEXTUREFORMAT_B4G4R4A4_UNORM -> 4;
            default -> channel < sdlFormatColorComponents(sdlFormat) ? uniformChannelBits(sdlFormat) : 0;
        };
    }

    /** The backing alpha of a promoted RGB attachment must survive framebuffer writes. */
    public static int colorWriteMask(int requested, int opaqueDrawSlots, int slot) {
        return (opaqueDrawSlots & (1 << slot)) != 0 ? requested & ~SDL_GPU_COLORCOMPONENT_A : requested;
    }

    public static int colorComponentMask(int sdlFormat) {
        int mask = 0;
        for (int c = 0; c < 4; c++) {
            if (colorChannelBits(sdlFormat, c) > 0) mask |= 1 << c;
        }
        return mask;
    }

    private static int uniformChannelBits(int sdlFormat) {
        return switch (sdlFormat) {
            case SDL_GPU_TEXTUREFORMAT_R8_UNORM, SDL_GPU_TEXTUREFORMAT_R8_SNORM,
                 SDL_GPU_TEXTUREFORMAT_R8_UINT, SDL_GPU_TEXTUREFORMAT_R8_INT,
                 SDL_GPU_TEXTUREFORMAT_R8G8_UNORM, SDL_GPU_TEXTUREFORMAT_R8G8_SNORM,
                 SDL_GPU_TEXTUREFORMAT_R8G8_UINT, SDL_GPU_TEXTUREFORMAT_R8G8_INT,
                 SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM, SDL_GPU_TEXTUREFORMAT_R8G8B8A8_SNORM,
                 SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM_SRGB, SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UINT,
                 SDL_GPU_TEXTUREFORMAT_R8G8B8A8_INT, SDL_GPU_TEXTUREFORMAT_B8G8R8A8_UNORM,
                 SDL_GPU_TEXTUREFORMAT_B8G8R8A8_UNORM_SRGB -> 8;
            case SDL_GPU_TEXTUREFORMAT_R16_UNORM, SDL_GPU_TEXTUREFORMAT_R16_SNORM,
                 SDL_GPU_TEXTUREFORMAT_R16_FLOAT, SDL_GPU_TEXTUREFORMAT_R16_UINT,
                 SDL_GPU_TEXTUREFORMAT_R16_INT, SDL_GPU_TEXTUREFORMAT_R16G16_UNORM,
                 SDL_GPU_TEXTUREFORMAT_R16G16_SNORM, SDL_GPU_TEXTUREFORMAT_R16G16_FLOAT,
                 SDL_GPU_TEXTUREFORMAT_R16G16_UINT, SDL_GPU_TEXTUREFORMAT_R16G16_INT,
                 SDL_GPU_TEXTUREFORMAT_R16G16B16A16_UNORM, SDL_GPU_TEXTUREFORMAT_R16G16B16A16_SNORM,
                 SDL_GPU_TEXTUREFORMAT_R16G16B16A16_FLOAT, SDL_GPU_TEXTUREFORMAT_R16G16B16A16_UINT,
                 SDL_GPU_TEXTUREFORMAT_R16G16B16A16_INT -> 16;
            case SDL_GPU_TEXTUREFORMAT_R32_FLOAT, SDL_GPU_TEXTUREFORMAT_R32_UINT,
                 SDL_GPU_TEXTUREFORMAT_R32_INT, SDL_GPU_TEXTUREFORMAT_R32G32_FLOAT,
                 SDL_GPU_TEXTUREFORMAT_R32G32_UINT, SDL_GPU_TEXTUREFORMAT_R32G32_INT,
                 SDL_GPU_TEXTUREFORMAT_R32G32B32A32_FLOAT, SDL_GPU_TEXTUREFORMAT_R32G32B32A32_UINT,
                 SDL_GPU_TEXTUREFORMAT_R32G32B32A32_INT -> 32;
            default -> 0;
        };
    }

    private static int sdlFormatColorComponents(int sdlFormat) {
        return switch (sdlFormat) {
            case SDL_GPU_TEXTUREFORMAT_R8_UNORM, SDL_GPU_TEXTUREFORMAT_R8_SNORM,
                 SDL_GPU_TEXTUREFORMAT_R8_UINT, SDL_GPU_TEXTUREFORMAT_R8_INT,
                 SDL_GPU_TEXTUREFORMAT_R16_UNORM, SDL_GPU_TEXTUREFORMAT_R16_SNORM,
                 SDL_GPU_TEXTUREFORMAT_R16_FLOAT, SDL_GPU_TEXTUREFORMAT_R16_UINT,
                 SDL_GPU_TEXTUREFORMAT_R16_INT, SDL_GPU_TEXTUREFORMAT_R32_FLOAT,
                 SDL_GPU_TEXTUREFORMAT_R32_UINT, SDL_GPU_TEXTUREFORMAT_R32_INT -> 1;
            case SDL_GPU_TEXTUREFORMAT_R8G8_UNORM, SDL_GPU_TEXTUREFORMAT_R8G8_SNORM,
                 SDL_GPU_TEXTUREFORMAT_R8G8_UINT, SDL_GPU_TEXTUREFORMAT_R8G8_INT,
                 SDL_GPU_TEXTUREFORMAT_R16G16_UNORM, SDL_GPU_TEXTUREFORMAT_R16G16_SNORM,
                 SDL_GPU_TEXTUREFORMAT_R16G16_FLOAT, SDL_GPU_TEXTUREFORMAT_R16G16_UINT,
                 SDL_GPU_TEXTUREFORMAT_R16G16_INT, SDL_GPU_TEXTUREFORMAT_R32G32_FLOAT,
                 SDL_GPU_TEXTUREFORMAT_R32G32_UINT, SDL_GPU_TEXTUREFORMAT_R32G32_INT -> 2;
            default -> 4;
        };
    }

    public static int glPixelSize(int format, int type) {
        return GLTypes.pixelBytes(format, type);
    }

    public static int alignedRowStride(int rowPixels, int pixelBytes, int alignment) {
        return Math.toIntExact(alignedRowBytes(rowPixels, pixelBytes, alignment));
    }

    static long alignedRowBytes(int rowPixels, int pixelBytes, int alignment) {
        final long unaligned = (long) rowPixels * pixelBytes;
        final int align = Math.max(1, alignment);
        return ((unaligned + align - 1) / align) * align;
    }

    /** Includes skipped images and rows, excluding padding beyond the final texel. */
    public static int unpackedBytes(int width, int height, int depth, int format, int type, boolean volume, ContextState.PixelStoreState store) {
        final int pixel = glPixelSize(format, type);
        final int stride = alignedRowStride(store.unpackRowLength > 0 ? store.unpackRowLength : width, pixel, store.unpackAlignment);
        final int imageHeight = volume && store.unpackImageHeight > 0 ? store.unpackImageHeight : height;
        final long lastImage = (volume ? store.unpackSkipImages : 0) + (depth - 1L);
        final long lastRow = store.unpackSkipRows + (height - 1L);
        final long end = Math.addExact(lastRow * stride, (store.unpackSkipPixels + (long) width) * pixel);
        return Math.toIntExact(Math.addExact(Math.multiplyExact(lastImage, (long) imageHeight * stride), end));
    }

    public static int sdlFormatTexelBytes(int sdlFormat) {
        return switch (sdlFormat) {
            case SDL_GPU_TEXTUREFORMAT_R8_UNORM, SDL_GPU_TEXTUREFORMAT_R8_SNORM,
                 SDL_GPU_TEXTUREFORMAT_R8_UINT, SDL_GPU_TEXTUREFORMAT_R8_INT,
                 SDL_GPU_TEXTUREFORMAT_A8_UNORM -> 1;
            case SDL_GPU_TEXTUREFORMAT_R8G8_UNORM, SDL_GPU_TEXTUREFORMAT_R8G8_SNORM,
                 SDL_GPU_TEXTUREFORMAT_B5G6R5_UNORM, SDL_GPU_TEXTUREFORMAT_B5G5R5A1_UNORM, SDL_GPU_TEXTUREFORMAT_B4G4R4A4_UNORM,
                 SDL_GPU_TEXTUREFORMAT_R16_UNORM, SDL_GPU_TEXTUREFORMAT_R16_SNORM,
                 SDL_GPU_TEXTUREFORMAT_R16_FLOAT, SDL_GPU_TEXTUREFORMAT_R16_UINT,
                 SDL_GPU_TEXTUREFORMAT_R16_INT, SDL_GPU_TEXTUREFORMAT_R8G8_UINT,
                 SDL_GPU_TEXTUREFORMAT_R8G8_INT, SDL_GPU_TEXTUREFORMAT_D16_UNORM -> 2;
            case SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM, SDL_GPU_TEXTUREFORMAT_R8G8B8A8_SNORM,
                 SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM_SRGB, SDL_GPU_TEXTUREFORMAT_B8G8R8A8_UNORM,
                 SDL_GPU_TEXTUREFORMAT_B8G8R8A8_UNORM_SRGB, SDL_GPU_TEXTUREFORMAT_R32_FLOAT,
                 SDL_GPU_TEXTUREFORMAT_R32_UINT, SDL_GPU_TEXTUREFORMAT_R32_INT,
                 SDL_GPU_TEXTUREFORMAT_R16G16_UNORM, SDL_GPU_TEXTUREFORMAT_R16G16_SNORM,
                 SDL_GPU_TEXTUREFORMAT_R16G16_FLOAT, SDL_GPU_TEXTUREFORMAT_R16G16_UINT,
                 SDL_GPU_TEXTUREFORMAT_R16G16_INT, SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UINT,
                 SDL_GPU_TEXTUREFORMAT_R8G8B8A8_INT, SDL_GPU_TEXTUREFORMAT_R10G10B10A2_UNORM,
                 SDL_GPU_TEXTUREFORMAT_R11G11B10_UFLOAT,
                 SDL_GPU_TEXTUREFORMAT_D24_UNORM, SDL_GPU_TEXTUREFORMAT_D32_FLOAT,
                 SDL_GPU_TEXTUREFORMAT_D24_UNORM_S8_UINT -> 4;
            case SDL_GPU_TEXTUREFORMAT_R16G16B16A16_UNORM, SDL_GPU_TEXTUREFORMAT_R16G16B16A16_SNORM,
                 SDL_GPU_TEXTUREFORMAT_R16G16B16A16_FLOAT, SDL_GPU_TEXTUREFORMAT_R16G16B16A16_UINT,
                 SDL_GPU_TEXTUREFORMAT_R16G16B16A16_INT, SDL_GPU_TEXTUREFORMAT_R32G32_FLOAT,
                 SDL_GPU_TEXTUREFORMAT_R32G32_UINT, SDL_GPU_TEXTUREFORMAT_R32G32_INT,
                 SDL_GPU_TEXTUREFORMAT_D32_FLOAT_S8_UINT -> 8;
            case SDL_GPU_TEXTUREFORMAT_R32G32B32A32_FLOAT, SDL_GPU_TEXTUREFORMAT_R32G32B32A32_UINT,
                 SDL_GPU_TEXTUREFORMAT_R32G32B32A32_INT -> 16;
            default -> 4;
        };
    }

    public static boolean isSdlFormatUnsignedInteger(int sdlFormat) {
        return switch (sdlFormat) {
            case SDL_GPU_TEXTUREFORMAT_R8_UINT, SDL_GPU_TEXTUREFORMAT_R16_UINT, SDL_GPU_TEXTUREFORMAT_R32_UINT,
                 SDL_GPU_TEXTUREFORMAT_R8G8_UINT, SDL_GPU_TEXTUREFORMAT_R16G16_UINT,
                 SDL_GPU_TEXTUREFORMAT_R32G32_UINT, SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UINT,
                 SDL_GPU_TEXTUREFORMAT_R16G16B16A16_UINT, SDL_GPU_TEXTUREFORMAT_R32G32B32A32_UINT -> true;
            default -> false;
        };
    }

    public static boolean isSdlFormatInteger(int sdlFormat) {
        if (isSdlFormatUnsignedInteger(sdlFormat)) return true;
        return switch (sdlFormat) {
            case SDL_GPU_TEXTUREFORMAT_R8_INT, SDL_GPU_TEXTUREFORMAT_R8G8_INT, SDL_GPU_TEXTUREFORMAT_R8G8B8A8_INT,
                 SDL_GPU_TEXTUREFORMAT_R16_INT, SDL_GPU_TEXTUREFORMAT_R16G16_INT, SDL_GPU_TEXTUREFORMAT_R16G16B16A16_INT,
                 SDL_GPU_TEXTUREFORMAT_R32_INT, SDL_GPU_TEXTUREFORMAT_R32G32_INT, SDL_GPU_TEXTUREFORMAT_R32G32B32A32_INT -> true;
            default -> false;
        };
    }

    public static boolean isSdlFormatSignedNormalizedOrInteger(int sdlFormat) {
        return switch (sdlFormat) {
            case SDL_GPU_TEXTUREFORMAT_R8_SNORM, SDL_GPU_TEXTUREFORMAT_R8G8_SNORM, SDL_GPU_TEXTUREFORMAT_R8G8B8A8_SNORM,
                 SDL_GPU_TEXTUREFORMAT_R16_SNORM, SDL_GPU_TEXTUREFORMAT_R16G16_SNORM, SDL_GPU_TEXTUREFORMAT_R16G16B16A16_SNORM -> true;
            default -> isSdlFormatInteger(sdlFormat);
        };
    }

    public static ByteBuffer expandToRGBA(int format, ByteBuffer src, int width, int height) {
        if (src == null) return null;
        final int channels = format == GL11.GL_LUMINANCE_ALPHA ? 2 : 1;
        return expandToRGBA(format, src, width, height, src.position(), width * channels, width * channels);
    }

    private static ByteBuffer expandToRGBA(int format, ByteBuffer src, int width, int height,
        int base, int rowBytes, int stride) {
        final int pixelCount = width * height;
        final int channels = format == GL11.GL_LUMINANCE_ALPHA ? 2 : 1;
        if ((format == GL11.GL_ALPHA || format == GL11.GL_LUMINANCE || format == GL11.GL_LUMINANCE_ALPHA)
            && rowBytes == width * channels) {
            final ByteBuffer dst = MemoryUtilities.memAlloc(pixelCount * 4);
            NumericKernels.pixels().expandRgba(src, base, stride, dst, 0, width, height, channels,
                format == GL11.GL_ALPHA);
            return dst;
        }
        return switch (format) {
            case GL11.GL_ALPHA -> {
                final ByteBuffer dst = MemoryUtilities.memAlloc(pixelCount * 4);
                for (int row = 0, written = 0; written < pixelCount; row++) {
                    final int count = Math.min(rowBytes, pixelCount - written);
                    final int source = base + row * stride;
                    for (int i = 0; i < count; i++) {
                        dst.put((byte) 0xFF).put((byte) 0xFF).put((byte) 0xFF).put(src.get(source + i));
                    }
                    written += count;
                }
                dst.flip();
                yield dst;
            }
            case GL11.GL_LUMINANCE -> {
                final ByteBuffer dst = MemoryUtilities.memAlloc(pixelCount * 4);
                for (int row = 0, written = 0; written < pixelCount; row++) {
                    final int count = Math.min(rowBytes, pixelCount - written);
                    final int source = base + row * stride;
                    for (int i = 0; i < count; i++) {
                        final byte l = src.get(source + i);
                        dst.put(l).put(l).put(l).put((byte) 0xFF);
                    }
                    written += count;
                }
                dst.flip();
                yield dst;
            }
            case GL11.GL_LUMINANCE_ALPHA -> {
                final ByteBuffer dst = MemoryUtilities.memAlloc(pixelCount * 4);
                for (int row = 0, written = 0; written < pixelCount; row++) {
                    final int count = Math.min(rowBytes / 2, pixelCount - written);
                    final int source = base + row * stride;
                    for (int i = 0; i < count; i++) {
                        final byte l = src.get(source + i * 2);
                        dst.put(l).put(l).put(l).put(src.get(source + i * 2 + 1));
                    }
                    written += count;
                }
                dst.flip();
                yield dst;
            }
            default -> null;
        };
    }

    public static ByteBuffer swapRedBlueCopy(ByteBuffer src, int width, int height) {
        return swapRedBlueCopy(src, width, height, src.position(), width * 4, width * 4);
    }

    private static ByteBuffer swapRedBlueCopy(ByteBuffer src, int width, int height, int base, int rowBytes, int stride) {
        final int pixelCount = width * height;
        final ByteBuffer dst = MemoryUtilities.memAlloc(pixelCount * 4);
        if (rowBytes == width * 4) {
            NumericKernels.pixels().swapRedBlue(src, base, stride, dst, 0, width, height);
            return dst;
        }
        if (rowBytes % 4 == 0) {
            for (int row = 0, written = 0; written < pixelCount; row++) {
                final int count = Math.min(rowBytes / 4, pixelCount - written);
                final int source = base + row * stride;
                for (int i = 0; i < count; i++) {
                    final int offset = source + i * 4;
                    dst.put(src.get(offset + 2)).put(src.get(offset + 1)).put(src.get(offset)).put(src.get(offset + 3));
                }
                written += count;
            }
            return dst.flip();
        }
        for (int i = 0; i < pixelCount; i++) {
            final int o = i * 4;
            final byte c0 = src.get(sourceOffset(base, o, rowBytes, stride));
            final byte c1 = src.get(sourceOffset(base, o + 1, rowBytes, stride));
            final byte c2 = src.get(sourceOffset(base, o + 2, rowBytes, stride));
            final byte c3 = src.get(sourceOffset(base, o + 3, rowBytes, stride));
            dst.put(c2).put(c1).put(c0).put(c3);
        }
        dst.flip();
        return dst;
    }

    public static void swapRedBlueIfNeeded(ByteBuffer pixels, int width, int height, boolean swap) {
        if (!swap) return;
        final int pos = pixels.position();
        NumericKernels.pixels().swapRedBlue(pixels, pos, width * 4, pixels, pos, width, height);
    }

    public static ByteBuffer prepareUploadBuffer(int format, int type, int dstSdlFormat, ByteBuffer src, int width, int height) {
        if (src == null) return null;
        if (ColorUpload.supports(dstSdlFormat, format, type, null))
            return ColorUpload.convert(format, type, dstSdlFormat, 0, src, width, height, 1, false, null, null);
        if (dstSdlFormat == SDL_GPU_TEXTUREFORMAT_R10G10B10A2_UNORM) return prepareRgb10A2Upload(format, type, src, width, height);
        final boolean storageBgra = isBgraSdlFormat(dstSdlFormat);
        final ByteBuffer expanded = expandToRGBA(format, src, width, height);
        if (expanded != null) return expanded;
        final boolean sourceBgra = (format == GL12.GL_BGRA);
        if (sourceBgra != storageBgra) {
            return swapRedBlueCopy(src, width, height);
        }
        return src;
    }

    private static boolean requiresUnpack(ByteBuffer source, ContextState.PixelStoreState store, int width, int height, int format, int type) {
        if (store == null) return false;
        if (source.remaining() < unpackedBytes(width, height, 1, format, type, false, store)) {
            throw new IllegalArgumentException("Pixel unpack layout exceeds source buffer");
        }
        return !store.isDefault() || height > 1 && (long) width * glPixelSize(format, type) % store.unpackAlignment != 0;
    }

    public static ByteBuffer prepareUploadBuffer(int format, int type, int dstSdlFormat, ByteBuffer src,
        int width, int height, ContextState.PixelStoreState ps) {
        if (src != null && ColorUpload.supports(dstSdlFormat, format, type, ps))
            return ColorUpload.convert(format, type, dstSdlFormat, 0, src, width, height, 1, false, ps, null);
        if (src == null || !requiresUnpack(src, ps, width, height, format, type)) {
            return prepareUploadBuffer(format, type, dstSdlFormat, src, width, height);
        }
        final int pixelBytes = glPixelSize(format, type);
        if (pixelBytes <= 0) return prepareUploadBuffer(format, type, dstSdlFormat, src, width, height);
        final int rowBytes = width * pixelBytes;
        final int stride = alignedRowStride(ps.unpackRowLength > 0 ? ps.unpackRowLength : width,
            pixelBytes, ps.unpackAlignment);
        final int base = src.position() + ps.unpackSkipRows * stride + ps.unpackSkipPixels * pixelBytes;
        if (dstSdlFormat == SDL_GPU_TEXTUREFORMAT_R10G10B10A2_UNORM) {
            if (format == GL11.GL_RGBA && type == GL12.GL_UNSIGNED_INT_2_10_10_10_REV) {
                return applyUnpackPixelStore(src, width, height, format, type, ps);
            }
            return prepareRgb10A2Upload(format, type, src, width, height, base, stride);
        }
        final boolean storageBgra = isBgraSdlFormat(dstSdlFormat);
        final ByteBuffer expanded = expandToRGBA(format, src, width, height, base, rowBytes, stride);
        if (expanded != null) return expanded;
        if ((format == GL12.GL_BGRA) != storageBgra) {
            return swapRedBlueCopy(src, width, height, base, rowBytes, stride);
        }
        return applyUnpackPixelStore(src, width, height, format, type, ps);
    }

    /** Borrows conversion storage only when the upload needs conversion or row compaction. */
    public static ByteBuffer prepareUploadBuffer(int format, int type, int dstSdlFormat, ByteBuffer src,
        int width, int height, ContextState.PixelStoreState ps, NumericBuffer inputView,
        IntFunction<NumericBuffer> destination) {
        if (src == null) return null;
        if (ColorUpload.supports(dstSdlFormat, format, type, ps))
            return ColorUpload.convert(format, type, dstSdlFormat, 0, src, width, height, 1, false, ps, destination);
        final boolean unpack = requiresUnpack(src, ps, width, height, format, type);
        final int channels;
        final boolean alphaOnly;
        final boolean quantize = dstSdlFormat == SDL_GPU_TEXTUREFORMAT_R10G10B10A2_UNORM;
        final boolean packed10 = quantize && format == GL11.GL_RGBA && type == GL12.GL_UNSIGNED_INT_2_10_10_10_REV;
        final boolean byteComponents = type == GL11.GL_UNSIGNED_BYTE
            || NATIVE_LITTLE_ENDIAN && type == GL12.GL_UNSIGNED_INT_8_8_8_8_REV;
        if (packed10 || (format == GL11.GL_RGBA || format == GL12.GL_BGRA) && byteComponents) {
            channels = 4;
            alphaOnly = false;
        } else if (!quantize && type == GL11.GL_UNSIGNED_BYTE
            && (format == GL11.GL_ALPHA || format == GL11.GL_LUMINANCE || format == GL11.GL_LUMINANCE_ALPHA)) {
            channels = format == GL11.GL_LUMINANCE_ALPHA ? 2 : 1;
            alphaOnly = format == GL11.GL_ALPHA;
        } else {
            return prepareUploadBuffer(format, type, dstSdlFormat, src, width, height, ps);
        }
        final boolean swap = !quantize && channels == 4 && (format == GL12.GL_BGRA) != isBgraSdlFormat(dstSdlFormat);
        if (!unpack && channels == 4 && !swap && (!quantize || packed10)) return src;
        final int stride = unpack ? alignedRowStride(ps.unpackRowLength > 0 ? ps.unpackRowLength : width,
            channels, ps.unpackAlignment) : width * channels;
        final int base = src.position() + (unpack ? ps.unpackSkipRows * stride + ps.unpackSkipPixels * channels : 0);
        final int bytes = width * height * 4;
        final NumericBuffer output = destination.apply(bytes);
        output.buffer().position(0).limit(bytes);
        if (packed10 || channels == 4 && !swap && !quantize) {
            NumericKernels.pixels().copyRows(src, base, stride, output.buffer(), 0, width * 4, height);
        } else {
            inputView.bind(src);
            if (quantize) {
                NumericKernels.pixels().packRgb10A2(inputView, base, stride, output, 0, width, height, format == GL12.GL_BGRA);
            } else if (channels < 4) {
                NumericKernels.pixels().expandRgba(inputView, base, stride, output, 0, width, height, channels, alphaOnly);
            } else {
                NumericKernels.pixels().swapRedBlue(inputView, base, stride, output, 0, width, height);
            }
        }
        return output.buffer();
    }

    private static int sourceOffset(int base, int offset, int rowBytes, int stride) {
        if (rowBytes == stride) return base + offset;
        return base + offset / rowBytes * stride + offset % rowBytes;
    }

    private static ByteBuffer prepareRgb10A2Upload(int format, int type, ByteBuffer src, int width, int height) {
        if (format == GL11.GL_RGBA && type == GL12.GL_UNSIGNED_INT_2_10_10_10_REV) return src;
        return prepareRgb10A2Upload(format, type, src, width, height, src.position(), width * 4);
    }

    private static ByteBuffer prepareRgb10A2Upload(int format, int type, ByteBuffer src, int width, int height,
        int base, int stride) {
        if ((format == GL11.GL_RGBA || format == GL12.GL_BGRA) && type == GL11.GL_UNSIGNED_BYTE) {
            final int pixelCount = width * height;
            final ByteBuffer dst = MemoryUtilities.memAlloc(pixelCount * 4);
            NumericKernels.pixels().packRgb10A2(src, base, stride, dst, 0, width, height, format == GL12.GL_BGRA);
            return dst;
        }
        throw new UnsupportedOperationException("GL_RGB10_A2 upload from format 0x" + Integer.toHexString(format) + " type 0x" + Integer.toHexString(type) + " is not supported on SDL-GPU");
    }

    public static ByteBuffer applyUnpackPixelStore(ByteBuffer src, int width, int height, int format, int type, ContextState.PixelStoreState ps) {
        if (src == null || !requiresUnpack(src, ps, width, height, format, type)) return src;
        final int pixelBytes = glPixelSize(format, type);
        if (pixelBytes <= 0) return src;
        final int srcStride = alignedRowStride(ps.unpackRowLength > 0 ? ps.unpackRowLength : width, pixelBytes, ps.unpackAlignment);
        final int dstStride = width * pixelBytes;
        final int totalDst = dstStride * height;
        final ByteBuffer dst = MemoryUtilities.memAlloc(totalDst);
        final int basePos = src.position()
            + ps.unpackSkipRows * srcStride
            + ps.unpackSkipPixels * pixelBytes;
        NumericKernels.pixels().copyRows(src, basePos, srcStride, dst, 0, dstStride, height);
        return dst;
    }
}

package com.gtnewhorizons.angelica.sdlgpu.resource;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

/** A texture references the GL buffer name across replacements of its SDL storage. */
public record TextureBuffer(int buffer, int format) {
    public TextureBuffer {
        components(format);
    }

    private static int components(int format) {
        return switch (format) {
            case GL30.GL_R8, GL30.GL_R16, GL30.GL_R16F, GL30.GL_R32F, GL30.GL_R8I, GL30.GL_R8UI,
                 GL30.GL_R16I, GL30.GL_R16UI, GL30.GL_R32I, GL30.GL_R32UI -> 1;
            case GL30.GL_RG8, GL30.GL_RG16, GL30.GL_RG16F, GL30.GL_RG32F, GL30.GL_RG8I, GL30.GL_RG8UI,
                 GL30.GL_RG16I, GL30.GL_RG16UI, GL30.GL_RG32I, GL30.GL_RG32UI -> 2;
            case GL30.GL_RGB32F, GL30.GL_RGB32I, GL30.GL_RGB32UI -> 3;
            case GL11.GL_RGBA8, GL11.GL_RGBA16, GL30.GL_RGBA16F, GL30.GL_RGBA32F, GL30.GL_RGBA8I, GL30.GL_RGBA8UI,
                 GL30.GL_RGBA16I, GL30.GL_RGBA16UI, GL30.GL_RGBA32I, GL30.GL_RGBA32UI -> 4;
            default -> throw new IllegalArgumentException("Unsupported texture buffer format 0x" + Integer.toHexString(format));
        };
    }

    private int bits() {
        return switch (format) {
            case GL30.GL_R8, GL30.GL_RG8, GL11.GL_RGBA8, GL30.GL_R8I, GL30.GL_RG8I, GL30.GL_RGBA8I,
                 GL30.GL_R8UI, GL30.GL_RG8UI, GL30.GL_RGBA8UI -> 8;
            case GL30.GL_R16, GL30.GL_RG16, GL11.GL_RGBA16, GL30.GL_R16I, GL30.GL_RG16I, GL30.GL_RGBA16I,
                 GL30.GL_R16UI, GL30.GL_RG16UI, GL30.GL_RGBA16UI, GL30.GL_R16F, GL30.GL_RG16F, GL30.GL_RGBA16F -> 16;
            default -> 32;
        };
    }

    public int width(long bytes) {
        return (int) (bytes / (components(format) * bits() / 8));
    }

    /** The generated ivec4 shares the raw float storage used by ordinary uniforms. */
    public void writeParameters(int width, float[] data) {
        boolean half = format == GL30.GL_R16F || format == GL30.GL_RG16F || format == GL30.GL_RGBA16F;
        data[0] = Float.intBitsToFloat(width);
        data[1] = Float.intBitsToFloat(components(format));
        data[2] = Float.intBitsToFloat(bits());
        data[3] = Float.intBitsToFloat(half ? 1 : 0);
    }
}

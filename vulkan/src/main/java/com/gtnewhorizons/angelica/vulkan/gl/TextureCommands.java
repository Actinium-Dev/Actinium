package com.gtnewhorizons.angelica.vulkan.gl;

import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

final class TextureCommands {
    private final VulkanSession session;

    TextureCommands(VulkanSession session) {
        this.session = session;
    }

    void compressedTexImage2D(int target, int level, int internalFormat, int width, int height, int border, ByteBuffer pixels) {
        session.textures.compressedImage(2, target, level, internalFormat, width, height, 1, border,
            MemoryUtil.memAddressSafe(pixels), ClientLayout.bytes(pixels), false);
    }

    void compressedTexImage2D(int target, int level, int internalFormat, int width, int height, int border, int imageSize, long data) {
        session.textures.compressedImage(2, target, level, internalFormat, width, height, 1, border, data, imageSize, true);
    }

    void compressedTexImage3D(int target, int level, int internalFormat, int width, int height, int depth, int border, ByteBuffer pixels) {
        session.textures.compressedImage(3, target, level, internalFormat, width, height, depth, border,
            MemoryUtil.memAddressSafe(pixels), ClientLayout.bytes(pixels), false);
    }

    void compressedTexSubImage3D(int target, int level, int xoffset, int yoffset, int zoffset, int width, int height, int depth, int format, ByteBuffer pixels) {
        session.textures.subImage3D(0, target, level, xoffset, yoffset, zoffset, width, height, depth, format, 0,
            MemoryUtil.memAddressSafe(pixels), ClientLayout.bytes(pixels), true);
    }

    void getCompressedTexImage(int target, int level, ByteBuffer pixels) {
        session.contextOperation().textureReadback.getCompressed(0, target, level, pixels);
    }

    void texStorage1D(int target, int levels, int internalFormat, int width) {
        session.textures.storage(1, 0, target, levels, internalFormat, width, 1, 1);
    }

    void texStorage3D(int target, int levels, int internalFormat, int width, int height, int depth) {
        session.textures.storage(3, 0, target, levels, internalFormat, width, height, depth);
    }

    void textureStorage1D(int texture, int levels, int internalFormat, int width) {
        session.textures.storage(1, texture, 0, levels, internalFormat, width, 1, 1);
    }

    void textureStorage2D(int texture, int levels, int internalFormat, int width, int height) {
        session.textures.storage(2, texture, 0, levels, internalFormat, width, height, 1);
    }

    void textureStorage3D(int texture, int levels, int internalFormat, int width, int height, int depth) {
        session.textures.storage(3, texture, 0, levels, internalFormat, width, height, depth);
    }

    void textureSubImage3D(int texture, int level, int xoffset, int yoffset, int zoffset, int width, int height, int depth, int format, int type, ByteBuffer pixels) {
        session.textures.subImage3D(texture, 0, level, xoffset, yoffset, zoffset, width, height, depth, format, type,
            MemoryUtil.memAddressSafe(pixels), ClientLayout.bytes(pixels), false);
    }

    void compressedTextureSubImage3D(int texture, int level, int xoffset, int yoffset, int zoffset, int width, int height, int depth, int format, ByteBuffer pixels) {
        session.textures.subImage3D(texture, 0, level, xoffset, yoffset, zoffset, width, height, depth, format, 0,
            MemoryUtil.memAddressSafe(pixels), ClientLayout.bytes(pixels), true);
    }

    void copyTextureSubImage3D(int texture, int level, int xoffset, int yoffset, int zoffset, int x, int y, int width, int height) {
        session.contextOperation().copyTex.copyTextureSubImage3D(texture, level, xoffset, yoffset, zoffset, x, y, width, height);
    }

    void clearTexSubImage(int texture, int level, int xoffset, int yoffset, int zoffset, int width, int height, int depth, int format, int type, ByteBuffer data) {
        session.operation().textureCopies.clearTexSubImage(texture, level, xoffset, yoffset, zoffset, width, height, depth, format, type, data);
    }

    void textureParameterfv(int texture, int target, int pname, FloatBuffer params) {
        session.textureParams.textureParameterfv(texture, pname, params);
    }

    void texParameterIiv(int target, int pname, IntBuffer params) {
        session.textureParams.integerVector(0, target, pname, params, false);
    }

    void texParameterIuiv(int target, int pname, IntBuffer params) {
        session.textureParams.integerVector(0, target, pname, params, true);
    }

    void textureParameterIiv(int texture, int target, int pname, IntBuffer params) {
        session.textureParams.integerVector(texture, 0, pname, params, false);
    }

    void textureParameterIuiv(int texture, int target, int pname, IntBuffer params) {
        session.textureParams.integerVector(texture, 0, pname, params, true);
    }

    void getTextureImage(int texture, int level, int format, int type, ByteBuffer pixels) {
        session.operation().textureReadback.getTextureImage(texture, level, format, type, pixels);
    }

    void getCompressedTextureImage(int texture, int level, ByteBuffer pixels) {
        session.operation().textureReadback.getCompressed(texture, 0, level, pixels);
    }
}

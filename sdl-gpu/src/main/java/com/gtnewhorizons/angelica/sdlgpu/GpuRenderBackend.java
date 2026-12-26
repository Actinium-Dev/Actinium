package com.gtnewhorizons.angelica.sdlgpu;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import com.gtnewhorizons.angelica.sdlgpu.util.DebugMessageRelay;

import java.nio.ByteBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;

/** Common SPIR-V backend capabilities and typed uploads. Pixel readback uses native addresses and long byte counts. */
abstract class GpuRenderBackend extends RenderBackend {
    @Override public boolean isOpenGL() { return false; }
    @Override public boolean requiresSpirvShaders() { return true; }
    @Override public int getMinGLSLVersion() { return 460; }
    @Override public boolean hidesMacOsFromShaderPacks() { return true; }

    @Override
    public int getDebugMessageLog(int count, IntBuffer sources, IntBuffer types, IntBuffer ids, IntBuffer severities,
                                  IntBuffer lengths, ByteBuffer messageLog) {
        return DebugMessageRelay.drain(count, sources, types, ids, severities, lengths, messageLog);
    }

    private static ByteBuffer bytes(ShortBuffer data) {
        return data == null ? null : MemoryUtilities.memByteBuffer(data);
    }

    private static ByteBuffer bytes(IntBuffer data) {
        return data == null ? null : MemoryUtilities.memByteBuffer(data);
    }

    private static ByteBuffer bytes(FloatBuffer data) {
        return data == null ? null : MemoryUtilities.memByteBuffer(data);
    }

    private static ByteBuffer bytes(DoubleBuffer data) {
        return data == null ? null : MemoryUtilities.memByteBuffer(data);
    }

    @Override
    public void genTextures(IntBuffer textures) {
        for (int i = textures.position(); i < textures.limit(); i++) textures.put(i, genTextures());
    }

    @Override
    public void texImage2D(int target, int level, int internalFormat, int width, int height, int border, int format, int type, DoubleBuffer pixels) {
        texImage2D(target, level, internalFormat, width, height, border, format, type, bytes(pixels));
    }

    @Override
    public void texImage2D(int target, int level, int internalFormat, int width, int height, int border, int format, int type, FloatBuffer pixels) {
        texImage2D(target, level, internalFormat, width, height, border, format, type, bytes(pixels));
    }

    @Override
    public void texImage2D(int target, int level, int internalFormat, int width, int height, int border, int format, int type, IntBuffer pixels) {
        texImage2D(target, level, internalFormat, width, height, border, format, type, bytes(pixels));
    }

    @Override
    public void texImage3D(int target, int level, int internalFormat, int width, int height, int depth, int border, int format, int type, IntBuffer pixels) {
        texImage3D(target, level, internalFormat, width, height, depth, border, format, type, bytes(pixels));
    }

    @Override
    public void texSubImage2D(int target, int level, int xoffset, int yoffset, int width, int height, int format, int type, IntBuffer pixels) {
        texSubImage2D(target, level, xoffset, yoffset, width, height, format, type, bytes(pixels));
    }

    @Override
    public void bufferData(int target, FloatBuffer data, int usage) {
        bufferData(target, bytes(data), usage);
    }

    @Override
    public void bufferData(int target, ShortBuffer data, int usage) {
        bufferData(target, bytes(data), usage);
    }

    @Override
    public void bufferData(int target, IntBuffer data, int usage) {
        bufferData(target, bytes(data), usage);
    }

    @Override
    public void bufferData(int target, DoubleBuffer data, int usage) {
        bufferData(target, bytes(data), usage);
    }

    @Override
    public void bufferSubData(int target, long offset, ShortBuffer data) {
        bufferSubData(target, offset, bytes(data));
    }

    @Override
    public void bufferSubData(int target, long offset, IntBuffer data) {
        bufferSubData(target, offset, bytes(data));
    }

    @Override
    public void bufferSubData(int target, long offset, FloatBuffer data) {
        bufferSubData(target, offset, bytes(data));
    }

    @Override
    public void bufferSubData(int target, long offset, DoubleBuffer data) {
        bufferSubData(target, offset, bytes(data));
    }

    @Override
    public void getBufferSubData(int target, long offset, ShortBuffer data) {
        getBufferSubData(target, offset, bytes(data));
    }

    @Override
    public void getBufferSubData(int target, long offset, IntBuffer data) {
        getBufferSubData(target, offset, bytes(data));
    }

    @Override
    public void getBufferSubData(int target, long offset, FloatBuffer data) {
        getBufferSubData(target, offset, bytes(data));
    }

    @Override
    public void getBufferSubData(int target, long offset, DoubleBuffer data) {
        getBufferSubData(target, offset, bytes(data));
    }

    @Override
    public void genQueries(IntBuffer ids) {
        for (int i = ids.position(); i < ids.limit(); i++) ids.put(i, genQueries());
    }

    @Override
    public void textureImage2DEXT(int texture, int target, int level, int internalformat, int width, int height, int border, int format, int type, IntBuffer pixels) {
        textureImage2DEXT(texture, target, level, internalformat, width, height, border, format, type, bytes(pixels));
    }

    @Override
    public void textureSubImage2D(int texture, int level, int xoffset, int yoffset, int width, int height, int format, int type, IntBuffer pixels) {
        textureSubImage2D(texture, level, xoffset, yoffset, width, height, format, type, bytes(pixels));
    }

    @Override
    public void namedBufferData(int buffer, FloatBuffer data, int usage) {
        namedBufferData(buffer, bytes(data), usage);
    }
}

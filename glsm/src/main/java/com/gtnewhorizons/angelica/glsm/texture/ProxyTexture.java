package com.gtnewhorizons.angelica.glsm.texture;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL40;

import java.util.HashMap;
import java.util.Map;

/** Emulates GL proxy textures for backends that lack them. */
public final class ProxyTexture {

    private final int maxTextureSize;
    private final int max3DTextureSize;
    private final int maxCubeMapTextureSize;
    private final int maxArrayTextureLayers;

    private record Level(int target, int level) {}
    private record Image(int width, int height, int depth, int internalFormat) {}

    private final Map<Level, Image> images = new HashMap<>();

    public ProxyTexture(int maxTextureSize, int max3DTextureSize, int maxCubeMapTextureSize, int maxArrayTextureLayers) {
        this.maxTextureSize = maxTextureSize;
        this.max3DTextureSize = max3DTextureSize;
        this.maxCubeMapTextureSize = maxCubeMapTextureSize;
        this.maxArrayTextureLayers = maxArrayTextureLayers;
    }

    public void record(int target, int level, int internalFormat, int width, int height, int depth, boolean formatSupported) {
        final boolean layersInHeight = layersInHeight(target);
        final boolean layersInDepth = layersInDepth(target);
        final int dimLimit = dimensionLimit(target);
        final int w = levelZeroEquivalentSize(width, level);
        final int h = layersInHeight ? height : levelZeroEquivalentSize(height, level);
        final int d = layersInDepth ? depth : levelZeroEquivalentSize(depth, level);
        final int hLimit = layersInHeight ? maxArrayTextureLayers : dimLimit;
        final int dLimit = layersInDepth ? maxArrayTextureLayers : dimLimit;
        final boolean fits = w >= 1 && w <= dimLimit && h >= 1 && h <= hLimit && d >= 1 && d <= dLimit && formatSupported;
        Level key = new Level(target, level);
        if (fits) {
            images.put(key, new Image(width, height, depth, internalFormat));
        } else {
            images.remove(key);
        }
    }

    public int levelParameter(int target, int level, int pname) {
        Image image = images.get(new Level(target, level));
        if (image == null) return 0;
        return switch (pname) {
            case GL11.GL_TEXTURE_WIDTH -> image.width();
            case GL11.GL_TEXTURE_HEIGHT -> image.height();
            case GL12.GL_TEXTURE_DEPTH -> image.depth();
            case GL11.GL_TEXTURE_INTERNAL_FORMAT -> image.internalFormat();
            default -> 0;
        };
    }

    private int dimensionLimit(int target) {
        return switch (target) {
            case GL12.GL_PROXY_TEXTURE_3D -> max3DTextureSize;
            case GL13.GL_PROXY_TEXTURE_CUBE_MAP, GL40.GL_PROXY_TEXTURE_CUBE_MAP_ARRAY -> maxCubeMapTextureSize;
            default -> maxTextureSize;
        };
    }

    public static int mipLevelSize(int base, int level) {
        if (base <= 0 || level < 0) return 0;
        if (level >= Integer.SIZE - 1) return 1;
        return Math.max(1, base >> level);
    }

    public static int levelZeroEquivalentSize(int size, int level) {
        if (size <= 0 || level < 0 || level >= Integer.SIZE - 1) return 0;
        final long scaled = (long) size << level;
        return scaled > Integer.MAX_VALUE ? 0 : (int) scaled;
    }

    private static boolean layersInHeight(int target) {
        return target == GL30.GL_PROXY_TEXTURE_1D_ARRAY;
    }

    private static boolean layersInDepth(int target) {
        return target == GL30.GL_PROXY_TEXTURE_2D_ARRAY || target == GL32.GL_PROXY_TEXTURE_2D_MULTISAMPLE_ARRAY || target == GL40.GL_PROXY_TEXTURE_CUBE_MAP_ARRAY;
    }
}

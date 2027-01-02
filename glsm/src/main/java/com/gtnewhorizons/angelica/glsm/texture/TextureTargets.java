package com.gtnewhorizons.angelica.glsm.texture;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL40;

public final class TextureTargets {

    private TextureTargets() {}

    /** Resolves an image face to the target accepted by texture binding operations. */
    public static int bindingTarget(int target) {
        return target >= GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_X && target <= GL13.GL_TEXTURE_CUBE_MAP_NEGATIVE_Z
            ? GL13.GL_TEXTURE_CUBE_MAP : target;
    }

    /**
     * Reports whether {@code target} is a proxy texture target. Proxy targets only run the image
     * allocation through the driver to report whether it would be legal: they never create storage
     * and are not part of any texture binding, so a caller locating the affected texture must skip
     * them instead of querying a binding for them.
     */
    public static boolean isProxyTarget(int target) {
        return switch (target) {
            case GL11.GL_PROXY_TEXTURE_1D,
                 GL11.GL_PROXY_TEXTURE_2D,
                 GL12.GL_PROXY_TEXTURE_3D,
                 GL13.GL_PROXY_TEXTURE_CUBE_MAP,
                 GL30.GL_PROXY_TEXTURE_1D_ARRAY,
                 GL30.GL_PROXY_TEXTURE_2D_ARRAY,
                 GL31.GL_PROXY_TEXTURE_RECTANGLE,
                 GL32.GL_PROXY_TEXTURE_2D_MULTISAMPLE,
                 GL32.GL_PROXY_TEXTURE_2D_MULTISAMPLE_ARRAY,
                 GL40.GL_PROXY_TEXTURE_CUBE_MAP_ARRAY -> true;
            default -> false;
        };
    }

    public static final int TEXTURE_2D = 0;
    private static final int TEXTURE_1D = 1;
    private static final int TEXTURE_3D = 2;
    private static final int TEXTURE_CUBE_MAP = 3;
    private static final int TEXTURE_1D_ARRAY = 4;
    private static final int TEXTURE_2D_ARRAY = 5;
    private static final int TEXTURE_RECTANGLE = 6;
    private static final int TEXTURE_BUFFER = 7;
    private static final int TEXTURE_2D_MULTISAMPLE = 8;
    private static final int TEXTURE_2D_MULTISAMPLE_ARRAY = 9;
    private static final int TEXTURE_CUBE_MAP_ARRAY = 10;
    public static final int TARGET_COUNT = 11;
    private static final int[] TARGETS = {
        GL11.GL_TEXTURE_2D,
        GL11.GL_TEXTURE_1D,
        GL12.GL_TEXTURE_3D,
        GL13.GL_TEXTURE_CUBE_MAP,
        GL30.GL_TEXTURE_1D_ARRAY,
        GL30.GL_TEXTURE_2D_ARRAY,
        GL31.GL_TEXTURE_RECTANGLE,
        GL31.GL_TEXTURE_BUFFER,
        GL32.GL_TEXTURE_2D_MULTISAMPLE,
        GL32.GL_TEXTURE_2D_MULTISAMPLE_ARRAY,
        GL40.GL_TEXTURE_CUBE_MAP_ARRAY
    };
    private static final int[] BINDING_QUERIES = {
        GL11.GL_TEXTURE_BINDING_2D,
        GL11.GL_TEXTURE_BINDING_1D,
        GL12.GL_TEXTURE_BINDING_3D,
        GL13.GL_TEXTURE_BINDING_CUBE_MAP,
        GL30.GL_TEXTURE_BINDING_1D_ARRAY,
        GL30.GL_TEXTURE_BINDING_2D_ARRAY,
        GL31.GL_TEXTURE_BINDING_RECTANGLE,
        GL31.GL_TEXTURE_BINDING_BUFFER,
        GL32.GL_TEXTURE_BINDING_2D_MULTISAMPLE,
        GL32.GL_TEXTURE_BINDING_2D_MULTISAMPLE_ARRAY,
        GL40.GL_TEXTURE_BINDING_CUBE_MAP_ARRAY
    };

    public static int index(int target) {
        return switch (target) {
            case GL11.GL_TEXTURE_2D -> TEXTURE_2D;
            case GL11.GL_TEXTURE_1D -> TEXTURE_1D;
            case GL12.GL_TEXTURE_3D -> TEXTURE_3D;
            case GL13.GL_TEXTURE_CUBE_MAP -> TEXTURE_CUBE_MAP;
            case GL30.GL_TEXTURE_1D_ARRAY -> TEXTURE_1D_ARRAY;
            case GL30.GL_TEXTURE_2D_ARRAY -> TEXTURE_2D_ARRAY;
            case GL31.GL_TEXTURE_RECTANGLE -> TEXTURE_RECTANGLE;
            case GL31.GL_TEXTURE_BUFFER -> TEXTURE_BUFFER;
            case GL32.GL_TEXTURE_2D_MULTISAMPLE -> TEXTURE_2D_MULTISAMPLE;
            case GL32.GL_TEXTURE_2D_MULTISAMPLE_ARRAY -> TEXTURE_2D_MULTISAMPLE_ARRAY;
            case GL40.GL_TEXTURE_CUBE_MAP_ARRAY -> TEXTURE_CUBE_MAP_ARRAY;
            default -> -1;
        };
    }

    public static int queryIndex(int pname) {
        return switch (pname) {
            case GL11.GL_TEXTURE_BINDING_2D -> TEXTURE_2D;
            case GL11.GL_TEXTURE_BINDING_1D -> TEXTURE_1D;
            case GL12.GL_TEXTURE_BINDING_3D -> TEXTURE_3D;
            case GL13.GL_TEXTURE_BINDING_CUBE_MAP -> TEXTURE_CUBE_MAP;
            case GL30.GL_TEXTURE_BINDING_1D_ARRAY -> TEXTURE_1D_ARRAY;
            case GL30.GL_TEXTURE_BINDING_2D_ARRAY -> TEXTURE_2D_ARRAY;
            case GL31.GL_TEXTURE_BINDING_RECTANGLE -> TEXTURE_RECTANGLE;
            case GL31.GL_TEXTURE_BINDING_BUFFER -> TEXTURE_BUFFER;
            case GL32.GL_TEXTURE_BINDING_2D_MULTISAMPLE -> TEXTURE_2D_MULTISAMPLE;
            case GL32.GL_TEXTURE_BINDING_2D_MULTISAMPLE_ARRAY -> TEXTURE_2D_MULTISAMPLE_ARRAY;
            case GL40.GL_TEXTURE_BINDING_CUBE_MAP_ARRAY -> TEXTURE_CUBE_MAP_ARRAY;
            default -> -1;
        };
    }

    public static int target(int slot) {
        return TARGETS[slot];
    }

    public static boolean savedByTextureBit(int slot) {
        return slot != TEXTURE_2D_MULTISAMPLE && slot != TEXTURE_2D_MULTISAMPLE_ARRAY;
    }

    public static int bindingQuery(int target) {
        final int slot = index(bindingTarget(target));
        return BINDING_QUERIES[slot >= 0 ? slot : TEXTURE_2D];
    }
    public static boolean isLayered(int target) {
        return switch (target) {
            case GL30.GL_TEXTURE_1D_ARRAY, GL30.GL_TEXTURE_2D_ARRAY, GL12.GL_TEXTURE_3D, GL13.GL_TEXTURE_CUBE_MAP, GL40.GL_TEXTURE_CUBE_MAP_ARRAY,
                 GL32.GL_TEXTURE_2D_MULTISAMPLE_ARRAY -> true;
            default -> false;
        };
    }

}

package com.gtnewhorizons.angelica.glsm.backend;

import com.gtnewhorizons.angelica.glsm.GLTypes;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL41;

/** Encodes the vertex storage format consumed by vertex_replay_fetch.glsl. */
public final class VertexFetchFormat {
    private VertexFetchFormat() {}

    public static int enabled(int componentType, int count, boolean normalized, boolean integer) {
        return 0x2000 | componentType << 4 | count << 8 | (normalized ? 0x800 : 0) | (integer ? 0x1000 : 0);
    }

    /** Byte distance between tightly packed elements of a legacy attribute pointer. */
    public static int elementBytes(int glType, int components) {
        return switch (glType) {
            case GL33.GL_INT_2_10_10_10_REV, GL12.GL_UNSIGNED_INT_2_10_10_10_REV,
                 GL30.GL_UNSIGNED_INT_10F_11F_11F_REV -> Integer.BYTES;
            default -> (components == GL12.GL_BGRA ? 4 : components)
                * (glType == GL41.GL_FIXED ? Integer.BYTES : GLTypes.sizeBytes(glType));
        };
    }

    public static int componentType(int glType) {
        return switch (glType) {
            case GL11.GL_FLOAT -> 0;
            case GL30.GL_HALF_FLOAT -> 1;
            case GL11.GL_BYTE -> 2;
            case GL11.GL_UNSIGNED_BYTE -> 3;
            case GL11.GL_SHORT -> 4;
            case GL11.GL_UNSIGNED_SHORT -> 5;
            case GL11.GL_INT -> 6;
            case GL11.GL_UNSIGNED_INT -> 7;
            case GL41.GL_FIXED -> 8;
            case GL33.GL_INT_2_10_10_10_REV -> 9;
            case GL12.GL_UNSIGNED_INT_2_10_10_10_REV -> 10;
            case GL30.GL_UNSIGNED_INT_10F_11F_11F_REV -> 11;
            default -> -1;
        };
    }
}

package com.gtnewhorizons.angelica.rendering.tesr;

/** Selects whole-part template input within the measured OpenGL submission range. */
final class MultiCubeInputPolicy {
    private MultiCubeInputPolicy() {}

    /** Keeps template draws within the measured fast range while removing repeated cube records. */
    static boolean useTemplate(int cubeCount, int templateStride, long cubeBytes, int meshes, int runs) {
        return cubeCount > 1 && templateStride < cubeBytes && (long) Math.max(1, meshes) * Math.max(1, runs) <= 16;
    }
}

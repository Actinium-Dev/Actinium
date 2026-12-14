package com.dhj.actinium.api.render.terrain;

import org.joml.Matrix4f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TerrainProjectionTest {
    @AfterEach
    void reset() {
        TerrainProjection.setOrthographic(null);
    }

    @Test
    void stationaryCameraInvalidatesOnlyOnProjectionChanges() {
        float[] matrix = new Matrix4f().ortho(-16, 16, -8, 8, 0.05f, 256).get(new float[16]);
        TerrainProjection.setOrthographic(matrix);
        TerrainProjection original = TerrainProjection.current();
        assertNotNull(original);
        TerrainProjection.setOrthographic(matrix.clone());
        assertSame(original, TerrainProjection.current());
        matrix[0] *= 2;
        TerrainProjection.setOrthographic(matrix);
        TerrainProjection zoomed = TerrainProjection.current();
        assertNotSame(original, zoomed);
        matrix[11] = -0.5f;
        TerrainProjection.setOrthographic(matrix);
        assertNotSame(zoomed, TerrainProjection.current());
        TerrainProjection.setOrthographic(null);
        assertNull(TerrainProjection.current());
    }

    @Test
    void invalidMatrixLeavesCameraUntouched() {
        TerrainProjection.setOrthographic(new float[16]);
        TerrainProjection camera = TerrainProjection.current();
        assertThrows(IllegalArgumentException.class, () -> TerrainProjection.setOrthographic(new float[15]));
        assertSame(camera, TerrainProjection.current());
    }
}

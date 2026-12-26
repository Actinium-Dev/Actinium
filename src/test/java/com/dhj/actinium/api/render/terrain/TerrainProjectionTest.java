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
    void nestedFailureRestoresTheExactOuterProjection() {
        TerrainProjection.setOrthographic(new Matrix4f().ortho(-8, 8, -8, 8, 0.1f, 256).get(new float[16]));
        var original = TerrainProjection.current();
        assertThrows(IllegalStateException.class, () -> {
            try (var outer = TerrainProjection.save()) {
                TerrainProjection.setOrthographic(null);
                try (var inner = TerrainProjection.save()) {
                    TerrainProjection.setOrthographic(new Matrix4f().get(new float[16]));
                }
                assertNull(TerrainProjection.current());
                throw new IllegalStateException("interrupted draw");
            }
        });
        assertSame(original, TerrainProjection.current());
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

    @Test
    void lowCameraIncludesGroundWithoutCrossingTheTransitionApex() {
        for (double growth : new double[]{0, 0.3, 0.7}) {
            double near = TerrainProjection.groundNearPlane(0.05, 8, growth, 0.15, 1.62, 192);
            assertTrue(near < 0);
            assertTrue(8 + growth * near > 0);
            assertTrue(1.62 - 8 - near * (growth + 0.15) > 0);
        }
        assertEquals(-64, TerrainProjection.groundNearPlane(0.05, 16, 0, 0.001, 1.62, 64));
        assertEquals(0.05, TerrainProjection.groundNearPlane(0.05, 8, 0, 0.15, 20, 192));
        assertEquals(0.05, TerrainProjection.groundNearPlane(0.05, 8, 0, 0, 1.62, 192));
    }
}

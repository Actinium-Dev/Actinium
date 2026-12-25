package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.upscaling.ProjectionJitter;
import com.dhj.actinium.api.render.world.CameraMatrices;
import com.dhj.actinium.api.render.world.RenderSize;
import org.joml.Matrix4d;
import org.joml.Matrix4f;
import org.joml.Vector4d;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CameraReprojectionTest {
    private static final RenderSize INPUT = new RenderSize(1920, 1080);

    @Test
    void reprojectsASingleWorldPointAcrossCameraPoseFovAndJitterChangesAtLargeCoordinates() {
        var current = frame(new CameraMatrices.Position(29_000_000.25, 70.0, -17_500_000.75),
                new Matrix4f().rotateY(0.2f).translate(-0.15f, -1.6f, -2.0f), 76, new ProjectionJitter(0.25f, -0.5f));
        var previous = frame(new CameraMatrices.Position(29_000_000.0, 70.5, -17_500_000.5),
                new Matrix4f().rotateX(-0.1f).translate(0.05f, -1.65f, -2.3f), 70, new ProjectionJitter(-0.5f, 0.125f));
        var point = new Vector4d(29_000_003.5, 68.2, -17_500_028.0, 1.0);
        var transforms = new CameraReprojection();
        transforms.update(current, previous);

        Vector4d raster = project(point, current, current.actualProjection());
        assertScreenPosition(project(point, current, current.stableProjection()), raster.mul(transforms.current(), new Vector4d()));
        assertScreenPosition(project(point, previous, previous.stableProjection()), raster.mul(transforms.previous(), new Vector4d()));
    }

    @Test
    void aSingularViewCannotSupplyMotion() {
        var origin = new CameraMatrices.Position(0, 0, 0);
        var current = frame(origin, new Matrix4f().zero(), 90, ProjectionJitter.ZERO);
        var previous = frame(origin, new Matrix4f(), 90, ProjectionJitter.ZERO);
        var transforms = new CameraReprojection();
        assertThrows(IllegalArgumentException.class, () -> transforms.update(current, previous));
    }

    private static CameraMatrices.Frame frame(CameraMatrices.Position origin, Matrix4f modelView,
                                               float fov, ProjectionJitter offset) {
        Matrix4f stable = new Matrix4f().perspective((float) Math.toRadians(fov),
                (float) INPUT.width() / INPUT.height(), 0.05f, 256);
        Matrix4f actual = new Matrix4f().translation(2 * offset.x() / INPUT.width(),
                2 * offset.y() / INPUT.height(), 0).mul(stable);
        var inverse = new Matrix4f(modelView).invert();
        var camera = new CameraMatrices.Position(origin.x() + inverse.m30(), origin.y() + inverse.m31(),
                origin.z() + inverse.m32());
        return new CameraMatrices.Frame(stable.get(new float[16]), actual.get(new float[16]),
                modelView.get(new float[16]), camera, origin, 0.05f, 256);
    }

    private static Vector4d project(Vector4d point, CameraMatrices.Frame frame, float[] projection) {
        var origin = frame.renderOrigin();
        return new Vector4d(point).sub(origin.x(), origin.y(), origin.z(), 0)
                .mul(new Matrix4d().set(frame.modelView())).mul(new Matrix4d().set(projection));
    }

    private static void assertScreenPosition(Vector4d expected, Vector4d actual) {
        assertEquals(expected.x / expected.w, actual.x / actual.w, 1e-10);
        assertEquals(expected.y / expected.w, actual.y / actual.w, 1e-10);
    }
}

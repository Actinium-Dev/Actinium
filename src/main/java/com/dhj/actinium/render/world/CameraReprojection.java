package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.world.CameraMatrices;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;

/** Maps a rasterized clip position to the two unjittered frames without dividing by view-space depth. */
final class CameraReprojection {
    private final Matrix4d inverseProjection = new Matrix4d();
    private final Matrix4d inverseView = new Matrix4d();
    private final Matrix4d relativeView = new Matrix4d();
    private final Matrix4d current = new Matrix4d();
    private final Matrix4d previous = new Matrix4d();
    private final Matrix4d sky = new Matrix4d();

    void update(CameraMatrices.Frame now, CameraMatrices.Frame last) {
        CameraMatrices.Position origin = now.renderOrigin();
        CameraMatrices.Position oldOrigin = last.renderOrigin();
        inverseProjection.set(now.actualProjection()).invert();
        inverseView.set(now.modelView()).invert();
        // Subtract in double precision before converting the transforms to GPU uniforms.
        relativeView.set(last.modelView())
                .translate(origin.x() - oldOrigin.x(), origin.y() - oldOrigin.y(), origin.z() - oldOrigin.z())
                .mul(inverseView);
        current.set(now.stableProjection()).mul(inverseProjection);
        previous.set(last.stableProjection());
        sky.set(previous);
        previous.mul(relativeView).mul(inverseProjection);
        sky.mul(relativeView.setTranslation(0, 0, 0)).mul(inverseProjection);
        if (!current.isFinite() || !previous.isFinite() || !sky.isFinite()) {
            throw new IllegalArgumentException("Invalid camera transforms for motion reconstruction");
        }
    }

    Matrix4dc current() {
        return current;
    }

    Matrix4dc previous() {
        return previous;
    }

    Matrix4dc sky() {
        return sky;
    }
}

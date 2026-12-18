package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.upscaling.ProjectionJitter;
import com.dhj.actinium.api.render.world.RenderSize;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

import java.nio.FloatBuffer;

/** A stable projection and the exact matrix installed for rasterization. */
record TemporalProjection(Matrix4f stable, Matrix4f actual) {
    static TemporalProjection create(Matrix4f stable, ProjectionJitter jitter, RenderSize input) {
        if (jitter.x() == 0.0f && jitter.y() == 0.0f) {
            return new TemporalProjection(stable, stable);
        }
        float x = (float) (2.0 * jitter.x() / input.width());
        float y = (float) (2.0 * jitter.y() / input.height());
        return new TemporalProjection(stable, new Matrix4f().translation(x, y, 0).mul(stable));
    }

    boolean shifted() {
        return actual != stable && !actual.equals(stable, 0.0f);
    }

    boolean matches(Matrix4fc projection) {
        return actual.equals(projection, 0.0f);
    }

    void withStableProjection(Runnable draw) {
        if (!shifted() || !matches(read(GL11.GL_PROJECTION_MATRIX))) {
            draw.run();
            return;
        }
        load(stable);
        try {
            draw.run();
        } finally {
            load(actual);
        }
    }

    static Matrix4f read(int matrix) {
        GLSMQueries.glGetFloat(matrix, MatrixBuffer.INSTANCE);
        return new Matrix4f().set(MatrixBuffer.INSTANCE);
    }

    static void load(Matrix4fc projection) {
        load(GL11.GL_PROJECTION, projection);
    }

    static void load(int matrixMode, Matrix4fc matrix) {
        int mode = GLSMMatrices.getMatrixMode().getMode();
        GLSMMatrices.glMatrixMode(matrixMode);
        try {
            GLSMMatrices.glLoadMatrix(matrix.get(0, MatrixBuffer.INSTANCE));
        } finally {
            GLSMMatrices.glMatrixMode(mode);
        }
    }

    private static final class MatrixBuffer {
        private static final FloatBuffer INSTANCE = BufferUtils.createFloatBuffer(16);
    }
}

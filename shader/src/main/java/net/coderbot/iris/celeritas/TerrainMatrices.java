package net.coderbot.iris.celeritas;

import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import dhj.embeddedt.embeddium.impl.gl.shader.uniform.GlUniformMatrix3f;
import dhj.embeddedt.embeddium.impl.gl.shader.uniform.GlUniformMatrix4f;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

/** Terrain draws and their compute replays must transform the same camera-relative vertices. */
public final class TerrainMatrices {
    private final GlUniformMatrix4f modelView;
    private final GlUniformMatrix4f modelViewInverse;
    private final GlUniformMatrix4f projection;
    private final GlUniformMatrix4f projectionInverse;
    private final GlUniformMatrix3f normal;
    private final Matrix4f inverse = new Matrix4f();
    private final Matrix3f normalMatrix = new Matrix3f();

    public TerrainMatrices(int program) {
        modelView = matrix(program, "iris_ModelViewMatrix");
        modelViewInverse = matrix(program, "iris_ModelViewMatrixInverse");
        projection = matrix(program, "iris_ProjectionMatrix");
        projectionInverse = matrix(program, "iris_ProjectionMatrixInverse");
        int location = GLSMPrograms.glGetUniformLocation(program, "iris_NormalMatrix");
        normal = location >= 0 ? new GlUniformMatrix3f(location) : null;
    }

    private static @Nullable GlUniformMatrix4f matrix(int program, String name) {
        int location = GLSMPrograms.glGetUniformLocation(program, name);
        return location >= 0 ? new GlUniformMatrix4f(location) : null;
    }

    public void setProjection(Matrix4fc matrix) {
        if (projection != null) projection.set(matrix);
        if (projectionInverse != null) projectionInverse.set(inverse.set(matrix).invert());
    }

    public void setModelView(Matrix4fc matrix) {
        if (modelView != null) modelView.set(matrix);
        if (modelViewInverse != null) modelViewInverse.set(inverse.set(matrix).invert());
        if (normal != null) normal.set(normalMatrix.set(matrix).invert().transpose());
    }
}

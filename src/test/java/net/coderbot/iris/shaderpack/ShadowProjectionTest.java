package net.coderbot.iris.shaderpack;

import it.unimi.dsi.fastutil.ints.IntSets;
import kroppeb.stareval.function.FunctionReturn;
import net.coderbot.iris.gl.MatrixStack;
import net.coderbot.iris.shadow.ShadowMatrices;
import net.coderbot.iris.uniforms.MatrixUniforms;
import net.coderbot.iris.uniforms.custom.CustomUniformFixedInputUniformsHolder;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShadowProjectionTest {
    private static final float EPSILON = 0.00001f;

    @Test
    void perspectiveUniformsMatchTheShadowPassAndRecoverViewSpace() {
        PackDirectives pack = parse("""
            const float shadowMapFov = 75.0;
            const float shadowIntervalSize = 0.0;
            const float shadowNearPlane = -1.0;
            const float shadowFarPlane = -1.0;
            """);
        Matrix4f drawing = ShadowMatrices.createProjection(pack.getShadowDirectives(), () -> 128);
        var inputs = uniforms(pack);
        Matrix4fc projection = read(inputs, "shadowProjection");
        Matrix4fc inverse = read(inputs, "shadowProjectionInverse");
        Vector3f point = new Vector3f(0.25f, 0.5f, -3.0f);
        Vector3f clip = drawing.transformProject(new Vector3f(point));
        Vector3f distant = drawing.transformProject(new Vector3f(point).mul(1, 1, 4));
        assertTrue(distant.x < clip.x);
        assertTrue(clip.equals(projection.transformProject(new Vector3f(point)), EPSILON));
        assertTrue(point.equals(inverse.transformProject(clip), EPSILON));
        var worldToClip = worldToClip(pack.getShadowDirectives(), projection);
        assertTrue(worldToClip.testPoint(0, 48, 0));
        assertTrue(worldToClip.testPoint(0, -48, 0));
    }

    @Test
    void defaultProjectionKeepsCastersOnBothSidesOfThePlayerInView() {
        PackDirectives pack = parse("const float shadowIntervalSize = 0.0;");
        var shadow = pack.getShadowDirectives();
        Matrix4fc projection = read(uniforms(pack), "shadowProjection");
        Matrix4f worldToClip = worldToClip(shadow, projection);
        // Eclipse builds its own night camera with a fixed light-space offset.
        assertEquals(projection.transformProject(new Vector3f(0, 0, -100)).z,
            worldToClip.transformProject(new Vector3f()).z, EPSILON);
        Vector3f above = worldToClip.transformProject(new Vector3f(0, 48, 0));
        Vector3f below = worldToClip.transformProject(new Vector3f(0, -48, 0));
        assertTrue(above.z > -1 && above.z < below.z && below.z < 1);
        assertEquals(1.0f, worldToClip.transformProject(new Vector3f(shadow.getDistance(), 0, 0)).x, EPSILON);
        assertEquals(above.x, below.x, EPSILON);
        assertEquals(above.y, below.y, EPSILON);
    }

    @Test
    void explicitPlanesKeepNearbyCastersOnBothSidesOfTheCameraAfterCopyingDirectives() {
        var pack = new PackDirectives(IntSets.EMPTY_SET, parse("""
            const float shadowIntervalSize = 0.0;
            const float shadowNearPlane = -64.0;
            const float shadowFarPlane = 64.0;
            """));
        var transform = worldToClip(pack.getShadowDirectives(), read(uniforms(pack), "shadowProjection"));
        assertEquals(0.0f, transform.transformProject(new Vector3f()).z, EPSILON);
        assertEquals(-0.5f, transform.transformProject(new Vector3f(0, 32, 0)).z, EPSILON);
        assertEquals(0.5f, transform.transformProject(new Vector3f(0, -32, 0)).z, EPSILON);
    }

    @Test
    void aSingleDeclaredPlaneUsesTheCameraRelativeDefaultOnTheOtherSide() {
        var near = parse("const float shadowNearPlane = -32.0;");
        var far = parse("const float shadowFarPlane = 48.0;");
        assertClipPlanes(read(uniforms(near), "shadowProjection"), -32, 156);
        assertClipPlanes(read(uniforms(far), "shadowProjection"), -100.05f, 48);
    }

    @Test
    void explicitNegativeClipPlanesRetainTheirSignedDistances() {
        PackDirectives pack = parse("""
            const float shadowNearPlane = -64.0;
            const float shadowFarPlane = -2.0;
            """);
        assertClipPlanes(read(uniforms(pack), "shadowProjection"), -64, -2);
    }

    @Test
    void dynamicClipPlanesTrackTheRenderDistanceInBlocksIndependently() {
        var near = parse("""
            const float shadowNearPlane = -1.0;
            const float shadowFarPlane = 80.0;
            """).getShadowDirectives();
        var far = parse("""
            const float shadowNearPlane = -48.0;
            const float shadowFarPlane = -1.0;
            """).getShadowDirectives();
        var both = parse("""
            const float shadowIntervalSize = 0.0;
            const float shadowNearPlane = -1.0;
            const float shadowFarPlane = -1.0;
            """).getShadowDirectives();
        for (int distance : new int[] {64, 1024}) {
            assertClipPlanes(ShadowMatrices.createProjection(near, () -> distance), -distance, 80);
            assertClipPlanes(ShadowMatrices.createProjection(far, () -> distance), -48, distance);
            var transform = worldToClip(both, ShadowMatrices.createProjection(both, () -> distance));
            assertEquals(-1.0f, transform.transformProject(new Vector3f(0, distance, 0)).z, EPSILON);
            assertEquals(1.0f, transform.transformProject(new Vector3f(0, -distance, 0)).z, EPSILON);
        }
    }

    private static Matrix4f worldToClip(PackShadowDirectives shadow, Matrix4fc projection) {
        var model = new MatrixStack();
        ShadowMatrices.createModelViewMatrix(model, 0.25f, shadow, 0, 0, 0, 0);
        return projection.mul(model.peek().getModel(), new Matrix4f());
    }

    private static void assertClipPlanes(Matrix4fc projection, float near, float far) {
        assertEquals(-1.0f, projection.transformProject(new Vector3f(0, 0, -near)).z, EPSILON);
        assertEquals(1.0f, projection.transformProject(new Vector3f(0, 0, -far)).z, EPSILON);
    }

    private static PackDirectives parse(String source) {
        var pack = new PackDirectives(IntSets.EMPTY_SET, ShaderProperties.empty());
        var holder = new DispatchingDirectiveHolder();
        pack.acceptDirectivesFrom(holder);
        ConstDirectiveParser.findDirectives(source).forEach(holder::processDirective);
        return pack;
    }

    private static CustomUniformFixedInputUniformsHolder uniforms(PackDirectives pack) {
        var builder = new CustomUniformFixedInputUniformsHolder.Builder();
        MatrixUniforms.addMatrixUniforms(builder, pack);
        return builder.build();
    }

    private static Matrix4fc read(CustomUniformFixedInputUniformsHolder inputs, String name) {
        var uniform = inputs.getUniform(name);
        uniform.update();
        var result = new FunctionReturn();
        uniform.writeTo(result);
        return (Matrix4fc) result.objectReturn;
    }
}

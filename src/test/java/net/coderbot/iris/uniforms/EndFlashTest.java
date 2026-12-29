package net.coderbot.iris.uniforms;

import net.coderbot.iris.gl.MatrixStack;
import net.coderbot.iris.shaderpack.ConstDirectiveParser;
import net.coderbot.iris.shaderpack.DispatchingDirectiveHolder;
import net.coderbot.iris.shaderpack.PackShadowDirectives;
import net.coderbot.iris.shaderpack.ShaderProperties;
import net.coderbot.iris.shadow.ShadowMatrices;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EndFlashTest {
    @Test
    void interpolatesTheFlashAndClearsBothSamplesOnLeavingTheEnd() {
        EndFlash flash = new EndFlash();
        int start = 1200;
        while (start < 1800 && flash.intensity() == 0.0f) {
            flash.update(true, start++, 1.0f, false);
        }
        float rise = flash.intensity();
        assertTrue(rise > 0.0f);
        flash.update(true, start - 1, 0.5f, false);
        assertEquals(rise * 0.5f, flash.intensity(), 0.00001f);
        assertEquals(rise, flash.previousIntensity());
        assertFalse(flash.castsShadows());
        flash.update(false, start, 1.0f, true);
        assertEquals(0.0f, flash.intensity());
        assertEquals(0.0f, flash.previousIntensity());
        assertEquals(new Vector4f(0.0f), flash.position(new Matrix4f(), new Vector4f()));
        assertFalse(flash.castsShadows());
    }

    @Test
    void reconstructsTheSameLightAfterATimeJumpAndAlignsTheShadowCamera() {
        EndFlash flash = WorldTimeUniforms.getEndFlash();
        try {
            flash.update(true, 1600, 0.5f, true);
            Vector4f light = flash.position(new Matrix4f(), new Vector4f());
            assertTrue(light.y > 0.0f);
            assertEquals(100.0f, light.length(), 0.0001f);
            var model = new MatrixStack();
            var settings = new PackShadowDirectives(ShaderProperties.empty());
            var directives = new DispatchingDirectiveHolder();
            settings.acceptDirectives(directives);
            ConstDirectiveParser.findDirectives("""
                const float shadowNearPlane = -1.0;
                const float shadowFarPlane = -1.0;
                """).forEach(directives::processDirective);
            ShadowMatrices.createModelViewMatrix(model, 0.1f, settings, 25.0f, 9, 5, 3);
            var clip = ShadowMatrices.createProjection(settings, () -> 64).mul(model.peek().getModel());
            assertEquals(0, clip.transformProject(new Vector3f()).z, 0.0001f);
            var projected = model.peek().getModel().transform(new Vector4f(light));
            assertEquals(0.0f, projected.x, 0.0001f);
            assertEquals(0.0f, projected.y, 0.0001f);
            assertEquals(100.0f, projected.z, 0.0001f);
            flash.update(true, 7800, 1.0f, true);
            assertNotEquals(light, flash.position(new Matrix4f(), new Vector4f()));
            flash.update(true, 1600, 0.5f, true);
            assertEquals(light, flash.position(new Matrix4f(), new Vector4f()));
        } finally {
            flash.update(false, 0, 0.0f, false);
        }
    }
}

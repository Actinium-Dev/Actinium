package net.coderbot.iris.celeritas;

import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import net.coderbot.iris.gl.blending.AlphaTest;
import net.coderbot.iris.gl.blending.AlphaTestFunction;
import net.coderbot.iris.gl.blending.AlphaTestOverride;
import net.coderbot.iris.gl.program.ProgramBuilder;
import net.coderbot.iris.gl.shader.ProgramCreator;
import net.coderbot.iris.pipeline.transform.PatchShaderType;
import net.coderbot.iris.pipeline.transform.TransformPatcher;
import net.coderbot.iris.pipeline.transform.TransformTestSupport;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TerrainAlphaDiscardGLTest extends GLStateManagerIntegrationFixture {
    private static final String VERTEX = """
        #version 130
        void main() {
            vec2 corner = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
            gl_Position = vec4(corner * 2.0 - 1.0, 0.0, 1.0);
        }
        """;
    private static final String FRAGMENT = """
        #version 130
        uniform float opacity;
        void main() {
            gl_FragData[0] = vec4(1.0, 0.0, 0.0, opacity);
            if (gl_FragData[0].a == 0.25) discard;
        }
        """;
    private static int previousGlslVersion;

    @BeforeAll
    static void initializeShaders() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        previousGlslVersion = TransformTestSupport.pinGlslVersion(330);
    }

    @AfterAll
    static void restoreShaders() {
        TransformTestSupport.restoreGlslVersion(previousGlslVersion);
    }

    @ParameterizedTest
    @EnumSource(IrisTerrainPass.class)
    void fixedDisabledPassKeepsPackDiscardAndLeavesOtherUsesOfTheSourceIntact(IrisTerrainPass pass) {
        var stages = TransformPatcher.patchCeleritasTerrain(VERTEX, null, FRAGMENT, !pass.isShadow());
        String vertex = stages.get(PatchShaderType.VERTEX);
        String fragment = stages.get(PatchShaderType.FRAGMENT);
        String source = pass.getName();
        for (var disabled : new AlphaTestOverride[]{AlphaTestOverride.OFF, new AlphaTestOverride(AlphaTest.ALWAYS)}) {
            String specialized = SolidPassAlphaDiscardTransformer.forPass(pass, source, disabled, fragment);
            try (var draw = new Draw(vertex, specialized)) {
                draw.assertRed(0.5f, 0.125f, 255);
                draw.assertRed(0.5f, 0.25f, 0);
            }
        }
        var cutout = pass.isShadow() ? IrisTerrainPass.SHADOW_CUTOUT : IrisTerrainPass.GBUFFER_CUTOUT;
        var enabled = new AlphaTestOverride(new AlphaTest(AlphaTestFunction.GREATER, 0.5f));
        try (var draw = new Draw(vertex, SolidPassAlphaDiscardTransformer.forPass(cutout, source, enabled, fragment))) {
            draw.assertRed(enabled.getReference(), 0.125f, 0);
            draw.assertRed(enabled.getReference(), 0.75f, 255);
        }
    }

    @Test
    void entityDrawsSwitchAlphaStateWithoutRelinkingOrDiscardingNegativeMaterialData() {
        var stages = TransformPatcher.patchAttributes(VERTEX, null, FRAGMENT, TransformTestSupport.TEX_LM);
        try (var draw = new Draw(stages.get(PatchShaderType.VERTEX), stages.get(PatchShaderType.FRAGMENT))) {
            draw.assertRed(0.5f, 0.125f, 0);
            draw.assertRed(AlphaTestOverride.OFF.getReference(), -2.0f, 255);
            draw.assertRed(AlphaTestOverride.OFF.getReference(), 0.25f, 0);
            draw.assertRed(0.5f, 0.125f, 0);
        }
    }

    private static final class Draw implements AutoCloseable {
        private final int program;
        private final int vao;
        private final int opacity;
        private final int reference;

        private Draw(String vertex, String fragment) {
            program = ProgramBuilder.compileGraphics("alpha", null, vertex, null, null, null, fragment,
                GLSMPrograms::glShaderSource, ProgramCreator::bindDefaultAttributes);
            vao = GL30.glGenVertexArrays();
            GL30.glBindVertexArray(vao);
            GL20.glUseProgram(program);
            opacity = GL20.glGetUniformLocation(program, "opacity");
            reference = GL20.glGetUniformLocation(program, "iris_currentAlphaTest");
            GL11.glViewport(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT);
            GL11.glClearColor(0, 0, 0, 1);
        }

        void assertRed(float threshold, float alpha, int expected) {
            GL20.glUniform1f(reference, threshold);
            GL20.glUniform1f(opacity, alpha);
            GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
            var pixel = BufferUtils.createByteBuffer(4);
            GL11.glReadPixels(WINDOW_WIDTH / 2, WINDOW_HEIGHT / 2, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            assertEquals(expected, Byte.toUnsignedInt(pixel.get(0)));
        }

        @Override
        public void close() {
            GL20.glUseProgram(0);
            GL30.glBindVertexArray(0);
            GL30.glDeleteVertexArrays(vao);
            GLSMPrograms.glDeleteProgram(program);
        }
    }
}

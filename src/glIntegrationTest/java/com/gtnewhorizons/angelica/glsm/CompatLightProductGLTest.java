package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;

import java.nio.FloatBuffer;
import java.util.function.IntConsumer;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CompatLightProductGLTest extends GLStateManagerIntegrationFixture {
    @BeforeAll
    static void createGlContext() {
        GLStateManagerIntegrationFixture.createGlContext(true);
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        GL11.glViewport(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT);
    }

    @ParameterizedTest
    @ValueSource(strings = {"gl_FrontLightProduct[2].diffuse", "gl_FrontLightModelProduct.sceneColor"})
    void tracksCurrentColorWithoutRebindingTheProgram(String value) {
        withShader(value, program -> {
            GLSMLighting.glLight(GL11.GL_LIGHT2, GL11.GL_DIFFUSE, rgb(0.2f, 0.4f, 1));
            GLSMLighting.glLightModel(GL11.GL_LIGHT_MODEL_AMBIENT, rgb(0.2f, 0.4f, 1));
            GLSMLighting.glMaterial(GL11.GL_FRONT, GL11.GL_AMBIENT_AND_DIFFUSE, rgb(1, 1, 1));
            assertDrawn(51, 102, 255);

            GLSMCurrentAttribs.glColor4f(1, 0, 0, 1);
            GLSMLighting.enableColorMaterial();
            assertDrawn(51, 0, 0);

            GLSMCurrentAttribs.glColor4f(0, 1, 0, 1);
            assertDrawn(0, 102, 0);

            GLSMCurrentAttribs.glColor4f(0, 0, 1, 1);
            GLSMLighting.disableColorMaterial();
            GLSMCurrentAttribs.glColor4f(1, 1, 1, 1);
            assertDrawn(0, 0, 255);
        });
    }

    @Test
    void switchingTrackedMaterialPreservesThePreviousColorBeforeDrawing() {
        withShader("gl_FrontLightProduct[2].diffuse + gl_FrontLightProduct[2].specular", program -> {
            GLSMLighting.glLight(GL11.GL_LIGHT2, GL11.GL_DIFFUSE, rgb(0.2f, 0, 0));
            GLSMLighting.glLight(GL11.GL_LIGHT2, GL11.GL_SPECULAR, rgb(0, 0.4f, 0));
            GLSMLighting.glColorMaterial(GL11.GL_FRONT, GL11.GL_DIFFUSE);
            GLSMCurrentAttribs.glColor4f(0, 0, 0, 1);
            GLSMLighting.enableColorMaterial();
            GLSMCurrentAttribs.glColor4f(1, 0, 0, 1);
            GLSMLighting.glColorMaterial(GL11.GL_FRONT, GL11.GL_SPECULAR);
            GLSMCurrentAttribs.glColor4f(0, 1, 0, 1);
            assertDrawn(51, 102, 0);
        });
    }

    @Test
    void evaluatesProductsAtTheSelectedLightIndex() {
        withShader("gl_FrontLightProduct[index].ambient + gl_FrontLightProduct[index].specular", program -> {
            GLSMLighting.glMaterial(GL11.GL_FRONT, GL11.GL_AMBIENT, rgb(0.5f, 0.25f, 0));
            GLSMLighting.glMaterial(GL11.GL_FRONT, GL11.GL_SPECULAR, rgb(0, 0, 0.8f));
            GLSMLighting.glLight(GL11.GL_LIGHT2, GL11.GL_AMBIENT, rgb(0.4f, 0, 1));
            GLSMLighting.glLight(GL11.GL_LIGHT7, GL11.GL_AMBIENT, rgb(0, 0.8f, 1));
            GLSMLighting.glLight(GL11.GL_LIGHT7, GL11.GL_SPECULAR, rgb(1, 1, 0.5f));
            int index = GLSMPrograms.glGetUniformLocation(program, "index");
            GLSMPrograms.glUniform1i(index, 2);
            assertDrawn(51, 0, 0);
            GLSMPrograms.glUniform1i(index, 7);
            assertDrawn(0, 51, 102);
        });
    }

    @Test
    void readsTheLastLightWhenNoLowerLightIsUsed() {
        withShader("gl_LightSource[gl_MaxLights - 1].diffuse", program -> {
            GLSMLighting.glLight(GL11.GL_LIGHT7, GL11.GL_DIFFUSE, rgb(0.2f, 0.4f, 0.6f));
            assertDrawn(51, 102, 153);
        });
    }

    private static void withShader(String value, IntConsumer draw) {
        final boolean wasEnabled = ShaderManager.isEnabled();
        final int previousProgram = GLSMPrograms.getActiveProgram();
        final int vao = GLSMVertexInput.glGenVertexArrays();
        final int program = GLSMPrograms.glCreateProgram();
        final int vertex = GLSMPrograms.glCreateShader(GL20.GL_VERTEX_SHADER);
        final int fragment = GLSMPrograms.glCreateShader(GL20.GL_FRAGMENT_SHADER);
        GLSMAttribStack.glPushAttrib(GL11.GL_LIGHTING_BIT | GL11.GL_CURRENT_BIT);
        try {
            if (!wasEnabled) ShaderManager.enable();
            GLSMVertexInput.glBindVertexArray(vao);
            compile(vertex, """
                #version 330 core
                void main() {
                    vec2 positions[3] = vec2[3](vec2(-1,-1), vec2(3,-1), vec2(-1,3));
                    gl_Position = vec4(positions[gl_VertexID], 0, 1);
                }
                """);
            compile(fragment, """
                #version 120
                uniform int index;
                void main() { gl_FragColor = vec4((%s).rgb, 1.0); }
                """.formatted(value));
            GLSMPrograms.glAttachShader(program, vertex);
            GLSMPrograms.glAttachShader(program, fragment);
            GLSMPrograms.glLinkProgram(program);
            assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(program, GL20.GL_LINK_STATUS), GL20.glGetProgramInfoLog(program));
            GLSMPrograms.glUseProgram(program);
            draw.accept(program);
        } finally {
            if (!wasEnabled) ShaderManager.disable();
            GLSMPrograms.glUseProgram(previousProgram);
            GLSMVertexInput.glDeleteVertexArrays(vao);
            GLSMPrograms.glDeleteProgram(program);
            GLSMPrograms.glDeleteShader(vertex);
            GLSMPrograms.glDeleteShader(fragment);
            GLSMAttribStack.glPopAttrib();
        }
    }

    private static void compile(int shader, String source) {
        GLSMPrograms.glShaderSource(shader, source);
        GLSMPrograms.glCompileShader(shader);
        assertEquals(GL11.GL_TRUE, GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS), GL20.glGetShaderInfoLog(shader));
    }

    private static FloatBuffer rgb(float red, float green, float blue) {
        return BufferUtils.createFloatBuffer(4).put(red).put(green).put(blue).put(1).flip();
    }

    private static void assertDrawn(int red, int green, int blue) {
        GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        var pixel = BufferUtils.createByteBuffer(4);
        GL11.glReadPixels(WINDOW_WIDTH / 2, WINDOW_HEIGHT / 2, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        assertEquals(red, Byte.toUnsignedInt(pixel.get(0)), "red");
        assertEquals(green, Byte.toUnsignedInt(pixel.get(1)), "green");
        assertEquals(blue, Byte.toUnsignedInt(pixel.get(2)), "blue");
    }
}

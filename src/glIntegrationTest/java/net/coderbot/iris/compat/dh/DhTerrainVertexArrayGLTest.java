package net.coderbot.iris.compat.dh;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class DhTerrainVertexArrayGLTest extends GLStateManagerIntegrationFixture {
    private static final String VERTEX_SHADER = """
        #version 330 core
        layout(location = 0) in uvec4 position;
        layout(location = 1) in vec4 color;
        layout(location = 2) in uvec4 material;
        layout(location = 3) in uvec4 offsetData;
        layout(location = 4) in uvec4 uvNormal;

        out vec4 capturedPosition;
        out vec4 capturedColor;
        out vec4 capturedMaterial;
        out vec4 capturedOffsetData;
        out vec4 capturedUvNormal;

        void main() {
            gl_Position = vec4(0.0, 0.0, 0.0, 1.0);
            capturedPosition = vec4(position);
            capturedColor = color;
            capturedMaterial = vec4(material);
            capturedOffsetData = vec4(offsetData);
            capturedUvNormal = vec4(uvNormal);
        }
        """;

    private static final int[][] VERTICES = {
        {32001, 45002, 57003, 63004, 17, 45, 196, 241, 150, 5, 194, 206, 132, 15, 174, 95, 140, 55, 75, 235},
        {61005, 49006, 37007, 13008, 26, 66, 156, 226, 130, 9, 164, 200, 145, 33, 176, 90, 101, 57, 78, 239}
    };
    private static final int[] DRAW_ORDER = {1, 0};

    @BeforeAll
    static void initializeState() {
        assumeTrue(GL.getCapabilities().OpenGL33, "OpenGL 3.3 is required for the feedback shader");
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("DhTerrainVertexArrayGLTest");
        GLStateManager.bindDisplayContext(new Object(), context);
    }

    @ParameterizedTest(name = "offset data = {0}")
    @ValueSource(booleans = {false, true})
    void indexedDrawReadsBothTerrainVertices(boolean hasOffsetData) {
        final DhTerrainVertexArray vertexArray = new DhTerrainVertexArray(hasOffsetData);
        final int vertexBuffer = GLSMBuffers.glGenBuffers();
        final int indexBuffer = GLSMBuffers.glGenBuffers();
        final int output = GL15.glGenBuffers();
        final int program = GL20.glCreateProgram();
        try {
            linkFeedbackProgram(program);
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, vertexBuffer);
            GLSMBuffers.glBufferData(GL15.GL_ARRAY_BUFFER, packVertices(hasOffsetData), GL15.GL_STATIC_DRAW);
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);

            vertexArray.bind();
            GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, indexBuffer);
            GLSMBuffers.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, DRAW_ORDER, GL15.GL_STATIC_DRAW);
            vertexArray.bindVertexBuffer(vertexBuffer);
            assertEquals(indexBuffer, GL11.glGetInteger(GL15.GL_ELEMENT_ARRAY_BUFFER_BINDING));

            GL30.glVertexAttribI4ui(3, 0, 0, 0, 0);
            GL30.glVertexAttribI4ui(4, 0, 0, 0, 0);
            GL20.glUseProgram(program);
            final FloatBuffer actual = BufferUtils.createFloatBuffer(DRAW_ORDER.length * VERTICES[0].length);
            GL15.glBindBuffer(GL30.GL_TRANSFORM_FEEDBACK_BUFFER, output);
            GL15.glBufferData(GL30.GL_TRANSFORM_FEEDBACK_BUFFER, (long) actual.remaining() * Float.BYTES, GL15.GL_STREAM_READ);
            GL30.glBindBufferBase(GL30.GL_TRANSFORM_FEEDBACK_BUFFER, 0, output);
            GL11.glEnable(GL30.GL_RASTERIZER_DISCARD);
            GL30.glBeginTransformFeedback(GL11.GL_POINTS);
            GL11.glDrawElements(GL11.GL_POINTS, DRAW_ORDER.length, GL11.GL_UNSIGNED_INT, 0L);
            GL30.glEndTransformFeedback();
            GL15.glGetBufferSubData(GL30.GL_TRANSFORM_FEEDBACK_BUFFER, 0, actual);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());

            for (int vertexIndex : DRAW_ORDER) {
                final int[] vertex = VERTICES[vertexIndex];
                for (int component = 0; component < vertex.length; component++) {
                    float expected = vertex[component];
                    if (component >= 4 && component < 8) expected /= 255.0f;
                    if (!hasOffsetData && component >= 12) expected = 0.0f;
                    assertEquals(expected, actual.get(), 0.000001f, "vertex " + vertexIndex + ", component " + component);
                }
            }
        } finally {
            GL11.glDisable(GL30.GL_RASTERIZER_DISCARD);
            GL30.glBindBufferBase(GL30.GL_TRANSFORM_FEEDBACK_BUFFER, 0, 0);
            GL15.glDeleteBuffers(output);
            GL20.glUseProgram(0);
            GL20.glDeleteProgram(program);
            vertexArray.unbind();
            vertexArray.free();
            GLSMBuffers.glDeleteBuffers(indexBuffer);
            GLSMBuffers.glDeleteBuffers(vertexBuffer);
        }
    }

    private static ByteBuffer packVertices(boolean hasOffsetData) {
        // Keep both test vertices in bounds if a regression uses the 24-byte stride for legacy data.
        final ByteBuffer data = BufferUtils.createByteBuffer(VERTICES.length * 24);
        for (int[] vertex : VERTICES) {
            for (int component = 0; component < 4; component++) data.putShort((short) vertex[component]);
            for (int component = 4; component < (hasOffsetData ? vertex.length : 12); component++) {
                data.put((byte) vertex[component]);
            }
        }
        data.rewind();
        return data;
    }

    private static void linkFeedbackProgram(int program) {
        final int shader = GL20.glCreateShader(GL20.GL_VERTEX_SHADER);
        try {
            GL20.glShaderSource(shader, VERTEX_SHADER);
            GL20.glCompileShader(shader);
            assertEquals(GL11.GL_TRUE, GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS), GL20.glGetShaderInfoLog(shader));
            GL20.glAttachShader(program, shader);
            GL30.glTransformFeedbackVaryings(program,
                new CharSequence[] {"capturedPosition", "capturedColor", "capturedMaterial", "capturedOffsetData", "capturedUvNormal"},
                GL30.GL_INTERLEAVED_ATTRIBS);
            GL20.glLinkProgram(program);
            assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(program, GL20.GL_LINK_STATUS), GL20.glGetProgramInfoLog(program));
        } finally {
            GL20.glDeleteShader(shader);
        }
    }
}

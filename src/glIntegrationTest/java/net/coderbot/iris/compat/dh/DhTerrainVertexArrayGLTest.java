package net.coderbot.iris.compat.dh;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import net.coderbot.iris.pipeline.transform.PatchShaderType;
import net.coderbot.iris.uniforms.custom.CustomUniforms;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL40;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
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

    @Test
    void genericVertexArraySetupPreservesTheCallersLayout() {
        int previous = GLSMVertexInput.getBoundVAO();
        int caller = GLSMVertexInput.glGenVertexArrays();
        try {
            GLSMVertexInput.glBindVertexArray(caller);
            int generic = DhProgramResources.createVertexArray(1);
            try {
                assertEquals(caller, GLSMVertexInput.getBoundVAO());
                assertEquals(caller, GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING));
                assertEquals(GL11.GL_FALSE, GL20.glGetVertexAttribi(0, GL20.GL_VERTEX_ATTRIB_ARRAY_ENABLED));
                GLSMVertexInput.glBindVertexArray(generic);
                assertEquals(GL11.GL_TRUE, GL20.glGetVertexAttribi(0, GL20.GL_VERTEX_ATTRIB_ARRAY_ENABLED));
            } finally {
                GLSMVertexInput.glDeleteVertexArrays(generic);
            }
        } finally {
            GLSMVertexInput.glBindVertexArray(previous);
            GLSMVertexInput.glDeleteVertexArrays(caller);
        }
    }

    @Test
    void failedInitializationReleasesTheLinkedProgram() {
        var linked = new ArrayList<Integer>();
        var failure = new IllegalStateException("uniform setup failed");
        var uniforms = new CustomUniforms.Builder().build();
        var stages = Map.of(
            PatchShaderType.VERTEX, "#version 330 core\nin vec4 vPosition; void main() { gl_Position = vPosition; }",
            PatchShaderType.FRAGMENT, "#version 330 core\nout vec4 color; void main() { color = vec4(1.0); }");
        var thrown = assertThrows(IllegalStateException.class, () ->
            DhProgramResources.createProgram("dh_terrain", "dh_terrain_g", stages, uniforms,
                (program, builder) -> {
                    linked.add(program);
                    uniforms.assignTo(builder);
                    throw failure;
                }, "vPosition"));
        assertSame(failure, thrown);
        assertFalse(GL20.glIsProgram(linked.getFirst()));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void drawsLodAndGenericObjectsWithEvaluationOnlyPrograms(boolean instanced) {
        assumeTrue(GL.getCapabilities().OpenGL40);
        var stages = Map.of(
            PatchShaderType.VERTEX, """
                #version 400 core
                void main() {
                    const vec2 triangle[3] = vec2[3](vec2(-1,-1), vec2(3,-1), vec2(-1,3));
                    gl_Position = vec4(triangle[gl_VertexID], 0, 1);
                }
                """,
            PatchShaderType.TESS_EVAL, """
                #version 400 core
                layout(triangles, equal_spacing, ccw) in;
                void main() {
                    gl_Position = gl_in[0].gl_Position * gl_TessCoord.x
                                + gl_in[1].gl_Position * gl_TessCoord.y
                                + gl_in[2].gl_Position * gl_TessCoord.z;
                }
                """,
            PatchShaderType.FRAGMENT, """
                #version 400 core
                out vec4 color;
                void main() { color = vec4(0,1,0,1); }
                """);
        var uniforms = new CustomUniforms.Builder().build();
        String name = instanced ? "dh_generic" : "dh_terrain";
        int id = DhProgramResources.createProgram(name, name, stages, uniforms, (program, builder) -> {
            uniforms.assignTo(builder);
            return program;
        });
        int previousVao = GLSMVertexInput.getBoundVAO();
        int previousSize = GL11.glGetInteger(GL40.GL_PATCH_VERTICES);
        int vao = GLSMVertexInput.glGenVertexArrays();
        int ibo = GLSMBuffers.glGenBuffers();
        try {
            GLSMVertexInput.glBindVertexArray(vao);
            GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, ibo);
            var indices = BufferUtils.createIntBuffer(3).put(new int[]{0, 1, 2}).flip();
            GLSMBuffers.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, indices, GL15.GL_STATIC_DRAW);
            GLSMDraws.glPatchParameteri(GL40.GL_PATCH_VERTICES, 4);
            GLSMPrograms.glUseProgram(id);
            GL11.glViewport(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT);
            GL11.glClearColor(0, 0, 0, 1);
            GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
            if (instanced) {
                GLStateManager.glDrawElementsInstanced(GL11.GL_TRIANGLES, 3, GL11.GL_UNSIGNED_INT, 0L, 1);
            } else {
                GLStateManager.glDrawElements(GL11.GL_TRIANGLES, 3, GL11.GL_UNSIGNED_INT, 0L);
            }
            var pixel = BufferUtils.createByteBuffer(4);
            GL11.glReadPixels(WINDOW_WIDTH / 2, WINDOW_HEIGHT / 2, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            assertEquals(255, Byte.toUnsignedInt(pixel.get(1)));
            assertEquals(4, GL11.glGetInteger(GL40.GL_PATCH_VERTICES));
        } finally {
            GLSMPrograms.glUseProgram(0);
            GLSMPrograms.glDeleteProgram(id);
            GLSMDraws.glPatchParameteri(GL40.GL_PATCH_VERTICES, previousSize);
            GLSMVertexInput.glBindVertexArray(previousVao);
            GLSMVertexInput.glDeleteVertexArrays(vao);
            GLSMBuffers.glDeleteBuffers(ibo);
        }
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

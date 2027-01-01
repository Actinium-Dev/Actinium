package com.gtnewhorizons.angelica.sdlgpu;

import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL43;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NativeProgramLayoutTest extends MipSamplingFixture {
    private static final int CORE_GEOMETRY_VERTICES_OUT = 0x8916;
    private static final int CORE_GEOMETRY_INPUT_TYPE = 0x8917;
    private static final int CORE_GEOMETRY_OUTPUT_TYPE = 0x8918;

    @Test
    void geometryQueriesReadTheRequestedProgramAcrossTessellationAndAdjacencyLayouts() {
        int triangles = link(true, "triangles", "triangle_strip", 5);
        int points = link(false, "points", "line_strip", 3);
        int lines = link(false, "lines", "points", 1);
        int adjacentLines = link(false, "lines_adjacency", "triangle_strip", 4);
        int adjacentTriangles = link(false, "triangles_adjacency", "points", 2);
        assertGeometry(triangles, GL11.GL_TRIANGLES, GL11.GL_TRIANGLE_STRIP, 5);
        assertGeometry(points, GL11.GL_POINTS, GL11.GL_LINE_STRIP, 3);
        assertGeometry(lines, GL11.GL_LINES, GL11.GL_POINTS, 1);
        assertGeometry(adjacentLines, GL32.GL_LINES_ADJACENCY, GL11.GL_TRIANGLE_STRIP, 4);
        assertGeometry(adjacentTriangles, GL32.GL_TRIANGLES_ADJACENCY, GL11.GL_POINTS, 2);
        assertEquals(GL11.GL_TRIANGLES, backend.getProgrami(triangles, GL40.GL_TESS_GEN_MODE));
    }

    @Test
    void detachingGeometryChangesTheLayoutOnlyUponRelink() {
        int program = link(true, "triangles", "line_strip", 4);
        int[] shaders = new int[backend.getProgrami(program, GL20.GL_ATTACHED_SHADERS)];
        backend.getAttachedShaders(program, null, shaders);
        for (int shader : shaders) {
            if (backend.getShaderi(shader, GL20.GL_SHADER_TYPE) == GL32.GL_GEOMETRY_SHADER) {
                assertError(shader, GL32.GL_GEOMETRY_OUTPUT_TYPE, GL11.GL_INVALID_OPERATION);
                backend.detachShader(program, shader);
                assertError(shader, GL32.GL_GEOMETRY_OUTPUT_TYPE, GL11.GL_INVALID_VALUE);
            }
        }
        assertGeometry(program, GL11.GL_TRIANGLES, GL11.GL_LINE_STRIP, 4);
        backend.linkProgram(program);
        assertEquals(GL11.GL_TRUE, backend.getProgrami(program, GL20.GL_LINK_STATUS), () -> backend.getProgramInfoLog(program));
        assertError(program, GL32.GL_GEOMETRY_OUTPUT_TYPE, GL11.GL_INVALID_OPERATION);
        assertEquals(GL11.GL_TRIANGLES, backend.getProgrami(program, GL40.GL_TESS_GEN_MODE));
    }

    @Test
    void missingStagesPreserveTheOutputEvenWhenEvaluationUsesGeometryEmulation() {
        int tessellation = link(true, null, null, 0);
        int ordinary = link(false, null, null, 0);
        for (int key : new int[]{GL32.GL_GEOMETRY_INPUT_TYPE, GL32.GL_GEOMETRY_OUTPUT_TYPE,
            GL32.GL_GEOMETRY_VERTICES_OUT, GL40.GL_GEOMETRY_SHADER_INVOCATIONS,
            CORE_GEOMETRY_INPUT_TYPE, CORE_GEOMETRY_OUTPUT_TYPE, CORE_GEOMETRY_VERTICES_OUT}) {
            assertError(tessellation, key, GL11.GL_INVALID_OPERATION);
            assertError(ordinary, key, GL11.GL_INVALID_OPERATION);
        }
        assertError(tessellation, GL40.GL_TESS_CONTROL_OUTPUT_VERTICES, GL11.GL_INVALID_OPERATION);
        assertError(ordinary, GL40.GL_TESS_GEN_MODE, GL11.GL_INVALID_OPERATION);
    }

    @Test
    void shaderAndUnlinkedProgramNamesDifferFromUnknownNames() {
        int shader = backend.createShader(GL20.GL_VERTEX_SHADER);
        int unlinked = backend.createProgram();
        try {
            for (int key : new int[]{GL43.GL_COMPUTE_WORK_GROUP_SIZE, GL40.GL_TESS_GEN_MODE, GL40.GL_TESS_CONTROL_OUTPUT_VERTICES,
                GL32.GL_GEOMETRY_INPUT_TYPE, GL40.GL_GEOMETRY_SHADER_INVOCATIONS}) {
                assertError(shader, key, GL11.GL_INVALID_OPERATION);
                assertError(unlinked, key, GL11.GL_INVALID_OPERATION);
                assertError(0, key, GL11.GL_INVALID_VALUE);
            }
        } finally {
            backend.deleteProgram(unlinked);
            backend.deleteShader(shader);
        }
    }

    private void assertGeometry(int program, int input, int output, int maxVertices) {
        assertEquals(input, backend.getProgrami(program, CORE_GEOMETRY_INPUT_TYPE));
        assertEquals(output, backend.getProgrami(program, CORE_GEOMETRY_OUTPUT_TYPE));
        assertEquals(maxVertices, backend.getProgrami(program, CORE_GEOMETRY_VERTICES_OUT));
        assertEquals(input, backend.getProgrami(program, GL32.GL_GEOMETRY_INPUT_TYPE));
        assertEquals(output, backend.getProgrami(program, GL32.GL_GEOMETRY_OUTPUT_TYPE));
        assertEquals(maxVertices, backend.getProgrami(program, GL32.GL_GEOMETRY_VERTICES_OUT));
        var values = BufferUtils.createIntBuffer(2).position(1);
        backend.getProgramiv(program, GL40.GL_GEOMETRY_SHADER_INVOCATIONS, values);
        assertEquals(2, values.get(1));
        assertEquals(GL11.GL_NO_ERROR, backend.getError());
    }

    private void assertError(int object, int key, int expected) {
        var values = BufferUtils.createIntBuffer(4).put(17).put(31).put(47).put(59).position(1);
        backend.getProgramiv(object, key, values);
        assertEquals(expected, backend.getError());
        assertEquals(1, values.position());
        assertEquals(17, values.get(0));
        assertEquals(31, values.get(1));
        assertEquals(47, values.get(2));
        assertEquals(59, values.get(3));
    }

    private int link(boolean tessellate, String input, String output, int maxVertices) {
        int program = backend.createProgram();
        attach(program, GL20.GL_VERTEX_SHADER, """
            #version 430 core
            layout(location=0) in vec2 position;
            void main() { gl_Position = vec4(position, 0, 1); }
            """);
        if (tessellate) attach(program, GL40.GL_TESS_EVALUATION_SHADER, """
            #version 430 core
            layout(triangles) in;
            void main() { gl_Position = gl_in[0].gl_Position; }
            """);
        if (input != null) attach(program, GL32.GL_GEOMETRY_SHADER, """
            #version 430 core
            layout(%s, invocations=2) in;
            layout(%s, max_vertices=%d) out;
            void main() { gl_Position = gl_in[0].gl_Position; EmitVertex(); EndPrimitive(); }
            """.formatted(input, output, maxVertices));
        attach(program, GL20.GL_FRAGMENT_SHADER, """
            #version 430 core
            layout(location=0) out vec4 color;
            void main() { color = vec4(1); }
            """);
        use(program);
        return program;
    }
}

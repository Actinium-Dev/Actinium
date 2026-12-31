package com.gtnewhorizons.angelica.sdlgpu;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NativeMatrixUploadTest extends MipSamplingFixture {
    @ParameterizedTest
    @EnumSource(Stage.class)
    void arrayAndPositionedBufferUploadsPreserveNeighbouringMatrices(Stage stage) {
        if (stage != Stage.COMPUTE) colorTarget();
        int program = sampledProgram(stage, "uniform mat3 basis[2]; uniform mat4 view[2];",
            "vec4(basis[1][2].zy, view[1][2].xw) + vec4(basis[0][1].x, view[0][0].y, 0, 0)");
        int basis = backend.getUniformLocation(program, "basis[1]");
        int view = backend.getUniformLocation(program, "view[1]");
        float[] matrix3 = {1, 2, 3, 4, 5, 6, 7, 8, 9};
        float[] matrix4 = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16};
        backend.uniformMatrix3(backend.getUniformLocation(program, "basis"), false, matrix3);
        backend.uniformMatrix4(backend.getUniformLocation(program, "view"), false, matrix4);
        backend.uniformMatrix3(basis, true, matrix3);
        backend.uniformMatrix4(view, true, matrix4);
        assertSample(stage, 13, 8, 3, 15);
        var words = BufferUtils.createFloatBuffer(16);
        backend.getUniformfv(program, view, words);
        assertEquals(3f, words.get(8));
        assertEquals(15f, words.get(11));
        var input = BufferUtils.createFloatBuffer(27).put(-1).put(matrix3).put(matrix4).put(-1).flip();
        input.position(1).limit(10);
        backend.uniformMatrix3(basis, false, input);
        assertEquals(1, input.position());
        input.limit(26).position(10);
        backend.uniformMatrix4(view, false, input);
        assertEquals(10, input.position());
        assertEquals(GL11.GL_NO_ERROR, backend.getError());
        assertSample(stage, 13, 10, 9, 12);
        float[] bases = new float[18];
        float[] views = new float[32];
        System.arraycopy(matrix3, 0, bases, matrix3.length, matrix3.length);
        System.arraycopy(matrix4, 0, views, matrix4.length, matrix4.length);
        backend.uniformMatrix3(backend.getUniformLocation(program, "basis"), true, bases);
        backend.uniformMatrix4(backend.getUniformLocation(program, "view"), true, views);
        assertEquals(GL11.GL_NO_ERROR, backend.getError());
        assertSample(stage, 9, 6, 3, 15);
    }
}

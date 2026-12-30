package com.gtnewhorizons.angelica.sdlgpu;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;

class NativeStructuredBlockTest extends MipSamplingFixture {
    @ParameterizedTest
    @EnumSource(Stage.class)
    void loadsAComponentWithDynamicRowAndNonzeroColumn(Stage stage) {
        if (stage != Stage.COMPUTE) colorTarget();
        int program = sampledProgram(stage, """
            struct Data { mat2 basis; bvec2 visible; float gain; };
            layout(std140,binding=1) uniform Paint { Data entries[2]; int selected; };
            """, "vec4(entries[selected].basis[1] * entries[selected].gain, entries[selected].visible)");
        float[] words = {
            0,0,0,0, 0,0,0,0, 0,0,0,0,
            0,0,0,0, 2,3,0,0, 1,0,2,0,
            Float.intBitsToFloat(1)
        };
        assertPaint(stage, program, words, 4, 6, 1, 0);
    }

    @ParameterizedTest
    @EnumSource(Stage.class)
    void preservesStd140PaddingBeforeAndAfterNestedFields(Stage stage) {
        if (stage != Stage.COMPUTE) colorTarget();
        int program = sampledProgram(stage, """
            struct Data { float gain; vec3 rgb; bvec2 visible[2]; uint index; };
            layout(std140,binding=1) uniform Paint { Data entries[2]; int selected; };
            """, """
            vec4(entries[selected].rgb * entries[selected].gain, entries[selected].index)
                + vec4(entries[0].visible[1], entries[1].visible[0])""");
        float[] words = new float[41];
        words[12] = Float.intBitsToFloat(1);
        words[20] = 2;
        words[24] = .25f;
        words[25] = .5f;
        words[26] = .75f;
        words[29] = Float.intBitsToFloat(1);
        words[36] = Float.intBitsToFloat(3);
        words[40] = Float.intBitsToFloat(1);
        assertPaint(stage, program, words, 1.5f, 1, 1.5f, 4);
    }

    @ParameterizedTest
    @EnumSource(Stage.class)
    void readsMatrixColumnsAndComparisonLodWithTheSameLayout(Stage stage) {
        images(GL30.GL_DEPTH32F_STENCIL8);
        backend.texParameteri(TARGET, GL14.GL_TEXTURE_COMPARE_MODE, GL30.GL_COMPARE_REF_TO_TEXTURE);
        backend.texParameteri(TARGET, GL14.GL_TEXTURE_COMPARE_FUNC, GL11.GL_LESS);
        int program = sampledProgram(stage, """
            struct Data { mat2 basis; vec2 left; vec2 right; float lod; };
            layout(std140,binding=1) uniform Paint { Data entries[2]; };
            uniform sampler2DShadow src;
            """, """
            vec4(entries[1].basis * entries[1].right + entries[1].left,
                textureLod(src, vec3(.5), entries[1].lod), textureLod(src, vec3(.5), entries[1].lod + 1))""");
        backend.uniform1i(backend.getUniformLocation(program, "src"), 0);
        float[] words = {
            0,0,0,0, 0,0,0,0, 0,0,0,0, 0,0,0,0,
            2,3,0,0, 4,5,0,0, 1,2,3,4, 1,0,0,0
        };
        assertPaint(stage, program, words, 23, 31, 0, 1);
    }

    private void assertPaint(Stage stage, int program, float[] words, float... expected) {
        int buffer = backend.genBuffers();
        try {
            backend.bindBufferBase(GL31.GL_UNIFORM_BUFFER, 1, buffer);
            backend.bufferData(GL31.GL_UNIFORM_BUFFER, words, GL15.GL_DYNAMIC_DRAW);
            backend.uniformBlockBinding(program, backend.getUniformBlockIndex(program, "Paint"), 1);
            assertSample(stage, expected);
        } finally {
            backend.bindBufferBase(GL31.GL_UNIFORM_BUFFER, 1, 0);
            backend.deleteBuffers(buffer);
        }
    }
}

package com.gtnewhorizons.angelica.sdlgpu;

import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL43;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NativeBooleanUniformTest extends MipSamplingFixture {
    @ParameterizedTest
    @EnumSource(Stage.class)
    void reportsOriginalNamesAndDistinguishesUnsignedVectors(Stage stage) {
        int program = sampledProgram(stage, """
            uniform bool try;
            uniform bvec2 bitand[2], other;
            uniform bvec3[2] flags;
            uniform bvec4 mask;
            uniform uvec2 actinium_renamed_data;
            """, """
            vec4(try, bitand[0], other.y) + vec4(flags[1], bitand[1].x)
                + vec4(mask) + vec4(actinium_renamed_data, 0, 0)""");
        var types = new HashMap<String, Integer>();
        var info = BufferUtils.createIntBuffer(2);
        int count = backend.getProgrami(program, GL20.GL_ACTIVE_UNIFORMS);
        for (int i = 0; i < count; i++) {
            String name = backend.getActiveUniform(program, i, 128, info);
            types.put(name, info.get(1));
            assertTrue(backend.getUniformLocation(program, name) >= 0, name);
        }
        assertEquals(Map.of("try", GL20.GL_BOOL, "bitand[0]", GL20.GL_BOOL_VEC2, "other", GL20.GL_BOOL_VEC2,
            "flags[0]", GL20.GL_BOOL_VEC3, "mask", GL20.GL_BOOL_VEC4, "actinium_renamed_data", GL30.GL_UNSIGNED_INT_VEC2), types);
        assertTrue(backend.getUniformLocation(program, "bitand[1]") >= 0);
        assertEquals(-1, backend.getUniformLocation(program, "bitand[2]"));
    }

    @ParameterizedTest
    @EnumSource(Stage.class)
    void treatsBothFloatingZerosAsFalseAndNonzeroIntegersAsTrue(Stage stage) {
        if (stage != Stage.COMPUTE) colorTarget();
        int program = sampledProgram(stage, """
            uniform bool enabled;
            uniform bvec2 pair;
            uniform bvec3 triple;
            uniform bvec4 mask;
            uniform float scalar;
            """, """
            vec4(enabled, pair, floatBitsToUint(scalar) != 0u)
                + 2.0 * vec4(triple, false) + 4.0 * vec4(mask)""");
        int enabled = backend.getUniformLocation(program, "enabled");
        int pair = backend.getUniformLocation(program, "pair");
        int triple = backend.getUniformLocation(program, "triple");
        int mask = backend.getUniformLocation(program, "mask");
        int scalar = backend.getUniformLocation(program, "scalar");
        backend.uniform1f(enabled, -0f);
        backend.uniform2f(pair, -0f, -0.25f);
        backend.uniform3f(triple, 0.25f, -0f, 0f);
        backend.uniform4f(mask, 0f, -1f, -0f, 3f);
        backend.uniform1f(scalar, -0f);
        assertSample(stage, 2, 4, 1, 5);
        assertReadback(program, mask, 0, 1, 0, 1);
        backend.uniform1i(enabled, Integer.MIN_VALUE);
        backend.uniform2i(pair, Integer.MIN_VALUE, 0);
        backend.uniform3i(triple, 0, 7, -1);
        backend.uniform4i(mask, 0, 0, Integer.MIN_VALUE, 0);
        assertSample(stage, 1, 3, 6, 1);
        assertReadback(program, triple, 0, 1, 1);
    }

    @ParameterizedTest
    @EnumSource(Stage.class)
    void convertsOnlyTheWrittenArrayElementsAndPreservesInputs(Stage stage) {
        if (stage != Stage.COMPUTE) colorTarget();
        int program = sampledProgram(stage, """
            uniform bool toggles[2];
            uniform bvec3 flags[2];
            """, "vec4(flags[0], toggles[0]) + 2.0 * vec4(flags[1], toggles[1])");
        int first = backend.getUniformLocation(program, "flags");
        int second = backend.getUniformLocation(program, "flags[1]");
        float[] input = {1, -0f, 0, 0, 1, -0f};
        backend.uniform3fv(first, input);
        assertArrayEquals(new float[]{1, -0f, 0, 0, 1, -0f}, input);
        backend.uniform1fv(backend.getUniformLocation(program, "toggles"), new float[]{-0f, -1});
        assertSample(stage, 1, 2, 0, 2);
        var floats = BufferUtils.createFloatBuffer(4).put(new float[]{1, -0f, 0, -0.25f}).flip().position(1);
        backend.uniform3(second, floats);
        assertEquals(1, floats.position());
        assertReadback(program, second, 0, 0, 1);
        assertSample(stage, 1, 0, 2, 2);
        var integers = BufferUtils.createIntBuffer(4).put(new int[]{1, Integer.MIN_VALUE, -1, 0}).flip().position(1);
        backend.uniform3iv(second, integers);
        assertEquals(1, integers.position());
        assertReadback(program, second, 1, 1, 0);
        assertSample(stage, 3, 2, 0, 2);
    }

    @Test
    void renamedDefaultsAndTypesSurvivePrewarmAndRelink(@TempDir Path directory) {
        String source = """
            #version 430 core
            layout(local_size_x=1) in;
            layout(std430,binding=0) buffer Result { vec4 result; };
            uniform bvec3 bitand = bvec3(false, true, true);
            uniform bool try = true;
            void main() { result = vec4(bitand, try); }
            """;
        ShaderManager.clearPrewarmCache();
        try {
            ShaderDiskCache.configure(directory, "boolean-uniforms");
            ShaderManager.prewarmSpirv(source, GL43.GL_COMPUTE_SHADER);
            ShaderManager.clearPrewarmCache();
            ShaderManager.prewarmSpirv(source, GL43.GL_COMPUTE_SHADER);
            int program = backend.createProgram();
            attach(program, GL43.GL_COMPUTE_SHADER, source);
            use(program);
            assertSample(Stage.COMPUTE, 0, 1, 1, 1);
            int flags = backend.getUniformLocation(program, "bitand");
            backend.uniform3f(flags, -1f, 0f, -0f);
            backend.uniform1f(backend.getUniformLocation(program, "try"), -0f);
            assertReadback(program, flags, 1, 0, 0);
            assertSample(Stage.COMPUTE, 1, 0, 0, 0);
            backend.linkProgram(program);
            assertEquals(GL11.GL_TRUE, backend.getProgrami(program, GL20.GL_LINK_STATUS), () -> backend.getProgramInfoLog(program, 4096));
            assertSample(Stage.COMPUTE, 0, 1, 1, 1);
        } finally {
            ShaderManager.clearPrewarmCache();
            ShaderDiskCache.resetForTesting();
        }
    }

    @Test
    void sharedUniformUsesTheSameLocationInBothStages() {
        colorTarget();
        int program = backend.createProgram();
        attach(program, GL20.GL_VERTEX_SHADER, """
            #version 430 core
            layout(location=0) in vec2 position;
            uniform bvec2 bitand[2];
            flat out vec2 flags;
            void main() { gl_Position = vec4(position, 0, 1); flags = vec2(bitand[1]); }
            """);
        attach(program, GL20.GL_FRAGMENT_SHADER, """
            #version 430 core
            uniform bvec2 bitand[2];
            flat in vec2 flags;
            out vec4 color;
            void main() { color = vec4(flags, bitand[1]); }
            """);
        use(program);
        int slot = backend.getUniformLocation(program, "bitand[1]");
        backend.uniform2ui(slot, Integer.MIN_VALUE, 0);
        assertSample(Stage.FRAGMENT, 1, 0, 1, 0);
        backend.uniform2(slot, BufferUtils.createFloatBuffer(2).put(-0f).put(1f).flip());
        assertSample(Stage.FRAGMENT, 0, 1, 0, 1);
    }

    @Test
    void rejectsBooleanAndUnsignedDeclarationsOfTheSameUniform() {
        int program = backend.createProgram();
        try {
            attach(program, GL20.GL_VERTEX_SHADER, """
                #version 430 core
                uniform bvec2 options;
                void main() { gl_Position = vec4(options, false, true); }
                """);
            attach(program, GL20.GL_FRAGMENT_SHADER, """
                #version 430 core
                uniform uvec2 options;
                out vec4 color;
                void main() { color = vec4(options, 0, 1); }
                """);
            backend.linkProgram(program);
            assertEquals(GL11.GL_FALSE, backend.getProgrami(program, GL20.GL_LINK_STATUS));
            assertTrue(backend.getProgramInfoLog(program, 4096).contains("options"));
        } finally {
            backend.deleteProgram(program);
        }
    }

    @ParameterizedTest
    @EnumSource(Stage.class)
    void invalidUploadsPreserveBothTheStoredValueAndShaderInput(Stage stage) {
        if (stage != Stage.COMPUTE) colorTarget();
        int program = sampledProgram(stage, "uniform bvec3 flags; uniform bool enabled;", "vec4(flags, enabled)");
        int flags = backend.getUniformLocation(program, "flags");
        int enabled = backend.getUniformLocation(program, "enabled");
        backend.uniform3i(flags, 1, 0, 1);
        backend.uniform1i(enabled, 1);
        assertSample(stage, 1, 0, 1, 1);
        assertEquals(GL11.GL_NO_ERROR, backend.getError());
        backend.uniform2i(flags, 0, 1);
        assertEquals(GL11.GL_INVALID_OPERATION, backend.getError());
        backend.uniform4f(flags, 0, 1, 0, 1);
        assertEquals(GL11.GL_INVALID_OPERATION, backend.getError());
        backend.uniform2iv(flags, BufferUtils.createIntBuffer(6));
        assertEquals(GL11.GL_INVALID_OPERATION, backend.getError());
        backend.uniform3fv(flags, new float[6]);
        assertEquals(GL11.GL_INVALID_OPERATION, backend.getError());
        backend.uniformMatrix2(flags, false, BufferUtils.createFloatBuffer(4));
        assertEquals(GL11.GL_INVALID_OPERATION, backend.getError());
        backend.uniformMatrix3(flags, false, new float[9]);
        assertEquals(GL11.GL_INVALID_OPERATION, backend.getError());
        backend.uniform1d(enabled, 0d);
        assertEquals(GL11.GL_INVALID_OPERATION, backend.getError());
        backend.uniform3(flags, BufferUtils.createFloatBuffer(0));
        assertEquals(GL11.GL_NO_ERROR, backend.getError());
        backend.uniform2(flags, BufferUtils.createFloatBuffer(0));
        assertEquals(GL11.GL_INVALID_OPERATION, backend.getError());
        backend.uniform1d(-1, 0d);
        assertEquals(GL11.GL_NO_ERROR, backend.getError());
        assertReadback(program, flags, 1, 0, 1);
        assertReadback(program, enabled, 1);
        assertSample(stage, 1, 0, 1, 1);
        backend.uniform3fv(flags, new float[]{0, 1, 0, 1});
        assertEquals(GL11.GL_NO_ERROR, backend.getError());
        assertReadback(program, flags, 0, 1, 0);
        assertSample(stage, 0, 1, 0, 1);
    }

    @ParameterizedTest
    @EnumSource(Stage.class)
    void validatesTheUploadWidthBeforeCountingOrClippingArrayElements(Stage stage) {
        if (stage != Stage.COMPUTE) colorTarget();
        int program = sampledProgram(stage, "uniform bvec2 flags[2];", "vec4(flags[0], flags[1])");
        int first = backend.getUniformLocation(program, "flags");
        int second = backend.getUniformLocation(program, "flags[1]");
        backend.uniform2ui(first, 0, 1);
        backend.uniform2ui(second, 1, 0);
        backend.uniform4fv(first, new float[4]);
        assertEquals(GL11.GL_INVALID_OPERATION, backend.getError());
        backend.uniform1iv(first, BufferUtils.createIntBuffer(4));
        assertEquals(GL11.GL_INVALID_OPERATION, backend.getError());
        backend.uniform1d(second, 1d);
        assertEquals(GL11.GL_INVALID_OPERATION, backend.getError());
        assertSample(stage, 0, 1, 1, 0);
        var data = BufferUtils.createFloatBuffer(5).put(new float[]{1, 0, 1, 1, 0}).flip().position(1);
        backend.uniform2(second, data);
        assertEquals(GL11.GL_NO_ERROR, backend.getError());
        assertEquals(1, data.position());
        assertReadback(program, second, 0, 1);
        assertSample(stage, 0, 1, 0, 1);
    }

    private void assertReadback(int program, int location, int... expected) {
        var floats = BufferUtils.createFloatBuffer(expected.length);
        var integers = BufferUtils.createIntBuffer(expected.length);
        backend.getUniformfv(program, location, floats);
        backend.getUniformiv(program, location, integers);
        for (int i = 0; i < expected.length; i++) {
            assertEquals((float) expected[i], floats.get(i));
            assertEquals(expected[i], integers.get(i));
        }
    }
}

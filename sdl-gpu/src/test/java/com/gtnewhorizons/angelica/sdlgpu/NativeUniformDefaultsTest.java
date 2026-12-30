package com.gtnewhorizons.angelica.sdlgpu;

import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class NativeUniformDefaultsTest extends MipSamplingFixture {
    private static final String VERTEX = """
        #version 430 core
        layout(location=0) in vec2 position;
        void main() { gl_Position = vec4(position,0,1); }
        """;

    @ParameterizedTest
    @EnumSource(Stage.class)
    void defaultsSurvivePartialWritesAndResetOnRelink(Stage stage) {
        if (stage != Stage.COMPUTE) colorTarget();
        int program = sampledProgram(stage, """
            uniform float weights[3] = float[](0.25, 0.5, 0.75);
            uniform bool enabled = true;
            uniform float scale = 1.0;
            uniform mat2x3 basis = mat2x3(1.0, 2.0, 3.0, 4.0, 5.0, 6.0);
            """, "enabled ? vec4(vec3(weights[0],weights[1],weights[2]) * scale, basis[1].z) : vec4(0)");
        var read = BufferUtils.createFloatBuffer(3).position(1);
        int middle = backend.getUniformLocation(program, "weights[1]");
        backend.getUniformfv(program, middle, read);
        assertEquals(1, read.position());
        assertEquals(.5f, read.get(1));
        assertEquals(0f, read.get(2));
        backend.getUniformfv(program, backend.getUniformLocation(program, "enabled"), read);
        assertEquals(1f, read.get(1));
        assertSample(stage, .25f, .5f, .75f, 6f);
        backend.uniform1f(middle, 1f);
        assertSample(stage, .25f, 1f, .75f, 6f);
        backend.uniform1f(backend.getUniformLocation(program, "scale"), 0f);
        assertSample(stage, 0f, 0f, 0f, 6f);
        backend.linkProgram(program);
        assertEquals(GL11.GL_TRUE, backend.getProgrami(program, GL20.GL_LINK_STATUS), () -> backend.getProgramInfoLog(program, 4096));
        assertSample(stage, .25f, .5f, .75f, 6f);
    }

    @Test
    void vertexInitializerFeedsBothStagesAfterRelinkInOneCommandBuffer() {
        colorTarget();
        int program = backend.createProgram();
        attach(program, GL20.GL_VERTEX_SHADER, """
            #version 430 core
            layout(location=0) in vec2 position;
            uniform vec4 tint = vec4(0.25, 0.5, 0.75, 1.0);
            flat out vec4 fromVertex;
            void main() { gl_Position = vec4(position,0,1); fromVertex = tint; }
            """);
        attach(program, GL20.GL_FRAGMENT_SHADER, """
            #version 430 core
            uniform vec4 tint;
            flat in vec4 fromVertex;
            out vec4 color;
            void main() { color = vec4(tint.rg, fromVertex.ba); }
            """);
        use(program);
        backend.uniform4f(backend.getUniformLocation(program, "tint"), 1f, 0f, 0f, 0f);
        backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
        backend.linkProgram(program);
        assertEquals(GL11.GL_TRUE, backend.getProgrami(program, GL20.GL_LINK_STATUS), () -> backend.getProgramInfoLog(program, 4096));
        assertSample(Stage.FRAGMENT, .25f, .5f, .75f, 1f);
    }

    @Test
    void prewarmedComputeRetainsSignedAndUnsignedWords(@TempDir Path directory) {
        String source = """
            #version 430 core
            layout(local_size_x=1) in;
            layout(std430,binding=0) buffer Result { vec4 result; };
            uniform ivec2 terms = ivec2(-3, 10);
            uniform uint factor = 6u;
            void main() { result = vec4((terms.x + terms.y) * int(factor)); }
            """;
        ShaderManager.clearPrewarmCache();
        try {
            ShaderDiskCache.configure(directory, "compute-defaults");
            ShaderManager.prewarmSpirv(source, GL43.GL_COMPUTE_SHADER);
            ShaderManager.clearPrewarmCache();
            ShaderManager.prewarmSpirv(source, GL43.GL_COMPUTE_SHADER);
            int program = backend.createProgram();
            attach(program, GL43.GL_COMPUTE_SHADER, source);
            use(program);
            var terms = BufferUtils.createIntBuffer(3).position(1);
            backend.getUniformiv(program, backend.getUniformLocation(program, "terms"), terms);
            assertEquals(1, terms.position());
            assertEquals(-3, terms.get(1));
            assertEquals(10, terms.get(2));
            assertSample(Stage.COMPUTE, 42f, 42f, 42f, 42f);
        } finally {
            ShaderManager.clearPrewarmCache();
            ShaderDiskCache.resetForTesting();
        }
    }

    @Test
    void namedComputeBlockIsNotAnOrdinaryUniform() {
        int program = sampledProgram(Stage.COMPUTE, """
            layout(std140, binding = 3) uniform Factors { vec4 tint; };
            """, "tint");
        int buffer = backend.genBuffers();
        try {
            backend.bindBufferBase(GL31.GL_UNIFORM_BUFFER, 3, buffer);
            backend.bufferData(GL31.GL_UNIFORM_BUFFER, new float[]{.25f, .5f, .75f, 1}, GL15.GL_STATIC_DRAW);
            assertSample(Stage.COMPUTE, .25f, .5f, .75f, 1);
            assertEquals(-1, backend.getUniformLocation(program, "tint"));
        } finally {
            backend.bindBufferBase(GL31.GL_UNIFORM_BUFFER, 3, 0);
            backend.deleteBuffers(buffer);
        }
    }

    @ParameterizedTest
    @EnumSource(value = Stage.class, names = {"VERTEX", "FRAGMENT"})
    void consecutiveDrawsObserveCoherentUniformWritesWithoutRebinding(Stage stage) {
        colorTarget();
        sampledProgram(stage, "layout(std140,binding=3) uniform Paint { vec4 tint; };", "tint");
        int buffer = backend.genBuffers();
        int target = GL31.GL_UNIFORM_BUFFER;
        try {
            backend.bindBufferBase(target, 3, buffer);
            int flags = GL44.GL_MAP_PERSISTENT_BIT | GL44.GL_MAP_COHERENT_BIT | GL30.GL_MAP_WRITE_BIT;
            backend.bufferStorage(target, 16L, flags);
            var mapped = backend.mapBufferRange(target, 0, 16, flags).asFloatBuffer();
            for (int i = 0; i < 2; i++) {
                mapped.clear().put(new float[]{1 + 4 * i, 2 + 4 * i, 3 + 4 * i, 4 + 4 * i});
                backend.viewport(i, 0, 1, 1);
                backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
            }
            var pixels = BufferUtils.createFloatBuffer(8);
            backend.readPixels(0, 0, 2, 1, GL11.GL_RGBA, GL11.GL_FLOAT, pixels);
            backend.unmapBuffer(target);
            float[] values = new float[8];
            pixels.rewind().get(values);
            assertArrayEquals(new float[]{1, 2, 3, 4, 5, 6, 7, 8}, values);
        } finally {
            backend.bindBufferBase(target, 3, 0);
            backend.deleteBuffers(buffer);
        }
    }

    @ParameterizedTest
    @EnumSource(Stage.class)
    void implicitBlocksStartAtBindingZeroRegardlessOfCompilerOrdering(Stage stage) {
        if (stage != Stage.COMPUTE) colorTarget();
        int program = sampledProgram(stage, """
            layout(std140) uniform Color { vec4 tint; };
            layout(std140) uniform UserDefaultUniformBlock { vec4 offset; } shift;
            uniform float gain = 0.5;
            """, "tint * gain + shift.offset");
        int buffer = backend.genBuffers();
        try {
            backend.bindBufferBase(GL31.GL_UNIFORM_BUFFER, 0, buffer);
            backend.bufferData(GL31.GL_UNIFORM_BUFFER, new float[]{1, 2, 3, 4}, GL15.GL_STATIC_DRAW);
            assertEquals(2, backend.getProgrami(program, GL31.GL_ACTIVE_UNIFORM_BLOCKS));
            assertSample(stage, 1.5f, 3f, 4.5f, 6f);
        } finally {
            backend.bindBufferBase(GL31.GL_UNIFORM_BUFFER, 0, 0);
            backend.deleteBuffers(buffer);
        }
    }

    @ParameterizedTest
    @EnumSource(Stage.class)
    void namedBlocksKeepSeparateBindingsAlongsideOrdinaryUniforms(Stage stage) {
        if (stage != Stage.COMPUTE) colorTarget();
        String declarations = """
            layout(std140, binding = 3) uniform Factors { vec4 tint; };
            layout(std140, binding = 5) uniform Offset { vec4 offset; } extra;
            uniform float gain = 0.5;
            """;
        String expression = "tint * gain + extra.offset";
        int program = sampledProgram(stage, declarations, expression);
        int factors = backend.getUniformBlockIndex(program, "Factors");
        int offset = backend.getUniformBlockIndex(program, "Offset");
        assertNotEquals(-1, factors);
        assertNotEquals(-1, offset);
        assertNotEquals(factors, offset);
        assertEquals(-1, backend.getUniformBlockIndex(program, "extra"));
        assertEquals(-1, backend.getUniformBlockIndex(program, "unknown"));
        assertEquals(-1, backend.getUniformLocation(program, "tint"));
        assertEquals(-1, backend.getUniformLocation(program, "extra.offset"));

        int a = backend.genBuffers();
        int b = backend.genBuffers();
        try {
            backend.bindBufferBase(GL31.GL_UNIFORM_BUFFER, 3, a);
            backend.bufferData(GL31.GL_UNIFORM_BUFFER, new float[]{1, 0, 1, 0}, GL15.GL_STATIC_DRAW);
            backend.bindBufferBase(GL31.GL_UNIFORM_BUFFER, 5, b);
            backend.bufferData(GL31.GL_UNIFORM_BUFFER, new float[]{0, 1, 0, 1}, GL15.GL_STATIC_DRAW);
            assertSample(stage, .5f, 1, .5f, 1);
            backend.uniformBlockBinding(program, factors, 5);
            backend.uniformBlockBinding(program, offset, 3);
            backend.uniformBlockBinding(program, -1, 0);
            assertEquals(GL11.GL_INVALID_VALUE, backend.getError());
            backend.uniformBlockBinding(program, offset, backend.getInteger(GL31.GL_MAX_UNIFORM_BUFFER_BINDINGS));
            assertEquals(GL11.GL_INVALID_VALUE, backend.getError());
            assertEquals(GL11.GL_NO_ERROR, backend.getError());
            backend.uniform1f(backend.getUniformLocation(program, "gain"), .25f);
            assertSample(stage, 1, .25f, 1, .25f);
            sampledProgram(stage, declarations, expression);
            assertSample(stage, .5f, 1, .5f, 1);
            backend.useProgram(program);
            assertSample(stage, 1, .25f, 1, .25f);
            backend.linkProgram(program);
            assertEquals(GL11.GL_TRUE, backend.getProgrami(program, GL20.GL_LINK_STATUS), () -> backend.getProgramInfoLog(program, 4096));
            assertSample(stage, .5f, 1, .5f, 1);
        } finally {
            backend.bindBufferBase(GL31.GL_UNIFORM_BUFFER, 3, 0);
            backend.bindBufferBase(GL31.GL_UNIFORM_BUFFER, 5, 0);
            backend.deleteBuffers(a);
            backend.deleteBuffers(b);
        }
    }

    @Test
    void partialPersistentMappingPreservesUniformDataBeforeAndAfterUnmap() {
        colorTarget();
        sampledProgram(Stage.FRAGMENT, "layout(std140,binding=3) uniform Paint { vec4 tint; };", "tint");
        int buffer = backend.genBuffers();
        int target = GL31.GL_UNIFORM_BUFFER;
        try {
            backend.bindBufferBase(target, 3, buffer);
            int flags = GL44.GL_MAP_PERSISTENT_BIT | GL44.GL_MAP_COHERENT_BIT | GL30.GL_MAP_WRITE_BIT | GL30.GL_MAP_READ_BIT;
            var bytes = BufferUtils.createByteBuffer(16);
            bytes.asFloatBuffer().put(new float[]{1, 2, 3, 4});
            backend.bufferStorage(target, bytes, flags);
            var mapped = backend.mapBufferRange(target, 4, 8, flags).asFloatBuffer();
            assertEquals(2, mapped.get(0));
            mapped.put(1, 9);
            assertSample(Stage.FRAGMENT, 1, 2, 9, 4);
            backend.getBufferSubData(target, 0, bytes);
            assertEquals(9, bytes.getFloat(8));
            backend.unmapBuffer(target);
            assertSample(Stage.FRAGMENT, 1, 2, 9, 4);
        } finally {
            backend.bindBufferBase(target, 3, 0);
            backend.deleteBuffers(buffer);
        }
    }

    @Test
    void blockQueriesOnUnlinkedProgramsDoNotExposeRejectedStageBindings() {
        int program = backend.createProgram();
        int shader = backend.createShader(GL20.GL_VERTEX_SHADER);
        try {
            assertEquals(-1, backend.getUniformBlockIndex(program, "Factors"));
            assertEquals(GL11.GL_NO_ERROR, backend.getError());
            assertEquals(-1, backend.getUniformBlockIndex(shader, "Factors"));
            assertEquals(GL11.GL_INVALID_OPERATION, backend.getError());
            backend.uniformBlockBinding(shader, 0, 1);
            assertEquals(GL11.GL_INVALID_OPERATION, backend.getError());
            assertEquals(-1, backend.getUniformBlockIndex(0, "Factors"));
            assertEquals(GL11.GL_INVALID_VALUE, backend.getError());
            String block = "layout(std140, binding=%d) uniform Factors { vec4 tint; };\n";
            attach(program, GL20.GL_VERTEX_SHADER, "#version 430 core\n" + block.formatted(2)
                + "void main() { gl_Position = tint; }");
            attach(program, GL20.GL_FRAGMENT_SHADER, "#version 430 core\n" + block.formatted(3)
                + "out vec4 color; void main() { color = tint; }");
            backend.linkProgram(program);
            assertEquals(GL11.GL_FALSE, backend.getProgrami(program, GL20.GL_LINK_STATUS));
            assertEquals(-1, backend.getUniformBlockIndex(program, "Factors"));
            assertEquals(0, backend.getProgrami(program, GL31.GL_ACTIVE_UNIFORM_BLOCKS));
            assertEquals(0, backend.getProgrami(program, GL31.GL_ACTIVE_UNIFORM_BLOCK_MAX_NAME_LENGTH));
            assertEquals(GL11.GL_NO_ERROR, backend.getError());
            backend.uniformBlockBinding(program, 0, 1);
            assertEquals(GL11.GL_INVALID_VALUE, backend.getError());
        } finally {
            backend.deleteShader(shader);
            backend.deleteProgram(program);
        }
    }

    @Test
    void relinkingALargerExternalBlockPushesItsNewLayout() {
        colorTarget();
        String source = """
            #version 430 core
            layout(std140) uniform Tint { %s vec4 tint; };
            out vec4 color;
            void main() { color = tint; }
            """;
        int program = backend.createProgram();
        attach(program, GL20.GL_VERTEX_SHADER, VERTEX);
        int fragment = attach(program, GL20.GL_FRAGMENT_SHADER, source.formatted(""));
        use(program);
        int buffer = backend.genBuffers();
        try {
            backend.bindBuffer(GL31.GL_UNIFORM_BUFFER, buffer);
            backend.bufferData(GL31.GL_UNIFORM_BUFFER, new float[]{1, 0, 0, 1, .25f, .5f, .75f, 1}, GL15.GL_STATIC_DRAW);
            backend.bindBufferBase(GL31.GL_UNIFORM_BUFFER, 2, buffer);
            backend.uniformBlockBinding(program, backend.getUniformBlockIndex(program, "Tint"), 2);
            backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
            backend.shaderSource(fragment, source.formatted("vec4 first;"));
            backend.compileShader(fragment);
            backend.linkProgram(program);
            assertEquals(GL11.GL_TRUE, backend.getProgrami(program, GL20.GL_LINK_STATUS), () -> backend.getProgramInfoLog(program, 4096));
            backend.uniformBlockBinding(program, backend.getUniformBlockIndex(program, "Tint"), 2);
            assertSample(Stage.FRAGMENT, .25f, .5f, .75f, 1f);
        } finally {
            backend.bindBufferBase(GL31.GL_UNIFORM_BUFFER, 2, 0);
            backend.deleteBuffers(buffer);
        }
    }
}

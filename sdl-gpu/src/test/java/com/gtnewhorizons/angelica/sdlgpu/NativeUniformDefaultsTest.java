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
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL43;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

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

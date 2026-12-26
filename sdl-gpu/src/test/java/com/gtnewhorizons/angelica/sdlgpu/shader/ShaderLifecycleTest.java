package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import com.gtnewhorizons.angelica.sdlgpu.SDLGPURenderBackend;
import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL43;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShaderLifecycleTest {
    private static final String VERTEX = """
        #version 460 core
        in vec4 position;
        void main() { gl_Position = position; }
        """;
    private static final String FRAGMENT = """
        #version 460 core
        uniform bool enabled;
        out vec4 color;
        void main() { color = enabled ? vec4(1) : vec4(0); }
        """;
    private static final String REPLACEMENT = """
        #version 460 core
        uniform vec4 tint;
        out vec4 color;
        void main() { color = tint; }
        """;
    private final ShaderManager shaders = new ShaderManager(new Device());

    @AfterEach
    void release() {
        shaders.shutdown();
        ShaderManager.clearPrewarmCache();
    }

    @Test
    void lastAttachmentReleasesOnlyShadersFlaggedForDeletion() {
        int first = shaders.createProgram();
        int second = shaders.createProgram();
        int shared = compile(GL20.GL_VERTEX_SHADER, VERTEX);
        int other = shaders.createShader(GL20.GL_FRAGMENT_SHADER);
        shaders.attachShader(first, shared);
        shaders.attachShader(first, shared);
        shaders.detachShader(second, shared);
        shaders.attachShader(second, other);
        shaders.attachShader(second, shared);
        shaders.deleteShader(shared);
        shaders.deleteShader(shared);
        shaders.detachShader(first, shared);
        shaders.detachShader(first, shared);
        assertTrue(shaders.isShaderDeletePending(shared));
        assertTrue(shaders.isCompiled(shared));
        assertEquals(0, shaders.getAttachedShaderCount(first));
        shaders.deleteProgram(second);
        assertFalse(shaders.isShader(shared));
        assertTrue(shaders.isShader(other));
        assertTrue(shaders.isProgram(first));
    }

    @Test
    void attachmentsKeepTheirOrderAndRespectBothBufferRanges() {
        int program = shaders.createProgram();
        int fragment = shaders.createShader(GL20.GL_FRAGMENT_SHADER);
        int geometry = shaders.createShader(GL32.GL_GEOMETRY_SHADER);
        int vertex = shaders.createShader(GL20.GL_VERTEX_SHADER);
        shaders.attachShader(program, fragment);
        shaders.attachShader(program, geometry);
        shaders.attachShader(program, vertex);
        shaders.detachShader(program, geometry);
        shaders.attachShader(program, geometry);
        IntBuffer count = IntBuffer.allocate(2).position(1);
        IntBuffer names = IntBuffer.allocate(4).position(1).limit(3);
        shaders.getAttachedShaders(program, count, names);
        assertEquals(3, shaders.getAttachedShaderCount(program));
        assertArrayEquals(new int[]{0, 2}, count.array());
        assertArrayEquals(new int[]{0, fragment, vertex, 0}, names.array());
        assertEquals(1, count.position());
        assertEquals(1, names.position());
        names.clear();
        shaders.getAttachedShaders(program, null, names);
        assertArrayEquals(new int[]{fragment, vertex, geometry, 0}, names.array());
    }

    @ParameterizedTest
    @ValueSource(ints = {GL20.GL_VERTEX_SHADER, GL20.GL_FRAGMENT_SHADER, GL32.GL_GEOMETRY_SHADER,
        GL40.GL_TESS_CONTROL_SHADER, GL40.GL_TESS_EVALUATION_SHADER, GL43.GL_COMPUTE_SHADER})
    void anotherShaderOfTheSameStageDoesNotReplaceTheFirst(int stage) {
        int program = shaders.createProgram();
        int first = shaders.createShader(stage);
        int second = shaders.createShader(stage);
        shaders.attachShader(program, first);
        shaders.deleteShader(first);
        shaders.attachShader(program, second);
        shaders.linkProgram(program);
        assertFalse(shaders.isLinked(program));
        assertTrue(shaders.getProgramInfoLog(program).startsWith("More than one "));
        assertEquals(2, shaders.getAttachedShaderCount(program));
        assertTrue(shaders.isShader(first));
        shaders.detachShader(program, first);
        assertFalse(shaders.isShader(first));
        assertEquals(1, shaders.getAttachedShaderCount(program));
    }

    @Test
    void originalSourceUsesUtf8ByteLengthsAndDoesNotMoveTheOutputBuffers() {
        var backend = new SDLGPURenderBackend();
        int id = backend.createShader(GL20.GL_FRAGMENT_SHADER);
        try {
            String original = FRAGMENT + "// café\n";
            backend.shaderSource(id, original + '\0');
            backend.compileShader(id);
            assertEquals(original, backend.getShaderSource(id, 4096));
            byte[] utf8 = original.getBytes(StandardCharsets.UTF_8);
            assertEquals(utf8.length + 1, backend.getShaderi(id, GL20.GL_SHADER_SOURCE_LENGTH));
            IntBuffer length = IntBuffer.allocate(2).position(1);
            ByteBuffer bytes = ByteBuffer.allocate(utf8.length + 2).position(1);
            bytes.put(bytes.limit() - 1, (byte) 1);
            backend.getShaderSource(id, length, bytes);
            assertEquals(utf8.length, length.get(1));
            assertEquals(1, bytes.position());
            assertEquals(0, bytes.get(bytes.limit() - 1));
            assertEquals(original, new String(bytes.array(), 1, length.get(1), StandardCharsets.UTF_8));
            bytes.limit(5);
            backend.getShaderSource(id, length, bytes);
            assertEquals(3, length.get(1));
            assertEquals(0, bytes.get(4));
        } finally {
            backend.deleteShader(id);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void sourceAndPrewarmDoNotReplaceTheLastCompileUntilRecompiled(boolean prewarm, @TempDir Path dir) {
        ShaderDiskCache.configure(dir, "shader-lifecycle");
        try {
            int vertex = compile(GL20.GL_VERTEX_SHADER, VERTEX);
            int fragment = compile(GL20.GL_FRAGMENT_SHADER, FRAGMENT);
            int program = shaders.createProgram();
            shaders.attachShader(program, vertex);
            shaders.attachShader(program, fragment);
            if (prewarm) {
                ShaderManager.prewarmSpirv(REPLACEMENT, GL20.GL_FRAGMENT_SHADER);
                ShaderManager.clearPrewarmCache();
                ShaderManager.prewarmSpirv(REPLACEMENT, GL20.GL_FRAGMENT_SHADER);
            }
            shaders.shaderSource(fragment, REPLACEMENT);
            assertEquals(REPLACEMENT, shaders.getShaderSource(fragment));
            assertTrue(shaders.isCompiled(fragment));
            link(program);
            assertEquals(Set.of("enabled"), shaders.getProgram(program).boolUniforms);
            assertTrue(shaders.getUniformLocation(program, "enabled") >= 0);
            assertEquals(-1, shaders.getUniformLocation(program, "tint"));

            shaders.compileShader(fragment);
            assertTrue(shaders.getUniformLocation(program, "enabled") >= 0);
            link(program);
            assertTrue(shaders.getProgram(program).boolUniforms.isEmpty());
            assertTrue(shaders.getUniformLocation(program, "tint") >= 0);
            assertEquals(-1, shaders.getUniformLocation(program, "enabled"));
            shaders.compileShader(fragment);
            link(program);
            assertTrue(shaders.getUniformLocation(program, "tint") >= 0);
        } finally {
            ShaderDiskCache.resetForTesting();
        }
    }

    @Test
    void onlyTheCompiledVersionsDetermineWhetherMissingInputsAreAllowed() {
        final String low = VERTEX.replace("460", "330");
        final String high = VERTEX.replace("460", "420");
        final String source = """
            // Ported from #version 460
            #version 330 core
            in vec4 missing;
            uniform bool enabled;
            out vec4 color;
            void main() { color = enabled ? missing : vec4(1); }
            """;
        ShaderManager.prewarmSpirv(source, GL20.GL_FRAGMENT_SHADER);
        final int program = shaders.createProgram();
        final int vertex = compile(GL20.GL_VERTEX_SHADER, high);
        final int fragment = compile(GL20.GL_FRAGMENT_SHADER, source);
        shaders.attachShader(program, vertex);
        shaders.attachShader(program, fragment);
        shaders.shaderSource(vertex, low);
        shaders.linkProgram(program);
        assertFalse(shaders.isLinked(program));
        assertEquals("fragment shader input 'missing' has no matching output in the previous stage", shaders.getProgramInfoLog(program));

        shaders.compileShader(vertex);
        shaders.shaderSource(fragment, source.replace("330", "420"));
        link(program);
        final var edited = shaders.getProgram(program);
        assertTrue(edited.fragment.reflection.inputs().isEmpty());
        assertEquals(Set.of("enabled"), edited.boolUniforms);
        assertTrue(shaders.getUniformLocation(program, "enabled") >= 0);

        final int second = shaders.createProgram();
        final int producer = compile(GL20.GL_VERTEX_SHADER, """
            #version 420 core
            out vec4 missing;
            void main() { gl_Position = vec4(1); missing = vec4(1); }
            """);
        shaders.attachShader(second, producer);
        shaders.attachShader(second, fragment);
        link(second);
        assertEquals("missing", shaders.getProgram(second).fragment.reflection.inputs().get(0).name());
        assertTrue(edited.fragment.reflection.inputs().isEmpty());

        shaders.compileShader(fragment);
        shaders.linkProgram(program);
        assertFalse(shaders.isLinked(program));
        assertEquals("fragment shader input 'missing' has no matching output in the previous stage", shaders.getProgramInfoLog(program));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "layout(location=0) out vec4 other; | layout(location=0) in vec4 lost; | lost | true",
        "layout(location=1) out vec4 other; | layout(location=0) in vec4 lost; | lost | false",
        "out vec4 other; | layout(location=0) in vec4 lost; | lost | false",
        "layout(location=0) out Vs { vec4 a; } v; | layout(location=0) in Fs { vec4 a; } f; | f.a | true",
        "layout(location=0) out Vs { vec4 a; } v; | layout(location=1) in Fs { vec4 a; } f; | f.a | false",
        "out vec4 other; | in vec4 lost; | vec4(0) | true",
        "out vec4 other; | in vec4 actinium_TexCoord1; | actinium_TexCoord1 | true",
        "out vec4 other; | in vec4 actinium_FrontColor; in float actinium_FogFragCoord; | actinium_FrontColor + actinium_FogFragCoord | true"
    })
    void strictLinksRespectLocationsAndLegacyVaryings(String outputs, String inputs, String color, boolean valid) {
        final int program = shaders.createProgram();
        shaders.attachShader(program, compile(GL20.GL_VERTEX_SHADER,
            "#version 440 core\n" + outputs + "\nvoid main() { gl_Position = vec4(0); }"));
        shaders.attachShader(program, compile(GL20.GL_FRAGMENT_SHADER,
            "#version 440 core\n" + inputs + "\nout vec4 color; void main() { color = " + color + "; }"));
        shaders.linkProgram(program);
        assertEquals(valid, shaders.isLinked(program), () -> shaders.getProgramInfoLog(program));
    }

    @Test
    void linkPatchesEachProgramCopyIndependentlyOfThePrewarmedShader() {
        ShaderManager.prewarmSpirv(VERTEX, GL20.GL_VERTEX_SHADER);
        int vertex = compile(GL20.GL_VERTEX_SHADER, VERTEX);
        int fragment = compile(GL20.GL_FRAGMENT_SHADER, FRAGMENT);
        int first = shaders.createProgram();
        int second = shaders.createProgram();
        for (int program : new int[]{first, second}) {
            shaders.attachShader(program, vertex);
            shaders.attachShader(program, fragment);
            shaders.getProgram(program).attribLocationBindings.put("position", program == first ? 1 : 2);
            link(program);
            shaders.detachShader(program, vertex);
            shaders.detachShader(program, fragment);
        }
        shaders.deleteShader(vertex);
        shaders.deleteShader(fragment);
        assertFalse(shaders.isShader(vertex));
        assertFalse(shaders.isShader(fragment));
        assertEquals(1, ShaderManager.reflectStage(shaders.getProgram(first).vertexSpirv, true).inputs().get(0).location());
        assertEquals(2, ShaderManager.reflectStage(shaders.getProgram(second).vertexSpirv, true).inputs().get(0).location());
    }

    @Test
    void failedRecompileRejectsNewLinksAndRecoveryClearsTheLog() {
        int program = shaders.createProgram();
        int vertex = compile(GL20.GL_VERTEX_SHADER, VERTEX);
        int fragment = compile(GL20.GL_FRAGMENT_SHADER, FRAGMENT);
        shaders.attachShader(program, vertex);
        shaders.attachShader(program, fragment);
        link(program);
        shaders.shaderSource(fragment, "#version 460 core\nvoid main(){ undeclared = 0; }");
        shaders.compileShader(fragment);
        assertFalse(shaders.isCompiled(fragment));
        assertFalse(shaders.getShaderInfoLog(fragment).isBlank());
        assertTrue(shaders.isLinked(program));
        shaders.linkProgram(program);
        assertFalse(shaders.isLinked(program));
        assertEquals("Fragment shader not compiled", shaders.getProgramInfoLog(program));
        shaders.shaderSource(fragment, FRAGMENT);
        shaders.shaderSource(fragment, REPLACEMENT);
        shaders.compileShader(fragment);
        assertTrue(shaders.getShaderInfoLog(fragment).isEmpty());
        link(program);
        assertTrue(shaders.getUniformLocation(program, "tint") >= 0);
    }

    @Test
    void flatInputStateFollowsTheBoundExecutableAcrossRelinks() {
        int program = shaders.createProgram();
        int vertex = compile(GL20.GL_VERTEX_SHADER, """
            #version 460 core
            in vec4 position;
            flat out int vertexId;
            void main() { gl_Position = position; vertexId = gl_VertexID; }
            """);
        int fragment = compile(GL20.GL_FRAGMENT_SHADER, """
            #version 460 core
            flat in int vertexId;
            out vec4 color;
            void main() { color = vec4(float(vertexId)); }
            """);
        shaders.attachShader(program, vertex);
        shaders.attachShader(program, fragment);
        link(program);

        var first = new ContextState();
        var second = new ContextState();
        assertTrue(shaders.changeCurrentProgram(first, program));
        assertTrue(first.boundProgramObj.hasFlatFragmentInputs());

        shaders.shaderSource(fragment, REPLACEMENT);
        shaders.compileShader(fragment);
        link(program);
        assertTrue(shaders.changeCurrentProgram(second, program));
        assertFalse(second.boundProgramObj.hasFlatFragmentInputs());
        assertTrue(first.boundProgramObj.hasFlatFragmentInputs());

        assertTrue(shaders.changeCurrentProgram(first, program));
        assertSame(second.boundProgramObj, first.boundProgramObj);
    }

    @Test
    void growingTheProgramTablePreservesNamesAndShutdownReleasesPendingWork() {
        int program = shaders.createProgram();
        var first = shaders.getProgram(program);
        int last = program;
        for (int i = 0; i < 512; i++) last = shaders.createProgram();
        int pending = shaders.createShader(GL20.GL_VERTEX_SHADER);
        shaders.shaderSource(pending, VERTEX);
        shaders.attachShader(last, pending);
        shaders.deleteShader(pending);
        assertSame(first, shaders.getProgram(program));
        assertTrue(shaders.isProgram(last));
        shaders.shutdown();
        assertFalse(shaders.isProgram(last));
        assertFalse(shaders.isProgram(program));
        assertFalse(shaders.isShader(pending));
    }

    private int compile(int type, String source) {
        int id = shaders.createShader(type);
        shaders.shaderSource(id, source);
        shaders.compileShader(id);
        assertTrue(shaders.isCompiled(id), () -> shaders.getShaderInfoLog(id));
        return id;
    }

    private void link(int program) {
        shaders.linkProgram(program);
        assertTrue(shaders.isLinked(program), () -> shaders.getProgramInfoLog(program));
    }
}

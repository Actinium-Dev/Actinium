package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

import java.util.Arrays;

import static net.coderbot.iris.pipeline.transform.RwImageStoreExtractor.VG_FRAGMENT_SSBO_BINDING;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class FragmentResultsGLTest extends GLStateManagerIntegrationFixture {
    private static final int WIDTH = 5;
    private static final int HEIGHT = 2;
    private static final int PIXELS = WIDTH * HEIGHT;
    private static final String VERTEX = """
        #version 460 core
        void main() {
            vec2 p = vec2(1 - (gl_VertexID & 1), 1 - (gl_VertexID >> 1));
            gl_Position = vec4(2.0 * p - 1.0, 0.0, 1.0);
        }
        """;

    @ParameterizedTest
    @ValueSource(strings = {
        "value = atomicAdd(state.bits[i], 2u);",
        "value = imageAtomicAdd(marks, p, 2u);",
        "imageStore(marks, p, uvec4(7u)); memoryBarrierImage(); value = imageLoad(marks, p).r;",
        "state.bits[i] = 7u; value = state.bits[i];",
        "value = (state.bits[i] = atomicAdd(state.bits[i + 10], 2u));",
        "value = (state.bits[i] = maybeDiscard(p));",
        "value = atomicAdd(state.bits[i], maybeDiscard(p));",
        "value = imageAtomicAdd(marks, p, maybeDiscard(p));"
    })
    void replayPreservesStorageEffectsDepthDiscardAndMixedOutputs(String operation) {
        assumeTrue(GL.getCapabilities().OpenGL46);
        String fragment = """
            #version 460 core
            layout(std430, binding=0) buffer State { uint bits[]; } state;
            layout(r32ui, binding=0) uniform uimage2D marks;
            layout(location=0) out vec4 rgba;
            layout(location=1) out ivec2 signedPair;
            const int N = 2;
            layout(location=N) out uvec2 unsignedPair[N];
            layout(depth_less) out float gl_FragDepth;
            uint maybeDiscard(ivec2 p) {
                atomicAdd(state.bits[p.y * 5 + p.x + 10], 1u);
                if (p.x == 2) discard;
                return 9u;
            }
            void main() {
                ivec2 p = ivec2(gl_FragCoord.xy);
                int i = p.y * 5 + p.x;
                uint value;
                %s
                if (p.x == 3) discard;
                rgba = vec4(float(value), gl_FragCoord.xy, 1);
                signedPair = ivec2(-int(value), i);
                unsignedPair[0] = uvec2(value, value + 1u);
                unsignedPair[1] = uvec2(~value, value + uint(i));
                gl_FragDepth = float(value) / 64.0;
                if (p.x == 1) return;
                rgba.x *= 2;
            }
            """.formatted(operation);
        var replay = RwImageStoreExtractor.tryExtractCompositeFragment(fragment, VERTEX, "composite");
        assertNotNull(replay);
        int words = RwImageStoreExtractor.parseFragmentWords(replay.computeSource());
        assertTrue(words > 0);
        var expected = run(fragment, null, 0);
        var actual = run(replay.strippedSource(), replay.computeSource(), words);
        for (int i = 0; i < expected.length; i++) assertArrayEquals(expected[i], actual[i], "attachment " + i);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "assign(bits[cursor++], x); value = bits[i];",
        "value = 1 + nested(bits[cursor++], x);",
        "value = update(bits[cursor++], checked(x));",
        "value = atomicShade(bits[cursor++]); bits[i + 10] = value;",
        "value = atomicAdd(bits[cursor++], x == 2); bits[i + 10] = value;"
    })
    void discardSuppressesCopyOutAndKeepsUserOverloadsDistinctFromAtomics(String operation) {
        assumeTrue(GL.getCapabilities().OpenGL46);
        String fragment = """
            #version 460 core
            layout(std430, binding=0) buffer State { int bits[]; };
            layout(location=0) out vec4 rgba;
            int checked(int x) {
                if (x == 2) discard;
                return 3;
            }
            void assign(out int dst, int x) {
                dst = 9;
                if (x == 2) discard;
            }
            int nested(inout int dst, int x) {
                dst += 5;
                dst -= checked(x);
                return dst + 11;
            }
            int update(inout int dst, int amount) {
                dst += amount;
                return dst;
            }
            int atomicShade(int v) {
                if (int(gl_FragCoord.x) == 2) discard;
                return v + 8;
            }
            int atomicAdd(int v, bool reject) {
                if (reject) discard;
                return v + 17;
            }
            void main() {
                int x = int(gl_FragCoord.x);
                int i = int(gl_FragCoord.y) * 5 + x;
                int cursor = i;
                int value;
                %s
                if (x == 3) discard;
                rgba = vec4(value, cursor, bits[i], 1.0);
            }
            """.formatted(operation);
        var replay = RwImageStoreExtractor.tryExtractCompositeFragment(fragment, VERTEX, "composite");
        assertNotNull(replay);
        int words = RwImageStoreExtractor.parseFragmentWords(replay.computeSource());
        assertTrue(words > 0);
        var expected = run(fragment, null, 0);
        var actual = run(replay.strippedSource(), replay.computeSource(), words);
        assertArrayEquals(expected[0], actual[0], "color, return value and subscript evaluation");
        assertArrayEquals(expected[6], actual[6], "SSBO contents after copy-out");
    }

    private static int[][] run(String fragment, String compute, int words) {
        int vao = GL30.glGenVertexArrays();
        int frame = GL30.glGenFramebuffers();
        int[] textures = new int[6];
        GL11.glGenTextures(textures);
        int storage = GL15.glGenBuffers();
        int pixels = GL15.glGenBuffers();
        int raster = GL20.glCreateProgram();
        int replay = GL20.glCreateProgram();
        try {
            GL30.glBindVertexArray(vao);
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, frame);
            int[] attachments = { GL30.GL_COLOR_ATTACHMENT0, GL30.GL_COLOR_ATTACHMENT1, GL30.GL_COLOR_ATTACHMENT2, GL30.GL_COLOR_ATTACHMENT3 };
            int[] formats = { GL30.GL_RGBA32F, GL30.GL_RG32I, GL30.GL_RG32UI, GL30.GL_RG32UI, GL30.GL_DEPTH_COMPONENT32F, GL30.GL_R32UI };
            int[] components = { GL11.GL_RGBA, GL30.GL_RG_INTEGER, GL30.GL_RG_INTEGER, GL30.GL_RG_INTEGER, GL11.GL_DEPTH_COMPONENT, GL30.GL_RED_INTEGER };
            int[] types = { GL11.GL_FLOAT, GL11.GL_INT, GL11.GL_UNSIGNED_INT, GL11.GL_UNSIGNED_INT, GL11.GL_FLOAT, GL11.GL_UNSIGNED_INT };
            int[][] result = new int[textures.length + 1][];
            for (int i = 0; i < textures.length; i++) {
                result[i] = new int[PIXELS * (i == 0 ? 4 : i < 4 ? 2 : 1)];
                if (i == 5) Arrays.fill(result[i], 11);
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, textures[i]);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, 0);
                GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, formats[i], WIDTH, HEIGHT, 0, components[i], types[i], result[i]);
                if (i == 5) GL42.glBindImageTexture(0, textures[i], 0, false, 0, GL15.GL_READ_WRITE, formats[i]);
                else GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, i == 4 ? GL30.GL_DEPTH_ATTACHMENT : attachments[i], GL11.GL_TEXTURE_2D, textures[i], 0);
            }
            GL20.glDrawBuffers(attachments);
            assertEquals(GL30.GL_FRAMEBUFFER_COMPLETE, GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER));
            GL11.glEnable(GL11.GL_DEPTH_TEST);
            GL11.glDepthFunc(GL11.GL_ALWAYS);
            GL11.glViewport(1, -1, WIDTH, HEIGHT + 1);
            result[6] = new int[PIXELS * 2];
            Arrays.fill(result[6], 13);
            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, storage);
            GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, result[6], GL15.GL_DYNAMIC_READ);
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 0, storage);
            if (compute != null) {
                GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, pixels);
                GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, (3L + (WIDTH - 1) * HEIGHT * words) * Integer.BYTES, GL15.GL_DYNAMIC_READ);
                GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, VG_FRAGMENT_SSBO_BINDING, pixels);
                attach(replay, GL43.GL_COMPUTE_SHADER, compute);
                use(replay);
                GL20.glUniform2i(GL20.glGetUniformLocation(replay, "_vg_target_size"), WIDTH, HEIGHT + 1);
                GL20.glUniform2i(GL20.glGetUniformLocation(replay, "_vg_viewport_origin"), 1, -1);
                GL20.glUniform2i(GL20.glGetUniformLocation(replay, "_vg_viewport_end"), WIDTH, HEIGHT);
                GL43.glDispatchCompute(1, 1, 1);
                GL42.glMemoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT);
            }
            attach(raster, GL20.GL_VERTEX_SHADER, VERTEX);
            attach(raster, GL20.GL_FRAGMENT_SHADER, fragment);
            use(raster);
            GL11.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 4);
            GL42.glMemoryBarrier(GL42.GL_BUFFER_UPDATE_BARRIER_BIT | GL42.GL_TEXTURE_UPDATE_BARRIER_BIT);
            for (int i = 0; i < textures.length; i++) {
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, textures[i]);
                GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, components[i], types[i], result[i]);
            }
            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, storage);
            GL15.glGetBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0, result[6]);
            assertEquals(Float.floatToIntBits(1), result[0][7]);
            assertEquals(0, result[0][15]);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            return result;
        } finally {
            GL20.glUseProgram(0);
            GL11.glDisable(GL11.GL_DEPTH_TEST);
            GL11.glDepthFunc(GL11.GL_LESS);
            GL11.glViewport(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT);
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, VG_FRAGMENT_SSBO_BINDING, 0);
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 0, 0);
            GL42.glBindImageTexture(0, 0, 0, false, 0, GL15.GL_READ_WRITE, GL30.GL_R32UI);
            GL30.glBindVertexArray(0);
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            GL11.glDeleteTextures(textures);
            GL30.glDeleteFramebuffers(frame);
            GL15.glDeleteBuffers(storage);
            GL15.glDeleteBuffers(pixels);
            GL30.glDeleteVertexArrays(vao);
            GL20.glDeleteProgram(raster);
            GL20.glDeleteProgram(replay);
        }
    }

    private static void use(int program) {
        GL20.glLinkProgram(program);
        assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(program, GL20.GL_LINK_STATUS), () -> GL20.glGetProgramInfoLog(program));
        GL20.glUseProgram(program);
    }

    private static void attach(int program, int stage, String source) {
        int shader = GL20.glCreateShader(stage);
        try {
            GL20.glShaderSource(shader, source);
            GL20.glCompileShader(shader);
            assertEquals(GL11.GL_TRUE, GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS), () -> GL20.glGetShaderInfoLog(shader) + source);
            GL20.glAttachShader(program, shader);
        } finally {
            GL20.glDeleteShader(shader);
        }
    }
}

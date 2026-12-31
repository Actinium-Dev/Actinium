package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class FragmentGradientsGLTest extends GLStateManagerIntegrationFixture {
    private static final int WIDTH = 8;
    private static final int HEIGHT = 7;
    private static final int PIXELS = WIDTH * HEIGHT;
    private static final String VERTEX = """
        #version 460 core
        layout(location=0) noperspective out vec2 tex;
        void main() {
            vec2 p = vec2(1 - (gl_VertexID & 1), 1 - (gl_VertexID >> 1));
            gl_Position = vec4(2.0 * p - 1.0, 0.0, 1.0) * float(gl_VertexID + 1);
            tex = gl_VertexID == 3 ? p + 2.0 : p;
        }
        """;

    private static String fragment(String sample) {
        return """
            #version 460 core
            layout(location=0) noperspective in vec2 uv;
            layout(binding=0) uniform sampler2D sampleTex;
            uniform float scale;
            layout(std430, binding=0) buffer Probe { uint visits[%d]; float values[%d]; };
            layout(location=0) out vec4 color;
            void main() {
                ivec2 p = ivec2(gl_FragCoord.xy) - 1;
                int i = p.y * %d + p.x;
                uint previous = atomicAdd(visits[i], 1u);
                vec2 halfUV = uv * scale;
                {
                    float scale = 8.0;
                    color = %s + float(previous);
                }
                values[p.y * %d + p.x] = color.r;
            }
            """.formatted(PIXELS, PIXELS, WIDTH, sample, WIDTH);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "texture(sampleTex, uv)",
        "texture(sampleTex, uv, 1.0)",
        "textureOffset(sampleTex, halfUV, ivec2(1), -1.0)",
        "texture(sampleTex, halfUV) + texture(sampleTex, halfUV, 1.0)",
        "texture(sampleTex, vec2(p) * 0.125)",
        "texture(sampleTex, (gl_FragCoord.xy - vec2(1.0)) * 0.125)"
    })
    void mipSelectionMatchesRasterAcrossPrimitiveAndViewportEdges(String sample) {
        compare(fragment(sample), false);
    }

    @ParameterizedTest
    @ValueSource(strings = {"texture(sampleTex, uv, 1.0)", "textureOffset(sampleTex, uv, ivec2(1), -1.0)"})
    void standaloneImageWritesKeepMipLevelsWithoutComputingRasterOnlyHelpers(String sample) {
        compare("""
            #version 460 core
            layout(location=0) noperspective in vec2 uv;
            layout(binding=0) uniform sampler2D sampleTex;
            layout(binding=0, r32f) writeonly uniform image2D sink;
            layout(location=0) out vec4 color;
            vec4 shade(vec2 coord) { return texture(sampleTex, coord, 0.5) + dFdx(coord.x); }
            void sharpen(inout vec4 rgb, vec2 p) { rgb -= texture(sampleTex, p) * 0.1; }
            void storePixel() {
                imageStore(sink, ivec2(gl_FragCoord.xy) - 1, %s);
            }
            void main() {
                vec2 p = uv;
                if (gl_FragCoord.x > 2.0) p *= 0.5;
                vec4 lit = shade(p);
                sharpen(lit, p);
                storePixel();
                color = lit;
            }
            """.formatted(sample), true);
    }

    @Test
    void sharedCoordinatesKeepStorageInputsWithoutPullingInColorDerivatives() {
        compare("""
            #version 460 core
            layout(location=0) noperspective in vec2 uv;
            layout(binding=0) uniform sampler2D sampleTex;
            layout(binding=0, r32f) writeonly uniform image2D sink;
            layout(location=0) out vec4 color;
            vec4 shade(in vec2 p) { return vec4(dFdx(p), dFdy(p)); }
            void sampleGain(in vec2 p, out float gain) { gain = p.x < 1.5 ? 2.0 : 3.0; }
            void main() {
                vec2 p = uv;
                color = shade(p);
                float gain;
                sampleGain(p, gain);
                imageStore(sink, ivec2(gl_FragCoord.xy) - 1, texture(sampleTex, p) * gain);
            }
            """, true);
    }

    private static void compare(String source, boolean independent) {
        assumeTrue(GL.getCapabilities().OpenGL46);
        var replay = RwImageStoreExtractor.tryExtractCompositeFragment(source, VERTEX, "composite");
        assertNotNull(replay);
        int words = RwImageStoreExtractor.parseFragmentWords(replay.computeSource());
        assertEquals(independent, words == 0);
        int texture = GL11.glGenTextures();
        int vao = GL30.glGenVertexArrays();
        int storage = GL15.glGenBuffers();
        int pixels = GL15.glGenBuffers();
        try {
            GL30.glBindVertexArray(vao);
            GL11.glViewport(1, 1, WIDTH, HEIGHT);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST_MIPMAP_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            for (int level = 0, size = 64; size > 0; level++, size >>= 1) {
                float[] texels = new float[size * size];
                Arrays.fill(texels, level + 1);
                GL11.glTexImage2D(GL11.GL_TEXTURE_2D, level, GL30.GL_R32F, size, size, 0, GL11.GL_RED, GL11.GL_FLOAT, texels);
            }
            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, pixels);
            GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, (3L + PIXELS * words) * Integer.BYTES, GL15.GL_DYNAMIC_READ);
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, VG_FRAGMENT_SSBO_BINDING, pixels);
            var expected = run(storage, source, false, independent);
            var actual = run(storage, replay.computeSource(), true, independent);
            assertTrue(Float.intBitsToFloat(expected[independent ? 0 : PIXELS]) > 1.0f);
            assertArrayEquals(expected, actual, "per-pixel invocation counts and sampled mip levels");
        } finally {
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, VG_FRAGMENT_SSBO_BINDING, 0);
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 0, 0);
            GL30.glBindVertexArray(0);
            GL30.glDeleteVertexArrays(vao);
            GL15.glDeleteBuffers(pixels);
            GL15.glDeleteBuffers(storage);
            GL11.glDeleteTextures(texture);
            GL11.glViewport(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT);
        }
    }

    @Test
    void refusesCoordinatesModifiedThroughAnOutputParameter() {
        String source = fragment("texture(sampleTex, halfUV)")
            .replace("void main()", "void adjust(inout vec2 p) { p *= p; } void main()")
            .replace("vec2 halfUV = uv * scale;", "vec2 halfUV = uv * scale; adjust(halfUV);");
        assertThrows(IllegalArgumentException.class, () -> RwImageStoreExtractor.tryExtractCompositeFragment(source, VERTEX, "composite"));
    }

    @Test
    void refusesCoordinatesThatWouldRepeatStorageEffects() {
        String source = fragment("texture(sampleTex, uv + float(atomicAdd(visits[i], 1u)))");
        assertThrows(IllegalArgumentException.class, () -> RwImageStoreExtractor.tryExtractCompositeFragment(source, VERTEX, "composite"));
    }

    private static int[] run(int storage, String source, boolean compute, boolean independent) {
        int program = GL20.glCreateProgram();
        int image = independent ? GL11.glGenTextures() : 0;
        int sampled = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        try {
            if (independent) {
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, image);
                GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_R32F, WIDTH, HEIGHT, 0, GL11.GL_RED, GL11.GL_FLOAT, new int[PIXELS]);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
                GL42.glBindImageTexture(0, image, 0, false, 0, GL15.GL_WRITE_ONLY, GL30.GL_R32F);
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, sampled);
            }
            if (!compute) attach(program, GL20.GL_VERTEX_SHADER, VERTEX);
            attach(program, compute ? GL43.GL_COMPUTE_SHADER : GL20.GL_FRAGMENT_SHADER, source);
            GL20.glLinkProgram(program);
            assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(program, GL20.GL_LINK_STATUS), () -> GL20.glGetProgramInfoLog(program));
            GL20.glUseProgram(program);
            GL20.glUniform1f(GL20.glGetUniformLocation(program, "scale"), 0.5f);
            int[] result = new int[PIXELS * 2];
            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, storage);
            GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, result, GL15.GL_DYNAMIC_READ);
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 0, storage);
            if (compute) {
                GL20.glUniform2i(GL20.glGetUniformLocation(program, "_vg_target_size"), WIDTH, HEIGHT);
                GL20.glUniform2i(GL20.glGetUniformLocation(program, "_vg_viewport_origin"), 1, 1);
                GL20.glUniform2i(GL20.glGetUniformLocation(program, "_vg_viewport_end"), WIDTH + 1, HEIGHT + 1);
                GL43.glDispatchCompute((WIDTH + 7) / 8, (HEIGHT + 7) / 8, 1);
            } else {
                GL11.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 4);
            }
            GL42.glMemoryBarrier(GL42.GL_BUFFER_UPDATE_BARRIER_BIT | GL42.GL_TEXTURE_UPDATE_BARRIER_BIT);
            if (independent) {
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, image);
                GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RED, GL11.GL_FLOAT, result);
            } else GL15.glGetBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0, result);
            return result;
        } finally {
            if (independent) {
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, sampled);
                GL42.glBindImageTexture(0, 0, 0, false, 0, GL15.GL_WRITE_ONLY, GL30.GL_R32F);
                GL11.glDeleteTextures(image);
            }
            GL20.glUseProgram(0);
            GL20.glDeleteProgram(program);
        }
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

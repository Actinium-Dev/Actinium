package com.gtnewhorizons.angelica.sdlgpu;

import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NativeOpaqueArrayTest extends MipSamplingFixture {
    @ParameterizedTest
    @EnumSource(Stage.class)
    void independentSamplerArgumentsEvaluateEachIndexAndTheFunctionOnce(Stage stage) {
        overflowTextures(ContextState.MAX_SAMPLERS);
        int program = sampledProgram(stage, """
            layout(binding=0) uniform sampler2D tex[%d];
            uniform int offset;
            vec4 shade(sampler2D a, sampler2D b, sampler2D c, sampler2D d, sampler2D e, sampler2D f, inout int calls) {
                ++calls;
                return vec4(texelFetch(a, ivec2(0), 0).r + 2. * texelFetch(b, ivec2(0), 0).r,
                            texelFetch(c, ivec2(0), 0).r + 2. * texelFetch(d, ivec2(0), 0).r,
                            texelFetch(e, ivec2(0), 0).r + 2. * texelFetch(f, ivec2(0), 0).r, 0);
            }
            vec4 chosen() {
                int i = offset, j = i + 1, k = i + 2, l = i + 3, m = i + 4, n = i + 5, calls = 0;
                vec4 color = shade((tex[i++]), tex[j++], tex[k++], tex[l++], tex[m++], tex[n++], calls);
                color.w = float(100 * calls + i + j + k + l + m + n);
                return color;
            }
            """.formatted(ContextState.MAX_SAMPLERS), "chosen()");
        backend.uniform1i(slot(program, "offset"), 0);
        assertSample(stage, 5, 11, 17, 121);
        backend.uniform1i(slot(program, "offset"), 2);
        assertSample(stage, 11, 17, 23, 133);
    }

    @ParameterizedTest
    @EnumSource(Stage.class)
    void nestedSamplerFieldsKeepOrdinaryUniformsAndFunctionArguments(Stage stage) {
        textures(false);
        int program = sampledProgram(stage, """
            struct Pigment { sampler2D tex[2]; };
            struct Paint { float scale; Pigment layer[2]; };
            uniform Paint paint[2];
            uniform int choice;
            float readRow(sampler2D row[2]) { return texelFetch(row[choice], ivec2(0), 0).r; }
            float readPigment(Pigment p) { return readRow(p.tex); }
            vec4 selected() {
                int i = choice, j = 1 - choice;
                float sampleA = texelFetch(paint[i++].layer[1].tex[j++], ivec2(0), 0).r;
                return vec4(sampleA, readPigment(paint[choice].layer[1]), paint[choice].scale, i + j);
            }
            """, "selected()");
        var uniforms = new HashSet<String>();
        for (int i = 0; i < backend.getProgrami(program, GL20.GL_ACTIVE_UNIFORMS); i++)
            uniforms.add(backend.getActiveUniform(program, i, 128, BufferUtils.createIntBuffer(2)));
        assertEquals(Set.of("choice", "paint[0].scale", "paint[1].scale",
            "paint[0].layer[1].tex[0]", "paint[1].layer[1].tex[0]"), uniforms);
        for (int i = 0; i < 2; i++) {
            String root = "paint[" + i + "]";
            String row = root + ".layer[1].tex";
            assertArray(program, row + "[0]", 2, GL20.GL_SAMPLER_2D);
            assertEquals(-1, backend.getUniformLocation(program, root + ".layer[0].tex"));
            backend.uniform1iv(slot(program, row), BufferUtils.createIntBuffer(2).put(new int[]{2 * i, 2 * i + 1}).flip());
            backend.uniform1f(slot(program, root + ".scale"), 7 + i);
        }
        backend.uniform1i(slot(program, "choice"), 0);
        assertSample(stage, .25f, .125f, 7, 3);
        backend.uniform1i(slot(program, "choice"), 1);
        assertSample(stage, .375f, .5f, 8, 3);
    }

    @Test
    void aliasedSamplerFieldsReadTheLatestImageWrite() {
        int[] images = overflowTextures(2);
        String structShader = """
            #version 460 core
            layout(local_size_x=1) in;
            struct Paint { sampler2D history[2]; };
            uniform Paint paint;
            layout(binding=1, r32f) coherent uniform image2D dst;
            uniform int selected;
            void main() {
                imageStore(dst, ivec2(0), vec4(4));
                memoryBarrierImage();
                imageStore(dst, ivec2(0), texelFetch(paint.history[selected], ivec2(0), 0) + vec4(2));
            }
            """;
        int program = backend.createProgram();
        attach(program, GL43.GL_COMPUTE_SHADER, structShader);
        use(program);
        var pixel = BufferUtils.createByteBuffer(Float.BYTES);
        try {
            backend.bindImageTexture(1, images[1], 0, false, 0, GL15.GL_READ_WRITE, GL30.GL_R32F);
            backend.uniform1iv(slot(program, "paint.history"), BufferUtils.createIntBuffer(2).put(new int[]{0, 1}).flip());
            backend.uniform1i(slot(program, "selected"), 1);
            backend.dispatchCompute(1, 1, 1);
            backend.memoryBarrier(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT);
            backend.getTextureImage(images[1], 0, GL11.GL_RED, GL11.GL_FLOAT, pixel.clear());
            assertEquals(6, pixel.getFloat(0));
        } finally {
            backend.bindImageTexture(1, 0, 0, false, 0, GL15.GL_READ_WRITE, GL30.GL_R32F);
        }
    }

    @ParameterizedTest
    @EnumSource(Stage.class)
    void movedElementsKeepTheirUnitsAcrossUpdatesAndRelinks(Stage stage) {
        int count = ContextState.MAX_SAMPLERS + 1;
        overflowTextures(count + 1);
        int program = sampledProgram(stage, """
            layout(binding=1) uniform sampler2D src[%d];
            uniform int selected;
            """.formatted(count), """
            vec4(texelFetch(src[selected], ivec2(0), 0).r, textureLod(src[0], vec2(.5), 0.).r,
                texelFetch(src[src.length() - 1], ivec2(0), 0).r, 1)
            """);
        assertArray(program, "src[0]", count, GL20.GL_SAMPLER_2D);
        checkUnit(program, "src[1]", 2);
        backend.uniform1i(slot(program, "selected"), 1);
        assertSample(stage, 3, 2, count + 1, 1);
        backend.uniform1iv(slot(program, "src"), BufferUtils.createIntBuffer(2).put(new int[]{3, 4}).flip());
        assertSample(stage, 5, 4, count + 1, 1);
        backend.linkProgram(program);
        assertEquals(GL11.GL_TRUE, backend.getProgrami(program, GL20.GL_LINK_STATUS));
        backend.uniform1i(slot(program, "selected"), 1);
        assertSample(stage, 3, 2, count + 1, 1);
    }

    @Test
    void aliasedComputeReadsUseTheLatestWriteOnBothBindingTypes() {
        int count = ContextState.MAX_SAMPLERS + 1;
        int[] textures = overflowTextures(count);
        int program = backend.createProgram();
        attach(program, GL43.GL_COMPUTE_SHADER, """
            #version 460 core
            layout(local_size_x=1) in;
            layout(binding=0) uniform sampler2D history[%d];
            layout(binding=1, r32f) coherent uniform image2D dst;
            uniform int selected;
            void main() {
                imageStore(dst, ivec2(0), vec4(7));
                memoryBarrierImage();
                imageStore(dst, ivec2(0), texelFetch(history[selected], ivec2(0), 0) + vec4(3));
            }
            """.formatted(count));
        use(program);
        var pixel = BufferUtils.createByteBuffer(Float.BYTES);
        try {
            for (int i = 0; i < 2; i++) {
                backend.bindImageTexture(1, textures[i], 0, false, 0, GL15.GL_READ_WRITE, GL30.GL_R32F);
                backend.uniform1i(slot(program, "selected"), i);
                backend.dispatchCompute(1, 1, 1);
                backend.memoryBarrier(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT);
                backend.getTextureImage(textures[i], 0, GL11.GL_RED, GL11.GL_FLOAT, pixel.clear());
                assertEquals(10, pixel.getFloat(0));
            }
        } finally {
            backend.bindImageTexture(1, 0, 0, false, 0, GL15.GL_READ_WRITE, GL30.GL_R32F);
        }
    }

    @Test
    void excessFilteredSamplersFailAtLink() {
        int program = backend.createProgram();
        try {
            attach(program, GL43.GL_COMPUTE_SHADER, """
                #version 460 core
                layout(local_size_x=1) in;
                uniform sampler2D src[%d];
                uniform int selected;
                layout(std430, binding=0) buffer Result { vec4 result; };
                void main() { result = textureLod(src[selected], vec2(.5), 0.); }
                """.formatted(ContextState.MAX_SAMPLERS + 1));
            backend.linkProgram(program);
            assertEquals(GL11.GL_FALSE, backend.getProgrami(program, GL20.GL_LINK_STATUS));
            String reason = backend.getProgramInfoLog(program, 4096);
            assertTrue(reason.contains("samplers") && reason.contains("limit"), reason);
        } finally {
            backend.deleteProgram(program);
        }
    }

    private int[] overflowTextures(int count) {
        colorTarget();
        int[] textures = new int[count];
        for (int i = 0; i < count; i++) {
            backend.activeTexture(GL13.GL_TEXTURE0 + i);
            textures[i] = texture(TARGET);
            backend.texParameteri(TARGET, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            backend.texImage2D(TARGET, 0, GL30.GL_R32F, 1, 1, 0, GL11.GL_RED, GL11.GL_FLOAT,
                BufferUtils.createByteBuffer(Float.BYTES).putFloat(i + 1).flip());
        }
        backend.activeTexture(GL13.GL_TEXTURE0);
        return textures;
    }

    @ParameterizedTest
    @EnumSource(Stage.class)
    void samplerUnitsSurviveSparseUseBulkUploadsAndRelinking(Stage stage) {
        textures(false);
        int program = sampledProgram(stage, """
            const int n = 1 + 2;
            layout(binding = 1) uniform sampler2D bitand[n];
            uniform sampler2D adjacent, src[2];
            """, """
            vec4(texelFetch(bitand[n - 2], ivec2(0), 0).r, texelFetch(src[1], ivec2(0), 0).r,
                 texelFetch(adjacent, ivec2(0), 0).r, texelFetch(src[0], ivec2(0), 0).r)
            """);
        int first = checkUnit(program, "bitand", 1);
        assertEquals(first, checkUnit(program, "bitand[0]", 1));
        checkUnit(program, "bitand[1]", 2);
        checkUnit(program, "bitand[2]", 3);
        checkUnit(program, "src[1]", 0);
        assertArray(program, "bitand[0]", 3, GL20.GL_SAMPLER_2D);
        assertArray(program, "src[0]", 2, GL20.GL_SAMPLER_2D);
        assertEquals(-1, backend.getUniformLocation(program, "src[2]"));
        assertEquals(-1, backend.getUniformLocation(program, "bitand[01]"));
        assertSample(stage, .375f, .125f, .125f, .125f);
        var units = BufferUtils.createIntBuffer(3).put(new int[]{-1, 3, 1}).flip().position(1);
        backend.uniform1iv(first, units);
        backend.uniform1iv(slot(program, "src"), units);
        assertEquals(1, units.position());
        assertSample(stage, .25f, .25f, .125f, .5f);
        backend.linkProgram(program);
        assertEquals(GL11.GL_TRUE, backend.getProgrami(program, GL20.GL_LINK_STATUS));
        assertSample(stage, .375f, .125f, .125f, .125f);
    }

    @ParameterizedTest
    @EnumSource(Stage.class)
    void dynamicArgumentsRespectShortCircuitAndEvaluateEachIndexOnce(Stage stage) {
        textures(false);
        int program = sampledProgram(stage, """
            layout(binding=1) uniform sampler2D a[2];
            layout(binding=2) uniform sampler2D b[2];
            uniform int choice;
            vec2 pairOf(sampler2D left, sampler2D right, int extra) {
                return vec2(texelFetch(left, ivec2(0), 0).r, texelFetch(right, ivec2(0), 0).r) + float(extra);
            }
            vec4 selected() {
                int i = choice, j = 1 - choice, n = 0;
                if (choice < 0 && texelFetch(a[i++], ivec2(0), 0).r > 0.) ++n;
                vec2 values = pairOf((a)[i++], b[j++], n++);
                for (int k = 0; k < a.length(); ++k) values.x += texelFetch(a[k], ivec2(0), 0).r;
                return vec4(values, i + j, n);
            }
            """, "selected()");
        backend.uniform1i(slot(program, "choice"), 0);
        assertSample(stage, .875f, .5f, 3, 1);
        backend.uniform1i(slot(program, "choice"), 1);
        assertSample(stage, 1, .375f, 3, 1);
    }

    @ParameterizedTest
    @EnumSource(Stage.class)
    void multidimensionalArraysExposeActiveRowsAndKeepTheDeclaredStride(Stage stage) {
        textures(false);
        int program = sampledProgram(stage, """
            layout(binding=0) uniform sampler2D layers[2][2];
            uniform int selected;
            vec4 readRow(sampler2D row[2]) {
                return vec4(texelFetch(row[selected], ivec2(0), 0).r, row.length(), 0, 1);
            }
            """, "readRow(layers[1])");
        assertEquals(-1, backend.getUniformLocation(program, "layers"));
        assertEquals(-1, backend.getUniformLocation(program, "layers[0]"));
        int row = checkUnit(program, "layers[1]", 2);
        assertEquals(row, slot(program, "layers[1][0]"));
        checkUnit(program, "layers[1][1]", 3);
        assertArray(program, "layers[1][0]", 2, GL20.GL_SAMPLER_2D);
        backend.uniform1i(slot(program, "selected"), 1);
        assertSample(stage, .5f, 2, 0, 1);
        backend.uniform1iv(row, BufferUtils.createIntBuffer(2).put(new int[]{1, 0}).flip());
        assertSample(stage, .125f, 2, 0, 1);
    }

    @ParameterizedTest
    @EnumSource(Stage.class)
    void readonlyImagesFollowTheSelectedImageUnit(Stage stage) {
        textures(true);
        try {
            int program = sampledProgram(stage, """
                layout(binding=2, r32f) uniform readonly image2D source[2];
                layout(r32f) uniform readonly image2D adjacent;
                uniform int choice;
                """, """
                vec4(imageLoad(source[choice], ivec2(0)).r, imageLoad(adjacent, ivec2(0)).r,
                     imageSize(source[1 - choice]))
                """);
            assertArray(program, "source[0]", 2, GL42.GL_IMAGE_2D);
            int slot = checkUnit(program, "source", 2);
            checkUnit(program, "source[1]", 3);
            backend.uniform1i(slot(program, "choice"), 1);
            assertSample(stage, .5f, .125f, 1, 1);
            backend.uniform1iv(slot, BufferUtils.createIntBuffer(2).put(new int[]{2, 1}).flip());
            assertSample(stage, .25f, .125f, 1, 1);
        } finally {
            for (int i = 0; i < 4; i++) backend.bindImageTexture(i, 0, 0, false, 0, GL15.GL_READ_ONLY, GL30.GL_R32F);
        }
    }

    @Test
    void sampledImagesSharingStorageFollowTheSelectedTexture() {
        int[] images = new int[2];
        var pixel = BufferUtils.createByteBuffer(Float.BYTES);
        try {
            for (int i = 0; i < images.length; ++i) {
                backend.activeTexture(GL13.GL_TEXTURE0 + i);
                images[i] = texture(TARGET);
                backend.texParameteri(TARGET, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
                backend.texImage2D(TARGET, 0, GL30.GL_R32F, 1, 1, 0, GL11.GL_RED, GL11.GL_FLOAT,
                    pixel.clear().putFloat(10 + i).flip());
                backend.bindImageTexture(1 + i, images[i], 0, false, 0, GL15.GL_READ_WRITE, GL30.GL_R32F);
            }
            int program = backend.createProgram();
            attach(program, GL43.GL_COMPUTE_SHADER, """
                #version 460 core
                layout(local_size_x=1) in;
                layout(binding=0) uniform sampler2D history[2];
                layout(binding=1, r32f) coherent uniform image2D dst[2];
                uniform int selected;
                void main() {
                    imageStore(dst[selected], ivec2(0), vec4(4));
                    memoryBarrierImage();
                    imageStore(dst[selected], ivec2(0), texelFetch(history[selected], ivec2(0), 0) + vec4(2));
                }
                """);
            use(program);
            backend.uniform1i(slot(program, "selected"), 1);
            backend.dispatchCompute(1, 1, 1);
            backend.memoryBarrier(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT);
            backend.getTextureImage(images[0], 0, GL11.GL_RED, GL11.GL_FLOAT, pixel.clear());
            assertEquals(10, pixel.getFloat(0));
            backend.getTextureImage(images[1], 0, GL11.GL_RED, GL11.GL_FLOAT, pixel.clear());
            assertEquals(6, pixel.getFloat(0));
        } finally {
            backend.activeTexture(GL13.GL_TEXTURE0);
            for (int i = 1; i <= images.length; ++i)
                backend.bindImageTexture(i, 0, 0, false, 0, GL15.GL_READ_WRITE, GL30.GL_R32F);
        }
    }

    @ParameterizedTest
    @EnumSource(Stage.class)
    void unsignedSamplerElementsPreserveTheirIntegerTexels(Stage stage) {
        colorTarget();
        for (int i = 0; i < 2; ++i) {
            backend.activeTexture(GL13.GL_TEXTURE0 + i);
            texture(TARGET);
            backend.texParameteri(TARGET, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            backend.texImage2D(TARGET, 0, GL30.GL_R32UI, 1, 1, 0, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT,
                BufferUtils.createByteBuffer(Integer.BYTES).putInt(0x8000000A + i).flip());
        }
        backend.activeTexture(GL13.GL_TEXTURE0);
        int program = sampledProgram(stage, """
            layout(binding=0) uniform usampler2D pixels[2];
            uniform int selected;
            """, """
            vec4(texelFetch(pixels[selected], ivec2(0), 0).r - 0x80000000u,
                 texelFetch(pixels[1 - selected], ivec2(0), 0).r >> 31, textureSize(pixels[selected], 0))
            """);
        assertArray(program, "pixels[0]", 2, GL30.GL_UNSIGNED_INT_SAMPLER_2D);
        backend.uniform1i(slot(program, "selected"), 1);
        assertSample(stage, 11, 1, 1, 1);
        backend.uniform1i(slot(program, "selected"), 0);
        assertSample(stage, 10, 1, 1, 1);
    }

    @Test
    void imageWritesAndAtomicOperationsAffectOnlyTheSelectedElement() {
        int program = backend.createProgram();
        attach(program, GL43.GL_COMPUTE_SHADER, """
            #version 460 core
            layout(local_size_x=1) in;
            layout(binding=1, r32ui) uniform uimage2D counters[2];
            layout(binding=3, r32ui) uniform writeonly uimage2D outputTex[2];
            uniform int selected;
            void main() {
                int i = selected;
                uint v = imageAtomicAdd(counters[i++], ivec2(0), 3u);
                imageStore(outputTex[1 - selected], ivec2(0), uvec4(v + 2u * uint(i)));
            }
            """);
        use(program);
        int[] textures = new int[4];
        var pixel = BufferUtils.createByteBuffer(Integer.BYTES);
        try {
            for (int i = 0; i < textures.length; i++) {
                textures[i] = texture(TARGET);
                backend.texImage2D(TARGET, 0, GL30.GL_R32UI, 1, 1, 0, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT,
                    pixel.clear().putInt(10 + i).flip());
                backend.bindImageTexture(1 + i, textures[i], 0, false, 0,
                    i < 2 ? GL15.GL_READ_WRITE : GL15.GL_WRITE_ONLY, GL30.GL_R32UI);
            }
            assertArray(program, "counters[0]", 2, GL42.GL_UNSIGNED_INT_IMAGE_2D);
            checkUnit(program, "outputTex[1]", 4);
            backend.uniform1i(slot(program, "selected"), 1);
            backend.dispatchCompute(1, 1, 1);
            backend.memoryBarrier(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT);
            int[] expected = {10, 14, 15, 13};
            for (int i = 0; i < textures.length; i++) {
                backend.getTextureImage(textures[i], 0, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT, pixel.clear());
                assertEquals(expected[i], pixel.getInt(0));
            }
        } finally {
            for (int i = 1; i <= textures.length; i++)
                backend.bindImageTexture(i, 0, 0, false, 0, GL15.GL_READ_WRITE, GL30.GL_R32UI);
        }
    }

    @Test
    void explicitLodCanSelectDifferentTexturesInAdjacentFragments() {
        colorTarget();
        for (int i = 0; i < 2; ++i) {
            backend.activeTexture(GL13.GL_TEXTURE0 + i);
            int id = texture(TARGET);
            backend.texStorage2D(TARGET, 2, GL30.GL_R32F, 2, 2);
            backend.textureSubImage2D(id, 0, 0, 0, 2, 2, GL11.GL_RED, GL11.GL_FLOAT,
                BufferUtils.createByteBuffer(4 * Float.BYTES));
            backend.textureSubImage2D(id, 1, 0, 0, 1, 1, GL11.GL_RED, GL11.GL_FLOAT,
                BufferUtils.createByteBuffer(Float.BYTES).putFloat((i + 1) * .25f).flip());
        }
        backend.activeTexture(GL13.GL_TEXTURE0);
        String vertex = """
            #version 460 core
            layout(location=0) in vec2 position;
            void main() { gl_Position = vec4(position, 0, 1); }
            """;
        String fragment = """
            #version 460 core
            #extension GL_EXT_nonuniform_qualifier : require
            layout(binding=0) uniform sampler2D src[2];
            out vec4 color;
            void main() { color = textureLod(src[nonuniformEXT(int(gl_FragCoord.x))], vec2(.5), 1.0); }
            """;
        int program = backend.createProgram();
        attach(program, GL20.GL_VERTEX_SHADER, vertex);
        attach(program, GL20.GL_FRAGMENT_SHADER, fragment);
        use(program);
        backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
        var pixels = BufferUtils.createByteBuffer(8 * Float.BYTES);
        backend.readPixels(0, 0, 2, 1, GL11.GL_RGBA, GL11.GL_FLOAT, pixels);
        assertEquals(.25f, pixels.getFloat(0));
        assertEquals(.5f, pixels.getFloat(4 * Float.BYTES));
    }

    @Test
    void nonUniformSamplingPreservesGradientsAndEvaluatesArgumentsOnce() {
        colorTarget();
        for (int i = 0; i < 2; ++i) {
            backend.activeTexture(GL13.GL_TEXTURE0 + i);
            int id = texture(TARGET);
            backend.texStorage2D(TARGET, 5, GL30.GL_R32F, 16, 16);
            for (int level = 0; level < 5; level++) {
                int size = 16 >> level;
                var data = BufferUtils.createByteBuffer(size * size * Float.BYTES);
                for (int n = 0; n < size * size; n++) data.putFloat(10 * i + level);
                backend.textureSubImage2D(id, level, 0, 0, size, size, GL11.GL_RED, GL11.GL_FLOAT, data.flip());
            }
        }
        backend.activeTexture(GL13.GL_TEXTURE0);
        String lodVertex = """
            #version 460 core
            layout(location=0) in vec2 position;
            void main() { gl_Position = vec4(position, 0, 1); }
            """;
        String lodFragment = """
            #version 460 core
            #extension GL_EXT_nonuniform_qualifier : require
            layout(binding=0) uniform sampler2D src[2];
            out vec4 color;
            vec2 coord(inout int calls) { ++calls; return gl_FragCoord.xy * 0.25; }
            float bias(inout int calls) { ++calls; return 1.; }
            void main() {
                nonuniformEXT int x = int(gl_FragCoord.x);
                int i = x, calls = 0;
                float a = textureOffset(src[nonuniformEXT(i++)], coord(calls), ivec2(1,0), bias(calls)).r;
                float b = textureProj(src[x], vec3(coord(calls), 1.)).r;
                vec2 level = textureQueryLod(src[nonuniformEXT(x)], coord(calls));
                color = vec4(a, b, level.x, calls + i - x);
            }
            """;
        int program = backend.createProgram();
        attach(program, GL20.GL_VERTEX_SHADER, lodVertex);
        attach(program, GL20.GL_FRAGMENT_SHADER, lodFragment);
        use(program);
        backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
        var pixels = BufferUtils.createByteBuffer(8 * Float.BYTES);
        backend.readPixels(0, 0, 2, 1, GL11.GL_RGBA, GL11.GL_FLOAT, pixels);
        for (int x = 0; x < 2; x++) {
            int offset = x * 4 * Float.BYTES;
            assertEquals(3 + 10 * x, pixels.getFloat(offset));
            assertEquals(2 + 10 * x, pixels.getFloat(offset + Float.BYTES));
            assertEquals(2, pixels.getFloat(offset + 2 * Float.BYTES), .001f);
            assertEquals(5, pixels.getFloat(offset + 3 * Float.BYTES));
        }
    }

    @Test
    void stagesSharePrewarmedUnitsWithImplicitLodAndAnArrayOverload(@TempDir Path directory) {
        textures(false);
        String vertex = """
            #version 460 core
            layout(location=0) in vec2 position;
            layout(binding=2) uniform sampler2D src[2];
            flat out float value;
            void main() { gl_Position = vec4(position, 0, 1); value = texelFetch(src[0], ivec2(0), 0).r; }
            """;
        String fragment = """
            #version 460 core
            uniform sampler2D src[2];
            uniform int selected;
            float sampleAt(sampler2D[2]);
            float sampleAt(sampler2D a, sampler2D b) { return texture(a, vec2(.5)).r + texture(b, vec2(.5)).r; }
            float sampleAt(sampler2D a[2]) { return texture(a[selected], gl_FragCoord.xy).r; }
            flat in float value;
            out vec4 color;
            void main() { color = vec4(value, sampleAt(src), sampleAt(src[0], src[1]), 1); }
            """;
        try {
            ShaderDiskCache.configure(directory, "opaque-arrays");
            for (int i = 0; i < 2; i++) {
                ShaderManager.clearPrewarmCache();
                ShaderManager.prewarmSpirv(vertex, GL20.GL_VERTEX_SHADER);
                ShaderManager.prewarmSpirv(fragment, GL20.GL_FRAGMENT_SHADER);
                int program = backend.createProgram();
                attach(program, GL20.GL_VERTEX_SHADER, vertex);
                attach(program, GL20.GL_FRAGMENT_SHADER, fragment);
                use(program);
                backend.uniform1i(slot(program, "selected"), 1);
                assertSample(Stage.FRAGMENT, .375f, .5f, .875f, 1);
            }
        } finally {
            ShaderManager.clearPrewarmCache();
            ShaderDiskCache.resetForTesting();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"src[3]", "src", "src[2][2]"})
    void mismatchedArrayDeclarationsFailLink(String name) {
        int program = backend.createProgram();
        try {
            attach(program, GL20.GL_VERTEX_SHADER, """
                #version 460 core
                uniform sampler2D src[2];
                void main() { gl_Position = texelFetch(src[0], ivec2(0), 0); }
                """);
            String use = name.equals("src") ? name : name.equals("src[3]") ? "src[0]" : "src[0][0]";
            attach(program, GL20.GL_FRAGMENT_SHADER, """
                #version 460 core
                uniform sampler2D %s;
                out vec4 color;
                void main() { color = texelFetch(%s, ivec2(0), 0); }
                """.formatted(name, use));
            backend.linkProgram(program);
            assertEquals(GL11.GL_FALSE, backend.getProgrami(program, GL20.GL_LINK_STATUS));
        } finally {
            backend.deleteProgram(program);
        }
    }

    private void textures(boolean images) {
        colorTarget();
        for (int i = 0; i < 4; i++) {
            backend.activeTexture(GL13.GL_TEXTURE0 + i);
            int id = texture(TARGET);
            backend.texParameteri(TARGET, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            backend.texImage2D(TARGET, 0, GL30.GL_R32F, 1, 1, 0, GL11.GL_RED, GL11.GL_FLOAT,
                BufferUtils.createByteBuffer(Float.BYTES).putFloat((i + 1) * .125f).flip());
            if (images) backend.bindImageTexture(i, id, 0, false, 0, GL15.GL_READ_ONLY, GL30.GL_R32F);
        }
        backend.activeTexture(GL13.GL_TEXTURE0);
    }

    private int slot(int program, String name) {
        int location = backend.getUniformLocation(program, name);
        assertTrue(location >= 0, name);
        return location;
    }

    private int checkUnit(int program, String name, int expected) {
        int location = slot(program, name);
        var value = BufferUtils.createIntBuffer(1).put(0, -1);
        backend.getUniformiv(program, location, value);
        assertEquals(expected, value.get(0), name);
        return location;
    }

    private void assertArray(int program, String name, int size, int type) {
        var info = BufferUtils.createIntBuffer(2);
        for (int i = 0; i < backend.getProgrami(program, GL20.GL_ACTIVE_UNIFORMS); i++) {
            if (!name.equals(backend.getActiveUniform(program, i, 128, info))) continue;
            assertEquals(size, info.get(0));
            assertEquals(type, info.get(1));
            return;
        }
        throw new AssertionError(name);
    }
}

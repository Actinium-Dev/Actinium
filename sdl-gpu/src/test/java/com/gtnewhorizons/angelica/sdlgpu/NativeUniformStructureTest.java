package com.gtnewhorizons.angelica.sdlgpu;

import com.gtnewhorizons.angelica.glsm.backend.VertexWriteReplaySetup;
import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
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
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.function.IntSupplier;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NativeUniformStructureTest extends MipSamplingFixture {
    private record Uniform(int size, int type) {}

    private static VertexWriteReplaySetup replaySetup(int twin, int image) {
        return new VertexWriteReplaySetup(twin, new String[0], new int[0], new IntSupplier[]{() -> image}, 1,
            new String[0], new int[0], new IntSupplier[0], new IntSupplier[0], 16, 4, 20);
    }

    @ParameterizedTest
    @ValueSource(strings = {"uniform float bitand; void main(){color = vec4(bitand);}",
        "uniform sampler2D bitand; void main(){color = texture(bitand, vec2(0));}"})
    void replayRejectsIncompatibleGraphicsUniforms(String fragment) {
        int twin = backend.createProgram();
        attach(twin, GL43.GL_COMPUTE_SHADER, """
            #version 430 core
            layout(local_size_x=64) in;
            layout(binding=0, rgba32f) writeonly uniform image2D result;
            uniform ivec4 _vg_draw;
            uniform int _vg_invocationBase, bitand;
            void main() { imageStore(result, ivec2(_vg_invocationBase, _vg_draw.x), vec4(bitand)); }
            """);
        use(twin);
        int graphics = backend.createProgram();
        try {
            attach(graphics, GL20.GL_VERTEX_SHADER, "#version 430 core\nvoid main(){gl_Position = vec4(1);}");
            attach(graphics, GL20.GL_FRAGMENT_SHADER, "#version 430 core\nout vec4 color;\n" + fragment);
            backend.setVertexWriteReplay(graphics, replaySetup(twin, texture(TARGET)));
            backend.linkProgram(graphics);
            assertEquals(GL11.GL_FALSE, backend.getProgrami(graphics, GL20.GL_LINK_STATUS));
            assertTrue(backend.getProgramInfoLog(graphics, 4096).contains("bitand"));
            backend.setVertexWriteReplay(graphics, null);
            backend.linkProgram(graphics);
            assertEquals(GL11.GL_TRUE, backend.getProgrami(graphics, GL20.GL_LINK_STATUS));
        } finally {
            backend.deleteProgram(graphics);
        }
    }

    @Test
    void prewarmedVertexReplayRestoresOnlyTheFieldsReadByImageWrites(@TempDir Path directory) {
        colorTarget();
        int image = texture(TARGET);
        var pixels = BufferUtils.createByteBuffer(8 * Float.BYTES);
        backend.texImage2D(TARGET, 0, GL30.GL_RGBA32F, 2, 1, 0, GL11.GL_RGBA, GL11.GL_FLOAT, pixels);
        String declarations = """
            uniform int frameCounter = 3;
            uniform int values[2], unused, _vg_hue;
            struct Info { int value; mat2 basis; bvec2 bitand[2]; float gain; };
            uniform Info info;
            """;
        String vertex = "#version 430 core\n" + declarations + """
            layout(location=0) in vec2 position;
            void main() { gl_Position = vec4(position, 0, 1); }
            """;
        String fragment = """
            #version 430 core
            uniform int column;
            out vec4 color;
            void main() { color = vec4(column); }
            """;
        String compute = "#version 430 core\n" + declarations + """
            layout(local_size_x=64) in;
            layout(binding=0, rgba32f) writeonly uniform image2D result;
            uniform ivec4 _vg_draw;
            uniform int _vg_invocationBase, column;
            void main() {
                if (int(gl_GlobalInvocationID.x) + _vg_invocationBase != 0 || _vg_draw.y == 0) return;
                imageStore(result, ivec2(column, 0), vec4(frameCounter, values[1], info.value + _vg_hue,
                    info.basis[1][0] + dot(vec2(info.bitand[1]), vec2(1, 2))));
            }
            """;
        int graphics = backend.createProgram();
        try {
            ShaderDiskCache.configure(directory, "vertex-replay");
            for (int pass = 0; pass < 2; pass++) {
                ShaderManager.clearPrewarmCache();
                ShaderManager.prewarmSpirv(vertex, GL20.GL_VERTEX_SHADER);
                ShaderManager.prewarmSpirv(fragment, GL20.GL_FRAGMENT_SHADER);
                ShaderManager.prewarmSpirv(compute, GL43.GL_COMPUTE_SHADER);
            }
            int twin = backend.createProgram();
            attach(twin, GL43.GL_COMPUTE_SHADER, compute);
            use(twin);
            backend.setVertexWriteReplay(graphics, replaySetup(twin, image));
            attach(graphics, GL20.GL_VERTEX_SHADER, vertex);
            attach(graphics, GL20.GL_FRAGMENT_SHADER, fragment);
            use(graphics);
            var integer = new Uniform(1, GL11.GL_INT);
            assertEquals(Map.of("column", integer, "frameCounter", integer, "values[0]", new Uniform(2, GL11.GL_INT),
                "_vg_hue", integer, "info.value", integer, "info.basis", new Uniform(1, GL20.GL_FLOAT_MAT2),
                "info.bitand[0]", new Uniform(2, GL20.GL_BOOL_VEC2)), activeUniforms(graphics));
            for (String name : new String[]{"_vg_draw", "_vg_invocationBase", "unused", "info.gain", "values[2]"})
                assertEquals(-1, backend.getUniformLocation(graphics, name), name);
            backend.uniform1i(slot(graphics, "frameCounter"), 37);
            backend.uniform1i(slot(graphics, "values[1]"), 7);
            backend.uniform1i(slot(graphics, "info.value"), 8);
            backend.uniformMatrix2(slot(graphics, "info.basis"), false,
                BufferUtils.createFloatBuffer(4).put(new float[]{0, 0, 7, 0}).flip());
            backend.uniform2f(slot(graphics, "info.bitand[1]"), -0f, -.25f);
            backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
            backend.uniform1i(slot(graphics, "column"), 1);
            backend.uniform1i(slot(graphics, "_vg_hue"), 12);
            backend.uniform1i(slot(graphics, "values[1]"), 5);
            backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
            backend.memoryBarrier(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT);
            backend.getTextureImage(image, 0, GL11.GL_RGBA, GL11.GL_FLOAT, pixels.clear());
            var result = new float[8];
            pixels.rewind().asFloatBuffer().get(result);
            assertArrayEquals(new float[]{37, 7, 8, 9, 37, 5, 20, 9}, result);
            backend.linkProgram(graphics);
            assertEquals(GL11.GL_TRUE, backend.getProgrami(graphics, GL20.GL_LINK_STATUS));
            backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
            backend.memoryBarrier(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT);
            backend.getTextureImage(image, 0, GL11.GL_RGBA, GL11.GL_FLOAT, pixels.clear());
            pixels.rewind().asFloatBuffer().get(result);
            assertArrayEquals(new float[]{3, 0, 0, 0, 37, 5, 20, 9}, result);
            backend.setVertexWriteReplay(graphics, null);
            backend.linkProgram(graphics);
            assertEquals(Map.of("column", integer), activeUniforms(graphics));
        } finally {
            backend.setVertexWriteReplay(graphics, null);
            ShaderManager.clearPrewarmCache();
            ShaderDiskCache.resetForTesting();
        }
    }

    @ParameterizedTest
    @EnumSource(Stage.class)
    void singleElementResourceArraysShareBaseAndIndexedBindings(Stage stage) {
        int large = images(GL30.GL_R32F);
        int small = texture(TARGET);
        backend.texImage2D(TARGET, 0, GL30.GL_R32F, 1, 1, 0, GL11.GL_RED, GL11.GL_FLOAT,
            BufferUtils.createByteBuffer(4).putFloat(.25f).flip());
        backend.activeTexture(GL13.GL_TEXTURE2);
        backend.bindTexture(TARGET, large);
        backend.activeTexture(GL13.GL_TEXTURE0);
        int program = sampledProgram(stage, """
            uniform sampler2D[1] layers;
            struct Material { sampler2D detail[1]; };
            uniform Material paint;
            layout(r32f) readonly uniform image2D source[1];
            layout(r32f) readonly uniform image2D[1] mirror;
            """, """
            vec4(texelFetch(layers[0], ivec2(0), 0).r, texelFetch(paint.detail[0], ivec2(0), 0).r,
                imageLoad(source[0], ivec2(0)).r + imageSize((mirror)[0]).x,
                imageLoad((mirror[0]), ivec2(0)).r + imageSize(source[0]).x)
            """);
        var sampler = new Uniform(1, GL20.GL_SAMPLER_2D);
        var image = new Uniform(1, GL42.GL_IMAGE_2D);
        var expected = Map.of("layers[0]", sampler, "paint.detail[0]", sampler, "source[0]", image, "mirror[0]", image);
        assertEquals(expected, activeUniforms(program));
        for (String base : new String[]{"layers", "paint.detail", "source", "mirror"}) {
            assertEquals(slot(program, base), slot(program, base + "[0]"));
            assertEquals(-1, backend.getUniformLocation(program, base + "[1]"));
        }
        backend.bindImageTexture(0, small, 0, false, 0, GL15.GL_READ_ONLY, GL30.GL_R32F);
        backend.bindImageTexture(1, large, 0, false, 0, GL15.GL_READ_ONLY, GL30.GL_R32F);
        try {
            var units = BufferUtils.createIntBuffer(3).put(new int[]{0, 2, 1}).flip();
            backend.uniform1iv(slot(program, "layers"), units.position(1));
            assertEquals(1, units.position());
            backend.uniform1iv(slot(program, "source[0]"), units.position(2));
            assertEquals(GL11.GL_NO_ERROR, backend.getError());
            assertSample(stage, .875f, .25f, 1.875f, 8.25f);
            backend.uniform1i(slot(program, "layers[0]"), 0);
            backend.uniform1iv(slot(program, "paint.detail"), units.position(1));
            backend.uniform1i(slot(program, "source"), 0);
            backend.uniform1i(slot(program, "mirror[0]"), 1);
            assertSample(stage, .25f, .875f, 8.25f, 1.875f);
            backend.linkProgram(program);
            assertEquals(GL11.GL_TRUE, backend.getProgrami(program, GL20.GL_LINK_STATUS));
            assertEquals(expected, activeUniforms(program));
            assertSample(stage, .25f, .25f, 1.25f, 1.25f);
        } finally {
            for (int i = 0; i < 2; i++) backend.bindImageTexture(i, 0, 0, false, 0, GL15.GL_READ_ONLY, GL30.GL_R32F);
        }
    }

    @ParameterizedTest
    @EnumSource(Stage.class)
    void splitSamplerArraysKeepEachStructElementIndependent(Stage stage) {
        images(GL30.GL_R32F);
        backend.activeTexture(GL13.GL_TEXTURE2);
        texture(TARGET);
        backend.texImage2D(TARGET, 0, GL30.GL_R32F, 1, 1, 0, GL11.GL_RED, GL11.GL_FLOAT,
            BufferUtils.createByteBuffer(4).putFloat(.25f).flip());
        backend.activeTexture(GL13.GL_TEXTURE0);
        int program = sampledProgram(stage, """
            struct Paint { sampler2D tex[2]; };
            uniform Paint paint[2];
            """, """
            vec4(texelFetch(paint[1].tex[1], ivec2(0), 0).r, texelFetch(paint[0].tex[1], ivec2(0), 0).r,
                texelFetch(paint[1].tex[0], ivec2(0), 0).r, texelFetch(paint[0].tex[0], ivec2(0), 0).r)
            """);
        var samplers = new Uniform(2, GL20.GL_SAMPLER_2D);
        var expected = Map.of("paint[0].tex[0]", samplers, "paint[1].tex[0]", samplers);
        assertEquals(expected, activeUniforms(program));
        int first = slot(program, "paint[0].tex");
        int second = slot(program, "paint[1].tex");
        assertEquals(first, slot(program, "paint[0].tex[0]"));
        assertEquals(second, slot(program, "paint[1].tex[0]"));
        for (String name : new String[]{"paint.tex", "paint[1].tex[2]", "paint[0].tex[0][0]", "paint[0].tex[01]"})
            assertEquals(-1, backend.getUniformLocation(program, name), name);
        var units = BufferUtils.createIntBuffer(4).put(new int[]{-1, 2, 0, -1}).flip().position(1);
        backend.uniform1iv(first, units);
        backend.uniform1iv(slot(program, "paint[1].tex[1]"), units);
        assertEquals(1, units.position());
        assertEquals(GL11.GL_NO_ERROR, backend.getError());
        assertSample(stage, .25f, .875f, .875f, .25f);
        backend.uniform1iv(second, units.put(2, backend.getInteger(GL20.GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS)));
        assertEquals(GL11.GL_INVALID_VALUE, backend.getError());
        assertSample(stage, .25f, .875f, .875f, .25f);
        backend.uniform1i(slot(program, "paint[0].tex[1]"), 2);
        backend.uniform1iv(second, units.put(2, 0));
        assertSample(stage, .875f, .25f, .25f, .25f);
        backend.linkProgram(program);
        assertEquals(GL11.GL_TRUE, backend.getProgrami(program, GL20.GL_LINK_STATUS));
        assertEquals(expected, activeUniforms(program));
        assertSample(stage, .875f, .875f, .875f, .875f);
    }

    @ParameterizedTest
    @EnumSource(Stage.class)
    void sparseSamplerUseKeepsAllElementsOfTheActiveField(Stage stage) {
        images(GL30.GL_R32F);
        backend.activeTexture(GL13.GL_TEXTURE3);
        backend.bindTexture(TARGET, 0);
        backend.activeTexture(GL13.GL_TEXTURE0);
        int program = sampledProgram(stage, """
            struct Paint { sampler2D bitand[4]; sampler2D unused[2]; };
            uniform Paint paint;
            """, "texelFetch(paint.bitand[2], ivec2(0), 0)");
        assertEquals(Map.of("paint.bitand[0]", new Uniform(4, GL20.GL_SAMPLER_2D)), activeUniforms(program));
        assertEquals(-1, backend.getUniformLocation(program, "paint.unused"));
        var units = BufferUtils.createIntBuffer(4).put(new int[]{3, 3, 0, 3}).flip();
        backend.uniform1iv(slot(program, "paint.bitand"), units);
        var read = BufferUtils.createIntBuffer(1);
        for (int i = 0; i < units.limit(); i++) {
            backend.getUniformiv(program, slot(program, "paint.bitand[" + i + "]"), read);
            assertEquals(units.get(i), read.get(0));
        }
        assertSample(stage, .875f, 0, 0, 1);
        assertEquals(GL11.GL_NO_ERROR, backend.getError());
    }

    @Test
    void multidimensionalSamplerArraysExposeOnlyUsedRows() {
        images(GL30.GL_R32F);
        int program = sampledProgram(Stage.FRAGMENT, """
            struct Paint { sampler2D tex[2][2]; };
            uniform Paint paint;
            """, "texelFetch(paint.tex[1][1], ivec2(0), 0)");
        assertEquals(Map.of("paint.tex[1][0]", new Uniform(2, GL20.GL_SAMPLER_2D)), activeUniforms(program));
        assertEquals(-1, backend.getUniformLocation(program, "paint.tex"));
        assertEquals(-1, backend.getUniformLocation(program, "paint.tex[0]"));
        int row = slot(program, "paint.tex[1]");
        assertEquals(row, slot(program, "paint.tex[1][0]"));
        backend.uniform1iv(row, BufferUtils.createIntBuffer(2).put(new int[]{1, 2}).flip());
        var read = BufferUtils.createIntBuffer(1);
        backend.getUniformiv(program, slot(program, "paint.tex[1][1]"), read);
        assertEquals(2, read.get(0));
    }

    @Test
    void splitImagesUseDistinctUnitsForEachWrite() {
        int program = backend.createProgram();
        attach(program, GL43.GL_COMPUTE_SHADER, """
            #version 430 core
            #extension GL_EXT_shader_image_load_formatted : require
            layout(local_size_x=1) in;
            struct Paint { image2D tex[2]; };
            uniform Paint paint;
            void main() {
                int index = int(gl_WorkGroupID.x);
                imageStore(paint.tex[index], ivec2(0), vec4(index == 0 ? 10 : 5));
            }
            """);
        use(program);
        assertEquals(Map.of("paint.tex[0]", new Uniform(2, GL42.GL_IMAGE_2D)), activeUniforms(program));
        int first = slot(program, "paint.tex");
        int second = slot(program, "paint.tex[1]");
        int[] textures = new int[2];
        var pixels = BufferUtils.createByteBuffer(4 * Float.BYTES);
        try {
            for (int i = 0; i < textures.length; i++) {
                textures[i] = texture(TARGET);
                backend.texStorage2D(TARGET, 1, GL30.GL_RGBA32F, 1, 1);
                backend.bindImageTexture(i, textures[i], 0, false, 0, GL15.GL_WRITE_ONLY, GL30.GL_RGBA32F);
            }
            var units = BufferUtils.createIntBuffer(3).put(new int[]{1, 0, -1}).flip();
            backend.uniform1iv(first, units);
            assertEquals(GL11.GL_NO_ERROR, backend.getError());
            backend.uniform1iv(first, units.position(1));
            assertEquals(GL11.GL_INVALID_VALUE, backend.getError());
            for (int pass = 0; pass < 2; pass++) {
                if (pass == 1) {
                    backend.uniform1i(first, 0);
                    backend.uniform1iv(second, units.put(1, 1));
                    assertEquals(GL11.GL_NO_ERROR, backend.getError());
                }
                backend.dispatchCompute(2, 1, 1);
                backend.memoryBarrier(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT);
                for (int i = 0; i < textures.length; i++) {
                    backend.getTextureImage(textures[i], 0, GL11.GL_RGBA, GL11.GL_FLOAT, pixels.clear());
                    assertEquals(i == pass ? 5f : 10f, pixels.getFloat(0));
                }
            }
        } finally {
            for (int i = 0; i < textures.length; i++)
                backend.bindImageTexture(i, 0, 0, false, 0, GL15.GL_WRITE_ONLY, GL30.GL_RGBA32F);
        }
    }

    @Test
    void resourceUnitsRejectInvalidWritesWithoutChangingTheBinding() {
        colorTarget();
        int program = sampledProgram(Stage.FRAGMENT, """
            uniform sampler2D surface;
            layout(r32f) readonly uniform image2D preview[1];
            """, "texelFetch(surface, ivec2(0), 0) + imageLoad(preview[0], ivec2(0))");
        var units = BufferUtils.createIntBuffer(2).put(new int[]{3, 4}).flip();
        for (String name : new String[]{"surface", "preview[0]"}) {
            int location = slot(program, name);
            backend.uniform1iv(location, units.limit(1));
            backend.uniform1iv(location, units.limit(0));
            assertEquals(GL11.GL_NO_ERROR, backend.getError());
            backend.uniform1i(location, -1);
            assertEquals(GL11.GL_INVALID_VALUE, backend.getError());
            int limit = name.equals("surface") ? GL20.GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS : GL42.GL_MAX_IMAGE_UNITS;
            backend.uniform1i(location, backend.getInteger(limit));
            assertEquals(GL11.GL_INVALID_VALUE, backend.getError());
            backend.uniform1iv(location, units.limit(2).position(1));
            assertEquals(GL11.GL_NO_ERROR, backend.getError());
            backend.uniform1f(location, 2);
            assertEquals(GL11.GL_INVALID_OPERATION, backend.getError());
            backend.uniform1ui(location, 2);
            assertEquals(GL11.GL_INVALID_OPERATION, backend.getError());
            backend.uniform2iv(location, units.rewind());
            assertEquals(GL11.GL_INVALID_OPERATION, backend.getError());
            if (name.equals("surface")) {
                backend.uniform1iv(location, units);
                assertEquals(GL11.GL_INVALID_OPERATION, backend.getError());
            }
            var result = BufferUtils.createIntBuffer(1);
            backend.getUniformiv(program, location, result);
            assertEquals(4, result.get(0));
        }
    }

    @ParameterizedTest
    @EnumSource(Stage.class)
    void rectangularMatricesExposeTheirDeclaredColumnAndRowCounts(Stage stage) {
        if (stage != Stage.COMPUTE) colorTarget();
        int program = sampledProgram(stage, """
            uniform mat2x3 a = mat2x3(2);
            uniform mat3x2 b = mat3x2(3);
            uniform mat2x4 c = mat2x4(4);
            uniform mat4x2 d = mat4x2(5);
            uniform mat3x4 e = mat3x4(6);
            uniform mat4x3 f = mat4x3(7);
            uniform mat4 square = mat4(8);
            """, "vec4(a[1][1] + b[1][1], c[1][1] + d[1][1], e[2][2] + f[2][2], square[3][3])");
        assertEquals(Map.of("a", new Uniform(1, GL21.GL_FLOAT_MAT2x3), "b", new Uniform(1, GL21.GL_FLOAT_MAT3x2),
            "c", new Uniform(1, GL21.GL_FLOAT_MAT2x4), "d", new Uniform(1, GL21.GL_FLOAT_MAT4x2),
            "e", new Uniform(1, GL21.GL_FLOAT_MAT3x4), "f", new Uniform(1, GL21.GL_FLOAT_MAT4x3),
            "square", new Uniform(1, GL20.GL_FLOAT_MAT4)), activeUniforms(program));
        assertSample(stage, 5, 9, 13, 8);
    }

    @ParameterizedTest
    @EnumSource(Stage.class)
    void opaqueTypesSurviveIntegerSamplerSplittingAndImageLowering(Stage stage) {
        if (stage != Stage.COMPUTE) colorTarget();
        int program = sampledProgram(stage, """
            struct Material { sampler2D color; samplerCube reflection; vec4 tint; };
            uniform Material paint;
            uniform isampler2D indices;
            uniform usampler3D voxels;
            uniform sampler2DShadow shadow;
            layout(r32i) readonly uniform iimage2D data;
            layout(r32ui) readonly uniform uimage2D bits;
            layout(r32f) readonly uniform image2D heights;
            """, """
            paint.tint * textureLod(paint.color, vec2(0), 0) + textureLod(paint.reflection, vec3(1), 0)
                + vec4(texelFetch(indices, ivec2(0), 0)) + vec4(texelFetch(voxels, ivec3(0), 0))
                + textureLod(shadow, vec3(0), 0) + vec4(imageLoad(data, ivec2(0)))
                + vec4(imageLoad(bits, ivec2(0))) + imageLoad(heights, ivec2(0))
            """);
        assertEquals(Map.of("paint.color", new Uniform(1, GL20.GL_SAMPLER_2D),
            "paint.reflection", new Uniform(1, GL20.GL_SAMPLER_CUBE), "paint.tint", new Uniform(1, GL20.GL_FLOAT_VEC4),
            "indices", new Uniform(1, GL30.GL_INT_SAMPLER_2D), "voxels", new Uniform(1, GL30.GL_UNSIGNED_INT_SAMPLER_3D),
            "shadow", new Uniform(1, GL20.GL_SAMPLER_2D_SHADOW), "data", new Uniform(1, GL42.GL_INT_IMAGE_2D),
            "bits", new Uniform(1, GL42.GL_UNSIGNED_INT_IMAGE_2D), "heights", new Uniform(1, GL42.GL_IMAGE_2D)),
            activeUniforms(program));
    }

    @Test
    void prewarmedGeometryProgramExposesEveryStageWithItsGlType(@TempDir Path directory) {
        String vertex = """
            #version 430 core
            uniform sampler2DArray layers[1];
            void main() { gl_Position = textureLod(layers[0], vec3(0), 0); }
            """;
        String geometry = """
            #version 430 core
            layout(points) in;
            layout(points, max_vertices=1) out;
            uniform samplerCube sky[1];
            void main() { gl_Position = gl_in[0].gl_Position + textureLod(sky[0], vec3(1), 0); EmitVertex(); }
            """;
        String fragment = """
            #version 430 core
            layout(r32ui) readonly uniform uimage2D pixels[1];
            out vec4 color;
            void main() { color = vec4(imageLoad(pixels[0], ivec2(0))); }
            """;
        ShaderManager.clearPrewarmCache();
        try {
            ShaderDiskCache.configure(directory, "geometry-opaque-types");
            for (int pass = 0; pass < 2; pass++) {
                ShaderManager.clearPrewarmCache();
                ShaderManager.prewarmSpirv(vertex, GL20.GL_VERTEX_SHADER);
                ShaderManager.prewarmSpirv(fragment, GL20.GL_FRAGMENT_SHADER);
            }
            int program = backend.createProgram();
            attach(program, GL20.GL_VERTEX_SHADER, vertex);
            attach(program, GL32.GL_GEOMETRY_SHADER, geometry);
            attach(program, GL20.GL_FRAGMENT_SHADER, fragment);
            use(program);
            assertEquals(Map.of("layers[0]", new Uniform(1, GL30.GL_SAMPLER_2D_ARRAY),
                "sky[0]", new Uniform(1, GL20.GL_SAMPLER_CUBE), "pixels[0]", new Uniform(1, GL42.GL_UNSIGNED_INT_IMAGE_2D)),
                activeUniforms(program));
        } finally {
            ShaderManager.clearPrewarmCache();
            ShaderDiskCache.resetForTesting();
        }
    }

    @ParameterizedTest
    @EnumSource(Stage.class)
    void aggregateDefaultsSurvivePartialWritesAndRelinking(Stage stage) {
        if (stage != Stage.COMPUTE) colorTarget();
        int program = sampledProgram(stage, """
            struct Paint { float scale; bvec2 bitand; };
            const Paint warm = Paint(3, bvec2(true, false));
            uniform Paint paints[] = Paint[2](warm, Paint(5, bvec2(false, true)));
            uniform float weights[2][2] = float[2][2](float[2](1, 2), float[2](3, 4));
            """, """
            vec4(paints[0].scale, paints[1].scale, paints[0].bitand)
                + vec4(weights[0][0], weights[0][1], weights[1][0], weights[1][1])
            """);
        assertSample(stage, 4, 7, 4, 4);
        backend.uniform1f(slot(program, "weights[0][1]"), 9);
        backend.uniform1f(slot(program, "paints[0].scale"), 8);
        assertSample(stage, 9, 14, 4, 4);
        backend.linkProgram(program);
        assertEquals(GL11.GL_TRUE, backend.getProgrami(program, GL20.GL_LINK_STATUS));
        assertSample(stage, 4, 7, 4, 4);
    }

    @ParameterizedTest
    @EnumSource(Stage.class)
    void nestedArraysExposeOnlyAddressableLeaves(Stage stage) {
        if (stage != Stage.COMPUTE) colorTarget();
        int program = sampledProgram(stage, """
            struct Weather { bvec2 layers[2]; uint count; };
            struct Frame { Weather weather[2]; bool enabled; };
            uniform Frame frames[2], extra;
            uniform bool enabled;
            uniform float weights[2][3];
            uniform bvec2 toggles[2][2];
            """, """
            vec4(frames[1].weather[0].layers[1], frames[0].enabled, enabled)
                + vec4(weights[1][2], extra.weather[1].count, toggles[0][1])
                + vec4(frames[0].weather[1].layers[1], frames[1].weather[1].count, 1)""");
        var flags = new Uniform(2, GL20.GL_BOOL_VEC2);
        var count = new Uniform(1, GL11.GL_UNSIGNED_INT);
        var enabled = new Uniform(1, GL20.GL_BOOL);
        assertEquals(Map.of("enabled", enabled, "frames[0].enabled", enabled,
            "frames[0].weather[1].layers[0]", flags, "frames[1].weather[0].layers[0]", flags,
            "extra.weather[1].count", count, "frames[1].weather[1].count", count,
            "toggles[0][0]", flags, "weights[1][0]", new Uniform(3, GL11.GL_FLOAT)), activeUniforms(program));
        for (String name : new String[]{"frames", "frames[0]", "frames[0].weather", "frames[1].weather[0].layers[2]",
            "frames[1].weather[1].layers", "weights", "weights[0]", "weights[1][3]", "toggles[1][0]"}) {
            assertEquals(-1, backend.getUniformLocation(program, name), name);
        }
        String base = "frames[1].weather[0].layers";
        assertEquals(slot(program, base + "[0]"), slot(program, base));
        backend.uniform2f(slot(program, base + "[1]"), -0f, -2.25f);
        backend.uniform2i(slot(program, "frames[0].weather[1].layers[1]"), 1, 0);
        backend.uniform1ui(slot(program, "extra.weather[1].count"), 7);
        backend.uniform1ui(slot(program, "frames[1].weather[1].count"), 4);
        backend.uniform1i(slot(program, "frames[0].enabled"), 1);
        backend.uniform1fv(slot(program, "weights[1]"), new float[]{3, 0, .25f});
        backend.uniform2f(slot(program, "toggles[0][1]"), -0f, 1);
        assertSample(stage, 1.25f, 8, 5, 2);
        var read = BufferUtils.createIntBuffer(2);
        backend.getUniformiv(program, slot(program, base + "[1]"), read);
        assertEquals(0, read.get(0));
        assertEquals(1, read.get(1));
    }

    @ParameterizedTest
    @EnumSource(Stage.class)
    void dynamicIndicesAndReservedFieldNamesPreserveTheStructureStride(Stage stage) {
        if (stage != Stage.COMPUTE) colorTarget();
        int program = sampledProgram(stage, """
            uniform struct { mat2 basis; bvec2 bitand; float gain; } entries[2];
            uniform int selected;
            """, "vec4(entries[selected].basis[1] * entries[selected].gain, entries[selected].bitand)");
        for (int i = 0; i < 2; i++) {
            String prefix = "entries[" + i + "].";
            backend.uniformMatrix2(slot(program, prefix + "basis"), false,
                BufferUtils.createFloatBuffer(4).put(new float[]{0, 0, 2, 3}).flip());
            backend.uniform1f(slot(program, prefix + "gain"), i + 1);
            backend.uniform2f(slot(program, prefix + "bitand"), i, 1 - i);
        }
        assertEquals(new Uniform(1, GL20.GL_BOOL_VEC2), activeUniforms(program).get("entries[1].bitand"));
        assertSample(stage, 2, 3, 0, 1);
        backend.uniform1i(slot(program, "selected"), 1);
        assertSample(stage, 4, 6, 1, 0);
    }

    @Test
    void prewarmedStagesShareFieldsAtDifferentOffsets(@TempDir Path directory) {
        colorTarget();
        String vertex = """
            #version 430 core
            layout(location=0) in vec2 position;
            uniform vec4 offset;
            struct Frame { bvec2 options; float gain; };
            uniform Frame frames[2] = Frame[](Frame(bvec2(false), 3), Frame(bvec2(false,true), 4));
            flat out vec2 flags;
            void main() {
                gl_Position = vec4(position, 0, 1) + offset;
                flags = vec2(frames[1].options);
            }
            """;
        String fragment = """
            #version 430 core
            struct Frame { bvec2 options; float gain; };
            uniform Frame frames[2];
            flat in vec2 flags;
            out vec4 color;
            void main() { color = vec4(flags, vec2(frames[1].options) * frames[0].gain); }
            """;
        ShaderManager.clearPrewarmCache();
        try {
            ShaderDiskCache.configure(directory, "nested-uniforms");
            for (int pass = 0; pass < 2; pass++) {
                ShaderManager.clearPrewarmCache();
                ShaderManager.prewarmSpirv(vertex, GL20.GL_VERTEX_SHADER);
                ShaderManager.prewarmSpirv(fragment, GL20.GL_FRAGMENT_SHADER);
            }
            int program = backend.createProgram();
            attach(program, GL20.GL_VERTEX_SHADER, vertex);
            attach(program, GL20.GL_FRAGMENT_SHADER, fragment);
            use(program);
            assertSample(Stage.FRAGMENT, 0, 1, 0, 3);
            backend.uniform2f(slot(program, "frames[1].options"), -.5f, -0f);
            backend.uniform1f(slot(program, "frames[0].gain"), 2);
            assertSample(Stage.FRAGMENT, 1, 0, 2, 0);
            backend.linkProgram(program);
            assertEquals(GL11.GL_TRUE, backend.getProgrami(program, GL20.GL_LINK_STATUS), () -> backend.getProgramInfoLog(program, 4096));
            assertSample(Stage.FRAGMENT, 0, 1, 0, 3);
        } finally {
            ShaderManager.clearPrewarmCache();
            ShaderDiskCache.resetForTesting();
        }
    }

    @ParameterizedTest
    @EnumSource(Stage.class)
    void reservedArrayNamesExposeOnlyTheInnermostArray(Stage stage) {
        if (stage != Stage.COMPUTE) colorTarget();
        int program = sampledProgram(stage, "uniform bvec2 bitand[2][2][4];", "vec4(bitand[0][1][1],bitand[1][0][0])");
        var pairs = new Uniform(4, GL20.GL_BOOL_VEC2);
        assertEquals(Map.of("bitand[0][1][0]", pairs, "bitand[1][0][0]", pairs), activeUniforms(program));
        assertEquals(-1, backend.getUniformLocation(program, "bitand[0][0]"));
        assertEquals(-1, backend.getUniformLocation(program, "bitand[0]"));
        backend.uniform2f(slot(program, "bitand[0][1][1]"), 1, -0f);
        backend.uniform2f(slot(program, "bitand[1][0]"), 0, -1);
        assertSample(stage, 1, 0, 0, 1);
    }

    @Test
    void completeStructureDeclarationsMustAgreeWhenStagesReadDifferentFields() {
        String vertex = "struct Paint { vec4 color; float gain; }; uniform Paint value;";
        assertLink(false, vertex, "value.color",
            "struct Paint { vec4 color; int gain; }; uniform Paint value;", "vec4(value.gain)");
        assertLink(false, vertex, "value.color",
            "struct Paint { float gain; vec4 color; }; uniform Paint value;", "vec4(value.gain)");
        assertLink(false, vertex, "value.color",
            "struct Other { vec4 color; float gain; }; uniform Other value;", "vec4(value.gain)");
        assertLink(false, vertex, "value.color",
            "struct Paint { vec4 color; float alpha; }; uniform Paint value;", "vec4(1)");
        assertLink(false, vertex.replace("value;", "value[2];"), "value[0].color",
            vertex.replace("value;", "value[3];"), "vec4(value[2].gain)");
        String anonymous = "uniform struct { vec4 color; float gain; } value;";
        assertLink(true, anonymous, "value.color", anonymous, "vec4(value.gain)");
        assertLink(true, vertex, "value.color", vertex, "vec4(value.gain)");
        assertLink(true, vertex, "value.color", "uniform float value;", "vec4(value)");
        assertLink(true, "uniform float value[2][2];", "vec4(value[0][0])",
            "uniform float value[3][2];", "vec4(value[0][0])");
    }

    @Test
    void opaqueUniformsCannotShareAnActiveLocationWithAnotherType() {
        String sample = "texture(value, vec2(0.5))";
        String sampler = "uniform sampler2D value;";
        assertLink(false, "uniform float value;", "vec4(value)", sampler, sample);
        assertLink(false, sampler, sample, "uniform float value;", "vec4(value)");
        assertLink(false, sampler, sample, "uniform samplerCube value;", "texture(value, vec3(1))");
        assertLink(false, sampler, sample, "uniform sampler2DShadow value;", "vec4(texture(value, vec3(1)))");
        assertLink(false, sampler, sample, "uniform sampler2D value[1];", "texture(value[0], vec2(0.5))");
        assertLink(false, "uniform sampler2D[1] value;", "texture(value[0], vec2(0.5))", sampler, sample);
        assertLink(false, "layout(r32f) readonly uniform image2D value;", "imageLoad(value, ivec2(0))",
            "layout(r32f) readonly uniform image2D value[1];", "imageLoad(value[0], ivec2(0))");
        assertLink(false, sampler, sample, "layout(r32f) uniform readonly image2D value;", "imageLoad(value, ivec2(0))");
        assertLink(true, sampler, sample, sampler, sample);
        assertLink(true, "uniform float value;", "vec4(value)", sampler, "vec4(1)");
        assertLink(true, "uniform float value;", "vec4(1)", sampler, sample);
    }

    @Test
    void matchingSamplerArraysShareTheTextureUnitAcrossStages() {
        images(GL30.GL_R32F);
        backend.activeTexture(GL13.GL_TEXTURE2);
        texture(TARGET);
        backend.texImage2D(TARGET, 0, GL30.GL_R32F, 1, 1, 0, GL11.GL_RED, GL11.GL_FLOAT,
            BufferUtils.createByteBuffer(4).putFloat(.25f).flip());
        backend.activeTexture(GL13.GL_TEXTURE0);
        int program = backend.createProgram();
        attach(program, GL20.GL_VERTEX_SHADER, """
            #version 430 core
            layout(location=0) in vec2 position;
            uniform sampler2D tex[1];
            flat out float sampled;
            void main() {
                gl_Position = vec4(position, 0, 1);
                sampled = texelFetch(tex[0], ivec2(0), 0).r;
            }
            """);
        attach(program, GL20.GL_FRAGMENT_SHADER, """
            #version 430 core
            uniform sampler2D[1] tex;
            flat in float sampled;
            out vec4 color;
            void main() { color = vec4(sampled, texelFetch(tex[0], ivec2(0), 0).r, textureSize(tex[0], 0)); }
            """);
        use(program);
        assertEquals(Map.of("tex[0]", new Uniform(1, GL20.GL_SAMPLER_2D)), activeUniforms(program));
        assertEquals(slot(program, "tex"), slot(program, "tex[0]"));
        backend.uniform1i(slot(program, "tex"), 2);
        assertSample(Stage.FRAGMENT, .25f, .25f, 1, 1);
        backend.uniform1i(slot(program, "tex[0]"), 0);
        assertSample(Stage.FRAGMENT, .875f, .875f, 8, 8);
    }

    @Test
    void inactiveResourcesLeaveIntegerUploadsAvailableToTheOtherStage() {
        colorTarget();
        int program = backend.createProgram();
        attach(program, GL20.GL_VERTEX_SHADER, """
            #version 430 core
            layout(location=0) in vec2 position;
            uniform samplerCube weight;
            layout(r32f) uniform readonly image2D gain;
            void main() { gl_Position = vec4(position, 0, 1); }
            """);
        attach(program, GL20.GL_FRAGMENT_SHADER, """
            #version 430 core
            uniform int weight, gain;
            out vec4 color;
            void main() { color = vec4(weight, gain, 0, 1); }
            """);
        use(program);
        backend.uniform1i(slot(program, "weight"), 3);
        backend.uniform1i(slot(program, "gain"), 4);
        assertSample(Stage.FRAGMENT, 3, 4, 0, 1);
    }

    private void assertLink(boolean expected, String vertex, String position, String fragment, String color) {
        int program = backend.createProgram();
        try {
            attach(program, GL20.GL_VERTEX_SHADER, "#version 430 core\n" + vertex
                + "\nvoid main() { gl_Position = " + position + "; }");
            attach(program, GL20.GL_FRAGMENT_SHADER, "#version 430 core\n" + fragment
                + "\nout vec4 color; void main() { color = " + color + "; }");
            backend.linkProgram(program);
            assertEquals(expected, backend.getProgrami(program, GL20.GL_LINK_STATUS) == GL11.GL_TRUE,
                () -> vertex + " / " + fragment + " " + backend.getProgramInfoLog(program, 4096));
        } finally {
            backend.deleteProgram(program);
        }
    }

    @Test
    void nestedBooleanAndUnsignedFieldsConflictAcrossStages() {
        int program = backend.createProgram();
        try {
            attach(program, GL20.GL_VERTEX_SHADER, """
                #version 430 core
                struct Frame { bvec2 options; };
                uniform Frame frame;
                void main() { gl_Position = vec4(frame.options, false, true); }
                """);
            attach(program, GL20.GL_FRAGMENT_SHADER, """
                #version 430 core
                struct Frame { uvec2 options; };
                uniform Frame frame;
                out vec4 color;
                void main() { color = vec4(frame.options, 0, 1); }
                """);
            backend.linkProgram(program);
            assertEquals(GL11.GL_FALSE, backend.getProgrami(program, GL20.GL_LINK_STATUS));
            assertTrue(backend.getProgramInfoLog(program, 4096).contains("frame.options"));
        } finally {
            backend.deleteProgram(program);
        }
    }

    private int slot(int program, String name) {
        int location = backend.getUniformLocation(program, name);
        assertTrue(location >= 0, name);
        return location;
    }

    private Map<String, Uniform> activeUniforms(int program) {
        var result = new HashMap<String, Uniform>();
        var info = BufferUtils.createIntBuffer(2);
        int count = backend.getProgrami(program, GL20.GL_ACTIVE_UNIFORMS);
        for (int i = 0; i < count; i++) {
            String name = backend.getActiveUniform(program, i, 128, info);
            result.put(name, new Uniform(info.get(0), info.get(1)));
            slot(program, name);
        }
        return result;
    }
}

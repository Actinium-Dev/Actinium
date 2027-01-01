package com.gtnewhorizons.angelica.glsm.shader;

import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.Edit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL20;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class GlslVulkanPreprocessUniformDefaultTest {

    private static int[] floats(float... values) {
        final int[] words = new int[values.length];
        for (int i = 0; i < words.length; i++) words[i] = Float.floatToRawIntBits(values[i]);
        return words;
    }

    private static int[] ints(int... values) {
        return values;
    }

    private record Collected(Map<String, int[]> defaults, String source) {}

    private static Collected collect(String declarations) {
        final String source = "#version 430 core\n" + declarations + "\nvoid main() {}\n";
        final List<Edit> edits = new ArrayList<>();
        final ShaderIndex index = new ShaderIndex(GlslTransformUtils.parseFullQuiet(source), source);
        final var meta = GlslVulkanPreprocess.collectEdits(index, GL20.GL_FRAGMENT_SHADER, "test", true, edits);
        return new Collected(meta.uniformDefaults(), GlslVulkanPreprocess.applyEdits(source, edits));
    }

    static Stream<Arguments> constants() {
        return Stream.of(
            Arguments.of("uniform float u = 0.25;", floats(0.25f)),
            Arguments.of("uniform float u = 1.0F;", floats(1f)),
            Arguments.of("uniform float u = -1e2;", floats(-100f)),
            Arguments.of("uniform float u = 3;", floats(3f)),
            Arguments.of("uniform float u = 4000000000u;", floats(4000000000f)),
            Arguments.of("uniform int u = -64;", ints(-64)),
            Arguments.of("uniform int u = 0x10;", ints(16)),
            Arguments.of("uniform int u = int(2.9);", ints(2)),
            Arguments.of("uniform uint u = 0xFFFFFFFFu;", ints(-1)),
            Arguments.of("uniform uint u = 7;", ints(7)),
            Arguments.of("uniform bool u = bool(2.5);", ints(1)),
            Arguments.of("uniform vec2 u = vec2(0.5);", floats(0.5f, 0.5f)),
            Arguments.of("uniform vec3 u = vec3(vec2(1, 2), 3u);", floats(1f, 2f, 3f)),
            Arguments.of("uniform vec4 u = -vec4(1.0, 2.0, 3.0, 4.0);", floats(-1f, -2f, -3f, -4f)),
            Arguments.of("uniform vec2 u = vec2(vec3(1.0, 2.0, 3.0));", floats(1f, 2f)),
            Arguments.of("uniform vec2 u = ivec2(1, 2);", floats(1f, 2f)),
            Arguments.of("uniform bvec3 u = bvec3(true, false, 1);", ints(1, 0, 1)),
            Arguments.of("uniform mat2 u = mat2(2.0);", floats(2f, 0f, 0f, 2f)),
            Arguments.of("uniform mat3x2 u = mat3x2(1.0);", floats(1f, 0f, 0f, 1f, 0f, 0f)),
            Arguments.of("uniform mat2x3 u = mat2x3(1.0, 2.0, 3.0, 4.0, 5.0, 6.0);", floats(1f, 2f, 3f, 4f, 5f, 6f)),
            Arguments.of("uniform mat2 u = mat2(vec2(1.0, 2.0), vec2(3.0, 4.0));", floats(1f, 2f, 3f, 4f)),
            Arguments.of("uniform float u[3] = float[](1.0, 2.0, 3.0);", floats(1f, 2f, 3f)),
            Arguments.of("uniform float u[] = float[2](1.0, 2);", floats(1f, 2f)),
            Arguments.of("uniform float u[2] = { 1.0, 2.0 };", floats(1f, 2f)),
            Arguments.of("uniform vec2[2] u = vec2[](vec2(1.0), vec2(2.0, 3.0));", floats(1f, 1f, 2f, 3f)),
            Arguments.of("uniform bool u[2] = bool[](true, false);", ints(1, 0)),
            Arguments.of("const int N = 2; const float HALF = 0.5; uniform vec2 u[N] = vec2[](vec2(HALF), vec2(N, -HALF));", floats(0.5f, 0.5f, 2f, -0.5f)),
            Arguments.of("const float W[2] = float[](1.0, 2.0); uniform float u[2] = W;", floats(1f, 2f)),
            Arguments.of("const int N = 1; uniform float u[N * 2 + 1] = float[](1.0, 2.0, 3.0);", floats(1f, 2f, 3f)),
            Arguments.of("const int N = 2, M = N << 1; uniform int u[M / 2] = int[](4, 5);", ints(4, 5)),
            Arguments.of("const int N = 1; uniform int u[(N > 0 && N < 3) ? N : 2] = int[](7);", ints(7)),
            Arguments.of("uniform float other = 9.0, u = 1.0;", floats(1f)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("constants")
    void constantInitializersAreCollected(String declarations, int[] expected) {
        assertArrayEquals(expected, collect(declarations).defaults.get("u"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "uniform float u = sqrt(4.0);",
        "uniform float u = missing;",
        "const float A = B, B = 2.0; uniform float u = A;",
        "uniform int u[1 / 0] = int[](1);",
        "uniform int u[2][1] = int[2][1](int[](1), int[](2, 3));",
        "const float A = A; uniform float u = A;",
        "uniform float u = 1.0 / 2.0;",
        "uniform float u = true;",
        "uniform float u[2] = { 1.0 };",
        "uniform int u = 1.5;",
        "uniform vec3 u = vec3(1.0, 2.0);",
        "uniform float u[3] = float[](1.0, 2.0);",
        "uniform float u[-1] = float[](1.0);",
        "uniform float u = float();",
        "const int N = N; uniform float u[N] = float[](1.0);",
        "uniform mat3 u = mat3(mat2(1.0, 2.0, 3.0, 4.0));",
        "uniform mat2 u = mat2(mat3(1.0));",
        "struct S { float a; }; uniform S u = S(sqrt(4.0));"
    })
    void unsupportedInitializersAreMarkedForDiagnostics(String declarations) {
        final Collected collected = collect(declarations);
        assertArrayEquals(new int[0], collected.defaults.get("u"));
        assertEquals("#version 430 core\n" + declarations.substring(0, declarations.lastIndexOf(" = ")) + " ;\nvoid main() {}\n", collected.source);
    }

    @Test
    void aggregateDefaultsFollowUniformLocationsAcrossNestedArrayTypes() {
        final var collected = collect("""
            struct Layer { vec2 gain[2]; bool mask; };
            struct Paint { Layer layers[2]; };
            const Layer a = Layer(vec2[2](vec2(1, 2), vec2(3, 4)), false);
            const Layer b = Layer(vec2[2](vec2(5, 6), vec2(7, 8)), true);
            uniform Paint p = Paint(Layer[2](a, b));
            uniform int[1] u[2] = int[2][1](int[](9), int[](10));
            """);
        assertArrayEquals(floats(1, 2, 3, 4), collected.defaults.get("p.layers[0].gain"));
        assertArrayEquals(ints(0), collected.defaults.get("p.layers[0].mask"));
        assertArrayEquals(floats(5, 6, 7, 8), collected.defaults.get("p.layers[1].gain"));
        assertArrayEquals(ints(1), collected.defaults.get("p.layers[1].mask"));
        assertArrayEquals(ints(9), collected.defaults.get("u[0]"));
        assertArrayEquals(ints(10), collected.defaults.get("u[1]"));
    }

    @Test
    void braceListsUseFieldTypesForVectorsMatricesAndMultidimensionalArrays() {
        var collected = collect("""
            uniform struct { mat2 basis; bvec2 mask; } part = { {{1, 2}, {3, 4}}, {true, false} };
            uniform float rows[][2] = {{5, 6}, {7, 8}};
            """);
        assertArrayEquals(floats(1, 2, 3, 4), collected.defaults.get("part.basis"));
        assertArrayEquals(ints(1, 0), collected.defaults.get("part.mask"));
        assertArrayEquals(floats(5, 6), collected.defaults.get("rows[0]"));
        assertArrayEquals(floats(7, 8), collected.defaults.get("rows[1]"));
    }

    @Test
    void unsizedArrayTakesTheSizeOfItsInitializer() {
        final Collected result = collect("uniform float a[] = float[](1.0, 2.0, 3.0);\nuniform vec2[] b = vec2[](vec2(1.0));");
        assertEquals("#version 430 core\nuniform float a[3] ;\nuniform vec2[1] b ;\nvoid main() {}\n", result.source);
    }

    @Test
    void cachedPreprocessingKeepsUniformsAndExplicitInputs() {
        final String source = "#version 430 core\nlayout(location = 0) in vec3 pos;\n"
            + "uniform bool enabled = false; uniform float signed = 2.0, other;\nvoid main() {}\n";
        final var first = GlslVulkanPreprocess.run(source, GL20.GL_VERTEX_SHADER, "first", false);
        final var cached = GlslVulkanPreprocess.run(source, GL20.GL_VERTEX_SHADER, "cached", false);
        assertNotNull(first);
        assertNotNull(cached);
        final String renamed = GlslVulkanPreprocess.RESERVED_RENAMED_PREFIX + "signed";
        assertEquals(Set.of("enabled", renamed), cached.uniformDefaults().keySet());
        assertArrayEquals(floats(2f), cached.uniformDefaults().get(renamed));
        assertArrayEquals(ints(0), cached.uniformDefaults().get("enabled"));
        assertEquals(Set.of("enabled"), cached.boolUniforms());
        assertEquals(Set.of("pos"), cached.explicitVsInputs());
        assertEquals(first.rewrittenSource(), cached.rewrittenSource());
    }

    @Test
    void stageMergeSkipsUnresolvedValuesAndReportsConflictsUsingTheSourceName() {
        final Map<String, int[]> merged = new HashMap<>();
        final var vertex = collect("uniform float signed = 1.0, other = sqrt(4.0);").defaults;
        final var fragment = collect("uniform float signed = 1.0, other = 2.0;").defaults;
        assertNull(UniformDefaults.mergeOrConflict(merged, vertex));
        assertNull(UniformDefaults.mergeOrConflict(merged, fragment));
        assertArrayEquals(floats(2f), merged.get("other"));
        final var conflict = collect("uniform float signed = 0.0;").defaults;
        assertEquals("Initializers for uniform 'signed' have differing values", UniformDefaults.mergeOrConflict(merged, conflict));
        assertArrayEquals(floats(1f), merged.get(GlslVulkanPreprocess.RESERVED_RENAMED_PREFIX + "signed"));
    }
}

package com.gtnewhorizons.angelica.spirv.link;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.spirv.reflect.SpirvReflector;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflection;
import com.gtnewhorizons.angelica.spirv.reflect.StageVariable;
import com.gtnewhorizons.angelica.spirv.transform.ShaderTransform;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;
import static com.gtnewhorizons.angelica.spirv.util.SpirvTestShaders.compileOrFail;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UnwrittenInputsTest {

    private static final String VERTEX = "#version 330 core\nout vec2 uv;\nvoid main() { uv = vec2(0.0); gl_Position = vec4(0.0); }\n";

    private static String fragment(String declarations, String color) {
        return "#version 330 core\n" + declarations + "\nout vec4 color;\nvoid main() { color = vec4(" + color + "); }\n";
    }

    private static StageReflection reflect(String source, ShaderType stage) {
        final ByteBuffer spirv = compileOrFail(source, ShaderTransform.shaderKindFor(stage.id));
        try {
            return SpirvReflector.reflectStage(spirv, stage, 0);
        } finally {
            memFree(spirv);
        }
    }

    private static UnwrittenInputs.Resolution resolve(String fragment, int version) {
        return UnwrittenInputs.resolve(new UnwrittenInputs.Stage(ShaderType.VERTEX, reflect(VERTEX, ShaderType.VERTEX), VERTEX),
            new UnwrittenInputs.Stage(ShaderType.FRAGMENT, reflect(fragment, ShaderType.FRAGMENT), fragment), version);
    }

    static Stream<Arguments> zeroed() {
        return Stream.of(
            Arguments.of("one of two declarators", "flat in ivec2 lost, uv;", "lost, uv", Set.of("lost"), List.of("uv")),
            Arguments.of("array sized by a constant", "#define EXTRA 1\nconst int N = 1 << 1; in vec2 lost[N + EXTRA];",
                "lost[2], lost[0]", Set.of("lost"), List.of()),
            Arguments.of("type names from a macro and nested structs", "#define V2 vec2\nstruct In { V2 a; }; struct S { In i; }; in S lost; in V2 gone;",
                "lost.i.a, gone", Set.of("lost", "gone"), List.of()),
            Arguments.of("struct declared in place", "in struct S { float a; mat2 m[1]; } lost;", "lost.a, lost.m[0][1], 0.0", Set.of("lost"), List.of()),
            Arguments.of("interpolated array", "in vec4 lost[2];", "interpolateAtOffset(lost[1], vec2(0))", Set.of("lost"), List.of()));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("zeroed")
    void unwrittenVariablesBecomeZeroGlobals(String name, String declarations, String color, Set<String> names, List<String> remaining) {
        final UnwrittenInputs.Resolution resolution = resolve(fragment(declarations, color), 330);
        assertNotNull(resolution);
        assertNull(resolution.error());
        assertEquals(names, resolution.zeroed());
        assertEquals(remaining, reflect(resolution.source(), ShaderType.FRAGMENT).inputs().stream().map(StageVariable::name).toList(), "inputs left in the shader");
    }

    @Test
    void anActiveBlockRequiresAProducerEvenInLegacyGlsl() {
        final var resolution = resolve(fragment("in Lost { vec4 a; } lost;", "lost.a"), 330);
        assertNotNull(resolution);
        assertEquals("input block 'Lost' is not an output of the previous stage", resolution.error());
    }

    @Test
    void anUnreadBlockIsNoError() {
        assertNull(resolve(fragment("in vec2 uv; in Lost { vec4 a; };", "uv, uv"), 330));
    }

    @Test
    void everyNameMatchesLooksAtNamesOnly() {
        final StageReflection vertex = reflect(VERTEX, ShaderType.VERTEX);
        assertTrue(UnwrittenInputs.everyNameMatches(vertex, reflect(fragment("in vec2 uv;", "uv, uv"), ShaderType.FRAGMENT)));
        assertFalse(UnwrittenInputs.everyNameMatches(vertex, reflect(fragment("in vec2 other;", "other, other"), ShaderType.FRAGMENT)));
    }
}

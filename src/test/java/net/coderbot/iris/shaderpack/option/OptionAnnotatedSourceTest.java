package net.coderbot.iris.shaderpack.option;

import com.google.common.collect.ImmutableList;
import net.coderbot.iris.shaderpack.ConstDirectiveParser;
import net.coderbot.iris.shaderpack.include.AbsolutePackPath;
import net.coderbot.iris.shaderpack.option.values.MutableOptionValues;
import net.coderbot.iris.shaderpack.preprocessor.JcppProcessor;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class OptionAnnotatedSourceTest {
    @Test
    void appliesVoxelDistanceAndUpperShadowBufferOptions() {
        var source = new OptionAnnotatedSource("""
            const float voxelDistance = 32.0; // [32.0 64.0]
            const bool shadowColor7Nearest = false;
            const bool shadowcolor2Mipmap = true;
            """);
        var options = source.getOptionSet(AbsolutePackPath.fromAbsolutePath("/shadow.fsh"), Set.of());
        var values = new MutableOptionValues(options, Map.of("voxelDistance", "64.0",
            "shadowColor7Nearest", "true", "shadowcolor2Mipmap", "false"));
        var directives = ConstDirectiveParser.findDirectives(source.apply(values));
        assertEquals("64.0", directives.get(0).getValue());
        assertEquals("true", directives.get(1).getValue());
        assertEquals("false", directives.get(2).getValue());
    }

    @Test
    void changesSignedFractionalAndScientificOptionsWithoutRewritingNearbyExpressions() {
        var source = new OptionAnnotatedSource("""
            #define HAZE .7 // [.7 .9]
            const float sunPathRotation = +0.138f; // [+0.138f -0.25f]
            const float shadowDistance = 1.5e5; // [1.5e5 2e4]
            const float hazeValue = HAZE;
            #define KEY_A 0x41 // [0x41 0x42]
            #define CURVE 1.5e // [1.5e 2]
            #define FORMULA 3+2 // [3+2 4]
            """);
        var path = AbsolutePackPath.fromAbsolutePath("/composite.fsh");
        var options = source.getOptionSet(path, Set.of());
        assertEquals(Set.of("HAZE", "sunPathRotation", "shadowDistance", "KEY_A"), options.getStringOptions().keySet());
        assertEquals("0x41", options.getStringOptions().get("KEY_A").getOption().getDefaultValue());
        var values = new MutableOptionValues(options, Map.of("HAZE", ".9", "sunPathRotation", "-0.25f",
            "shadowDistance", "2e4"));
        var edited = JcppProcessor.glslPreprocessSource(source.apply(values), List.of());
        var declarations = ConstDirectiveParser.findDirectives(edited);
        assertEquals("-0.25f", declarations.get(0).getValue());
        assertEquals("2e4", declarations.get(1).getValue());
        assertEquals(".9", declarations.get(2).getValue());
    }

    @Test
    void keepsIndentedDisabledOptionsAndTheirReferences() {
        var source = new OptionAnnotatedSource(ImmutableList.of(
            "\t///  #define\tVOLUME_FOG\t////  体积雾  ",
            "  #ifndef\tVOLUME_FOG  ",
            "#endif",
            "/* #define VOLUME_FOG */"));
        var fog = source.getBooleanOptions().get(0);
        assertFalse(fog.getDefaultValue());
        assertEquals("体积雾", fog.getComment().orElseThrow());
        assertEquals(List.of(1), source.getBooleanDefineReferences().get(fog.getName()));
        assertEquals(Set.of(3), source.getDiagnostics().keySet());
    }

    @Test
    void annotationsKeepSourceLineIndexesAndRejectEntryMutation() {
        OptionAnnotatedSource source = new OptionAnnotatedSource(ImmutableList.of(
            "#define FIRST", "#define QUALITY 1 // [0 1]", "#define SECOND",
            "const bool broken = maybe;"));
        var booleans = source.getBooleanOptions();
        assertArrayEquals(new int[]{0, 2}, booleans.keySet().toIntArray());
        assertEquals("FIRST", booleans.get(0).getName());
        assertEquals("SECOND", booleans.get(2).getName());
        assertNull(booleans.get(1));
        assertEquals("QUALITY", source.getStringOptions().get(1).getName());
        assertFalse(source.getDiagnostics().isEmpty());
        assertThrows(UnsupportedOperationException.class, booleans::clear);
        assertThrows(UnsupportedOperationException.class,
            () -> booleans.int2ObjectEntrySet().iterator().next().setValue(null));
        assertThrows(UnsupportedOperationException.class,
            () -> source.getStringOptions().int2ObjectEntrySet().iterator().next().setValue(null));
        assertThrows(UnsupportedOperationException.class,
            () -> source.getDiagnostics().int2ObjectEntrySet().iterator().next().setValue(null));
    }
}

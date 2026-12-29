package net.coderbot.iris.shaderpack.option;

import com.google.common.collect.ImmutableList;
import net.coderbot.iris.shaderpack.ConstDirectiveParser;
import net.coderbot.iris.shaderpack.include.AbsolutePackPath;
import net.coderbot.iris.shaderpack.option.values.MutableOptionValues;
import org.junit.jupiter.api.Test;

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

package net.coderbot.iris.shaderpack.option;

import com.google.common.collect.ImmutableList;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class OptionAnnotatedSourceTest {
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

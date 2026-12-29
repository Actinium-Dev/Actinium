package net.coderbot.iris.gui.element;

import org.junit.jupiter.api.Test;

import java.util.List;

import static net.coderbot.iris.gui.element.ShaderPackSelectionList.selectionAfterRefresh;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ShaderPackSelectionListTest {
    @Test
    void addingAndRemovingPacksPreservesThePendingSelectionWhileAvailable() {
        String selected = selectionAfterRefresh(List.of("BSL", "SEUS"), null, "BSL");
        assertEquals("BSL", selected);
        selected = selectionAfterRefresh(List.of("BSL", "Complementary", "SEUS"), "SEUS", "BSL");
        assertEquals("SEUS", selected);
        selected = selectionAfterRefresh(List.of("BSL", "Complementary"), selected, "BSL");
        assertEquals("BSL", selected);
        assertNull(selectionAfterRefresh(List.of("Complementary"), selected, "BSL"));
    }
}

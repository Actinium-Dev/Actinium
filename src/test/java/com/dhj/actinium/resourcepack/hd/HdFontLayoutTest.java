package com.dhj.actinium.resourcepack.hd;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class HdFontLayoutTest {
    private final HdFontLayout layout = new HdFontLayout(new HdFontLayout.Metrics() {
        @Override public float width(char character) {
            return switch (character) {
                case '\u00a7' -> -1;
                case ' ' -> 3;
                case 'Ж' -> 5.5F;
                case 'Z' -> 0;
                default -> 2.75F;
            };
        }

        @Override public float bold(char character) {
            return character == 'Ж' ? 0.5F : 0.25F;
        }
    });

    @Test
    void roundsAfterTheWholeStringAndHonorsFormattingResets() {
        assertEquals(11, layout.width("AAAA"));
        assertEquals(12, layout.width("§lAAAA"));
        assertEquals(17, layout.width("§lAA§cAAAA"));
        assertEquals(17, layout.width("§LAA§oA§rAAA"));
        assertEquals(0, layout.width(null));
        assertEquals(0, layout.width("§l§r"));
    }

    @Test
    void trimsWithTheRenderedAdvancesInBothDirections() {
        assertEquals("AA", layout.trim("AAAA", 8, false));
        assertEquals("AA", layout.trim("AAAA", 8, true));
        assertEquals("§lAA", layout.trim("§lAAAA", 8, false));
        assertEquals("AA", layout.trim("§lAAAA", 8, true));
        assertEquals("§cAA", layout.trim("§lAA§cAA", 6, true));
        assertEquals("", layout.trim("AAAA", 0, false));
        assertEquals("§lZ", layout.trim("§lZA", 1, false));
    }

    @Test
    void usesUnicodeAdvancesAndBoldOffsetsWithinTheSameString() {
        assertEquals(18, layout.width("§lAЖЖ§rA"));
        assertEquals("§lAЖ", layout.trim("§lAЖЖ", 9, false));
        assertEquals("Ж", layout.trim("§lAЖЖ", 9, true));
    }

    @Test
    void wrapsAtSpacesAndNewlinesWithoutSplittingFormatSequences() {
        assertEquals(2, layout.sizeToWidth("AA AA", 10));
        assertEquals(3, layout.sizeToWidth("AAA\nA", 20));
        assertEquals(4, layout.sizeToWidth("§lAAAA", 8));
        assertEquals(7, layout.sizeToWidth("§lAA§cA", 9));
        assertEquals(3, layout.sizeToWidth("§lAAAA", 1));
        assertEquals(3, layout.sizeToWidth("§lAAAA", 0));
        assertEquals(0, layout.sizeToWidth("\nAAAA", 1));
        assertEquals(List.of("AAAA", "A"), layout.lines("AAAAA", 11));
        assertEquals(List.of("§lAAAA", "§lA"), layout.lines("§lAAAAA", 12));
        assertEquals(List.of("", "AA", "A"), layout.lines("\nAA\nA", 11));
        assertEquals(List.of("§lA", "§lA"), layout.lines("§lAA", 1));
    }
}

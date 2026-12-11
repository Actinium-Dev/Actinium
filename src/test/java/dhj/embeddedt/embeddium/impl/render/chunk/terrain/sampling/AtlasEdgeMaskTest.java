package dhj.embeddedt.embeddium.impl.render.chunk.terrain.sampling;

import org.junit.jupiter.api.Test;

import static dhj.embeddedt.embeddium.impl.render.chunk.terrain.sampling.AtlasEdgeMask.*;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;

class AtlasEdgeMaskTest {
    private static final int ALL_BORDERS = BORDER_LEFT | BORDER_RIGHT | BORDER_TOP | BORDER_BOTTOM;

    private static byte[] flags(int... spriteRects) {
        return AtlasEdgeMask.computeCellFlags(4, 2, 4, spriteRects);
    }

    private static byte[] expected(int... flags) {
        byte[] bytes = new byte[flags.length];
        for (int i = 0; i < flags.length; i++) {
            bytes[i] = (byte) flags[i];
        }
        return bytes;
    }

    @Test
    void marksBordersBetweenSprites() {
        assertArrayEquals(expected(
                BORDER_LEFT | BORDER_TOP | BORDER_BOTTOM, BORDER_RIGHT | BORDER_TOP | BORDER_BOTTOM,
                ALL_BORDERS, FALLBACK,
                FALLBACK, FALLBACK, FALLBACK, FALLBACK
        ), flags(0, 0, 32, 16, 32, 0, 16, 16));
    }

    @Test
    void omitsBordersInsideOneSprite() {
        assertArrayEquals(expected(
                BORDER_LEFT | BORDER_RIGHT | BORDER_TOP, FALLBACK, FALLBACK, FALLBACK,
                BORDER_LEFT | BORDER_RIGHT | BORDER_BOTTOM, FALLBACK, FALLBACK, FALLBACK
        ), flags(0, 0, 16, 32));
    }

    @Test
    void fallsBackForPartiallyCoveredCells() {
        assertArrayEquals(expected(
                ALL_BORDERS, FALLBACK, FALLBACK, FALLBACK,
                FALLBACK, FALLBACK, FALLBACK, FALLBACK
        ), flags(0, 0, 24, 16));
    }

    @Test
    void fallsBackForUnalignedSprites() {
        assertArrayEquals(expected(
                FALLBACK, FALLBACK, ALL_BORDERS, FALLBACK,
                FALLBACK, FALLBACK, FALLBACK, FALLBACK
        ), flags(8, 0, 16, 16, 32, 0, 16, 16));
    }

    @Test
    void fallsBackForCellsSharedBySprites() {
        assertArrayEquals(expected(
                FALLBACK, FALLBACK, FALLBACK, FALLBACK,
                FALLBACK, FALLBACK, FALLBACK, FALLBACK
        ), flags(0, 0, 16, 16, 0, 0, 16, 16));
    }
}

package com.gtnewhorizons.angelica.client.font;

import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GlyphMetricsTest {

    @Test
    void asciiAndSgaMatchExistingGettersForEveryMappedCharacter() {
        GlyphMetrics metrics = new GlyphMetrics();
        for (boolean sga : new boolean[] {false, true}) {
            FontProviderMC provider = FontProviderMC.get(sga);
            int[] previousWidths = provider.charWidth;
            try {
                provider.charWidth = widths(0);
                assertAllGlyphsMatch(provider, metrics);
            } finally {
                provider.charWidth = previousWidths;
            }
        }
    }

    @Test
    void sgaSelectionKeepsItsOwnAtlasAndWidthsWhenUnicodeOrBookModeIsEnabled() {
        FontProviderMC ascii = FontProviderMC.get(false);
        FontProviderMC sga = FontProviderMC.get(true);
        int[] previousAsciiWidths = ascii.charWidth;
        int[] previousSgaWidths = sga.charWidth;
        ResourceLocation previousTexture = sga.locationFontTexture;
        try {
            ascii.charWidth = widths(0);
            sga.charWidth = widths(3);
            sga.locationFontTexture = new ResourceLocation("textures/font/ascii_sga.png");
            GlyphMetrics metrics = new GlyphMetrics();

            assertSame(ascii, FontStrategist.resolveGlyph(false, false, 'A', false, metrics));
            assertMatchesGetters(ascii, 'A', metrics);
            for (boolean bookMode : new boolean[] {false, true}) {
                for (boolean forceUnicode : new boolean[] {false, true}) {
                    FontProvider resolved = FontStrategist.resolveGlyph(true, bookMode, 'A', forceUnicode, metrics);
                    assertSame(sga, resolved);
                    assertSame(sga.locationFontTexture, resolved.getTexture('A'));
                    assertMatchesGetters(sga, 'A', metrics);
                    assertNotEquals(ascii.getXAdvance('A'), metrics.xAdvance);
                }
            }
        } finally {
            ascii.charWidth = previousAsciiWidths;
            sga.charWidth = previousSgaWidths;
            sga.locationFontTexture = previousTexture;
        }
    }

    @Test
    void reusingScratchReadsReplacementAsciiWidths() {
        FontProviderMC provider = FontProviderMC.get(false);
        int[] previousWidths = provider.charWidth;
        try {
            GlyphMetrics metrics = new GlyphMetrics();
            provider.charWidth = widths(0);
            assertTrue(provider.readGlyphMetrics('W', metrics));
            float previousAdvance = metrics.xAdvance;

            provider.charWidth = widths(2);
            assertTrue(provider.readGlyphMetrics('W', metrics));

            assertMatchesGetters(provider, 'W', metrics);
            assertNotEquals(previousAdvance, metrics.xAdvance);
        } finally {
            provider.charWidth = previousWidths;
        }
    }

    @Test
    void unicodeMatchesExistingGettersAcrossPagesAndPackedWidths() {
        byte[] widths = new byte[65536];
        for (int i = 0; i < widths.length; i++) {
            widths[i] = (byte) i;
        }
        FontProviderUnicode.reload(widths);
        FontProvider provider = FontProviderUnicode.get();

        assertAllGlyphsMatch(provider, new GlyphMetrics());
    }

    @Test
    void reusingScratchReadsTheNextUnicodeResourceGeneration() {
        byte[] widths = new byte[65536];
        widths['汉'] = (byte) 0x17;
        FontProviderUnicode.reload(widths);
        FontProvider first = FontProviderUnicode.get();
        GlyphMetrics metrics = new GlyphMetrics();
        assertTrue(first.readGlyphMetrics('汉', metrics));
        float previousAdvance = metrics.xAdvance;

        widths['汉'] = (byte) 0x3D;
        FontProviderUnicode.reload(widths);
        FontProvider next = FontProviderUnicode.get();
        assertTrue(next.readGlyphMetrics('汉', metrics));

        assertMatchesGetters(next, '汉', metrics);
        assertNotEquals(previousAdvance, metrics.xAdvance);
        assertSame(first.getTexture('汉'), next.getTexture('汉'));
        assertFalse(next.readGlyphMetrics('字', metrics));
    }

    @Test
    void unicodeReloadCopiesTheSuppliedWidths() {
        byte[] widths = new byte[65536];
        widths['A'] = (byte) 0x17;
        FontProviderUnicode.reload(widths);
        FontProvider provider = FontProviderUnicode.get();
        float advance = provider.getXAdvance('A');
        widths['A'] = (byte) 0x3D;
        assertEquals(advance, provider.getXAdvance('A'));
    }

    @Test
    void defaultReadUsesCustomProviderGettersAndPreservesTheirAdvance() {
        FontProviderMC provider = FontProviderMC.get(false);
        int[] previousWidths = provider.charWidth;
        try {
            provider.charWidth = widths(0);
            FontProvider custom = new UppercaseFontProviderImpl(provider);
            GlyphMetrics metrics = new GlyphMetrics();
            String text = "Actinium 1.12.2";
            float previousAdvance = 0;
            float combinedAdvance = 0;
            for (int i = 0; i < text.length(); i++) {
                char chr = text.charAt(i);
                assertTrue(custom.readGlyphMetrics(chr, metrics));
                assertMatchesGetters(custom, chr, metrics);
                previousAdvance += custom.getXAdvance(chr);
                combinedAdvance += metrics.xAdvance;
            }

            assertEquals(previousAdvance, combinedAdvance);
            assertFalse(custom.readGlyphMetrics('汉', metrics));
        } finally {
            provider.charWidth = previousWidths;
        }
    }

    private static int[] widths(int offset) {
        int[] widths = new int[256];
        Arrays.setAll(widths, index -> 2 + (index + offset) % 8);
        return widths;
    }

    private static void assertAllGlyphsMatch(FontProvider provider, GlyphMetrics metrics) {
        float previousAdvance = 0;
        float combinedAdvance = 0;
        for (int codePoint = Character.MIN_VALUE; codePoint <= Character.MAX_VALUE; codePoint++) {
            char chr = (char) codePoint;
            boolean available = provider.isGlyphAvailable(chr);
            assertEquals(available, provider.readGlyphMetrics(chr, metrics));
            if (available) {
                assertMatchesGetters(provider, chr, metrics);
                previousAdvance += provider.getXAdvance(chr);
                combinedAdvance += metrics.xAdvance;
            }
        }
        assertEquals(previousAdvance, combinedAdvance);
    }

    private static void assertMatchesGetters(FontProvider provider, char chr, GlyphMetrics metrics) {
        assertEquals(provider.getUStart(chr), metrics.uStart);
        assertEquals(provider.getVStart(chr), metrics.vStart);
        assertEquals(provider.getXAdvance(chr), metrics.xAdvance);
        assertEquals(provider.getGlyphW(chr), metrics.glyphWidth);
        assertEquals(provider.getUSize(chr), metrics.uSize);
        assertEquals(provider.getVSize(chr), metrics.vSize);
    }

    private static final class UppercaseFontProviderImpl implements FontProvider {

        private final FontProvider delegate;

        private UppercaseFontProviderImpl(FontProvider delegate) {
            this.delegate = delegate;
        }

        @Override
        public char getRandomReplacement(char chr) {
            return delegate.getRandomReplacement(Character.toUpperCase(chr));
        }

        @Override
        public boolean isGlyphAvailable(char chr) {
            return delegate.isGlyphAvailable(Character.toUpperCase(chr));
        }

        @Override
        public float getUStart(char chr) {
            return delegate.getUStart(Character.toUpperCase(chr));
        }

        @Override
        public float getVStart(char chr) {
            return delegate.getVStart(Character.toUpperCase(chr));
        }

        @Override
        public float getXAdvance(char chr) {
            return delegate.getXAdvance(Character.toUpperCase(chr)) * 1.25F;
        }

        @Override
        public float getGlyphW(char chr) {
            return delegate.getGlyphW(Character.toUpperCase(chr));
        }

        @Override
        public float getUSize(char chr) {
            return delegate.getUSize(Character.toUpperCase(chr));
        }

        @Override
        public float getVSize(char chr) {
            return delegate.getVSize(Character.toUpperCase(chr));
        }

        @Override
        public float getShadowOffset() {
            return delegate.getShadowOffset();
        }

        @Override
        public ResourceLocation getTexture(char chr) {
            return delegate.getTexture(Character.toUpperCase(chr));
        }

        @Override
        public float getYScaleMultiplier() {
            return delegate.getYScaleMultiplier();
        }
    }
}

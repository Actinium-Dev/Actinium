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
        for (String atlas : new String[] {"ascii", "ascii_sga"}) {
            FontProviderMC provider = new FontProviderMC(widths(0), new ResourceLocation("textures/font/" + atlas + ".png"), true);
            assertAllGlyphsMatch(provider, metrics);
        }
    }

    @Test
    void sgaSelectionKeepsItsOwnAtlasAndWidthsWhenUnicodeOrBookModeIsEnabled() {
        ResourceLocation texture = new ResourceLocation("textures/font/ascii_sga.png");
        FontProvider ascii = new FontProviderMC(widths(0), new ResourceLocation("textures/font/ascii.png"), true);
        FontProvider sga = new FontProviderMC(widths(3), texture, true);
        FontProvider unicode = new FontProviderUnicode(new byte[65536], true);
        GlyphMetrics metrics = new GlyphMetrics();
        assertSame(ascii, FontStrategist.resolveGlyph(ascii, unicode, false, false, false, 'A', metrics));
        assertMatchesGetters(ascii, 'A', metrics);
        for (boolean bookMode : new boolean[] {false, true}) {
            for (boolean forceUnicode : new boolean[] {false, true}) {
                FontProvider resolved = FontStrategist.resolveGlyph(sga, unicode, true, bookMode, forceUnicode, 'A', metrics);
                assertSame(sga, resolved);
                assertSame(texture, resolved.getTexture('A'));
                assertMatchesGetters(sga, 'A', metrics);
                assertNotEquals(ascii.getXAdvance('A'), metrics.xAdvance);
            }
        }
    }

    @Test
    void reusingScratchReadsUpdatedAsciiWidths() {
        int[] widths = widths(0);
        FontProviderMC provider = new FontProviderMC(widths, new ResourceLocation("textures/font/ascii.png"), true);
        GlyphMetrics metrics = new GlyphMetrics();
        assertTrue(provider.readGlyphMetrics('W', metrics));
        float previousAdvance = metrics.xAdvance;
        widths[FontProviderMC.lookupMcFontPosition('W')]++;
        assertTrue(provider.readGlyphMetrics('W', metrics));
        assertMatchesGetters(provider, 'W', metrics);
        assertNotEquals(previousAdvance, metrics.xAdvance);
    }

    @Test
    void unicodeMatchesExistingGettersAcrossPagesAndPackedWidths() {
        byte[] widths = new byte[65536];
        for (int i = 0; i < widths.length; i++) widths[i] = (byte) i;
        assertAllGlyphsMatch(new FontProviderUnicode(widths, true), new GlyphMetrics());
    }

    @Test
    void reusingScratchReadsTheNextUnicodeResourceGeneration() {
        byte[] widths = new byte[65536];
        widths['汉'] = 0x17;
        FontProvider provider = new FontProviderUnicode(widths, true);
        GlyphMetrics metrics = new GlyphMetrics();
        assertTrue(provider.readGlyphMetrics('汉', metrics));
        float previousAdvance = metrics.xAdvance;
        ResourceLocation page = provider.getTexture('汉');
        widths['汉'] = 0x3D;
        assertTrue(provider.readGlyphMetrics('汉', metrics));
        assertMatchesGetters(provider, '汉', metrics);
        assertNotEquals(previousAdvance, metrics.xAdvance);
        assertSame(page, provider.getTexture('汉'));
        assertFalse(provider.readGlyphMetrics('字', metrics));
    }

    @Test
    void defaultReadUsesCustomProviderGettersAndPreservesTheirAdvance() {
        FontProviderMC provider = new FontProviderMC(widths(0), new ResourceLocation("textures/font/ascii.png"), true);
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

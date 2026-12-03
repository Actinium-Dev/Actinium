package com.gtnewhorizons.angelica.client.font;

import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FontLayoutCacheTest {
    private final FontLayoutCache cache = new FontLayoutCache(4096);
    private final FontLayoutCache.Inputs inputs = inputs();
    private final TestResolver resolver = new TestResolver();
    private final TestSink sink = new TestSink();
    private final FontLayoutCache.Glyph random = new FontLayoutCache.Glyph();
    private final int[] palette = palette();

    @Test
    void stableGlyphGeometryAndFormattingAreReusedWithCurrentPositionAndColors() {
        final FontLayoutCache.Layout layout = select("A\u00A7cB");
        assertEquals(2, resolver.lookups);
        assertEquals(14, layout.emit(10, 20, 0x80443322, palette, false, resolver, random, sink));
        assertEquals(List.of(10.0F, 12.0F), sink.glyphXs());
        assertEquals(0x80443322, sink.events.getFirst().color);
        assertEquals(0x8000000C, sink.events.getLast().color);
        final FontLayoutCache.Glyph stable = sink.events.getFirst().glyph;
        sink.events.clear();

        final FontLayoutCache.Layout cached = select(new String("A\u00A7cB"));
        assertSame(layout, cached);
        assertEquals(2, resolver.lookups);
        assertEquals(35, cached.emit(30, 4, 0xFF8899AA, palette, true, resolver, random, sink));
        assertSame(stable, sink.events.getFirst().glyph);
        assertEquals(0xFF8899AA, sink.events.getFirst().color);
        assertEquals(0xFF00001C, sink.events.getLast().shadow);
    }

    @Test
    void obfuscatedGlyphsChangeEachDrawWhileSurroundingGlyphsStayPrepared() {
        final FontLayoutCache.Layout layout = select("AB\u00A7kZ\u00A7rCD");
        assertEquals(4, resolver.lookups);
        assertEquals(0, resolver.randomCalls);
        assertEquals(11, layout.emit(0, 0, -1, palette, false, resolver, random, sink));
        assertEquals(List.of(0.0F, 2.0F, 4.0F, 7.0F, 9.0F), sink.glyphXs());
        final FontLayoutCache.Glyph stableSuffix = sink.events.get(3).glyph;
        sink.events.clear();

        assertSame(layout, select("AB\u00A7kZ\u00A7rCD"));
        assertEquals(13, layout.emit(0, 0, -1, palette, false, resolver, random, sink));
        assertEquals(List.of(0.0F, 2.0F, 4.0F, 9.0F, 11.0F), sink.glyphXs());
        assertSame(stableSuffix, sink.events.get(3).glyph);
        assertEquals(6, resolver.lookups);
        assertEquals(2, resolver.randomCalls);
    }

    @Test
    void decorationsFlushBeforeFormattingChangesAndKeepTheWhitespaceAdvance() {
        final FontLayoutCache.Layout layout = select("\u00A7nA B\u00A7cC\u00A7rD");

        assertEquals(12, layout.emit(0, 0, 0xFF556677, palette, false, resolver, random, sink));
        assertEquals(List.of("glyph", "glyph", "rectangle", "glyph", "glyph"), sink.events.stream().map(Event::kind).toList());
        final Event underline = sink.events.get(2);
        assertEquals(-1, underline.x);
        assertEquals(8, underline.y);
        assertEquals(9, underline.width);
        assertEquals(0xFF556677, underline.color);
        assertEquals(List.of(0.0F, 6.0F, 8.0F, 10.0F), sink.glyphXs());
    }

    @Test
    void unicodeBidiAndLayoutChangesInvalidateCachedMetrics() {
        final FontLayoutCache.Layout first = select("AB");
        inputs.unicode = true;
        final FontLayoutCache.Layout unicode = select("AB");
        assertNotSame(first, unicode);
        inputs.bidi = true;
        final FontLayoutCache.Layout bidi = select("AB");
        assertNotSame(unicode, bidi);
        inputs.spacing = 0.25F;
        final FontLayoutCache.Layout spaced = select("AB");
        assertNotSame(bidi, spaced);
        assertEquals(4.5F, spaced.emit(0, 0, -1, palette, false, resolver, random, sink));
        assertEquals(1, cache.size());
    }

    @Test
    void mutableInputAndSubstringKeysKeepImmutableTextSnapshots() {
        final StringBuilder text = new StringBuilder("AB");
        final FontLayoutCache.Layout original = cache.select(text, 0, 2, inputs, resolver);
        text.setCharAt(0, 'C');
        assertNotSame(original, cache.select(text, 0, 2, inputs, resolver));
        assertSame(original, cache.select("prefixABsuffix", 6, 2, inputs, resolver));
        assertEquals(4, resolver.lookups);
    }

    @Test
    void bookCursorTruncationAndUnavailableGlyphsPreserveTheReturnedEndpoint() {
        inputs.book = true;
        resolver.normalAdvance = 2.6F;
        final FontLayoutCache.Layout layout = select("A?B");

        assertEquals(6, layout.emit(0.9F, 0, -1, palette, true, resolver, random, sink));
        assertEquals(List.of(0.9F, 3.0F), sink.glyphXs());
        assertEquals(2, sink.events.size());
    }

    @Test
    void leastRecentlyUsedLayoutsRespectTheConstructionBudget() {
        final FontLayoutCache.Layout measured = select("A");
        final FontLayoutCache bounded = new FontLayoutCache(measured.bytes * 2);
        final FontLayoutCache.Layout a = bounded.select("A", 0, 1, inputs, resolver);
        final FontLayoutCache.Layout b = bounded.select("B", 0, 1, inputs, resolver);
        assertSame(a, bounded.select("A", 0, 1, inputs, resolver));
        bounded.select("C", 0, 1, inputs, resolver);
        assertEquals(2, bounded.size());
        assertTrue(bounded.cachedBytes() <= measured.bytes * 2);
        assertNotSame(b, bounded.select("B", 0, 1, inputs, resolver));
        bounded.clear();
        assertEquals(0, bounded.size());
        assertEquals(0, bounded.cachedBytes());
    }

    @Test
    void resourceReloadReleasesEveryRegisteredCacheImmediately() {
        final FontLayoutCache.Layout original = select("AB");
        final FontLayoutCache other = new FontLayoutCache(4096);
        other.select("CD", 0, 2, inputs, resolver);

        FontLayoutCache.reload();

        assertEquals(0, cache.size());
        assertEquals(0, other.size());
        assertEquals(0, cache.cachedBytes());
        assertEquals(0, other.cachedBytes());
        inputs.generation = FontLayoutCache.generation();
        assertNotSame(original, select("AB"));
    }

    private FontLayoutCache.Layout select(CharSequence text) {
        return cache.select(text, 0, text.length(), inputs, resolver);
    }

    private static FontLayoutCache.Inputs inputs() {
        final FontLayoutCache.Inputs inputs = new FontLayoutCache.Inputs();
        inputs.generation = FontLayoutCache.generation();
        inputs.widths = new Object();
        inputs.fontHeight = 9;
        inputs.scaleX = inputs.scaleY = inputs.whitespace = 1;
        return inputs;
    }

    private static int[] palette() {
        final int[] palette = new int[32];
        for (int i = 0; i < palette.length; i++) palette[i] = i;
        return palette;
    }

    private static final class TestResolver implements FontLayoutCache.Resolver {
        int lookups, randomCalls;
        float normalAdvance = 2;

        @Override
        public boolean resolve(char character, FontLayoutCache.Glyph output) {
            lookups++;
            if (character == '?') return false;
            output.texture = new ResourceLocation("test", "font");
            output.advance = character == 'R' ? 3 : character == 'S' ? 5 : normalAdvance;
            output.width = 2;
            output.height = 8;
            output.whitespace = character == ' ';
            return true;
        }

        @Override
        public char random(char character) { return ++randomCalls % 2 == 1 ? 'R' : 'S'; }
    }

    private record Event(String kind, FontLayoutCache.Glyph glyph, float x, float y, float width, int color, int shadow) {}

    private static final class TestSink implements FontLayoutCache.Sink {
        final List<Event> events = new ArrayList<>();

        @Override
        public void glyph(FontLayoutCache.Glyph glyph, float x, float y, int color, int shadowColor, int style, boolean shadow) {
            events.add(new Event("glyph", glyph, x, y, glyph.width, color, shadowColor));
        }

        @Override
        public void rectangle(float x, float y, float width, float height, int color) {
            events.add(new Event("rectangle", null, x, y, width, color, 0));
        }

        List<Float> glyphXs() { return events.stream().filter(event -> event.glyph != null).map(Event::x).toList(); }
    }
}

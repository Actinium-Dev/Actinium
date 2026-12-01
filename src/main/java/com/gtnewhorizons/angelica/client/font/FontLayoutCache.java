package com.gtnewhorizons.angelica.client.font;

import it.unimi.dsi.fastutil.objects.Object2ObjectLinkedOpenHashMap;
import net.minecraft.util.ResourceLocation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

/** Retains parsed styles and stable glyph geometry within a bounded font resource generation. */
final class FontLayoutCache {
    static final int RANDOM = 1, BOLD = 2, ITALIC = 4;
    private static final int GLYPH = 0, UNDERLINE = 1, STRIKE = 2, START_UNDERLINE = 3, START_STRIKE = 4;
    private static final Set<FontLayoutCache> CACHES = Collections.newSetFromMap(new WeakHashMap<>());
    private static volatile long resourceGeneration;

    /** Supplies the current atlas metrics; random replacements are requested only while emitting. */
    interface Resolver {
        /** Writes all geometry fields when the character is available. */
        boolean resolve(char character, Glyph output);
        /** Selects a fresh obfuscated character for each draw. */
        char random(char character);
    }

    /** Receives prepared glyphs and decorations in their original draw order. */
    interface Sink {
        /** Appends all copies of one glyph using this call's position and colors. */
        void glyph(Glyph glyph, float x, float y, int color, int shadowColor, int style, boolean shadow);
        /** Appends an untextured underline or strikethrough rectangle. */
        void rectangle(float x, float y, float width, float height, int color);
    }

    /** Reusable geometry output and the immutable snapshots held by stable glyph commands. */
    static final class Glyph {
        ResourceLocation texture;
        float u, v, uSize, vSize, advance, width, north, height, shadowOffset;
        boolean whitespace, unicode;
    }

    /** Actual inputs that determine glyph layout; draw position and colors remain per-call values. */
    static final class Inputs {
        long generation;
        Object widths;
        boolean unicode, bidi, book, sga, custom;
        int fontHeight, shadowCopies, boldCopies;
        float scaleX, scaleY, whitespace, spacing, shadow, unicodeShadow;

        boolean same(Inputs other) {
            return generation == other.generation && widths == other.widths && unicode == other.unicode && bidi == other.bidi
                && book == other.book && sga == other.sga && custom == other.custom && fontHeight == other.fontHeight
                && shadowCopies == other.shadowCopies && boldCopies == other.boldCopies && scaleX == other.scaleX
                && scaleY == other.scaleY && whitespace == other.whitespace && spacing == other.spacing
                && shadow == other.shadow && unicodeShadow == other.unicodeShadow;
        }

        void copy(Inputs other) {
            generation = other.generation;
            widths = other.widths;
            unicode = other.unicode;
            bidi = other.bidi;
            book = other.book;
            sga = other.sga;
            custom = other.custom;
            fontHeight = other.fontHeight;
            shadowCopies = other.shadowCopies;
            boldCopies = other.boldCopies;
            scaleX = other.scaleX;
            scaleY = other.scaleY;
            whitespace = other.whitespace;
            spacing = other.spacing;
            shadow = other.shadow;
            unicodeShadow = other.unicodeShadow;
        }
    }

    private record Step(int kind, int style, int color, char character, Glyph glyph) {}

    /** Parsed commands preserve cursor arithmetic and resolve random glyphs during each emission. */
    static final class Layout {
        final Step[] steps;
        final int fontHeight;
        final float scaleY, whitespace, spacing;
        final boolean book;
        final long bytes;

        Layout(Step[] steps, Inputs inputs, int characters) {
            this.steps = steps;
            fontHeight = inputs.fontHeight;
            scaleY = inputs.scaleY;
            whitespace = inputs.whitespace;
            spacing = inputs.spacing;
            book = inputs.book;
            long payload = 64L + characters * Character.BYTES + (long) steps.length * 48;
            for (Step step : steps) if (step.glyph != null) payload += 80;
            bytes = payload;
        }

        float emit(float anchorX, float anchorY, int color, int[] palette, boolean shadow,
            Resolver resolver, Glyph randomGlyph, Sink sink) {
            float cursor = anchorX;
            float underlineStart = 0, underlineEnd = 0, strikeStart = 0, strikeEnd = 0;
            final float north = anchorY + (fontHeight - 1.0F) * (0.5F - scaleY / 2);
            final float underlineY = north + (fontHeight - 1.0F) * scaleY;
            final float strikeY = north + ((float) (fontHeight / 2) - 1.0F) * scaleY;
            final int shadowColor = (color & 0xFCFCFC) >> 2 | color & 0xFF000000;
            for (Step step : steps) {
                final int currentColor = step.color < 0 ? color : (color & 0xFF000000) | (palette[step.color] & 0xFFFFFF);
                switch (step.kind) {
                    case START_UNDERLINE -> { underlineStart = cursor - 1; underlineEnd = underlineStart; }
                    case START_STRIKE -> { strikeStart = cursor - 1; strikeEnd = strikeStart; }
                    case UNDERLINE -> {
                        if (underlineStart != underlineEnd) sink.rectangle(underlineStart, underlineY, underlineEnd - underlineStart, scaleY, currentColor);
                        underlineStart = underlineEnd;
                    }
                    case STRIKE -> {
                        if (strikeStart != strikeEnd) sink.rectangle(strikeStart, strikeY, strikeEnd - strikeStart, scaleY, currentColor);
                        strikeStart = strikeEnd;
                    }
                    case GLYPH -> {
                        Glyph glyph = step.glyph;
                        if ((step.style & RANDOM) != 0) {
                            if (!resolver.resolve(resolver.random(step.character), randomGlyph)) continue;
                            glyph = randomGlyph;
                        }
                        if (glyph == null) continue;
                        final boolean bold = (step.style & BOLD) != 0;
                        if (glyph.whitespace) {
                            cursor += 4 * whitespace + (bold ? 1 : 0);
                            continue;
                        }
                        final int currentShadow = step.color < 0 ? shadowColor
                            : (color & 0xFF000000) | (palette[step.color + 16] & 0xFFFFFF);
                        sink.glyph(glyph, cursor, anchorY, currentColor, currentShadow, step.style, shadow);
                        cursor += (glyph.advance + (bold ? 1.0F : 0.0F)) + spacing;
                        if (book) cursor = (int) cursor;
                        underlineEnd = strikeEnd = cursor;
                    }
                    default -> throw new IllegalStateException("Unknown font layout operation " + step.kind);
                }
            }
            return cursor + (shadow ? 1.0F : 0.0F);
        }
    }

    private static final class Key {
        CharSequence text;
        int offset, length, hash;

        void set(CharSequence text, int offset, int length) {
            this.text = text;
            this.offset = offset;
            this.length = length;
            if (text instanceof String value && offset == 0 && length == value.length()) hash = value.hashCode();
            else {
                hash = 0;
                for (int i = 0; i < length; i++) hash = 31 * hash + text.charAt(offset + i);
            }
        }

        @Override public int hashCode() { return hash; }

        @Override
        public boolean equals(Object object) {
            if (!(object instanceof Key other) || length != other.length) return false;
            if (text == other.text && offset == other.offset) return true;
            if (offset == 0 && other.offset == 0 && text instanceof String value && other.text instanceof String candidate
                && length == value.length() && length == candidate.length()) return value.equals(candidate);
            for (int i = 0; i < length; i++) if (text.charAt(offset + i) != other.text.charAt(other.offset + i)) return false;
            return true;
        }
    }

    private final long budget;
    private final Inputs context = new Inputs();
    private final Key lookup = new Key();
    private final Object2ObjectLinkedOpenHashMap<Key, Layout> layouts = new Object2ObjectLinkedOpenHashMap<>();
    private long bytes;

    FontLayoutCache(long budget) {
        if (budget <= 0) throw new IllegalArgumentException("Font layout budget must be positive");
        this.budget = budget;
        synchronized (CACHES) { CACHES.add(this); }
    }

    Layout select(CharSequence text, int offset, int length, Inputs inputs, Resolver resolver) {
        if (!context.same(inputs)) {
            clear();
            context.copy(inputs);
        }
        lookup.set(text, offset, length);
        final Layout cached = layouts.getAndMoveToLast(lookup);
        if (cached != null) return cached;
        final Layout layout = compile(text, offset, length, inputs, resolver);
        if (layout.bytes <= budget) {
            while (bytes + layout.bytes > budget) bytes -= layouts.removeFirst().bytes;
            final Key key = new Key();
            final String snapshot = text instanceof String string && offset == 0 && length == string.length()
                ? string : text.subSequence(offset, offset + length).toString();
            key.set(snapshot, 0, snapshot.length());
            layouts.put(key, layout);
            bytes += layout.bytes;
        }
        return layout;
    }

    private static Layout compile(CharSequence text, int offset, int length, Inputs inputs, Resolver resolver) {
        final ArrayList<Step> steps = new ArrayList<>(length);
        int style = 0, color = -1;
        boolean underline = false, strike = false;
        final int end = offset + length;
        for (int i = offset; i < end; i++) {
            final char character = text.charAt(i);
            if (character == '\u00A7' && i + 1 < end) {
                final char code = Character.toLowerCase(text.charAt(++i));
                if (underline) steps.add(new Step(UNDERLINE, 0, color, '\0', null));
                if (strike) steps.add(new Step(STRIKE, 0, color, '\0', null));
                final int palette = code >= '0' && code <= '9' ? code - '0' : code >= 'a' && code <= 'f' ? code - 'a' + 10 : -1;
                if (palette >= 0 || code == 'r') {
                    style = 0;
                    underline = strike = false;
                    color = palette;
                } else if (code == 'k') style |= RANDOM;
                else if (code == 'l') style |= BOLD;
                else if (code == 'o') style |= ITALIC;
                else if (code == 'n') {
                    underline = true;
                    steps.add(new Step(START_UNDERLINE, 0, color, '\0', null));
                } else if (code == 'm') {
                    strike = true;
                    steps.add(new Step(START_STRIKE, 0, color, '\0', null));
                }
            } else {
                Glyph glyph = null;
                if ((style & RANDOM) == 0) {
                    glyph = new Glyph();
                    if (!resolver.resolve(character, glyph)) glyph = null;
                }
                steps.add(new Step(GLYPH, style, color, character, glyph));
            }
        }
        if (underline) steps.add(new Step(UNDERLINE, 0, color, '\0', null));
        if (strike) steps.add(new Step(STRIKE, 0, color, '\0', null));
        return new Layout(steps.toArray(Step[]::new), inputs, length);
    }

    void clear() {
        layouts.clear();
        lookup.text = null;
        bytes = 0;
    }

    long cachedBytes() { return bytes; }
    int size() { return layouts.size(); }
    static long generation() { return resourceGeneration; }

    static void reload() {
        synchronized (CACHES) {
            resourceGeneration++;
            for (FontLayoutCache cache : CACHES) cache.clear();
        }
    }
}

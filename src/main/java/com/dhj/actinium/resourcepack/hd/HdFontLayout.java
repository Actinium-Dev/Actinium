package com.dhj.actinium.resourcepack.hd;

import com.dhj.actinium.compat.fontrenderer.FontBatcherCompat;
import com.gtnewhorizons.angelica.client.font.BatchingFontRenderer;
import com.gtnewhorizons.angelica.client.font.FontProviderMC;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.mixins.interfaces.FontRendererAccessor;
import com.ibm.icu.text.BreakIterator;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.util.ResourceLocation;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Measures and breaks formatted text using the advances of the active drawing path. */
public final class HdFontLayout {
    /** Supplies unrounded glyph and bold advances for one renderer. */
    interface Metrics {
        /** Returns the distance to the next glyph, including configured character spacing. */
        float width(char character);

        /** Returns the extra distance introduced by a bold glyph. */
        float bold(char character);
    }

    private final Metrics metrics;

    HdFontLayout(Metrics metrics) {
        this.metrics = metrics;
    }

    /** Selects matching metrics when a resource pack supplies the renderer's font. */
    public static HdFontLayout forRenderer(FontRenderer renderer, ResourceLocation texture, byte[] unicodeWidths) {
        if (FontBatcherCompat.hasNativeTextSemantics(renderer.getClass()) || !ResourcePackHd.hasFont(texture)) return null;
        if (!FontBatcherCompat.isBatcherDisabledFor(renderer.getClass()) && GLStateManager.getListMode() == 0) {
            return new HdFontLayout(new BatchMetrics(((FontRendererAccessor) renderer).angelica$getBatcher()));
        }
        return new HdFontLayout(new VanillaMetrics(renderer, texture, unicodeWidths));
    }

    /** Keeps the integer character API consistent with the renderer's fractional advance. */
    public static int charWidth(FontRenderer renderer, ResourceLocation texture, char character, int original) {
        if (FontBatcherCompat.hasNativeTextSemantics(renderer.getClass()) || !ResourcePackHd.hasFont(texture) || original < 0) {
            return original;
        }
        if (!FontBatcherCompat.isBatcherDisabledFor(renderer.getClass()) && GLStateManager.getListMode() == 0) {
            return Math.round(((FontRendererAccessor) renderer).angelica$getBatcher().getCharWidthFine(character));
        }
        if (renderer.getUnicodeFlag()) return original;
        int glyph = character == '\u00a0' ? 32 : FontProviderMC.get(false).lookupMcFontPosition(character);
        return Math.round(ResourcePackHd.fontWidth(texture, glyph, original));
    }

    /** Rounds once, after accumulating the entire string. */
    public int width(String text) {
        if (text == null) return 0;
        float width = 0;
        boolean bold = false;
        for (int index = 0; index < text.length(); index++) {
            char character = text.charAt(index);
            if (character == '\u00a7' && index + 1 < text.length()) {
                bold = boldAfter(text.charAt(++index), bold);
            } else {
                width += advance(character, bold);
            }
        }
        return Math.round(width);
    }

    /** Trims at glyph boundaries while retaining the original formatting codes. */
    public String trim(String text, int limit, boolean reverse) {
        if (limit <= 0) return "";
        if (reverse) return trimReverse(text, limit);
        float width = 0;
        boolean bold = false;
        int end = 0;
        while (end < text.length()) {
            char character = text.charAt(end);
            if (character == '\u00a7' && end + 1 < text.length()) {
                bold = boldAfter(text.charAt(end + 1), bold);
                end += 2;
            } else {
                width += advance(character, bold);
                if (width > limit) break;
                end++;
            }
        }
        return text.substring(0, end);
    }

    private String trimReverse(String text, int limit) {
        float[] advances = new float[text.length()];
        boolean bold = false;
        for (int index = 0; index < text.length(); index++) {
            char character = text.charAt(index);
            if (character == '\u00a7' && index + 1 < text.length()) {
                bold = boldAfter(text.charAt(++index), bold);
            } else {
                advances[index] = advance(character, bold);
            }
        }
        float width = 0;
        int start = text.length();
        while (start > 0) {
            width += advances[start - 1];
            if (width > limit) break;
            start--;
        }
        return text.substring(start);
    }

    /** Finds the next line boundary, consuming an oversized first glyph to guarantee progress. */
    public int sizeToWidth(String text, int limit) {
        float width = 0;
        boolean bold = false;
        int space = -1;
        int firstGlyphEnd = -1;
        for (int index = 0; index < text.length(); index++) {
            char character = text.charAt(index);
            if (character == '\n') return index;
            if (character == '\u00a7' && index + 1 < text.length()) {
                bold = boldAfter(text.charAt(++index), bold);
                continue;
            }
            if (character == ' ') space = index;
            if (firstGlyphEnd < 0) firstGlyphEnd = index + 1;
            width += advance(character, bold);
            if (width > limit) {
                if (space >= 0) return space;
                return Math.max(index, firstGlyphEnd);
            }
        }
        return text.length();
    }

    /** Carries formatting across lines and honors Unicode line-break opportunities. */
    public List<String> lines(String text, int limit) {
        if (text.isEmpty()) return List.of("");
        List<String> lines = new ArrayList<>();
        BreakIterator breaks = BreakIterator.getLineInstance(Locale.ROOT);
        String remaining = text;
        while (!remaining.isEmpty()) {
            int end = sizeToWidth(remaining, limit);
            if (end == remaining.length()) {
                lines.add(remaining);
                break;
            }
            char next = remaining.charAt(end);
            if (next != '\n' && next != ' ') {
                breaks.setText(remaining);
                int boundary = breaks.preceding(end + 1);
                if (boundary > 0 && remaining.charAt(boundary - 1) != '\u00a7'
                        && width(remaining.substring(0, boundary)) > 0) {
                    end = boundary;
                }
            }
            String line = remaining.substring(0, end);
            lines.add(line);
            char separator = remaining.charAt(end);
            int start = end + (separator == ' ' || separator == '\n' ? 1 : 0);
            remaining = start == remaining.length() ? "" : FontRenderer.getFormatFromString(line) + remaining.substring(start);
        }
        return lines;
    }

    private float advance(char character, boolean bold) {
        float width = metrics.width(character);
        if (width < 0) return 0;
        return width + (bold ? metrics.bold(character) : 0);
    }

    private static boolean boldAfter(char format, boolean bold) {
        return switch (Character.toLowerCase(format)) {
            case 'l' -> true;
            case 'k', 'm', 'n', 'o' -> bold;
            default -> false;
        };
    }

    private record BatchMetrics(BatchingFontRenderer renderer) implements Metrics {
        @Override
        public float width(char character) {
            return renderer.getCharAdvanceFine(character);
        }

        @Override
        public float bold(char character) {
            return renderer.getBoldAdvance(character);
        }
    }

    private record VanillaMetrics(FontRenderer renderer, ResourceLocation texture, byte[] unicodeWidths) implements Metrics {
        @Override
        public float width(char character) {
            if (character == '\u00a7') return -1;
            if (character == ' ' || character == '\u00a0') {
                return renderer.getUnicodeFlag() ? 4 : ResourcePackHd.fontWidth(texture, 32, 4);
            }
            int index = FontProviderMC.get(false).lookupMcFontPosition(character);
            if (index >= 0 && !renderer.getUnicodeFlag()) {
                return ResourcePackHd.fontWidth(texture, index, renderer.getCharWidth(character));
            }
            int bounds = unicodeWidths[character] & 255;
            return bounds == 0 ? 0 : ((bounds & 15) + 1 - (bounds >>> 4)) / 2F + 1;
        }

        @Override
        public float bold(char character) {
            return !renderer.getUnicodeFlag() && FontProviderMC.get(false).lookupMcFontPosition(character) >= 0
                    ? ResourcePackHd.fontBoldOffset(texture, 1) : 0.5F;
        }
    }
}

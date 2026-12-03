package com.gtnewhorizons.angelica.client.font;

import net.minecraft.util.ResourceLocation;

/** Supplies glyph layout and atlas data for a font renderer. */
public interface FontProvider {

    /**
     * Writes available glyph data into caller-owned storage. Unavailable glyphs leave the output unchanged.
     * Providers can combine their atlas and width lookups by overriding this method.
     */
    default boolean readGlyphMetrics(char chr, GlyphMetrics metrics) {
        if (!isGlyphAvailable(chr)) {
            return false;
        }
        metrics.set(getUStart(chr), getVStart(chr), getXAdvance(chr), getGlyphW(chr), getUSize(chr), getVSize(chr));
        return true;
    }

    /**
     * For use with §k. Should fetch a character of the same width as provided.
     */
    char getRandomReplacement(char chr);
    boolean isGlyphAvailable(char chr);
    float getUStart(char chr);
    float getVStart(char chr);
    float getXAdvance(char chr);
    float getGlyphW(char chr);
    float getUSize(char chr);
    float getVSize(char chr);
    float getShadowOffset();
    ResourceLocation getTexture(char chr);
    float getYScaleMultiplier();
}

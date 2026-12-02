package com.gtnewhorizons.angelica.client.font;

import com.dhj.actinium.resourcepack.hd.ResourcePackHd;
import com.gtnewhorizons.angelica.config.FontConfig;
import net.minecraft.util.ResourceLocation;

import java.util.Objects;

public final class FontProviderUnicode implements FontProvider {

    private static final ResourceLocation[] unicodePageLocations = new ResourceLocation[256];
    private static volatile FontProviderUnicode current;
    private final byte[] glyphWidth;

    private FontProviderUnicode(byte[] widths) {
        this.glyphWidth = widths.clone();
    }

    public static FontProviderUnicode get() {
        return Objects.requireNonNull(current, "FontRenderer has not loaded Unicode glyph widths");
    }

    /** The splash renderer supplies its own widths before the client resource manager is ready. */
    public static void reload(byte[] widths) {
        current = new FontProviderUnicode(widths);
        FontLayoutCache.reload();
    }

    private ResourceLocation getUnicodePageLocation(int page) {
        final ResourceLocation lookup = unicodePageLocations[page];
        if (lookup == null) {
            final ResourceLocation rl = new ResourceLocation(String.format(
                "textures/font/unicode_page_%02x.png",
                page));
            unicodePageLocations[page] = rl;
            return rl;
        } else {
            return lookup;
        }
    }

    @Override
    public boolean isGlyphAvailable(char chr) {
        return this.glyphWidth[chr] != 0;
    }

    @Override
    public boolean readGlyphMetrics(char chr, GlyphMetrics metrics) {
        int packedWidth = this.glyphWidth[chr];
        if (packedWidth == 0) {
            return false;
        }
        float startColumn = (packedWidth >>> 4) & 15;
        float endColumn = (packedWidth & 15) + 1;
        float width = endColumn - startColumn;
        float glyphWidth = width - 0.02F;
        metrics.set(
            ((float) (chr % 16 * 16) + startColumn + 0.21F) / 256.0F,
            ((float) ((chr & 255) / 16 * 16) + 0.21F) / 256.0F,
            width / 2.0F + 1.0F,
            glyphWidth / 2.0F + 1.0F,
            (glyphWidth - 0.42F) / 256.0F,
            (16.0F - 0.42F) / 256.0F);
        return true;
    }

    @Override
    public char getRandomReplacement(char chr) {
        return chr;
    }

    @Override
    public float getUStart(char chr) {
        final float startColumnF = (float)((this.glyphWidth[chr] >>> 4) & 15);
        return ((float) (chr % 16 * 16) + startColumnF + 0.21f) / 256.0f;
    }

    @Override
    public float getVStart(char chr) {
        return ((float) ((chr & 255) / 16 * 16) + 0.21f) / 256.0f;
    }

    @Override
    public float getXAdvance(char chr) {
        final int startColumn = (this.glyphWidth[chr] >>> 4) & 15;
        final int endColumn = this.glyphWidth[chr] & 15;
        final float startColumnF = (float) startColumn;
        final float endColumnF = (float) (endColumn + 1);
        return (endColumnF - startColumnF) / 2.0F + 1.0F;
    }

    @Override
    public float getGlyphW(char chr) {
        final int startColumn = (this.glyphWidth[chr] >>> 4) & 15;
        final int endColumn = this.glyphWidth[chr] & 15;
        final float startColumnF = (float) startColumn;
        final float endColumnF = (float) (endColumn + 1);
        final float chrWidth = endColumnF - startColumnF - 0.02F;
        return chrWidth / 2.0f + 1.0f;
    }

    @Override
    public float getUSize(char chr) {
        final int startColumn = (this.glyphWidth[chr] >>> 4) & 15;
        final int endColumn = this.glyphWidth[chr] & 15;
        final float startColumnF = (float) startColumn;
        final float endColumnF = (float) (endColumn + 1);
        final float chrWidth = endColumnF - startColumnF - 0.02F;
        return (chrWidth - 0.42f) / 256.0f;
    }

    @Override
    public float getVSize(char chr) {
        return (16.0f - 0.42f) / 256.0f;
    }

    @Override
    public float getShadowOffset() {
        return FontConfig.fontShadowOffset * FontConfig.fontShadowOffsetUC;
    }

    @Override
    public ResourceLocation getTexture(char chr) {
        final int uniPage = chr / 256;
        return ResourcePackHd.fontTexture(getUnicodePageLocation(uniPage));
    }

    @Override
    public float getYScaleMultiplier() {
        return 1;
    }
}

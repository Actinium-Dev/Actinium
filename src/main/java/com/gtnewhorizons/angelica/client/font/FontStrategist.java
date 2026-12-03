package com.gtnewhorizons.angelica.client.font;

import net.minecraft.client.gui.FontRenderer;

public final class FontStrategist {
    private FontStrategist() {}

    public static FontProvider getFontProvider(BatchingFontRenderer renderer, char chr, boolean customFontEnabled, boolean forceUnicode) {
        if (renderer.isSGA && renderer.fontProvider.isGlyphAvailable(chr)) {
            return renderer.fontProvider;
        }
        if (renderer.bookMode) {
            return renderer.unicodeProvider;
        }
        if (!forceUnicode && renderer.fontProvider.isGlyphAvailable(chr)) {
            return renderer.fontProvider;
        }
        return renderer.unicodeProvider;
    }

    /** Resolves the atlas and reads its glyph data together, returning null when no glyph is available. */
    static FontProvider resolveGlyph(FontProvider primary, FontProvider unicode, boolean isSGA, boolean bookMode,
                                     boolean forceUnicode, char chr, GlyphMetrics metrics) {
        if ((isSGA || !bookMode && !forceUnicode) && primary.readGlyphMetrics(chr, metrics)) return primary;
        return unicode.readGlyphMetrics(chr, metrics) ? unicode : null;
    }

    public static boolean isSplashFontRendererActive(FontRenderer fontRenderer) {
        boolean active = false;
        try {
            Class<?> splashClass = Class.forName("cpw.mods.fml.client.SplashProgress$SplashFontRenderer");
            active = splashClass.isInstance(fontRenderer);
        } catch (ClassNotFoundException ignored) {
        }
        try {
            Class<?> forgeSplashClass = Class.forName("net.minecraftforge.fml.client.SplashProgress$SplashFontRenderer");
            active = active || forgeSplashClass.isInstance(fontRenderer);
        } catch (ClassNotFoundException ignored) {
        }
        try {
            Class<?> customSplashClass = Class.forName("gkappa.modernsplash.CustomSplash$SplashFontRenderer");
            active = active || customSplashClass.isInstance(fontRenderer);
        } catch (ClassNotFoundException ignored) {
        }
        return active;
    }
}

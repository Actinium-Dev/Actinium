package com.gtnewhorizons.angelica.client.font;

import net.minecraft.client.gui.FontRenderer;

public final class FontStrategist {
    private FontStrategist() {}

    public static FontProvider getFontProvider(BatchingFontRenderer renderer, char chr, boolean customFontEnabled, boolean forceUnicode) {
        if (renderer.isSGA && FontProviderMC.get(true).isGlyphAvailable(chr)) {
            return FontProviderMC.get(true);
        }
        if (renderer.bookMode) {
            return FontProviderUnicode.get();
        }
        if (!forceUnicode && FontProviderMC.get(false).isGlyphAvailable(chr)) {
            return FontProviderMC.get(false);
        }
        return FontProviderUnicode.get();
    }

    /** Resolves the atlas and reads its glyph data together, returning null when no glyph is available. */
    public static FontProvider resolveGlyph(boolean isSGA, boolean bookMode, char chr, boolean forceUnicode,
        GlyphMetrics metrics) {
        if (isSGA) {
            FontProvider sga = FontProviderMC.get(true);
            if (sga.readGlyphMetrics(chr, metrics)) {
                return sga;
            }
        }
        if (!bookMode && !forceUnicode) {
            FontProvider ascii = FontProviderMC.get(false);
            if (ascii.readGlyphMetrics(chr, metrics)) {
                return ascii;
            }
        }
        FontProvider unicode = FontProviderUnicode.get();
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

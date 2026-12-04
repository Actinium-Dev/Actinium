package com.gtnewhorizons.angelica.client.font;

import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FontProviderMCTest {
    @Test
    void clientFontDoesNotReplaceSplashTextureOrWidths() {
        var splashTexture = new ResourceLocation("textures/font/ascii.png");
        var clientTexture = new ResourceLocation("textures/font/ascii.png");
        int[] splashWidths = new int[256];
        int[] clientWidths = new int[256];
        int position = FontProviderMC.lookupMcFontPosition('A');
        splashWidths[position] = 6;
        clientWidths[position] = 9;
        var splash = new FontProviderMC(splashWidths, splashTexture, false);
        var client = new FontProviderMC(clientWidths, clientTexture, true);

        assertEquals(splashTexture, clientTexture);
        assertNotSame(splashTexture, clientTexture);
        assertEquals(9.0f, client.getXAdvance('A'));
        assertSame(clientTexture, client.getTexture('A'));
        assertEquals(6.0f, splash.getXAdvance('A'));
        assertEquals(5.99f, splash.getGlyphW('A'));
        assertSame(splashTexture, splash.getTexture('A'));
        assertTrue(splash.isGlyphAvailable('A'));
    }

    @Test
    void rendererKeepsItsOwnWidthsAcrossResourceReload() {
        int position = FontProviderMC.lookupMcFontPosition('A');
        int[] firstWidths = new int[256];
        int[] secondWidths = new int[256];
        firstWidths[position] = 6;
        secondWidths[position] = 9;
        var first = new FontProviderMC(firstWidths, new ResourceLocation("textures/font/ascii.png"), false);
        var second = new FontProviderMC(secondWidths, new ResourceLocation("textures/font/ascii.png"), false);

        firstWidths[position] = 7;
        assertEquals(7.0f, first.getXAdvance('A'));
        assertEquals(9.0f, second.getXAdvance('A'));
        assertEquals(6.99f, first.getGlyphW('A'));
    }
}

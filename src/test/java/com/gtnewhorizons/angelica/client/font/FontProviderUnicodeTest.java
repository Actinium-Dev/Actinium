package com.gtnewhorizons.angelica.client.font;

import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FontProviderUnicodeTest {
    @Test
    void clientFontKeepsItsOwnWidthsAcrossSplashConstructionAndUpdates() {
        byte[] clientWidths = new byte[Character.MAX_VALUE + 1];
        clientWidths['汉'] = 0x17;
        FontProvider client = new FontProviderUnicode(clientWidths, true);
        assertEquals(4.5F, client.getXAdvance('汉'));

        byte[] splashWidths = new byte[Character.MAX_VALUE + 1];
        splashWidths['汉'] = 0x3D;
        FontProvider splash = new FontProviderUnicode(splashWidths, false);
        assertNotSame(client, splash);
        assertEquals(6.5F, splash.getXAdvance('汉'));
        assertEquals(4.5F, client.getXAdvance('汉'));

        splashWidths['汉'] = 0x04;
        assertEquals(3.5F, splash.getXAdvance('汉'));
        assertEquals(4.5F, client.getXAdvance('汉'));

        clientWidths['汉'] = 0x08;
        assertEquals(5.5F, client.getXAdvance('汉'));
        assertEquals(3.5F, splash.getXAdvance('汉'));
    }

    @Test
    void gettersReadUpdatedWidthArrayAndRetainUnicodePage() {
        byte[] widths = new byte[Character.MAX_VALUE + 1];
        widths['汉'] = 0x17;
        FontProvider provider = new FontProviderUnicode(widths, false);
        ResourceLocation page = provider.getTexture('汉');
        assertTrue(provider.isGlyphAvailable('汉'));
        assertFalse(provider.isGlyphAvailable('字'));
        assertEquals(4.5F, provider.getXAdvance('汉'));
        float previousUStart = provider.getUStart('汉');
        float previousGlyphWidth = provider.getGlyphW('汉');
        float previousUSize = provider.getUSize('汉');

        widths['汉'] = 0x3D;
        assertTrue(provider.isGlyphAvailable('汉'));
        assertEquals(6.5F, provider.getXAdvance('汉'));
        assertNotEquals(previousUStart, provider.getUStart('汉'));
        assertNotEquals(previousGlyphWidth, provider.getGlyphW('汉'));
        assertNotEquals(previousUSize, provider.getUSize('汉'));
        assertSame(page, provider.getTexture('汉'));

        widths['汉'] = 0;
        widths['字'] = 0x08;
        assertFalse(provider.isGlyphAvailable('汉'));
        assertTrue(provider.isGlyphAvailable('字'));
        assertEquals(5.5F, provider.getXAdvance('字'));
    }
}

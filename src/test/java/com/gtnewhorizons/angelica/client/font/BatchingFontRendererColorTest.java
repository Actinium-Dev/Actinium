package com.gtnewhorizons.angelica.client.font;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BatchingFontRendererColorTest {
    @Test
    void packsRoundedComponentsInArgbOrder() {
        assertEquals(0x208040BF, BatchingFontRenderer.floatsToArgb(0.5F, 0.25F, 0.75F, 0.125F));
    }

    @Test
    void whiteComponentsProduceOpaqueWhite() {
        assertEquals(0xFFFFFFFF, BatchingFontRenderer.floatsToArgb(1.0F, 1.0F, 1.0F, 1.0F));
    }

    @Test
    void zeroComponentsProduceOpaqueBlack() {
        assertEquals(0xFF000000, BatchingFontRenderer.floatsToArgb(0.0F, 0.0F, 0.0F, 1.0F));
    }

    @Test
    void alphaIsPreserved() {
        assertEquals(0x80FFFFFF, BatchingFontRenderer.floatsToArgb(1.0F, 1.0F, 1.0F, 0.5F));
    }

    @Test
    void typicalNightModeFontColor() {
        // Modern Splash fontDark 0xF3F5F8 normalized
        assertEquals(0xFFF3F5F8,
            BatchingFontRenderer.floatsToArgb(243 / 255.0F, 245 / 255.0F, 248 / 255.0F, 1.0F));
    }

    @Test
    void channelOrderIsArgbNotRgba() {
        // Modern Splash's dark-mode red exercises all three channel positions.
        assertEquals(0xFFEF323D,
            BatchingFontRenderer.floatsToArgb(0xEF / 255.0F, 0x32 / 255.0F, 0x3D / 255.0F, 1.0F));
    }
}

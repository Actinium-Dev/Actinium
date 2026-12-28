package com.dhj.actinium.compat.ctm;

import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.client.renderer.vertex.VertexFormatElement;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class CtmTextureCoordinatesTest {
    private final float[] a = {0.25f, 0.5f};
    private final float[] b = {0.25f, 0.75f};
    private final float[] c = {0.5f, 0.75f};
    private final float[] d = {0.5f, 0.5f};
    private final float[] light = {0.007f, 0.007f};

    @Test
    void blockLightDoesNotReplaceTheSecondAndFourthSpriteCorners() {
        var rows = List.of(a, light, b, light, c, light, d, light);
        assertEquals(List.of(a, b, c, d), CtmTextureCoordinates.spriteRows(DefaultVertexFormats.BLOCK, rows));
        assertSame(light, rows.get(1));
        assertSame(light, rows.get(7));
    }

    @Test
    void usesTheTextureChannelOnAnItemFormatWithAddedLightAndOverlayData() {
        var format = new VertexFormat(DefaultVertexFormats.ITEM)
                .addElement(new VertexFormatElement(1, VertexFormatElement.EnumType.SHORT, VertexFormatElement.EnumUsage.UV, 2))
                .addElement(new VertexFormatElement(2, VertexFormatElement.EnumType.FLOAT, VertexFormatElement.EnumUsage.UV, 2));
        float[] overlay = {0, 1};
        var rows = List.of(a, light, overlay, b, light, overlay, c, light, overlay, d, light, overlay);
        assertEquals(List.of(a, b, c, d), CtmTextureCoordinates.spriteRows(format, rows));
    }

    @Test
    void leavesSingleChannelAndIncompleteInputAlone() {
        var sprite = List.of(a, b, c, d);
        assertSame(sprite, CtmTextureCoordinates.spriteRows(DefaultVertexFormats.ITEM, sprite));
        var partial = List.of(a, light, b, light, c, light);
        assertSame(partial, CtmTextureCoordinates.spriteRows(DefaultVertexFormats.BLOCK, partial));
    }
}

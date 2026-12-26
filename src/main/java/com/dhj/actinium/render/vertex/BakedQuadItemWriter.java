package com.dhj.actinium.render.vertex;

import dhj.embeddedt.embeddium.api.util.ColorARGB;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraftforge.client.model.Attributes;

/** Converts Forge's default baked quads to the item layout without unpacking each vertex element. */
public final class BakedQuadItemWriter {
    private static final int STRIDE = 7;
    private static final ThreadLocal<int[]> QUAD = ThreadLocal.withInitial(() -> new int[4 * STRIDE]);

    private BakedQuadItemWriter() {}

    /** Leaves custom quad pipelines and other format pairs to Forge. */
    public static boolean tryWrite(BufferBuilder buffer, BakedQuad quad, int color) {
        if (quad.getClass() != BakedQuad.class || quad.getFormat() != Attributes.DEFAULT_BAKED_FORMAT
            || buffer.getVertexFormat() != DefaultVertexFormats.ITEM
            || Attributes.DEFAULT_BAKED_FORMAT.getSize() != STRIDE * Integer.BYTES
            || DefaultVertexFormats.ITEM.getSize() != STRIDE * Integer.BYTES) {
            return false;
        }

        int[] source = quad.getVertexData();
        int[] target = QUAD.get();
        boolean noColor = buffer.isColorDisabled();
        int tint = ColorARGB.toABGR(color);
        for (int i = 0; i < target.length; i += STRIDE) {
            target[i] = source[i];
            target[i + 1] = source[i + 1];
            target[i + 2] = source[i + 2];
            target[i + 3] = noColor ? -1 : multiply(source[i + 3], tint);
            target[i + 4] = source[i + 4];
            target[i + 5] = source[i + 5];
            // Forge zeroes the missing normal and maps the first padding byte to ITEM's last byte.
            target[i + 6] = source[i + 6] << 24;
        }
        buffer.addVertexData(target);
        buffer.putPosition(0, 0, 0);
        return true;
    }

    private static int multiply(int vertex, int tint) {
        if (vertex == -1) return tint;
        if (tint == -1) return vertex;
        return channel(vertex, tint)
            | channel(vertex >>> 8, tint >>> 8) << 8
            | channel(vertex >>> 16, tint >>> 16) << 16
            | channel(vertex >>> 24, tint >>> 24) << 24;
    }

    private static int channel(int a, int b) {
        // LightUtil.pack rounds the product of the two normalized channels to the nearest byte.
        return ((a & 255) * (b & 255) + 127) / 255;
    }
}

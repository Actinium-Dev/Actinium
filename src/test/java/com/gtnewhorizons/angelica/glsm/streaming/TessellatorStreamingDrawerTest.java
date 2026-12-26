package com.gtnewhorizons.angelica.glsm.streaming;

import com.gtnewhorizon.gtnhlib.client.renderer.vertex.DefaultVertexFormat;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormat;
import org.lwjgl.opengl.GL11;
import com.gtnewhorizons.angelica.rendering.tesr.SharedVertexLayout;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress0;
import static com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFlags.COLOR_BIT;
import static com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFlags.NORMAL_BIT;
import static com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFlags.TEXTURE_BIT;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TessellatorStreamingDrawerTest {
    @Test
    void restartsRepackCapacityAfterDrawerDestroy() {
        assertEquals(0x10000, TessellatorStreamingDrawer.nextRepackCapacity(0, 96));
    }

    @Test
    void growsRepackCapacityFromTheExistingPowerOfTwo() {
        assertEquals(0x20000, TessellatorStreamingDrawer.nextRepackCapacity(0x10000, 0x10001));
    }

    @Test
    void packsPositionColorRawVertices() {
        final int[] raw = {
            1, 2, 3, 4, 5, 6, 7, 8,
            11, 12, 13, 14, 15, 16, 17, 18
        };
        final IntBuffer packed = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asIntBuffer();

        assertEquals(32, TessellatorStreamingDrawer.packRawVertices(packed, raw, raw.length, COLOR_BIT));
        assertArrayEquals(new int[] { 1, 2, 3, 6, 11, 12, 13, 16 }, read(packed));
    }

    @Test
    void packsPositionTextureColorRawVerticesAsOneContiguousCopy() {
        final int[] raw = {
            1, 2, 3, 4, 5, 6, 7, 8,
            11, 12, 13, 14, 15, 16, 17, 18
        };
        final IntBuffer packed = ByteBuffer.allocateDirect(48).order(ByteOrder.nativeOrder()).asIntBuffer();

        assertEquals(48, TessellatorStreamingDrawer.packRawVertices(
            packed,
            raw,
            raw.length,
            TEXTURE_BIT | COLOR_BIT));
        assertArrayEquals(new int[] { 1, 2, 3, 4, 5, 6, 11, 12, 13, 14, 15, 16 }, read(packed));
    }

    @Test
    void itemSourcePackingMatchesTheSharedLayoutAndIgnoresNormalPadding() {
        final BufferBuilder builder = new BufferBuilder(256);
        builder.begin(GL11.GL_QUADS, DefaultVertexFormats.ITEM);
        builder.pos(-1.25, 2, 3).color(23, 45, 67, 89).tex(0.5, 0.25).normal(0, -1, 0).endVertex();
        builder.pos(4, 5.75, -6).color(255, 254, 253, 252).tex(0.125, 1).normal(1, 0, -1).endVertex();
        final ByteBuffer source = builder.getByteBuffer();
        final int sourceSize = builder.getVertexCount() * builder.getVertexFormat().getSize();
        source.put(builder.getVertexFormat().getSize() - 1, (byte) 0x7F);
        source.put(sourceSize - 1, (byte) 0xFF);
        source.position(Integer.BYTES);
        source.limit(sourceSize);

        final int[] shared = new int[builder.getVertexCount() * SharedVertexLayout.VERTEX_INTS];
        SharedVertexLayout.pack(source, builder.getVertexFormat(), builder.getVertexCount(), shared);
        final int size = builder.getVertexCount() * DefaultVertexFormat.POSITION_TEXTURE_COLOR_NORMAL.getVertexSize();
        final ByteBuffer expected = ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder());
        final ByteBuffer actual = ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder());
        DefaultVertexFormat.POSITION_TEXTURE_COLOR_NORMAL.writeToBuffer0(memAddress0(expected), shared, shared.length);

        assertEquals(size, TessellatorStreamingDrawer.packItemVertices(actual.asIntBuffer(), source, builder.getVertexCount()));
        assertArrayEquals(bytes(expected), bytes(actual));
        assertEquals(Integer.BYTES, source.position());
        assertEquals(sourceSize, source.limit());
    }

    @Test
    void packedItemQuadUsesTheSameFlatAttributeAndGeometryChecks() {
        final int flags = TEXTURE_BIT | COLOR_BIT | NORMAL_BIT;
        final int[] raw = rectangularQuad(0x11223344);
        final int stride = DefaultVertexFormat.POSITION_TEXTURE_COLOR_NORMAL.getVertexSize();
        final IntBuffer packed = ByteBuffer.allocateDirect(4 * stride).order(ByteOrder.nativeOrder()).asIntBuffer();
        TessellatorStreamingDrawer.packRawVertices(packed, raw, raw.length, flags);
        assertTrue(TessellatorStreamingDrawer.isPackedItemQuadFastPath(packed));

        raw[6 + 8] = 0x00007F00;
        TessellatorStreamingDrawer.packRawVertices(packed, raw, raw.length, flags);
        assertFalse(TessellatorStreamingDrawer.isPackedItemQuadFastPath(packed));

        raw[6 + 8] = 0;
        raw[16] = Float.floatToRawIntBits(3.0f);
        TessellatorStreamingDrawer.packRawVertices(packed, raw, raw.length, flags);
        assertFalse(TessellatorStreamingDrawer.isPackedItemQuadFastPath(packed));
    }

    @Test
    void allBuiltInLayoutsMatchTheirGenericWriters() {
        final VertexFormat[] formats = {
            DefaultVertexFormat.POSITION, DefaultVertexFormat.POSITION_TEXTURE,
            DefaultVertexFormat.POSITION_COLOR, DefaultVertexFormat.POSITION_TEXTURE_COLOR,
            DefaultVertexFormat.POSITION_NORMAL, DefaultVertexFormat.POSITION_TEXTURE_NORMAL,
            DefaultVertexFormat.POSITION_NORMAL_COLOR, DefaultVertexFormat.POSITION_TEXTURE_COLOR_NORMAL,
            DefaultVertexFormat.POSITION_LIGHT, DefaultVertexFormat.POSITION_TEXTURE_LIGHT,
            DefaultVertexFormat.POSITION_COLOR_LIGHT, DefaultVertexFormat.POSITION_TEXTURE_COLOR_LIGHT,
            DefaultVertexFormat.POSITION_NORMAL_LIGHT, DefaultVertexFormat.POSITION_TEXTURE_LIGHT_NORMAL,
            DefaultVertexFormat.POSITION_COLOR_LIGHT_NORMAL, DefaultVertexFormat.POSITION_COLOR_TEXTURE_LIGHT_NORMAL
        };
        final int[] raw = {0x3FC00000, 0xC0400000, 0x7FC01234, 0x3E800000, 0x3F400000, 0xD1B39577, 0xA12B7351, 0xABCD1234,
            0x40000000, 0xBF800000, 0x3E000000, 0x3F200000, 0xBF000000, 0x78563412, 0xDBD63FB1, 0x001000F0};
        for (int flags = 0; flags < formats.length; flags++) {
            final VertexFormat registered = DefaultVertexFormat.ALL_FORMATS[flags];
            final VertexFormat format = formats[flags];
            try {
                DefaultVertexFormat.ALL_FORMATS[flags] = format;
                final int size = 2 * format.getVertexSize();
                final ByteBuffer expected = ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder());
                final ByteBuffer actual = ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder());
                final long end = format.writeToBuffer0(memAddress0(expected), raw, raw.length);
                assertEquals(size, end - memAddress0(expected));
                final IntBuffer target = actual.asIntBuffer();
                assertEquals(size, TessellatorStreamingDrawer.packRawVertices(target, raw, raw.length, flags));
                assertEquals(size / Integer.BYTES, target.position());
                assertArrayEquals(bytes(expected), bytes(actual), "flags=" + flags);
            } finally {
                DefaultVertexFormat.ALL_FORMATS[flags] = registered;
            }
        }
    }

    @Test
    void customElementOrderKeepsTheGenericWriter() {
        final VertexFormat registered = DefaultVertexFormat.ALL_FORMATS[NORMAL_BIT];
        try {
            new VertexFormat(DefaultVertexFormat.NORMAL_ELEMENT, DefaultVertexFormat.POSITION_ELEMENT);
            final IntBuffer packed = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asIntBuffer();
            assertEquals(-1, TessellatorStreamingDrawer.packRawVertices(packed, new int[8], 8, NORMAL_BIT));
            assertEquals(0, packed.position());
        } finally {
            DefaultVertexFormat.ALL_FORMATS[NORMAL_BIT] = registered;
        }
    }

    @Test
    void acceptsAConstantAttributeRectangularQuad() {
        final int[] raw = rectangularQuad(0x11223344);

        assertTrue(TessellatorStreamingDrawer.isSingleQuadFastPath(
            GL11.GL_QUADS,
            4,
            TEXTURE_BIT | COLOR_BIT,
            raw,
            raw.length));
    }

    @Test
    void rejectsAQuadWithDifferentFlatSensitiveAttributes() {
        final int[] raw = rectangularQuad(0x11223344);
        raw[5 + 8] = 0x01020304;

        assertFalse(TessellatorStreamingDrawer.isSingleQuadFastPath(
            GL11.GL_QUADS,
            4,
            TEXTURE_BIT | COLOR_BIT,
            raw,
            raw.length));
    }

    @Test
    void rejectsNonQuadAndNonRectangularInput() {
        final int[] raw = rectangularQuad(0x11223344);
        raw[16] = Float.floatToRawIntBits(3.0f);

        assertFalse(TessellatorStreamingDrawer.isSingleQuadFastPath(GL11.GL_LINES, 4, COLOR_BIT, raw, raw.length));
        assertFalse(TessellatorStreamingDrawer.isSingleQuadFastPath(GL11.GL_QUADS, 4, COLOR_BIT, raw, raw.length));
    }

    private static int[] read(IntBuffer buffer) {
        final int[] result = new int[buffer.position()];
        for (int i = 0; i < result.length; i++) {
            result[i] = buffer.get(i);
        }
        return result;
    }

    private static byte[] bytes(ByteBuffer buffer) {
        final byte[] bytes = new byte[buffer.capacity()];
        buffer.get(0, bytes);
        return bytes;
    }

    private static int[] rectangularQuad(int color) {
        return new int[] {
            Float.floatToRawIntBits(0.0f), Float.floatToRawIntBits(0.0f), 0, Float.floatToRawIntBits(0.0f), Float.floatToRawIntBits(0.0f), color, 0, 220,
            Float.floatToRawIntBits(2.0f), Float.floatToRawIntBits(0.0f), 0, Float.floatToRawIntBits(1.0f), Float.floatToRawIntBits(0.0f), color, 0, 220,
            Float.floatToRawIntBits(2.0f), Float.floatToRawIntBits(2.0f), 0, Float.floatToRawIntBits(1.0f), Float.floatToRawIntBits(1.0f), color, 0, 220,
            Float.floatToRawIntBits(0.0f), Float.floatToRawIntBits(2.0f), 0, Float.floatToRawIntBits(0.0f), Float.floatToRawIntBits(1.0f), color, 0, 220
        };
    }
}

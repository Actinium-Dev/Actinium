package com.dhj.actinium.render.vertex;

import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.util.EnumFacing;
import net.minecraftforge.client.model.Attributes;
import net.minecraftforge.client.model.pipeline.IVertexConsumer;
import net.minecraftforge.client.model.pipeline.LightUtil;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BakedQuadItemWriterTest {
    @Test
    void appendsTranslatedQuadsWithTheSameBytesAsForge() {
        BufferBuilder forge = begin(DefaultVertexFormats.ITEM);
        BufferBuilder fast = begin(DefaultVertexFormats.ITEM);
        forge.setTranslation(17.25, -8.125, 3.75);
        fast.setTranslation(17.25, -8.125, 3.75);

        BakedQuad first = bakedQuad(-0.25f, -1);
        BakedQuad second = bakedQuad(1.75f, 2);
        appendBoth(forge, fast, first, 0xFFFFFFFF);
        appendBoth(forge, fast, second, 0x6CE48019);
        appendBoth(forge, fast, first, 0x0249A7EF);

        assertSameVertices(forge, fast);
    }

    @Test
    void writesTheSameBytesAsForgeWithColorDisabled() {
        BufferBuilder forge = begin(DefaultVertexFormats.ITEM);
        BufferBuilder fast = begin(DefaultVertexFormats.ITEM);
        forge.noColor();
        fast.noColor();

        appendBoth(forge, fast, bakedQuad(0.5f, 0), 0x442176CD);

        assertSameVertices(forge, fast);
    }

    @Test
    void leavesOverriddenQuadPipelinesToForge() {
        BakedQuad source = bakedQuad(0, -1);
        BakedQuad custom = new BakedQuad(source.getVertexData(), source.getTintIndex(), source.getFace(),
            source.getSprite(), source.shouldApplyDiffuseLighting(), source.getFormat()) {
            @Override
            public void pipe(IVertexConsumer consumer) {
                throw new AssertionError("The fast writer must leave the custom pipe to Forge");
            }
        };

        assertRejectedWithoutWrites(DefaultVertexFormats.ITEM, custom);
    }

    @Test
    void leavesOtherSourceFormatsToForge() {
        VertexFormat format = DefaultVertexFormats.BLOCK;
        BakedQuad block = new BakedQuad(new int[4 * format.getIntegerSize()], -1, EnumFacing.NORTH, null, true, format);

        assertRejectedWithoutWrites(DefaultVertexFormats.ITEM, block);
    }

    @Test
    void leavesOtherDestinationFormatsToForge() {
        assertRejectedWithoutWrites(DefaultVertexFormats.BLOCK, bakedQuad(0, -1));
    }

    private static void appendBoth(BufferBuilder forge, BufferBuilder fast, BakedQuad quad, int tint) {
        LightUtil.renderQuadColorSlow(forge, quad, tint);
        assertTrue(BakedQuadItemWriter.tryWrite(fast, quad, tint));
    }

    private static void assertSameVertices(BufferBuilder forge, BufferBuilder fast) {
        forge.finishDrawing();
        fast.finishDrawing();
        assertEquals(forge.getVertexCount(), fast.getVertexCount());
        assertArrayEquals(bytes(forge.getByteBuffer()), bytes(fast.getByteBuffer()));
    }

    private static void assertRejectedWithoutWrites(VertexFormat destination, BakedQuad quad) {
        BufferBuilder buffer = begin(destination);
        ByteBuffer storage = buffer.getByteBuffer();
        for (int i = 0; i < storage.limit(); i++) {
            storage.put(i, (byte) (0xB9 + i));
        }
        byte[] before = bytes(storage);
        int count = buffer.getVertexCount();

        assertFalse(BakedQuadItemWriter.tryWrite(buffer, quad, 0x9DE37218));
        assertEquals(count, buffer.getVertexCount());
        assertArrayEquals(before, bytes(buffer.getByteBuffer()));
    }

    private static BufferBuilder begin(VertexFormat format) {
        BufferBuilder buffer = new BufferBuilder(256);
        buffer.begin(GL11.GL_QUADS, format);
        return buffer;
    }

    private static byte[] bytes(ByteBuffer storage) {
        ByteBuffer view = storage.duplicate();
        byte[] bytes = new byte[view.remaining()];
        view.get(bytes);
        return bytes;
    }

    private static BakedQuad bakedQuad(float x, int tintIndex) {
        VertexFormat format = Attributes.DEFAULT_BAKED_FORMAT;
        ByteBuffer vertices = ByteBuffer.allocate(4 * format.getSize()).order(ByteOrder.LITTLE_ENDIAN);
        putVertex(vertices, x, -0.75f, 2.5f, 0xFFFFFFFF, 0.125f, 0.25f, 0x3B929E80);
        putVertex(vertices, x + 1, -0.75f, 2.5f, 0x7F7031CC, 0.875f, 0.25f, 0x71823B62);
        putVertex(vertices, x + 1, 0.25f, 2.5f, 0x0038EF09, 0.875f, 0.625f, 0x89E451FE);
        putVertex(vertices, x, 0.25f, 2.5f, 0xB4FF7600, 0.125f, 0.625f, 0xA57256BD);
        int[] data = new int[4 * format.getIntegerSize()];
        vertices.flip();
        vertices.asIntBuffer().get(data);
        return new BakedQuad(data, tintIndex, EnumFacing.NORTH, null, true, format);
    }

    private static void putVertex(ByteBuffer vertices, float x, float y, float z, int abgr, float u, float v, int padding) {
        vertices.putFloat(x).putFloat(y).putFloat(z).putInt(abgr).putFloat(u).putFloat(v).putInt(padding);
    }
}

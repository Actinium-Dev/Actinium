package com.dhj.actinium.render.terrain.compile;

import com.dhj.actinium.compat.littletiles.LittleTilesCompat;
import com.dhj.actinium.test.launch.ChunkBufferGrowthTweaker;
import com.dhj.actinium.test.launch.MixinProbeRunner;
import dhj.embeddedt.embeddium.api.shader.buffer.BufferBuilderExtension;
import dhj.embeddedt.embeddium.api.shader.buffer.VanillaQuadContext;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.util.BlockRenderLayer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.opengl.GL11;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

public class ChunkBufferGrowthTest {
    @Test
    void bulkWritesAndDirectVerticesSurviveGrowth(@TempDir Path directory) throws Exception {
        MixinProbeRunner.run(directory, ChunkBufferGrowthTweaker.class, "chunk-growth.ok",
            "particle-buffer-rewind.mixins.json");
    }

    public static void main(String[] args) throws Exception {
        verifyCachedLayerReuse();
        ChunkBufferBuilder layer = new ChunkBufferBuilder(null, BlockRenderLayer.SOLID);
        int initial = layer.getByteBuffer().capacity();
        assertEquals(64 * 1024, initial);
        verifyGrowth(layer, 128 * 1024);
        verifyGrowth(new BufferBuilder(initial / Integer.BYTES), initial + 2 * 1024 * 1024);

        // A single bulk write can exceed several growth quanta.
        int[] large = new int[4 * 3000 * DefaultVertexFormats.BLOCK.getIntegerSize()];
        Arrays.fill(large, 0x12345678);
        layer.begin(GL11.GL_QUADS, DefaultVertexFormats.BLOCK);
        layer.addVertexData(large);
        layer.finishDrawing();
        assertEquals(large.length * Integer.BYTES, layer.getByteBuffer().remaining());
        int[] copy = new int[large.length];
        layer.getByteBuffer().asIntBuffer().get(copy);
        assertArrayEquals(large, copy);
        // After the layer is larger than the vanilla quantum, one more quad adds only that quantum.
        int blockBytes = DefaultVertexFormats.BLOCK.getSize();
        int initialBytes = 3 * 1024 * 1024;
        ChunkBufferBuilder dense = new ChunkBufferBuilder(initialBytes / Integer.BYTES, null, BlockRenderLayer.CUTOUT);
        dense.begin(GL11.GL_QUADS, DefaultVertexFormats.BLOCK);
        int intsPerQuad = 4 * DefaultVertexFormats.BLOCK.getIntegerSize();
        int fullQuads = (initialBytes - blockBytes) / (4 * blockBytes);
        dense.addVertexData(new int[fullQuads * intsPerQuad]);
        assertEquals(initialBytes, dense.getByteBuffer().capacity());
        dense.addVertexData(new int[intsPerQuad]);
        dense.finishDrawing();
        assertEquals(initialBytes + 2 * 1024 * 1024, dense.getByteBuffer().capacity());
        assertEquals((fullQuads + 1) * 4 * blockBytes, dense.getByteBuffer().remaining());
        Files.writeString(Path.of("chunk-growth.ok"), "passed");
    }

    private static void verifyCachedLayerReuse() {
        ChunkBufferBuilder layer = new ChunkBufferBuilder(null, BlockRenderLayer.SOLID);
        BufferBuilderExtension extension = (BufferBuilderExtension) layer;
        ByteBuffer old = layer.getByteBuffer();
        int bytes = 800 * 4 * DefaultVertexFormats.BLOCK.getSize();
        byte[] vertices = new byte[bytes];
        for (int i = 0; i < bytes; i++) vertices[i] = (byte) (i * 31 + 7);
        ByteBuffer source = ByteBuffer.allocateDirect(bytes + 32);
        source.put(vertices).position(13);
        var contexts = new ArrayList<VanillaQuadContext>();
        for (int i = 0; i < 800; i++) {
            contexts.add(new VanillaQuadContext(1, 2, 3, i, (short) 0, (byte) 0));
        }

        layer.begin(GL11.GL_QUADS, DefaultVertexFormats.BLOCK);
        extension.actinium$setActiveQuadContext(contexts.getFirst());
        assertThrows(IllegalStateException.class,
                () -> LittleTilesCompat.appendCachedQuads(layer, source, bytes - 1, contexts));
        assertEquals(0, layer.getVertexCount());
        LittleTilesCompat.appendCachedQuads(layer, source, bytes, contexts);
        assertNotSame(old, layer.getByteBuffer());
        assertEquals(13, source.position());
        assertEquals(bytes + 32, source.limit());
        layer.finishDrawing();
        assertEquals(3200, layer.getVertexCount());
        assertEquals(contexts, extension.actinium$consumeQuadContexts());
        ByteBuffer data = layer.getByteBuffer();
        assertEquals(bytes, data.remaining());
        byte[] copy = new byte[bytes];
        data.duplicate().get(copy);
        assertArrayEquals(vertices, copy);

        // Retain the old allocation while the same worker starts the next section on this layer.
        byte[] original = new byte[old.capacity()];
        old.duplicate().clear().get(original);
        layer.begin(GL11.GL_QUADS, DefaultVertexFormats.BLOCK);
        layer.pos(17.5, -2.0, 9.25).color(1, 2, 3, 4).tex(0.25, 0.75).lightmap(32, 96).endVertex();
        layer.finishDrawing();
        assertSame(data, layer.getByteBuffer());
        assertEquals(1, layer.getVertexCount());
        assertEquals(17.5f, data.getFloat(0));
        assertEquals(-2.0f, data.getFloat(4));
        assertEquals(9.25f, data.getFloat(8));
        assertEquals(1, data.get(12));
        assertEquals(4, data.get(15));
        assertEquals(0.25f, data.getFloat(16));
        assertEquals(0.75f, data.getFloat(20));
        assertEquals(96, data.getShort(24));
        assertEquals(32, data.getShort(26));
        byte[] after = new byte[old.capacity()];
        old.duplicate().clear().get(after);
        assertArrayEquals(original, after);

        // More than one tile can append to a layer already holding vanilla geometry.
        layer.begin(GL11.GL_QUADS, DefaultVertexFormats.BLOCK);
        layer.addVertexData(new int[4 * DefaultVertexFormats.BLOCK.getIntegerSize()]);
        extension.actinium$appendQuadContexts(contexts.subList(0, 1));
        int quadBytes = 4 * DefaultVertexFormats.BLOCK.getSize();
        LittleTilesCompat.appendCachedQuads(layer, source, quadBytes, contexts.subList(1, 2));
        LittleTilesCompat.appendCachedQuads(layer, source, quadBytes, contexts.subList(2, 3));
        layer.finishDrawing();
        assertEquals(12, layer.getVertexCount());
        assertEquals(contexts.subList(0, 3), extension.actinium$consumeQuadContexts());
        assertEquals(0, data.getInt(0));
        assertEquals(vertices[0], data.get(quadBytes));
        assertEquals(vertices[0], data.get(2 * quadBytes));
    }

    private static void verifyGrowth(BufferBuilder buffer, int expectedCapacity) {
        int stride = DefaultVertexFormats.BLOCK.getIntegerSize();
        int[] vertices = new int[2 * 400 * 4 * stride];
        Arrays.setAll(vertices, i -> 31 * i + 7);
        ByteBuffer first = buffer.getByteBuffer();
        buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.BLOCK);
        buffer.addVertexData(Arrays.copyOfRange(vertices, 0, vertices.length / 2));
        assertSame(first, buffer.getByteBuffer());
        buffer.addVertexData(Arrays.copyOfRange(vertices, vertices.length / 2, vertices.length));
        buffer.finishDrawing();
        ByteBuffer result = buffer.getByteBuffer().duplicate().order(ByteOrder.nativeOrder());
        assertEquals(expectedCapacity, result.capacity());
        assertEquals(vertices.length * Integer.BYTES, result.remaining());
        int[] copy = new int[vertices.length];
        result.asIntBuffer().get(copy);
        assertArrayEquals(vertices, copy);

        // The optimized attribute writer caches a native address. Exercise that address after relocation.
        buffer.begin(GL11.GL_POINTS, DefaultVertexFormats.POSITION);
        buffer.pos(17.5, -2.0, 9.25).endVertex();
        buffer.finishDrawing();
        assertEquals(17.5f, buffer.getByteBuffer().getFloat(0));
        assertEquals(-2.0f, buffer.getByteBuffer().getFloat(Float.BYTES));
        assertEquals(9.25f, buffer.getByteBuffer().getFloat(2 * Float.BYTES));
    }
}

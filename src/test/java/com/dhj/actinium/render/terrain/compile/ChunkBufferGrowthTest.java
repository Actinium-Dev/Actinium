package com.dhj.actinium.render.terrain.compile;

import com.dhj.actinium.compat.littletiles.LittleTilesCompat;
import com.dhj.actinium.mixinterface.features.iris.ParticleVertexRange;
import com.dhj.actinium.test.launch.ChunkBufferGrowthTweaker;
import com.dhj.actinium.test.launch.MixinProbeRunner;
import dhj.embeddedt.embeddium.api.shader.buffer.BufferBuilderExtension;
import dhj.embeddedt.embeddium.api.shader.buffer.VanillaQuadContext;
import dhj.embeddedt.embeddium.api.shader.vertex.ExtendedDataHelper;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.Material;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.parameters.AlphaCutoffParameter;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkMeshFormats;
import net.coderbot.iris.celeritas.buffer.ShaderMaterialOverrideState;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Blocks;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class ChunkBufferGrowthTest {
    @Test
    void bulkWritesAndDirectVerticesSurviveGrowth(@TempDir Path directory) throws Exception {
        MixinProbeRunner.run(directory, ChunkBufferGrowthTweaker.class, "chunk-growth.ok",
            "particle-buffer-rewind.mixins.json");
    }

    public static void main(String[] args) throws Exception {
        verifyCachedLayerReuse();
        verifyPendingQuadContexts();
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

    private static void verifyPendingQuadContexts() {
        Bootstrap.register();
        var layer = new ChunkBufferBuilder(null, BlockRenderLayer.SOLID);
        var nestedLayer = new ChunkBufferBuilder(null, BlockRenderLayer.TRANSLUCENT);
        BufferBuilderExtension extension = (BufferBuilderExtension) layer;
        BufferBuilderExtension nested = (BufferBuilderExtension) nestedLayer;
        ParticleVertexRange range = (ParticleVertexRange) layer;
        int stride = DefaultVertexFormats.BLOCK.getIntegerSize();
        int vertexBytes = DefaultVertexFormats.BLOCK.getSize();
        int previousOverride = ShaderMaterialOverrideState.getBlockId();
        try {
            ShaderMaterialOverrideState.clear();
            layer.begin(GL11.GL_QUADS, DefaultVertexFormats.BLOCK);
            extension.actinium$setPendingQuadContext(1, 2, 3, 17, ExtendedDataHelper.FLUID_RENDER_TYPE,
                    (byte) 9, null, true, null);
            assertTrue(range.actinium$hasQuadMetadata());
            layer.addVertexData(new int[stride]);
            layer.putBulkData(ByteBuffer.allocateDirect(2 * vertexBytes));
            assertTrue(extension.actinium$copyQuadContexts().isEmpty());

            var material = new Material(TerrainRenderPass.builder().name("pack_overlay")
                    .primitiveType(QuadPrimitiveType.TRIANGULATED).vertexType(ChunkMeshFormats.COMPACT).build(),
                    AlphaCutoffParameter.ZERO, false);
            var state = Blocks.STAINED_GLASS.getDefaultState();
            nestedLayer.begin(GL11.GL_QUADS, DefaultVertexFormats.BLOCK);
            nested.actinium$setPendingQuadContext(4, 5, 6, -1, ExtendedDataHelper.BLOCK_RENDER_TYPE,
                    (byte) 0, state, true, material);
            ShaderMaterialOverrideState.setBlockId(31);
            nestedLayer.addVertexData(new int[4 * stride]);
            nestedLayer.finishDrawing();
            var deferred = nested.actinium$consumeQuadContexts().getFirst();
            assertSame(state, deferred.deferredBlockState());
            assertSame(material, deferred.renderMaterial());
            assertFalse(deferred.allowRenderPassOptimization());
            assertEquals(4, deferred.localPosX());
            assertEquals(31, deferred.withResolvedBlockState(99, (byte) 6).blockStateId());

            ShaderMaterialOverrideState.clear();
            layer.pos(0, 0, 0).color(1, 2, 3, 4).tex(0, 0).lightmap(0, 0).endVertex();
            var base = extension.actinium$copyQuadContexts().getFirst();
            assertEquals(1, base.localPosX());
            assertEquals(2, base.localPosY());
            assertEquals(3, base.localPosZ());
            assertEquals(17, base.blockStateId());
            assertEquals(9, base.lightValue());
            assertEquals(ExtendedDataHelper.FLUID_RENDER_TYPE, base.renderType());
            assertTrue(base.allowRenderPassOptimization());

            ShaderMaterialOverrideState.setBlockId(42);
            layer.addVertexData(new int[8 * stride]);
            ShaderMaterialOverrideState.clear();
            layer.putBulkData(ByteBuffer.allocateDirect(4 * vertexBytes));
            extension.actinium$setPendingQuadContext(7, 8, 9, 21, ExtendedDataHelper.BLOCK_RENDER_TYPE,
                    (byte) 2, null, false, null);
            layer.addVertexData(new int[4 * stride]);
            layer.finishDrawing();
            var contexts = extension.actinium$consumeQuadContexts();
            assertEquals(5, contexts.size());
            assertSame(base, contexts.get(0));
            assertEquals(42, contexts.get(1).blockStateId());
            assertSame(contexts.get(1), contexts.get(2));
            assertSame(base, contexts.get(3));
            assertEquals(7, contexts.get(4).localPosX());
            assertEquals(21, contexts.get(4).blockStateId());
            assertFalse(contexts.get(4).allowRenderPassOptimization());
            assertFalse(range.actinium$hasQuadMetadata());

            layer.begin(GL11.GL_QUADS, DefaultVertexFormats.BLOCK);
            extension.actinium$setPendingQuadContext(1, 2, 3, 17, ExtendedDataHelper.BLOCK_RENDER_TYPE,
                    (byte) 0, null, true, null);
            layer.finishDrawing();
            assertTrue(extension.actinium$consumeQuadContexts().isEmpty());
            assertFalse(range.actinium$hasQuadMetadata());

            layer.begin(GL11.GL_QUADS, DefaultVertexFormats.BLOCK);
            extension.actinium$setPendingQuadContext(1, 2, 3, 17, ExtendedDataHelper.BLOCK_RENDER_TYPE,
                    (byte) 0, null, true, null);
            layer.finishDrawing();
            layer.begin(GL11.GL_QUADS, DefaultVertexFormats.BLOCK);
            layer.addVertexData(new int[4 * stride]);
            layer.finishDrawing();
            assertTrue(extension.actinium$consumeQuadContexts().isEmpty());

            layer.begin(GL11.GL_QUADS, DefaultVertexFormats.BLOCK);
            extension.actinium$setPendingQuadContext(10, 11, 12, 25, ExtendedDataHelper.BLOCK_RENDER_TYPE,
                    (byte) 0, null, true, null);
            extension.actinium$setActiveQuadContext(null);
            layer.addVertexData(new int[4 * stride]);
            layer.finishDrawing();
            assertTrue(extension.actinium$consumeQuadContexts().isEmpty());

            layer.begin(GL11.GL_TRIANGLES, DefaultVertexFormats.BLOCK);
            extension.actinium$setPendingQuadContext(1, 2, 3, 17, ExtendedDataHelper.BLOCK_RENDER_TYPE,
                    (byte) 0, null, true, null);
            layer.addVertexData(new int[6 * stride]);
            layer.finishDrawing();
            assertTrue(extension.actinium$consumeQuadContexts().isEmpty());

            layer.begin(GL11.GL_QUADS, DefaultVertexFormats.BLOCK);
            extension.actinium$setPendingQuadContext(1, 2, 3, 17, ExtendedDataHelper.BLOCK_RENDER_TYPE,
                    (byte) 0, null, true, null);
            extension.actinium$setActiveQuadContext(base);
            layer.addVertexData(new int[4 * stride]);
            assertSame(base, extension.actinium$copyQuadContexts().getFirst());
            extension.actinium$setPendingQuadContext(4, 5, 6, 31, ExtendedDataHelper.BLOCK_RENDER_TYPE,
                    (byte) 0, null, true, null);
            extension.actinium$discard();
            assertFalse(range.actinium$hasQuadMetadata());
            assertTrue(extension.actinium$consumeQuadContexts().isEmpty());
            assertEquals(17, base.blockStateId());
        } finally {
            ShaderMaterialOverrideState.setBlockId(previousOverride);
        }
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

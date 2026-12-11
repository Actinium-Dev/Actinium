package com.dhj.actinium.render.terrain;

import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import dhj.embeddedt.embeddium.api.shader.BlockRenderLayer;
import dhj.embeddedt.embeddium.api.shader.ShaderProvider;
import dhj.embeddedt.embeddium.api.shader.ShaderProviderHolder;
import dhj.embeddedt.embeddium.impl.gl.device.CommandList;
import dhj.embeddedt.embeddium.impl.gl.device.IndirectMultiDrawBatch;
import dhj.embeddedt.embeddium.impl.gl.device.MultiDrawBatchFactory;
import dhj.embeddedt.embeddium.impl.gl.device.RenderDevice;
import dhj.embeddedt.embeddium.impl.gl.shader.GlProgram;
import dhj.embeddedt.embeddium.impl.render.chunk.RenderPassConfiguration;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import dhj.embeddedt.embeddium.impl.render.chunk.data.SectionRenderDataStorage;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.ChunkRenderList;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.RenderVisualsService;
import dhj.embeddedt.embeddium.impl.render.chunk.multidraw.BatchAssembler;
import dhj.embeddedt.embeddium.impl.render.chunk.multidraw.CachedBatch;
import dhj.embeddedt.embeddium.impl.render.chunk.region.RenderRegion;
import dhj.embeddedt.embeddium.impl.render.chunk.region.RenderRegionTestFactory;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderInterface;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexType;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.impl.CompactChunkVertex;
import dhj.embeddedt.embeddium.impl.render.viewport.CameraTransform;
import net.minecraft.block.Block;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL40;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

/** Exercises the host renderer cache with distinct main and shadow lists in a real GL context. */
class ShadowBatchCacheGLTest extends GLStateManagerIntegrationFixture {
    private static final int GEOMETRY = 1 << RenderVisualsService.HAS_BLOCK_GEOMETRY;
    private static final CameraTransform CAMERA = new CameraTransform(0, 0, 0);
    private final TestShaderProvider provider = new TestShaderProvider();
    private ShaderProvider previousProvider;
    private MultiDrawBatchFactory previousFactory;
    private CommandList commands;
    private SectionRenderDataStorage storage;
    private RenderRegion region;
    private ChunkRenderList mainList;
    private ChunkRenderList shadowList;
    private TerrainRenderPass pass;
    private TestRenderer renderer;
    private int builds;

    @BeforeEach
    void setUp() {
        previousProvider = ShaderProviderHolder.getProvider();
        ShaderProviderHolder.setProvider(provider);
        previousFactory = BatchAssembler.getBatchFactory();
        BatchAssembler.setBatchFactory(IndirectMultiDrawBatch::new);
        RenderDevice.INSTANCE.makeActive();
        commands = RenderDevice.INSTANCE.createCommandList();
        var vertex = new CompactChunkVertex();
        region = RenderRegionTestFactory.create(0, 0, 0, 0, vertex.getVertexFormat().getStride());
        storage = new SectionRenderDataStorage(QuadPrimitiveType.TRIANGULATED, false, 1);
        mainList = new ChunkRenderList(region);
        mainList.add(0, GEOMETRY);
        shadowList = new ChunkRenderList(region);
        shadowList.add(0, GEOMETRY);
        shadowList.add(1, GEOMETRY);
        pass = TerrainRenderPass.builder().name("solid").primitiveType(QuadPrimitiveType.TRIANGULATED)
            .vertexType(vertex).build();
        renderer = new TestRenderer();
    }

    @AfterEach
    void tearDown() {
        try {
            if (renderer != null) renderer.delete(commands);
        } finally {
            try {
                if (storage != null) storage.delete(commands);
            } finally {
                RenderDevice.INSTANCE.makeInactive();
                BatchAssembler.setBatchFactory(previousFactory);
                ShaderProviderHolder.setProvider(previousProvider);
            }
        }
    }

    @Test
    void alternatingViewsBuildOnlyOncePerView() {
        int frames = 60;
        for (int frame = 0; frame < frames; frame++) {
            build(true);
            build(false);
        }
        System.out.printf("Shadow batch cache: requests=%d builds=%d hits=%d%n", frames * 2, builds, frames * 2 - builds);
        assertEquals(2, builds, "Stable lists must build once per view across alternating frames");
    }

    @Test
    void listChangesAndInvalidationRebuildTheAffectedViews() {
        CachedBatch main = build(false);
        int mainBuffer = boundBuffer();
        CachedBatch shadow = build(true);
        int shadowBuffer = boundBuffer();
        assertNotEquals(mainBuffer, shadowBuffer);

        mainList.add(2, GEOMETRY);
        assertNotSame(main, build(false));
        assertSame(shadow, build(true));
        assertEquals(3, builds);

        storage.invalidateCachedBatches();
        assertNotSame(shadow, build(true));
        build(false);
        assertEquals(5, builds, "A mesh update invalidates both views");
        assertSame(build(true), build(true));
        storage.delete(commands);
        storage = null;
        assertFalse(GL15C.glIsBuffer(mainBuffer));
        assertFalse(GL15C.glIsBuffer(shadowBuffer));
    }

    @Test
    void disablingTheShaderProviderReusesTheMainView() {
        CachedBatch main = build(false);
        build(true);
        ShaderProviderHolder.setProvider(null);
        assertSame(main, build(false));
    }

    private CachedBatch build(boolean shadow) {
        provider.shadow = shadow;
        return renderer.build(shadow ? shadowList : mainList);
    }

    private static int boundBuffer() {
        return GL11C.glGetInteger(GL40.GL_DRAW_INDIRECT_BUFFER_BINDING);
    }

    private final class TestRenderer extends VintageRenderSectionManager.ChunkRenderer {
        TestRenderer() {
            super(RenderDevice.INSTANCE, new RenderPassConfiguration<>(Map.of(), Map.of("solid", List.of(pass)),
                null, null, null));
        }

        CachedBatch build(ChunkRenderList list) {
            var params = batchCacheParams(false);
            CachedBatch previous = storage.getCachedMultiDrawBatch(commands, params);
            CachedBatch result = getRegionBatch(commands, region, storage, list, CAMERA, pass, params);
            if (previous != result) builds++;
            return result;
        }
    }

    private static final class TestShaderProvider implements ShaderProvider {
        boolean shadow;

        @Override public boolean isShadersEnabled() { return true; }
        @Override public boolean isShadowPass() { return shadow; }
        @Override public boolean shouldUseFaceCulling() { return false; }
        @Override public GlProgram<? extends ChunkShaderInterface> getShaderOverride(TerrainRenderPass pass) { return null; }
        @Override public ChunkVertexType getVertexType(ChunkVertexType defaultType) { return defaultType; }
        @Override public void setRenderPassConfiguration(RenderPassConfiguration<?> configuration) {}
        @Override public Map<Block, BlockRenderLayer> getBlockTypeIds() { return Map.of(); }
    }
}

package com.dhj.actinium.compat.lumenized;

import dhj.embeddedt.embeddium.impl.render.chunk.RenderPassConfiguration;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.RenderListPool;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.SortedRenderLists;
import dhj.embeddedt.embeddium.impl.render.chunk.lists.VisibleChunkCollector;
import dhj.embeddedt.embeddium.impl.render.chunk.occlusion.SectionLattice;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.Material;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.parameters.AlphaCutoffParameter;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkMeshFormats;
import net.minecraft.util.BlockRenderLayer;
import org.joml.Vector3i;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BloomTerrainTest {
    // The test JVM has no mod-added enum constants. Use an existing key for the stage lookup.
    private static final BlockRenderLayer LAYER = BlockRenderLayer.CUTOUT;

    @Test
    void requiresPublishedListsAndAKnownMapping() {
        var configuration = stages(List.of(pass("bloom")));
        var published = view();

        assertFalse(BloomTerrain.passesEmpty(LAYER, configuration, SortedRenderLists.empty()));
        assertFalse(BloomTerrain.passesEmpty(BlockRenderLayer.SOLID, configuration, published));
        assertFalse(BloomTerrain.passesEmpty(LAYER, stages(List.of()), published));
        assertTrue(BloomTerrain.passesEmpty(LAYER, configuration, published));
    }

    @Test
    void checksEveryMappedPassByIdentityInTheSuppliedView() {
        var first = pass("bloom");
        var second = pass("additional");
        var configuration = stages(List.of(first, second));
        var otherView = view(pass("bloom"));
        var activeView = view(second);

        assertTrue(BloomTerrain.passesEmpty(LAYER, configuration, otherView));
        assertFalse(BloomTerrain.passesEmpty(LAYER, configuration, activeView));
        assertFalse(BloomTerrain.passesEmpty(LAYER, configuration, view(first)));
        assertTrue(BloomTerrain.passesEmpty(LAYER, configuration, otherView));
    }

    private static SortedRenderLists view(TerrainRenderPass... visible) {
        var collector = new VisibleChunkCollector(new SectionLattice(0, 16, false, false),
                new RenderListPool().beginSearch(0), 1, 0, new Vector3i());
        var lists = collector.createRenderLists();
        lists.getPasses().addAll(List.of(visible));
        return lists;
    }

    private static RenderPassConfiguration<BlockRenderLayer> stages(List<TerrainRenderPass> passes) {
        var material = new Material(pass("solid"), AlphaCutoffParameter.ZERO, true);
        return new RenderPassConfiguration<>(Map.of(LAYER, material), Map.of(LAYER, passes),
                material, material, material);
    }

    private static TerrainRenderPass pass(String name) {
        return TerrainRenderPass.builder().name(name).primitiveType(QuadPrimitiveType.TRIANGULATED)
                .vertexType(ChunkMeshFormats.COMPACT).build();
    }
}

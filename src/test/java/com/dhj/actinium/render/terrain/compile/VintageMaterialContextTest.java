package com.dhj.actinium.render.terrain.compile;

import dhj.embeddedt.embeddium.impl.render.chunk.RenderPassConfiguration;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.Material;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.parameters.AlphaCutoffParameter;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkMeshFormats;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexType;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchMode;
import net.coderbot.iris.celeritas.vertices.ExtendedChunkVertexType;
import net.coderbot.iris.celeritas.vertices.TerrainVertexFormatRequirements;
import net.minecraft.util.BlockRenderLayer;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mockStatic;

class VintageMaterialContextTest {
    @Test
    void ordinaryFormatsHaveNoBlockMaterialContext() {
        for (ChunkVertexType type : List.of(ChunkMeshFormats.COMPACT, ChunkMeshFormats.VANILLA_LIKE)) {
            Material plain = material(type, "plain");
            assertFalse(VintageChunkBuildContext.usesContextualMaterial(configuration(plain, plain, Map.of())));
        }

        try (var fetchMode = mockStatic(VertexFetchMode.class)) {
            fetchMode.when(() -> VertexFetchMode.select(ChunkMeshFormats.QUAD_RELATIVE.getLayout()))
                    .thenReturn(VertexFetchMode.PULLED);
            Material plain = material(ChunkMeshFormats.QUAD_RELATIVE, "plain");
            assertFalse(VintageChunkBuildContext.usesContextualMaterial(configuration(plain, plain, Map.of())));
        }
    }

    @Test
    void extraAndOptimizedTargetPassesCanRequireBlockMaterialContext() {
        Material plain = material(ChunkMeshFormats.COMPACT, "plain");
        Material shader = material(new ExtendedChunkVertexType(TerrainVertexFormatRequirements.all()), "shader");

        assertTrue(VintageChunkBuildContext.usesContextualMaterial(configuration(plain, plain, Map.of("extra", shader))));
        assertTrue(VintageChunkBuildContext.usesContextualMaterial(configuration(plain, shader, Map.of())));
    }

    private static RenderPassConfiguration<BlockRenderLayer> configuration(Material plain, Material fluid, Map<String, Material> named) {
        return new RenderPassConfiguration<>(Map.of(BlockRenderLayer.SOLID, plain),
                Map.of(BlockRenderLayer.SOLID, List.of(plain.pass)), plain, plain, plain, fluid, named);
    }

    private static Material material(ChunkVertexType type, String name) {
        TerrainRenderPass pass = TerrainRenderPass.builder().name(name)
                .primitiveType(QuadPrimitiveType.TRIANGULATED).vertexType(type).build();
        return new Material(pass, AlphaCutoffParameter.ZERO, false);
    }
}

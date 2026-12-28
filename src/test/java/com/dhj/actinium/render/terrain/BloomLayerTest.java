package com.dhj.actinium.render.terrain;

import com.dhj.actinium.runtime.ActiniumRuntime;
import com.google.common.collect.ImmutableListMultimap;
import dhj.embeddedt.embeddium.impl.render.chunk.RenderPassConfiguration;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.Material;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.parameters.AlphaCutoffParameter;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkMeshFormats;
import net.minecraft.util.BlockRenderLayer;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.EnumMap;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class BloomLayerTest {
    // The test JVM has no mod-added BlockRenderLayer constants.
    private enum Layer { CUTOUT, BLOOM, OTHER }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shaderSwitchMovesOnlyBloomGeometryAndNeverReplaysCutoutsLate(boolean consolidated) {
        var options = ActiniumRuntime.options().performance;
        boolean previous = options.useRenderPassConsolidation;
        options.useRenderPassConsolidation = consolidated;
        try {
            var base = VintageRenderPassConfigurationBuilder.build(ChunkMeshFormats.COMPACT, true, null);
            var cutout = base.getMaterialForRenderType(BlockRenderLayer.CUTOUT);
            assertEquals(consolidated, cutout.pass == base.defaultCutoutMippedMaterial().pass);
            for (boolean shaders : new boolean[] { false, true, false }) {
                var layout = layout(base, cutout, shaders);
                var bloom = layout.getMaterialForRenderType(Layer.BLOOM);
                assertSame(cutout, layout.getMaterialForRenderType(Layer.CUTOUT));
                assertEquals(List.of(cutout.pass), layout.vanillaRenderStages().get(Layer.CUTOUT));
                if (shaders) {
                    assertSame(cutout, bloom);
                    assertTrue(bloom.pass.writesDepth());
                    assertTrue(bloom.pass.supportsFragmentDiscard());
                    assertFalse(bloom.mipped);
                    assertFalse(layout.vanillaRenderStages().containsKey(Layer.BLOOM));
                } else {
                    assertNotSame(cutout.pass, bloom.pass);
                    assertFalse(bloom.pass.writesDepth());
                    assertTrue(bloom.mipped);
                    assertEquals(List.of(bloom.pass), layout.vanillaRenderStages().get(Layer.BLOOM));
                }
                var other = layout.getMaterialForRenderType(Layer.OTHER);
                assertNotSame(cutout.pass, other.pass);
                assertTrue(other.pass.writesDepth());
                assertEquals(List.of(other.pass), layout.vanillaRenderStages().get(Layer.OTHER));
            }
        } finally {
            options.useRenderPassConsolidation = previous;
        }
    }

    private static RenderPassConfiguration<Layer> layout(RenderPassConfiguration<BlockRenderLayer> base,
            Material cutout, boolean shaders) {
        var materials = new EnumMap<Layer, Material>(Layer.class);
        var stages = ImmutableListMultimap.<Layer, TerrainRenderPass>builder();
        materials.put(Layer.CUTOUT, cutout);
        stages.put(Layer.CUTOUT, cutout.pass);
        VintageRenderPassConfigurationBuilder.registerCustomLayers(Layer.values(), shaders, cutout,
                materials, stages, layer -> {
            var pass = VintageRenderPassConfigurationBuilder.customPass(TerrainRenderPass.builder()
                    .vertexType(ChunkMeshFormats.COMPACT).primitiveType(QuadPrimitiveType.TRIANGULATED), layer.name());
            return new Material(pass, AlphaCutoffParameter.HALF, true);
        });
        return new RenderPassConfiguration<>(materials, stages.build().asMap(), base.defaultSolidMaterial(),
                base.defaultCutoutMippedMaterial(), base.defaultTranslucentMaterial());
    }
}

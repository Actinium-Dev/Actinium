package com.dhj.actinium.render.terrain;

import com.dhj.actinium.render.terrain.compile.CutoutGlass;
import com.dhj.actinium.render.terrain.compile.VintageTranslucentMaterials;
import com.dhj.actinium.runtime.ActiniumRuntime;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkMeshFormats;
import net.minecraft.util.BlockRenderLayer;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class GlassPassTest {
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void coverageFollowsTheCutoutPassWithoutRequiringAContextForPackInspection(boolean consolidated) {
        var options = ActiniumRuntime.options().performance;
        boolean previous = options.useRenderPassConsolidation;
        options.useRenderPassConsolidation = consolidated;
        try {
            var layout = VintageRenderPassConfigurationBuilder.build(ChunkMeshFormats.COMPACT, true, null);
            assertFalse(layout.namedMaterials().containsKey(CutoutGlass.KEY));
            String filter = "ACTINIUM_SOLID_MINIFICATION";
            assertFalse(layout.getMaterialForRenderType(BlockRenderLayer.SOLID).pass.extraDefines().containsKey(filter));
            var unmipped = VintageRenderPassConfigurationBuilder.build(ChunkMeshFormats.COMPACT, false, null, true);
            assertFalse(unmipped.getMaterialForRenderType(BlockRenderLayer.SOLID).pass.extraDefines().containsKey(filter));
            var live = VintageRenderPassConfigurationBuilder.build(ChunkMeshFormats.COMPACT, true, null, true);
            var solid = live.defaultSolidMaterial();
            var lava = VintageTranslucentMaterials.select(live, BlockRenderLayer.SOLID, solid, null, true, false);
            assertSame(solid.pass, lava.pass);
            assertTrue(lava.pass.writesDepth());
            assertTrue(lava.mipped);
            assertNotEquals(solid.bits(), lava.bits());
            assertSame(solid, VintageTranslucentMaterials.select(live, BlockRenderLayer.SOLID, solid, null, false, false));
            assertSame(live.defaultFluidMaterial(), VintageTranslucentMaterials.select(live,
                    BlockRenderLayer.TRANSLUCENT, live.defaultTranslucentMaterial(), null, true, false));
            for (var other : List.of(layout, unmipped)) {
                assertSame(other.defaultSolidMaterial(), VintageTranslucentMaterials.select(other,
                        BlockRenderLayer.SOLID, other.defaultSolidMaterial(), null, true, false));
            }
            for (var layer : BlockRenderLayer.values()) {
                assertEquals(layer == BlockRenderLayer.SOLID,
                        live.getMaterialForRenderType(layer).pass.extraDefines().containsKey(filter));
            }
            String translucent = "ACTINIUM_TRANSLUCENT_MINIFICATION";
            assertTrue(live.defaultTranslucentMaterial().pass.extraDefines().containsKey(translucent));
            assertFalse(live.defaultFluidMaterial().pass.extraDefines().containsKey(translucent));
            assertFalse(unmipped.defaultTranslucentMaterial().pass.extraDefines().containsKey(translucent));
            assertFalse(layout.defaultTranslucentMaterial().pass.extraDefines().containsKey(translucent));
            assertEquals(live.defaultFluidMaterial().pass.extraDefines().containsKey("TRANSLUCENCY_SPLIT"),
                    live.defaultTranslucentMaterial().pass.extraDefines().containsKey("TRANSLUCENCY_SPLIT"));
            var glass = live.namedMaterials().get(CutoutGlass.KEY);
            assertNotNull(glass);
            assertSame(live.getMaterialForRenderType(BlockRenderLayer.CUTOUT).pass, glass.pass);
            assertTrue(glass.pass.extraDefines().containsKey("ACTINIUM_GLASS_COVERAGE"));
            assertFalse(live.getMaterialForRenderType(BlockRenderLayer.SOLID).pass.extraDefines()
                    .containsKey("ACTINIUM_GLASS_COVERAGE"));
            assertFalse(live.getMaterialForRenderType(BlockRenderLayer.TRANSLUCENT).pass.extraDefines()
                    .containsKey("ACTINIUM_GLASS_COVERAGE"));
        } finally {
            options.useRenderPassConsolidation = previous;
        }
    }
}

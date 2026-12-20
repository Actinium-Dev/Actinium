package com.dhj.actinium.render.terrain;

import com.dhj.actinium.render.terrain.compile.CutoutGlass;
import com.dhj.actinium.runtime.ActiniumRuntime;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkMeshFormats;
import net.minecraft.util.BlockRenderLayer;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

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
            var live = VintageRenderPassConfigurationBuilder.build(ChunkMeshFormats.COMPACT, true, null, true);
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

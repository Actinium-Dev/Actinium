package net.coderbot.iris.shaderpack.loading;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ProgramIdFallbackTest {
    @Test
    void terrainFallbackChainEndsAtBasic() {
        assertEquals(
            List.of(ProgramId.TerrainSolid, ProgramId.Terrain, ProgramId.TexturedLit, ProgramId.Textured, ProgramId.Basic),
            fallbackChain(ProgramId.TerrainSolid)
        );
    }

    @Test
    void specializedEntityAndWaterProgramsUseExpectedFallbacks() {
        assertEquals(
            List.of(ProgramId.EntitiesGlowing, ProgramId.Entities, ProgramId.TexturedLit, ProgramId.Textured, ProgramId.Basic),
            fallbackChain(ProgramId.EntitiesGlowing)
        );
        assertEquals(
            List.of(ProgramId.HandWater, ProgramId.Hand, ProgramId.TexturedLit, ProgramId.Textured, ProgramId.Basic),
            fallbackChain(ProgramId.HandWater)
        );
        assertEquals(
            List.of(ProgramId.DhWater, ProgramId.DhTerrain),
            fallbackChain(ProgramId.DhWater)
        );
    }

    private static List<ProgramId> fallbackChain(ProgramId start) {
        List<ProgramId> chain = new ArrayList<>();
        ProgramId current = start;
        while (current != null && !chain.contains(current)) {
            chain.add(current);
            current = current.getFallback().orElse(null);
        }
        return List.copyOf(chain);
    }
}

package com.dhj.actinium.render.terrain;

import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SpawnerOcclusionTest {
    @Test
    void openingBesideBlockedCenterKeepsPreviewVisible() {
        BlockPos cage = new BlockPos(2, 2, 2);
        var wall = new SpawnerOcclusion(p -> p.getX() == 4);
        var opening = new SpawnerOcclusion(p -> p.getX() == 4 && p.getZ() == 2);
        assertTrue(wall.hidden(cage, 10.5, 2.5, 3.9));
        assertFalse(opening.hidden(cage, 10.5, 2.5, 3.9));
        assertFalse(wall.hidden(cage, 3.5, 2.5, 2.5));
    }

    @Test
    void floorBelowCageAtNegativeCoordinatesBlocksOnlyViewsFromBelow() {
        BlockPos cage = new BlockPos(-4, 3, -8);
        var floor = new SpawnerOcclusion(p -> p.getY() == 1 && p.getX() == -4 && p.getZ() == -8);
        assertTrue(floor.hidden(cage, -3.5, -2.5, -7.5));
        assertFalse(floor.hidden(cage, -3.5, 8.5, -7.5));
    }
}

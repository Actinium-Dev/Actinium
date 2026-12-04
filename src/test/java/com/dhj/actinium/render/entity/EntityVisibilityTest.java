package com.dhj.actinium.render.entity;

import net.minecraft.entity.Entity;
import net.minecraft.init.Bootstrap;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.AxisAlignedBB;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EntityVisibilityTest {
    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    @Test
    void visibleBoxesSkipSyncedAnnotationQueries() {
        final ProbeEntity entity = new ProbeEntity();
        entity.box = new AxisAlignedBB(-3, 8, 1, -1, 11, 2);
        final Terrain terrain = new Terrain(true);

        assertTrue(EntityVisibility.isVisible(entity, terrain));

        assertEquals(1, terrain.queries);
        assertArrayEquals(new double[] {-3, 8, 1, -1, 11, 2}, terrain.coordinates);
        assertEquals(0, entity.glowQueries);
        assertEquals(0, entity.nameQueries);
    }

    @Test
    void culledGlowingEntitiesRemainVisibleWithoutANameLookup() {
        final ProbeEntity entity = new ProbeEntity();
        entity.glowing = true;
        final Terrain terrain = new Terrain(false);

        assertTrue(EntityVisibility.isVisible(entity, terrain));

        assertEquals(1, terrain.queries);
        assertEquals(1, entity.glowQueries);
        assertEquals(0, entity.nameQueries);
    }

    @Test
    void culledNamedEntitiesRemainVisibleAndUnannotatedEntitiesAreCulled() {
        final ProbeEntity entity = new ProbeEntity();
        final Terrain terrain = new Terrain(false);
        entity.named = true;
        assertTrue(EntityVisibility.isVisible(entity, terrain));
        entity.named = false;
        assertFalse(EntityVisibility.isVisible(entity, terrain));
        assertEquals(2, terrain.queries);
        assertEquals(2, entity.glowQueries);
        assertEquals(2, entity.nameQueries);

        terrain.visible = true;
        assertTrue(EntityVisibility.isVisible(entity, terrain));
        assertEquals(3, terrain.queries);
        assertEquals(2, entity.glowQueries);
        assertEquals(2, entity.nameQueries);
    }

    @Test
    void missingDegenerateAndVeryLargeBoxesBypassTheTerrainAndAnnotationQueries() {
        final ProbeEntity entity = new ProbeEntity();
        final Terrain terrain = new Terrain(false);
        entity.box = null;
        assertTrue(EntityVisibility.isVisible(entity, terrain));
        entity.box = new AxisAlignedBB(1, 1, 1, 1, 2, 3);
        assertTrue(EntityVisibility.isVisible(entity, terrain));
        entity.box = new AxisAlignedBB(-1000, -1000, -1000, 1000, 1000, 1000);
        assertTrue(EntityVisibility.isVisible(entity, terrain));
        assertEquals(0, terrain.queries);
        assertEquals(0, entity.glowQueries);
        assertEquals(0, entity.nameQueries);
    }

    private static final class Terrain implements BoxVisibility {
        private boolean visible;
        private int queries;
        private final double[] coordinates = new double[6];

        private Terrain(boolean visible) {
            this.visible = visible;
        }

        @Override
        public boolean isBoxVisible(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
            queries++;
            coordinates[0] = minX;
            coordinates[1] = minY;
            coordinates[2] = minZ;
            coordinates[3] = maxX;
            coordinates[4] = maxY;
            coordinates[5] = maxZ;
            return visible;
        }
    }

    private static final class ProbeEntity extends Entity {
        private AxisAlignedBB box = new AxisAlignedBB(-1, 3, 4, 0, 5, 5);
        private boolean glowing;
        private boolean named;
        private int glowQueries;
        private int nameQueries;

        private ProbeEntity() {
            super(null);
        }

        @Override
        public AxisAlignedBB getRenderBoundingBox() { return box; }

        @Override
        public boolean isGlowing() {
            glowQueries++;
            return glowing;
        }

        @Override
        public boolean getAlwaysRenderNameTagForRender() {
            nameQueries++;
            return named;
        }

        @Override
        protected void entityInit() {}

        @Override
        protected void readEntityFromNBT(NBTTagCompound compound) {}

        @Override
        protected void writeEntityToNBT(NBTTagCompound compound) {}
    }
}

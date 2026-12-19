package com.gtnewhorizons.angelica.api.world;

import com.gtnewhorizons.angelica.api.world.WorldDrawStage.Drawer;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorldDrawStageTest {
    private record Draw(String name, int pass, float ticks) {}

    private record SinglePass(String name, int selected, List<Draw> draws) implements Drawer {
        @Override
        public boolean drawsInPass(int pass) {
            return pass == selected;
        }

        @Override
        public void draw(int pass, float partialTicks) {
            draws.add(new Draw(name, pass, partialTicks));
        }
    }

    @Test
    void filtersForgePassesAndPreservesRegistrationOrderAndPartialTicks() {
        List<Draw> draws = new ArrayList<>();
        Drawer solid = new SinglePass("solid", 0, draws);
        Drawer both = (pass, ticks) -> draws.add(new Draw("both", pass, ticks));
        Drawer translucent = new SinglePass("glass", 1, draws);
        try {
            WorldDrawStage.register(solid);
            assertTrue(WorldDrawStage.hasDrawers());
            assertFalse(WorldDrawStage.hasDrawers(1));
            WorldDrawStage.register(both);
            WorldDrawStage.register(translucent);
            WorldDrawStage.register(both);
            assertFalse(WorldDrawStage.hasDrawers(-1));
            assertFalse(WorldDrawStage.hasDrawers(2));

            WorldDrawStage.run(-1, 0f);
            WorldDrawStage.run(0, 0.25f);
            WorldDrawStage.run(1, 0.75f);
            WorldDrawStage.run(2, 1f);
            assertEquals(List.of(new Draw("solid", 0, 0.25f), new Draw("both", 0, 0.25f),
                    new Draw("both", 1, 0.75f), new Draw("glass", 1, 0.75f)), draws);
        } finally {
            WorldDrawStage.unregister(solid);
            WorldDrawStage.unregister(both);
            WorldDrawStage.unregister(translucent);
        }
        assertFalse(WorldDrawStage.hasDrawers());
    }

    @Test
    void equalDrawersHaveIndependentRegistrations() {
        List<Draw> draws = new ArrayList<>();
        Drawer first = new SinglePass("glass", 1, draws);
        Drawer second = new SinglePass("glass", 1, draws);
        try {
            WorldDrawStage.register(first);
            WorldDrawStage.register(second);
            WorldDrawStage.run(1, 0.25f);
            WorldDrawStage.unregister(first);
            WorldDrawStage.unregister(first);
            WorldDrawStage.run(1, 0.75f);
            assertEquals(List.of(new Draw("glass", 1, 0.25f), new Draw("glass", 1, 0.25f),
                    new Draw("glass", 1, 0.75f)), draws);
        } finally {
            WorldDrawStage.unregister(first);
            WorldDrawStage.unregister(second);
        }
    }

    @Test
    void changesDuringDrawTakeEffectOnTheNextPass() {
        List<Draw> draws = new ArrayList<>();
        Drawer removed = (pass, ticks) -> draws.add(new Draw("removed", pass, ticks));
        Drawer added = (pass, ticks) -> draws.add(new Draw("added", pass, ticks));
        Drawer once = new Drawer() {
            @Override
            public void draw(int pass, float partialTicks) {
                draws.add(new Draw("once", pass, partialTicks));
                WorldDrawStage.unregister(this);
                WorldDrawStage.unregister(removed);
                WorldDrawStage.register(added);
            }
        };
        try {
            WorldDrawStage.register(once);
            WorldDrawStage.register(removed);
            WorldDrawStage.run(0, 0.25f);
            WorldDrawStage.run(1, 0.25f);
            WorldDrawStage.run(0, 0.75f);
            assertEquals(List.of(new Draw("once", 0, 0.25f), new Draw("removed", 0, 0.25f),
                    new Draw("added", 1, 0.25f), new Draw("added", 0, 0.75f)), draws);
        } finally {
            WorldDrawStage.unregister(once);
            WorldDrawStage.unregister(removed);
            WorldDrawStage.unregister(added);
        }
    }
}

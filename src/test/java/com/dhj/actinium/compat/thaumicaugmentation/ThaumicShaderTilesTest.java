package com.dhj.actinium.compat.thaumicaugmentation;

import com.dhj.actinium.render.RenderWorldRecursionGuard;
import com.gtnewhorizons.angelica.api.world.WorldDrawStage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class ThaumicShaderTilesTest {
    private final ThaumicShaderTiles tiles = new ThaumicShaderTiles(() -> fail("Unexpected draw"), () -> true);
    private final List<List<String>> queues = List.of(new ArrayList<>(), new ArrayList<>());
    private boolean pending;

    @BeforeEach
    void enterMainView() {
        RenderWorldRecursionGuard.enter();
    }

    @AfterEach
    void release() {
        RenderWorldRecursionGuard.exit();
        tiles.discard();
    }

    @Test
    void unconditionalTeardownLeavesOtherDrawersRegisteredWithoutLoadingTheMod() {
        WorldDrawStage.Drawer other = (pass, ticks) -> fail();
        WorldDrawStage.register(other);
        try {
            ThaumicShaderTiles.discardPending();
            assertTrue(WorldDrawStage.hasDrawers(0));
            assertTrue(WorldDrawStage.hasDrawers(1));
        } finally {
            WorldDrawStage.unregister(other);
        }
    }

    @Test
    void otherViewsCannotAppendToOrClearTheMainQueue() {
        assertFalse(tiles.enqueue(queues, () -> fail(), true));
        assertFalse(WorldDrawStage.hasDrawers(0));
        assertTrue(tiles.enqueue(queues, () -> pending = false, false));
        queues.get(0).add("glass");
        pending = true;
        RenderWorldRecursionGuard.enter();
        try {
            assertFalse(tiles.enqueue(queues, () -> fail(), false));
        } finally {
            RenderWorldRecursionGuard.exit();
        }
        RenderWorldRecursionGuard.renderPortalSubviews(() -> {
            assertFalse(tiles.enqueue(queues, () -> fail(), false));
            tiles.draw(0, 0);
        });
        assertFalse(tiles.enqueue(queues, () -> fail(), true));
        assertEquals(List.of("glass"), queues.get(0));
        assertTrue(pending);
        assertTrue(WorldDrawStage.hasDrawers(0));
        assertFalse(WorldDrawStage.hasDrawers(1));
    }

    @Test
    void abandonedSolidPassCannotDrawInAnotherViewOrAfterTeardown() {
        assertTrue(tiles.enqueue(queues, () -> pending = false, false));
        queues.get(0).add("glass");
        pending = true;
        tiles.draw(0, 0);
        RenderWorldRecursionGuard.renderPortalSubviews(() -> tiles.drawDeferred(() -> fail(), () -> fail()));
        RenderWorldRecursionGuard.exit();
        RenderWorldRecursionGuard.enter();
        tiles.drawDeferred(() -> fail(), () -> fail());
        assertTrue(pending);
        tiles.discard();
        tiles.drawDeferred(() -> fail(), () -> fail());
        assertFalse(pending);
        assertTrue(queues.get(0).isEmpty());
    }

    @Test
    void discardBeforeTheStageClearsAllListsAndReleasesTheDrawer() {
        for (String tile : List.of("glass", "new world")) {
            assertTrue(tiles.enqueue(queues, () -> pending = false, false));
            queues.get(0).add(tile);
            queues.get(1).add("barrier");
            pending = true;
            tiles.discard();
            assertFalse(pending);
            assertTrue(queues.stream().allMatch(List::isEmpty));
            assertFalse(WorldDrawStage.hasDrawers());
        }
    }
}

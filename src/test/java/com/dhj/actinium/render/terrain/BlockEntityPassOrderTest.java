package com.dhj.actinium.render.terrain;

import com.dhj.actinium.render.RenderWorldRecursionGuard;
import com.gtnewhorizons.angelica.api.world.WorldDrawStage;
import net.minecraftforge.client.ForgeHooksClient;
import net.minecraftforge.client.MinecraftForgeClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BlockEntityPassOrderTest {
    @ParameterizedTest
    @CsvSource({
        "false, false, false, terrain 1",
        "false, true,  false, 1 terrain",
        "true,  false, false, 1 terrain",
        "true,  true,  false, 1 terrain",
        "false, false, true,  terrain tesr 1",
        "false, true,  true,  tesr 1 terrain",
        "true,  false, true,  tesr 1 terrain",
        "true,  true,  true,  tesr 1 terrain"
    })
    void translucentOnlyDrawerFollowsBlockEntitiesOncePerView(boolean layered, boolean beforeTerrain,
                                                              boolean blockEntities, String expected) {
        var order = new BlockEntityPassOrder();
        List<String> draws = new ArrayList<>();
        var drawer = new PassDrawer(1, draws);
        int previousPass = MinecraftForgeClient.getRenderPass();
        WorldDrawStage.register(drawer);
        try {
            for (long view = 1; view <= 2; view++) {
                draws.clear();
                order.prepare(view);
                dispatch(order, view, 0);
                if (order.shouldDrawEarly(view, layered, beforeTerrain)) {
                    if (order.claimEarlyDraw(view) && blockEntities) draws.add("tesr");
                    dispatch(order, view, 1);
                }
                draws.add("terrain");
                if (order.shouldDrawLate(view) && blockEntities) draws.add("tesr");
                dispatch(order, view, 1);
                assertEquals(expected, String.join(" ", draws));
            }
        } finally {
            WorldDrawStage.unregister(drawer);
            ForgeHooksClient.setRenderPass(previousPass);
        }
    }

    @ParameterizedTest
    @CsvSource({
        "false, false, true,  '0 terrain 1', '0 terrain tesr 1'",
        "false, true,  true,  '0 1 terrain', '0 1 terrain tesr'",
        "true,  false, true,  '0 1 terrain', '0 1 terrain tesr'",
        "true,  false, false, '1 terrain',   '1 terrain tesr'"
    })
    void reloadSkipsBothTesrPassesThenOnlyPassZero(boolean layered, boolean beforeTerrain, boolean solid,
                                                   String first, String second) {
        var order = new BlockEntityPassOrder();
        List<String> draws = new ArrayList<>();
        var opaque = new PassDrawer(0, draws);
        var translucent = new PassDrawer(1, draws);
        int previousPass = MinecraftForgeClient.getRenderPass();
        if (solid) WorldDrawStage.register(opaque);
        WorldDrawStage.register(translucent);
        try {
            for (long view = 1; view <= 2; view++) {
                draws.clear();
                dispatch(order, view, 0);
                dispatch(order, view, 0);
                if (order.shouldDrawEarly(view, layered, beforeTerrain)) {
                    assertFalse(order.claimEarlyDraw(view));
                    dispatch(order, view, 1);
                }
                draws.add("terrain");
                if (view == 2 && order.shouldDrawLate(view)) draws.add("tesr");
                dispatch(order, view, 1);
                assertEquals(view == 1 ? first : second, String.join(" ", draws));
            }
        } finally {
            WorldDrawStage.unregister(opaque);
            WorldDrawStage.unregister(translucent);
            ForgeHooksClient.setRenderPass(previousPass);
        }
    }

    private static void dispatch(BlockEntityPassOrder order, long view, int pass) {
        ForgeHooksClient.setRenderPass(pass);
        if (order.claimWorldDraw(view, pass)) WorldDrawStage.run(0.5f);
    }

    @Test
    void shadowAndNestedViewsCannotClaimOrResetWorldDraws() {
        var order = new BlockEntityPassOrder();
        List<String> draws = new ArrayList<>();
        WorldDrawStage.Drawer drawer = (pass, ticks) -> draws.add(Integer.toString(pass));
        int previousPass = MinecraftForgeClient.getRenderPass();
        WorldDrawStage.register(drawer);
        try {
            dispatch(order, 0, 0);
            assertFalse(order.shouldDrawEarly(1, true, false));
            dispatch(order, 1, 0);
            dispatch(order, 0, 1);
            assertEquals(List.of("0"), draws);
            dispatch(order, 1, 0);
            dispatch(order, 1, 1);
            dispatch(order, 1, 1);
            assertEquals(List.of("0", "1"), draws);
        } finally {
            WorldDrawStage.unregister(drawer);
            ForgeHooksClient.setRenderPass(previousPass);
        }
    }

    private record PassDrawer(int selected, List<String> draws) implements WorldDrawStage.Drawer {
        @Override
        public boolean drawsInPass(int pass) {
            return pass == selected;
        }

        @Override
        public void draw(int pass, float partialTicks) {
            draws.add(Integer.toString(pass));
        }
    }

    @Test
    void preparedViewCanDrawEarlyOnlyOnceAndSkipsLateDraw() {
        BlockEntityPassOrder order = new BlockEntityPassOrder();
        RenderWorldRecursionGuard.enter();
        try {
            long view = RenderWorldRecursionGuard.outerPassId();
            order.prepare(view);

            assertTrue(order.claimEarlyDraw(view));
            assertFalse(order.claimEarlyDraw(view));
            assertFalse(order.shouldDrawLate(view));
        } finally {
            RenderWorldRecursionGuard.exit();
        }
    }

    @Test
    void unclaimedEarlyDrawStaysLateAndCannotBeClaimedAfterward() {
        BlockEntityPassOrder order = new BlockEntityPassOrder();
        RenderWorldRecursionGuard.enter();
        try {
            long view = RenderWorldRecursionGuard.outerPassId();
            order.prepare(view);

            assertTrue(order.shouldDrawLate(view));
            assertFalse(order.claimEarlyDraw(view));
        } finally {
            RenderWorldRecursionGuard.exit();
        }
    }

    @Test
    void nestedAndUntrackedDrawsDoNotConsumePreparedOuterView() {
        BlockEntityPassOrder order = new BlockEntityPassOrder();
        long untrackedView = RenderWorldRecursionGuard.outerPassId();
        RenderWorldRecursionGuard.enter();
        try {
            long outerView = RenderWorldRecursionGuard.outerPassId();
            order.prepare(outerView);

            assertFalse(order.claimEarlyDraw(untrackedView));
            assertTrue(order.shouldDrawLate(untrackedView));

            RenderWorldRecursionGuard.enter();
            try {
                long nestedView = RenderWorldRecursionGuard.outerPassId();
                assertFalse(order.claimEarlyDraw(nestedView));
                assertTrue(order.shouldDrawLate(nestedView));
            } finally {
                RenderWorldRecursionGuard.exit();
            }

            assertTrue(order.claimEarlyDraw(RenderWorldRecursionGuard.outerPassId()));
            assertFalse(order.shouldDrawLate(outerView));
            assertTrue(order.shouldDrawLate(untrackedView));
        } finally {
            RenderWorldRecursionGuard.exit();
        }
    }

    @Test
    void nextOuterViewDoesNotInheritAnEarlyDraw() {
        BlockEntityPassOrder order = new BlockEntityPassOrder();
        long firstView;
        RenderWorldRecursionGuard.enter();
        try {
            firstView = RenderWorldRecursionGuard.outerPassId();
            order.prepare(firstView);
            assertTrue(order.claimEarlyDraw(firstView));
        } finally {
            RenderWorldRecursionGuard.exit();
        }

        RenderWorldRecursionGuard.enter();
        try {
            long nextView = RenderWorldRecursionGuard.outerPassId();
            assertNotEquals(firstView, nextView);
            assertFalse(order.claimEarlyDraw(nextView));
            assertTrue(order.shouldDrawLate(nextView));
        } finally {
            RenderWorldRecursionGuard.exit();
        }
    }
}

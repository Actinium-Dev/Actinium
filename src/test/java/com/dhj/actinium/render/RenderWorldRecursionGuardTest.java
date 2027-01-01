package com.dhj.actinium.render;

import net.minecraft.client.renderer.culling.ClippingHelper;
import net.minecraft.client.renderer.culling.Frustum;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RenderWorldRecursionGuardTest {
    @AfterEach
    void verifyGuardIsBalanced() {
        // A leaked enter() would let this exit() succeed; the guard must be back at zero depth.
        assertThrows(IllegalStateException.class, RenderWorldRecursionGuard::exit);
    }

    @Test
    void startsNotNested() {
        assertFalse(RenderWorldRecursionGuard.isNested());
    }

    @Test
    void outermostPassIsNotNested() {
        RenderWorldRecursionGuard.enter();
        try {
            assertFalse(RenderWorldRecursionGuard.isNested());
        } finally {
            RenderWorldRecursionGuard.exit();
        }
    }

    @Test
    void nestedPassIsDetectedUntilItExits() {
        RenderWorldRecursionGuard.enter();
        try {
            RenderWorldRecursionGuard.enter();
            try {
                assertTrue(RenderWorldRecursionGuard.isNested());
            } finally {
                RenderWorldRecursionGuard.exit();
            }
            assertFalse(RenderWorldRecursionGuard.isNested());
        } finally {
            RenderWorldRecursionGuard.exit();
        }
    }

    @Test
    void nestedLayersDoNotConsumeOrResetTheOuterLightingPass() {
        RenderWorldRecursionGuard.enter();
        try {
            drawNestedLayer();
            assertTrue(RenderWorldRecursionGuard.claimTranslucentPrelude());
            drawNestedLayer();
            assertFalse(RenderWorldRecursionGuard.claimTranslucentPrelude());
        } finally {
            RenderWorldRecursionGuard.exit();
        }
    }

    private static void drawNestedLayer() {
        RenderWorldRecursionGuard.enter();
        try {
            assertTrue(RenderWorldRecursionGuard.claimTranslucentPrelude());
        } finally {
            RenderWorldRecursionGuard.exit();
        }
    }

    @Test
    void sequentialPortalAndMainViewsEachRunLightingOnce() {
        Runnable draw = () -> {
            RenderWorldRecursionGuard.enter();
            try {
                assertTrue(RenderWorldRecursionGuard.claimTranslucentPrelude());
                assertFalse(RenderWorldRecursionGuard.claimTranslucentPrelude());
            } finally {
                RenderWorldRecursionGuard.exit();
            }
        };
        RenderWorldRecursionGuard.renderPortalSubviews(draw);
        draw.run();
    }

    @Test
    void onlyTheMainViewCanBypassItsOwnCameraFrustum() {
        Frustum camera = new Frustum(new ClippingHelper());
        Frustum other = new Frustum(new ClippingHelper());

        RenderWorldRecursionGuard.renderPortalSubviews(() -> {
            RenderWorldRecursionGuard.enter();
            try {
                assertFalse(RenderWorldRecursionGuard.isNested());
                assertFalse(RenderWorldRecursionGuard.isMainView());
                assertFalse(RenderWorldRecursionGuard.bypassesFrustumCulling(camera));
            } finally {
                RenderWorldRecursionGuard.exit();
            }
        });

        RenderWorldRecursionGuard.enter();
        try {
            assertTrue(RenderWorldRecursionGuard.isMainView());
            RenderWorldRecursionGuard.bypassFrustumFor(camera);
            assertTrue(RenderWorldRecursionGuard.bypassesFrustumCulling(camera));
            assertFalse(RenderWorldRecursionGuard.bypassesFrustumCulling(other));

            RenderWorldRecursionGuard.enter();
            try {
                assertFalse(RenderWorldRecursionGuard.bypassesFrustumCulling(camera));
            } finally {
                RenderWorldRecursionGuard.exit();
            }
            assertTrue(RenderWorldRecursionGuard.bypassesFrustumCulling(camera));
        } finally {
            RenderWorldRecursionGuard.exit();
        }

        RenderWorldRecursionGuard.enter();
        try {
            assertFalse(RenderWorldRecursionGuard.bypassesFrustumCulling(camera));
        } finally {
            RenderWorldRecursionGuard.exit();
        }
    }

    @Test
    void leashHolderUsesTheOriginalCameraTestAndRestoresMainViewBypass() {
        Frustum camera = new Frustum(new ClippingHelper());
        RenderWorldRecursionGuard.enter();
        try {
            RenderWorldRecursionGuard.bypassFrustumFor(camera);
            assertFalse(RenderWorldRecursionGuard.testWithFrustumCulling(camera,
                    () -> RenderWorldRecursionGuard.bypassesFrustumCulling(camera)));
            assertTrue(RenderWorldRecursionGuard.bypassesFrustumCulling(camera));

            IllegalStateException failure = new IllegalStateException("Camera test failed");
            assertSame(failure, assertThrows(IllegalStateException.class,
                    () -> RenderWorldRecursionGuard.testWithFrustumCulling(camera, () -> { throw failure; })));
            assertTrue(RenderWorldRecursionGuard.bypassesFrustumCulling(camera));
        } finally {
            RenderWorldRecursionGuard.exit();
        }
    }

    @Test
    void restoresMainViewWhenPortalDependenciesThrow() {
        assertThrows(IllegalStateException.class, () -> RenderWorldRecursionGuard.renderPortalSubviews(() -> {
            throw new IllegalStateException("Portal render failed");
        }));
        RenderWorldRecursionGuard.enter();
        try {
            assertTrue(RenderWorldRecursionGuard.isMainView());
        } finally {
            RenderWorldRecursionGuard.exit();
        }
    }

    @Test
    void exitWithoutMatchingEnterFails() {
        assertThrows(IllegalStateException.class, RenderWorldRecursionGuard::exit);
    }

    @Test
    void exceptionInNestedPassLeavesNoLeakedDepth() {
        RuntimeException failure = new RuntimeException("nested pass failed");

        RuntimeException thrown = assertThrows(RuntimeException.class, () -> {
            RenderWorldRecursionGuard.enter();
            try {
                RenderWorldRecursionGuard.enter();
                try {
                    throw failure;
                } finally {
                    RenderWorldRecursionGuard.exit();
                }
            } finally {
                RenderWorldRecursionGuard.exit();
            }
        });

        assertSame(failure, thrown);
        assertFalse(RenderWorldRecursionGuard.isNested());
        assertThrows(IllegalStateException.class, RenderWorldRecursionGuard::exit);
    }
}

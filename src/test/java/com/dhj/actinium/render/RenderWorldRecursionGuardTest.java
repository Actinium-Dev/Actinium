package com.dhj.actinium.render;

import com.dhj.actinium.api.render.terrain.TerrainProjection;
import com.gtnewhorizons.angelica.compat.mojang.Camera;
import com.gtnewhorizons.angelica.rendering.RenderingState;
import net.coderbot.iris.uniforms.CapturedRenderingState;
import net.minecraft.client.renderer.culling.ClippingHelper;
import net.minecraft.client.renderer.culling.Frustum;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
    void interruptedDependencyRestoresTheCameraAndShaderInputs() {
        var state = RenderingState.INSTANCE;
        var iris = CapturedRenderingState.INSTANCE;
        var projection = new Matrix4f(state.getProjectionMatrix());
        var view = new Matrix4f(state.getModelViewMatrix());
        var position = new Vector3d(state.getCameraPosition());
        var physical = new Vector3d(Camera.INSTANCE.getPos());
        var gbuffer = new Matrix4f(iris.getGbufferProjection());
        var hint = TerrainProjection.current();
        float delta = iris.getTickDelta();
        var failure = new IllegalStateException("dependency interrupted");
        try (var registration = RenderWorldRecursionGuard.trackTerrainRenderer()) {
            assertSame(failure, assertThrows(IllegalStateException.class, () ->
                RenderWorldRecursionGuard.renderPortalSubviews(() -> {
                    Camera.INSTANCE.getPos().add(16, 8, 24);
                    state.setCameraPosition(64, 128, -128);
                    state.setProjectionMatrix(new Matrix4f().ortho(-8, 8, -8, 8, 1, 256));
                    state.setModelViewMatrix(new Matrix4f().translation(8, 5, 1));
                    iris.setGbufferProjection(state.getProjectionMatrix());
                    iris.setTickDelta(delta + 0.25f);
                    TerrainProjection.setOrthographic(state.getProjectionMatrix().get(new float[16]));
                    throw failure;
                })));
        }
        assertEquals(physical, Camera.INSTANCE.getPos());
        assertEquals(position, state.getCameraPosition());
        assertEquals(projection, state.getProjectionMatrix());
        assertEquals(view, state.getModelViewMatrix());
        assertEquals(gbuffer, iris.getGbufferProjection());
        assertEquals(delta, iris.getTickDelta());
        assertSame(hint, TerrainProjection.current());
    }

    @Test
    void exitWithoutMatchingEnterFails() {
        assertThrows(IllegalStateException.class, RenderWorldRecursionGuard::exit);
    }

    @Test
    void exceptionInNestedPassLeavesNoLeakedDepth() {
        RuntimeException failure = new RuntimeException("nested pass failed");

        try (var outer = RenderWorldRecursionGuard.enterPass()) {
            long pass = RenderWorldRecursionGuard.outerPassId();
            RuntimeException thrown = assertThrows(RuntimeException.class, () -> {
                try (var nested = RenderWorldRecursionGuard.enterPass()) {
                    assertTrue(RenderWorldRecursionGuard.isNested());
                    throw failure;
                }
            });
            assertSame(failure, thrown);
            assertEquals(pass, RenderWorldRecursionGuard.outerPassId());
        }
        assertFalse(RenderWorldRecursionGuard.isNested());
        assertThrows(IllegalStateException.class, RenderWorldRecursionGuard::exit);
    }
}

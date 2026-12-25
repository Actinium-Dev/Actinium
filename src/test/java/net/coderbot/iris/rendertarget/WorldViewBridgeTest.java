package net.coderbot.iris.rendertarget;

import net.minecraft.client.shader.Framebuffer;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.withSettings;

class WorldViewBridgeTest {
    @Test
    void queriesNativeTargetAndKeepsProjectionBeforeRegistration() {
        WorldView previous = WorldViewBridge.setView(null);
        try {
            Framebuffer nativeTarget = framebuffer();
            Matrix4f actual = new Matrix4f().perspective(1.0f, 1.5f, 0.1f, 100.0f);
            assertSame(nativeTarget, WorldViewBridge.framebuffer(() -> nativeTarget));
            assertSame(actual, WorldViewBridge.stableProjection(actual));
            WorldViewBridge.applyHandJitter();
        } finally {
            WorldViewBridge.setView(previous);
        }
    }

    @Test
    void queriesCurrentTargetAndDelegatesProjectionOperations() {
        Framebuffer first = framebuffer();
        Framebuffer next = framebuffer();
        Matrix4f stable = new Matrix4f().perspective(1.0f, 1.5f, 0.1f, 100.0f);
        Matrix4f actual = new Matrix4f(stable).m20(0.02f);
        TestWorldView view = new TestWorldView(first, stable);

        WorldView previous = WorldViewBridge.setView(view);
        try {
            assertSame(first, WorldViewBridge.framebuffer(() -> fail("Registered views supply the framebuffer")));
            view.target = next;
            assertSame(next, WorldViewBridge.framebuffer());
            assertSame(stable, WorldViewBridge.stableProjection(actual));
            assertSame(actual, view.actual);
            WorldViewBridge.applyHandJitter();
            assertTrue(view.jitterApplied);
        } finally {
            WorldViewBridge.setView(previous);
        }
    }

    private static Framebuffer framebuffer() {
        return mock(Framebuffer.class, withSettings().mockMaker(MockMakers.SUBCLASS));
    }

    private static final class TestWorldView implements WorldView {
        private Framebuffer target;
        private final Matrix4f stable;
        private Matrix4f actual;
        private boolean jitterApplied;

        private TestWorldView(Framebuffer target, Matrix4f stable) {
            this.target = target;
            this.stable = stable;
        }

        @Override
        public Framebuffer framebuffer() {
            return target;
        }

        @Override
        public void applyHandJitter() {
            jitterApplied = true;
        }

        @Override
        public Matrix4f stableProjection(Matrix4f actual) {
            this.actual = actual;
            return stable;
        }
    }
}

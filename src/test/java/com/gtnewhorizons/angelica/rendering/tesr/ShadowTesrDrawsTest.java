package com.gtnewhorizons.angelica.rendering.tesr;

import net.minecraft.client.renderer.BufferBuilder;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShadowTesrDrawsTest {
    @Test
    void directUploadIsLimitedToTheInnermostForgeBuilderAndCallback() {
        final BufferBuilder parent = new BufferBuilder(256);
        final BufferBuilder child = new BufferBuilder(256);
        final BufferBuilder model = new BufferBuilder(256);
        final IllegalStateException failure = new IllegalStateException("child upload failed");

        assertFalse(ShadowTesrDraws.isForgeBatch(null));
        assertFalse(ShadowTesrDraws.isForgeBatch(parent));
        withinForgeBatch(parent, () -> {
            assertTrue(ShadowTesrDraws.isForgeBatch(parent));
            assertFalse(ShadowTesrDraws.isForgeBatch(model));
            assertSame(failure, assertThrows(IllegalStateException.class,
                () -> withinForgeBatch(child, () -> {
                    assertTrue(ShadowTesrDraws.isForgeBatch(child));
                    assertFalse(ShadowTesrDraws.isForgeBatch(parent));
                    assertFalse(ShadowTesrDraws.isForgeBatch(model));
                    throw failure;
                })));
            assertTrue(ShadowTesrDraws.isForgeBatch(parent));
            assertFalse(ShadowTesrDraws.isForgeBatch(child));
        });
        assertFalse(ShadowTesrDraws.isForgeBatch(parent));
        assertFalse(ShadowTesrDraws.isForgeBatch(child));
    }

    private static void withinShadowDispatch(Runnable draw) {
        ShadowFastTesr.beginDispatch();
        try {
            draw.run();
        } finally {
            ShadowFastTesr.endDispatch();
        }
    }

    private static void withinForgeBatch(BufferBuilder builder, Runnable draw) {
        final BufferBuilder parent = ShadowTesrDraws.beginForgeBatch(builder);
        try {
            draw.run();
        } finally {
            ShadowTesrDraws.endForgeBatch(parent);
        }
    }

    @Test
    void shadowDispatchDisablesDeferralAndRestoresItAfterFailure() {
        final IllegalStateException failure = new IllegalStateException("tile failed");
        PendingTesrDraws.beginPass();
        try {
            assertTrue(PendingTesrDraws.canDefer());
            assertSame(failure, assertThrows(IllegalStateException.class, () -> withinShadowDispatch(() -> {
                assertFalse(PendingTesrDraws.canDefer());
                throw failure;
            })));
            assertFalse(ShadowFastTesr.active());
            assertTrue(PendingTesrDraws.canDefer());
        } finally {
            PendingTesrDraws.endPass();
        }
        assertFalse(PendingTesrDraws.canDefer());
    }
}

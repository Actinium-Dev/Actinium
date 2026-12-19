package com.gtnewhorizons.angelica.api.shadows;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShadowCastersTest {
    @Test
    void changesDuringSolidApplyToTheTranslucentSnapshot() {
        List<String> draws = new ArrayList<>();
        ShadowCaster last = (stage, x, y, z, ticks) -> draws.add("last " + stage);
        ShadowCaster second = (stage, x, y, z, ticks) -> draws.add("second " + stage);
        ShadowCaster first = new ShadowCaster() {
            @Override
            public void renderShadow(ShadowStage stage, double x, double y, double z, float ticks) {
                draws.add("first " + stage);
                assertSame(stage, ShadowCasters.currentStage());
                assertEquals(-12000000.25, x);
                assertEquals(71.75, y);
                assertEquals(8000000.125, z);
                assertEquals(0.375f, ticks);
                ShadowCasters.unregister(this);
                ShadowCasters.register(last);
            }
        };

        ShadowCasters.register(first);
        ShadowCasters.register(second);
        ShadowCasters.register(first);
        try {
            assertTrue(ShadowCasters.hasCasters());
            ShadowCasters.renderAll(ShadowStage.SOLID, -12000000.25, 71.75, 8000000.125, 0.375f);
            assertNull(ShadowCasters.currentStage());
            ShadowCasters.renderAll(ShadowStage.TRANSLUCENT, 0, 0, 0, 0);
            assertEquals(List.of("first SOLID", "second SOLID", "second TRANSLUCENT", "last TRANSLUCENT"), draws);
        } finally {
            ShadowCasters.unregister(first);
            ShadowCasters.unregister(second);
            ShadowCasters.unregister(last);
        }
        assertFalse(ShadowCasters.hasCasters());
    }

    @Test
    void nestedFailureRestoresTheEnclosingStageAndPropagatesTheCause() {
        IllegalStateException failure = new IllegalStateException("caster failed");
        ShadowCaster caster = (stage, x, y, z, ticks) -> {
            assertSame(stage, ShadowCasters.currentStage());
            if (stage == ShadowStage.SOLID) {
                try {
                    ShadowCasters.renderAll(ShadowStage.TRANSLUCENT, x, y, z, ticks);
                } finally {
                    assertSame(ShadowStage.SOLID, ShadowCasters.currentStage());
                }
            }
            throw failure;
        };

        ShadowCasters.register(caster);
        try {
            assertSame(failure, assertThrows(IllegalStateException.class,
                () -> ShadowCasters.renderAll(ShadowStage.SOLID, 0, 0, 0, 0)));
            assertNull(ShadowCasters.currentStage());
        } finally {
            ShadowCasters.unregister(caster);
        }
    }
}

package com.dhj.actinium.render.iris;

import net.coderbot.iris.uniforms.CapturedRenderingState;
import net.coderbot.iris.uniforms.CapturedStateScope;
import net.coderbot.iris.uniforms.GlintMode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LivingEntityOverlayTest {
    private static final CapturedRenderingState STATE = CapturedRenderingState.INSTANCE;

    @ParameterizedTest
    @CsvSource({"9,0", "0,11"})
    void hurtAndDeathAffectTheModelAndCombinedLayers(int hurt, int death) {
        try (var ignored = new CapturedStateScope()) {
            LivingEntityOverlay.apply(0, true, hurt, death, 0);
            assertOverlay(0, 3, 0x4DFF0000);
            LivingEntityOverlay.apply(0, false, hurt, death, 0);
            assertOverlay(0, 10, 0);
            LivingEntityOverlay.apply(0x9F72EF37, false, hurt, death, 0);
            assertOverlay(0, 3, 0x4DFF0000);
            LivingEntityOverlay.apply(0x9F72EF37, false, 0, 0, 0);
            assertOverlay(0, 10, 0x9F72EF37);
            LivingEntityOverlay.apply(0x00FFFFFF, true, 0, 0, 0);
            assertOverlay(0, 10, 0);
        }
    }

    @Test
    void creeperKeepsWhiteProgressWhileHurtAndRestoresItAcrossNestedEntityDraws() {
        try (var ignored = new CapturedStateScope()) {
            STATE.setInlineGlint(GlintMode.ARMOR);
            LivingEntityOverlay.apply(0, true, 0, 0, 0.85F);
            assertOverlay(0, 10, 0);
            LivingEntityOverlay.apply(0x37FFFFFF, true, 0, 0, 0.15F);
            assertOverlay(7, 10, 0x5AFFFFFF);
            long flash = STATE.entityInfo(25);
            assertEquals(GlintMode.ARMOR, GlintMode.fromEntityInfo(flash));
            try (var nested = new CapturedStateScope()) {
                LivingEntityOverlay.apply(0x30FFFFFF, true, 5, 0, 0.95F);
                assertOverlay(14, 3, 0x4DFF0000);
                STATE.setInlineGlint(GlintMode.NONE);
                LivingEntityOverlay.apply(0x4DFF0000, true, 0, 0, 0);
                assertOverlay(0, 10, 0x4DFF0000);
            }
            assertOverlay(7, 10, 0x5AFFFFFF);
            assertEquals(flash, STATE.entityInfo(25));
            LivingEntityOverlay.clear();
            assertOverlay(0, 10, 0);
        }
    }

    private static void assertOverlay(int u, int v, int argb) {
        int uv = CapturedRenderingState.overlayUv(STATE.entityInfo(25));
        assertEquals(u, uv & 15);
        assertEquals(v, uv == 0 ? 10 : uv >>> 4);
        var color = STATE.getCurrentEntityColor();
        assertEquals(argb, (Math.round(color.w * 255) << 24) | (Math.round(color.x * 255) << 16)
            | (Math.round(color.y * 255) << 8) | Math.round(color.z * 255));
    }
}

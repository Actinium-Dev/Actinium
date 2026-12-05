package com.dhj.actinium.gui.rso.compat;

import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class GuiScissorIntegrationTest extends GLStateManagerIntegrationFixture {
    private final GuiGraphicsExtractor graphics = new GuiGraphicsExtractor();

    @BeforeAll
    static void initializeGlsm() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
    }

    @BeforeEach
    void resetScissor() {
        GLSMRasterizer.disableScissorTest();
        GLSMRasterizer.glScissor(2, 3, 58, 59);
    }

    @Test
    void nestedHeaderAndTextClipsRestoreTheScrollViewport() {
        graphics.enableFramebufferScissor(8, 8, 48, 48);
        try {
            graphics.enableFramebufferScissor(4, 48, 56, 16);
            try {
                assertScissor(true, 8, 48, 48, 8);
                graphics.enableFramebufferScissor(10, 52, 60, 8);
                try {
                    assertScissor(true, 10, 52, 46, 4);
                } finally {
                    graphics.disableScissor();
                }
                assertScissor(true, 8, 48, 48, 8);
            } finally {
                graphics.disableScissor();
            }
            assertScissor(true, 8, 8, 48, 48);
        } finally {
            graphics.disableScissor();
        }
        assertScissor(false, 2, 3, 58, 59);
    }

    @Test
    void offscreenHeadersHaveAnEmptyClipAndRestoreTheViewport() {
        graphics.enableFramebufferScissor(8, 8, 48, 48);
        try {
            graphics.enableFramebufferScissor(8, 58, 48, 6);
            try {
                assertScissor(true, 8, 58, 48, 0);
            } finally {
                graphics.disableScissor();
            }
            assertScissor(true, 8, 8, 48, 48);
        } finally {
            graphics.disableScissor();
        }
    }

    @Test
    void existingCallerClipIsIntersectedAndRestored() {
        GLSMRasterizer.glScissor(12, 10, 30, 32);
        GLSMRasterizer.enableScissorTest();

        graphics.enableFramebufferScissor(4, 4, 48, 48);
        try {
            assertScissor(true, 12, 10, 30, 32);
        } finally {
            graphics.disableScissor();
        }
        assertScissor(true, 12, 10, 30, 32);
    }

    @Test
    void disabledCallerBoxDoesNotConstrainGuiAndIsRestoredOnExit() {
        graphics.enableFramebufferScissor(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT);
        try {
            assertScissor(true, 0, 0, WINDOW_WIDTH, WINDOW_HEIGHT);
        } finally {
            graphics.disableScissor();
        }
        assertScissor(false, 2, 3, 58, 59);
    }

    private static void assertScissor(boolean enabled, int x, int y, int width, int height) {
        assertEquals(enabled, GLSMRasterizer.getScissorTest().isEnabled());
        assertEquals(enabled, GL11.glIsEnabled(GL11.GL_SCISSOR_TEST));
        var cached = GLSMRasterizer.getScissorState();
        int[] expected = {x, y, width, height};
        assertArrayEquals(expected, new int[] {cached.x, cached.y, cached.width, cached.height});
        int[] driver = new int[4];
        GL11.glGetIntegerv(GL11.GL_SCISSOR_BOX, driver);
        assertArrayEquals(expected, driver);
    }
}

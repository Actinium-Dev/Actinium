package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizons.angelica.glsm.DepthEcho;
import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.tileentity.TileEntity;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TesrGlowReplayGLTest extends GLStateManagerIntegrationFixture {
    @BeforeAll
    static void initializeGlsm() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
    }

    @Test
    void replayRestoresEachDispatchersLightmapAndCallerStateAfterFailure() {
        final int originalUnit = OpenGlHelper.lightmapTexUnit;
        final var original = Light.capture();
        OpenGlHelper.lightmapTexUnit = GL13.GL_TEXTURE1;
        try {
            final var dim = new Light(16, 32, 48, 32);
            final var bright = new Light(208, 224, 208, 224);
            final var caller = new Light(80, 96, 128, 144);
            dim.apply();
            GLSMDepthStencilAlpha.glDepthMask(false);
            final TesrGlowReplayState first = TesrGlowReplayState.capture();
            bright.apply();
            GLSMDepthStencilAlpha.glDepthMask(true);
            final TesrGlowReplayState second = TesrGlowReplayState.capture();
            caller.apply();

            first.run(() -> {
                assertEquals(dim, Light.capture());
                assertFalse(GLSMDepthStencilAlpha.getDepthState().isMaskEnabled());
            });
            assertEquals(caller, Light.capture());
            assertTrue(GLSMDepthStencilAlpha.getDepthState().isMaskEnabled());
            final class DrawFailure extends RuntimeException {}
            assertThrows(DrawFailure.class, () -> second.run(() -> {
                assertEquals(bright, Light.capture());
                assertTrue(GLSMDepthStencilAlpha.getDepthState().isMaskEnabled());
                GLSMDepthStencilAlpha.glDepthMask(false);
                throw new DrawFailure();
            }));
            assertEquals(caller, Light.capture());
            assertTrue(GLSMDepthStencilAlpha.getDepthState().isMaskEnabled());
        } finally {
            original.apply();
            OpenGlHelper.lightmapTexUnit = originalUnit;
        }
    }

    @Test
    void nextReplayStartsOnTheGlowTargetAfterACustomFramebufferLeaks() {
        final int oldUnit = OpenGlHelper.lightmapTexUnit;
        final int oldDraw = GLSMFramebuffer.getDrawFramebuffer();
        final int oldRead = GLSMFramebuffer.getReadFramebuffer();
        final var oldViewport = GLSMRasterizer.getViewportState().copy();
        final int glow = GLSMFramebuffer.glGenFramebuffers();
        final int read = GLSMFramebuffer.glGenFramebuffers();
        final int custom = GLSMFramebuffer.glGenFramebuffers();
        OpenGlHelper.lightmapTexUnit = GL13.GL_TEXTURE1;
        try {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, glow);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
            GLSMRasterizer.glViewport(1, 2, WINDOW_WIDTH - 2, WINDOW_HEIGHT - 4);
            final var expectedViewport = GLSMRasterizer.getViewportState().copy();
            final TesrGlowReplayState state = TesrGlowReplayState.capture();
            final class DrawFailure extends RuntimeException {}
            assertThrows(DrawFailure.class, () -> state.run(() -> {
                GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, custom);
                GLSMRasterizer.glViewport(0, 0, 8, 8);
                throw new DrawFailure();
            }));
            state.run(() -> {
                assertEquals(glow, GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
                assertEquals(read, GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING));
                final int[] viewport = new int[4];
                GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
                assertEquals(new IntArrayList(new int[]{expectedViewport.x, expectedViewport.y, expectedViewport.width, expectedViewport.height}),
                    new IntArrayList(new int[]{viewport[0], viewport[1], viewport[2], viewport[3]}));
            });
        } finally {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, oldDraw);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, oldRead);
            GLSMRasterizer.glViewport(oldViewport.x, oldViewport.y, oldViewport.width, oldViewport.height);
            GLSMFramebuffer.glDeleteFramebuffers(custom);
            GLSMFramebuffer.glDeleteFramebuffers(read);
            GLSMFramebuffer.glDeleteFramebuffers(glow);
            OpenGlHelper.lightmapTexUnit = oldUnit;
        }
    }

    @Test
    void fastAndPendingGeometryEchoImmediatelyWithoutClaimingTheTrackedRenderer() {
        final int source = GLSMFramebuffer.glGenFramebuffers();
        final int glow = GLSMFramebuffer.glGenFramebuffers();
        final IntList targets = new IntArrayList();
        final Runnable draw = () -> DepthEcho.submit(() -> targets.add(GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING)));
        final TileEntity tile = new TileEntity() {};
        final BufferBuilder buffer = new BufferBuilder(128);
        final TileEntitySpecialRenderer<TileEntity> renderer = new TileEntitySpecialRenderer<>() {
            @Override
            public void renderTileEntityFast(TileEntity actualTile, double x, double y, double z,
                                             float partialTicks, int destroyStage, float alpha, BufferBuilder actualBuffer) {
                assertSame(tile, actualTile);
                assertSame(buffer, actualBuffer);
                assertEquals(-3.25, x);
                assertEquals(16.75, y);
                assertEquals(9.125, z);
                assertEquals(0.35f, partialTicks);
                assertEquals(-1, destroyStage);
                assertEquals(0.8f, alpha);
                draw.run();
            }
        };
        try {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, source);
            GLSMEnable.glEnable(GL11.GL_BLEND);
            GLSMEnable.glEnable(GL11.GL_DEPTH_TEST);
            GLSMDepthStencilAlpha.glDepthMask(false);
            GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_LEQUAL);
            DepthEcho.arm(glow, source);
            DepthEcho.beginTracking();
            TesrGlowReplay.drawFast(renderer, tile, -3.25, 16.75, 9.125, 0.35f, -1, 0.8f, buffer);
            PendingTesrDraws.hold(new PendingTesrDraws.Pending() {
                @Override
                public boolean canWaitFor(TileEntity next) { return false; }

                @Override
                public void flush() { draw.run(); }
            });
            PendingTesrDraws.flush();
            assertFalse(DepthEcho.endTracking());
            assertEquals(new IntArrayList(new int[]{source, glow, source, glow}), targets);
            assertTrue(DepthEcho.takeEchoed());

            DepthEcho.beginTracking();
            draw.run();
            assertTrue(DepthEcho.endTracking());
            assertEquals(new IntArrayList(new int[]{source, glow, source, glow, source}), targets);
        } finally {
            DepthEcho.disarm();
            DepthEcho.takeEchoed();
            GLSMDepthStencilAlpha.glDepthMask(true);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, 0);
            GLSMFramebuffer.glDeleteFramebuffers(source);
            GLSMFramebuffer.glDeleteFramebuffers(glow);
        }
    }

    private record Light(float glsmX, float glsmY, float forgeX, float forgeY) {
        static Light capture() {
            return new Light(GLStateManager.getLastBrightnessX(), GLStateManager.getLastBrightnessY(),
                OpenGlHelper.lastBrightnessX, OpenGlHelper.lastBrightnessY);
        }

        void apply() {
            GLSMCurrentAttribs.setLightmapTextureCoords(GL13.GL_TEXTURE1, glsmX, glsmY);
            OpenGlHelper.lastBrightnessX = forgeX;
            OpenGlHelper.lastBrightnessY = forgeY;
        }
    }
}

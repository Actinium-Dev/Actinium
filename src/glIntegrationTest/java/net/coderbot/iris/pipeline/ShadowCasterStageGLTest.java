package net.coderbot.iris.pipeline;

import com.gtnewhorizons.angelica.api.shadows.ShadowCaster;
import com.gtnewhorizons.angelica.api.shadows.ShadowCasters;
import com.gtnewhorizons.angelica.api.shadows.ShadowStage;
import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import net.coderbot.iris.gl.framebuffer.GlFramebuffer;
import net.coderbot.iris.layer.GbufferPrograms;
import org.joml.Matrix4f;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import java.nio.IntBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShadowCasterStageGLTest extends GLStateManagerIntegrationFixture {
    @BeforeEach
    void setup() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("ShadowCasterStageGLTest");
        GLStateManager.bindDisplayContext(new Object(), context);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void failedFlushRestoresTargetAndOnlyPopsAnAcquiredProjection(boolean failDuringProjection) {
        GlFramebuffer shadow = new GlFramebuffer();
        Runnable previousFlush = BatchStateGuard.flush;
        IllegalStateException failure = new IllegalStateException("batch flush failed");
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        GLSMRasterizer.glViewport(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT);
        GLSMRasterizer.disableCull();
        GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
        GLSMMatrices.glPushMatrix();
        GLSMMatrices.glMatrixMode(GL11.GL_TEXTURE);
        int depth = GLSMQueries.glGetInteger(GL11.GL_PROJECTION_STACK_DEPTH);
        try {
            BatchStateGuard.flush = () -> {
                if (!failDuringProjection || GLSMMatrices.getMatrixMode().getMode() == GL11.GL_PROJECTION) {
                    assertNotEquals(0, GLSMFramebuffer.getDrawFramebuffer());
                    assertEquals(failDuringProjection ? depth + 1 : depth,
                        GLSMMatrices.getMatrixStackDepth(GLSMMatrices.getProjectionMatrix()));
                    assertEquals(failDuringProjection ? WINDOW_WIDTH / 2 : WINDOW_WIDTH,
                        GLSMRasterizer.getViewportState().width);
                    throw failure;
                }
            };
            assertSame(failure, assertThrows(IllegalStateException.class, () -> {
                try (ShadowRenderer.ShadowGlState state = new ShadowRenderer.ShadowGlState()) {
                    state.setup(shadow, WINDOW_WIDTH / 2, new Matrix4f(), () -> {
                        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
                        GLSMRasterizer.glViewport(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT);
                    });
                }
            }));
            assertEquals(0, failure.getSuppressed().length);
            assertFalse(BatchStateGuard.isSuspended());
            assertEquals(depth, GLSMQueries.glGetInteger(GL11.GL_PROJECTION_STACK_DEPTH));
            assertEquals(GL11.GL_TEXTURE, GLSMMatrices.getMatrixMode().getMode());
            assertFalse(GLSMRasterizer.getCullState().isEnabled());
            assertEquals(0, GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
            assertEquals(0, GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING));
            IntBuffer viewport = BufferUtils.createIntBuffer(4);
            GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
            assertEquals(WINDOW_WIDTH, viewport.get(2));
            assertEquals(WINDOW_HEIGHT, viewport.get(3));
        } finally {
            BatchStateGuard.flush = previousFlush;
            GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
            GLSMMatrices.glPopMatrix();
            GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
            shadow.destroy();
        }
    }

    @ParameterizedTest
    @EnumSource(ShadowStage.class)
    void bindsBeforeDrawingAndRestoresTheEnclosingStateOnFailure(ShadowStage stage) {
        WorldRenderingPhase previous = GbufferPrograms.getOverridePhase();
        int depth = GLSMAttribStack.getAttribDepth();
        GLSMRasterizer.disableCull();
        GLSMRasterizer.enableCull();
        GLSMDepthStencilAlpha.glDepthMask(true);
        Pass pass = new Pass();
        IllegalStateException failure = new IllegalStateException("draw failed");
        ShadowCaster caster = (actual, x, y, z, ticks) -> {
            assertSame(stage, actual);
            assertSame(stage, ShadowCasters.currentStage());
            assertTrue(pass.bound);
            assertSame(stage == ShadowStage.TRANSLUCENT ? WorldRenderingPhase.TERRAIN_TRANSLUCENT : null,
                pass.overrideAtBind);
            assertFalse(GL11.glIsEnabled(GL11.GL_CULL_FACE));
            GLSMDepthStencilAlpha.glDepthMask(false);
            throw failure;
        };

        GbufferPrograms.setOverridePhase(WorldRenderingPhase.ENTITIES);
        ShadowCasters.register(caster);
        try {
            assertSame(failure, assertThrows(IllegalStateException.class,
                () -> ShadowRenderer.drawCasterStage(pass, stage, 0, 0, 0, 0)));
            assertSame(WorldRenderingPhase.ENTITIES, GbufferPrograms.getOverridePhase());
            assertNull(ShadowCasters.currentStage());
            assertEquals(depth, GLSMAttribStack.getAttribDepth());
            assertTrue(GL11.glIsEnabled(GL11.GL_CULL_FACE));
            assertTrue(GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK));
        } finally {
            ShadowCasters.unregister(caster);
            GbufferPrograms.setOverridePhase(previous);
        }
    }

    private static final class Pass extends FixedFunctionWorldRenderingPipeline {
        private boolean bound;
        private WorldRenderingPhase overrideAtBind;

        @Override
        public void rebindCurrentPass() {
            overrideAtBind = GbufferPrograms.getOverridePhase();
            bound = true;
        }
    }
}

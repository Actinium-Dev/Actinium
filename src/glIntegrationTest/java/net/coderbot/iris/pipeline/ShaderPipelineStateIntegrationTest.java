package net.coderbot.iris.pipeline;

import com.dhj.actinium.render.iris.WorldRenderRecovery;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import it.unimi.dsi.fastutil.ints.Int2BooleanOpenHashMap;
import net.coderbot.iris.gbuffer_overrides.matching.RenderCondition;
import net.coderbot.iris.gbuffer_overrides.matching.SpecialCondition;
import net.coderbot.iris.gl.blending.BlendModeOverride;
import net.coderbot.iris.gl.blending.BlendModeStorage;
import net.coderbot.iris.gl.blending.DepthColorStorage;
import net.coderbot.iris.postprocess.BufferFlipper;
import net.coderbot.iris.postprocess.CompositeRenderer;
import net.coderbot.iris.postprocess.FullScreenQuadRenderer;
import net.coderbot.iris.postprocess.ProgramBuildContext;
import net.coderbot.iris.rendertarget.RenderTargets;
import net.coderbot.iris.shaderpack.ComputeSource;
import net.coderbot.iris.shaderpack.ProgramSource;
import org.joml.Matrix4f;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;
import org.mockito.MockMakers;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.withSettings;

class ShaderPipelineStateIntegrationTest extends GLStateManagerIntegrationFixture {
    @BeforeAll
    static void init() {
        initializeDisplaySupport();
        installDefaultGlsmConfig();
    }

    @Test
    void repeatedFrameFailuresUnwindOnlyModelViewsOwnedByThatFrame() {
        int mode = GLSMMatrices.getMatrixMode().getMode();
        int projectionDepth = GLSMMatrices.getMatrixStackDepth(GLSMMatrices.getProjectionMatrix());
        GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
        GLSMMatrices.glPushMatrix();
        try {
            GLSMMatrices.setModelViewMatrix(new Matrix4f().translation(1, 2, 3));
            int enclosingDepth = WorldRenderRecovery.modelViewDepth();
            for (int i = 0; i < 6; i++) {
                var error = new IllegalStateException("world frame " + i);
                GLSMMatrices.glPushMatrix();
                GLSMMatrices.glLoadIdentity();
                if (i % 2 == 0) GLSMMatrices.glPushMatrix();
                GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
                WorldRenderRecovery.restoreFrameModelView(enclosingDepth, error);
                // A failure before the vanilla push must leave the enclosing scope alone.
                WorldRenderRecovery.restoreFrameModelView(enclosingDepth, error);
                assertEquals(0, error.getSuppressed().length);
                assertFalse(BatchStateGuard.isSuspended());
                assertEquals(GL11.GL_PROJECTION, GLSMMatrices.getMatrixMode().getMode());
                assertEquals(projectionDepth, GLSMMatrices.getMatrixStackDepth(GLSMMatrices.getProjectionMatrix()));
                assertEquals(enclosingDepth, WorldRenderRecovery.modelViewDepth());
                assertEquals(new Matrix4f().translation(1, 2, 3), new Matrix4f(GLSMMatrices.getModelViewMatrix()));
                GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
            }
        } finally {
            GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
            GLSMMatrices.glPopMatrix();
            GLSMMatrices.glMatrixMode(mode);
        }
    }

    @Test
    void failedProjectionFlushDoesNotRunAgainDuringQuadCleanup() {
        FullScreenQuadRenderer quad = FullScreenQuadRenderer.INSTANCE;
        Runnable previous = BatchStateGuard.flush;
        IllegalStateException error = new IllegalStateException("failed projection flush");
        int depth = GLSMQueries.glGetInteger(GL11.GL_PROJECTION_STACK_DEPTH);
        GLStateManager.enableDepthTest();
        try {
            BatchStateGuard.flush = () -> {
                if (GLSMMatrices.getMatrixMode().getMode() == GL11.GL_PROJECTION) {
                    assertEquals(depth + 1, GLSMMatrices.getMatrixStackDepth(GLSMMatrices.getProjectionMatrix()));
                    throw error;
                }
            };
            assertSame(error, assertThrows(IllegalStateException.class, quad::begin));
        } finally {
            BatchStateGuard.flush = previous;
        }
        assertFalse(BatchStateGuard.isSuspended());
        assertEquals(depth, GLSMQueries.glGetInteger(GL11.GL_PROJECTION_STACK_DEPTH));
        assertTrue(GL11.glIsEnabled(GL11.GL_DEPTH_TEST));
        quad.renderPass(pass -> {
            assertSame(quad, pass);
            assertEquals(depth + 1, GLSMQueries.glGetInteger(GL11.GL_PROJECTION_STACK_DEPTH));
        });
        assertEquals(depth, GLSMQueries.glGetInteger(GL11.GL_PROJECTION_STACK_DEPTH));
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void failedProjectionFlushDuringCloseStillReleasesTheQuad() {
        Runnable previous = BatchStateGuard.flush;
        IllegalStateException error = new IllegalStateException("failed close");
        AtomicInteger calls = new AtomicInteger();
        int projection = GLSMQueries.glGetInteger(GL11.GL_PROJECTION_STACK_DEPTH);
        int modelView = GLSMQueries.glGetInteger(GL11.GL_MODELVIEW_STACK_DEPTH);
        try {
            assertSame(error, assertThrows(IllegalStateException.class, () ->
                FullScreenQuadRenderer.INSTANCE.renderPass(quad -> {
                    BatchStateGuard.flush = () -> {
                        if (GLSMMatrices.getMatrixMode().getMode() == GL11.GL_PROJECTION) {
                            calls.incrementAndGet();
                            throw error;
                        }
                    };
                })));
        } finally {
            BatchStateGuard.flush = previous;
        }
        assertEquals(1, calls.get());
        assertFalse(BatchStateGuard.isSuspended());
        assertEquals(projection, GLSMQueries.glGetInteger(GL11.GL_PROJECTION_STACK_DEPTH));
        assertEquals(modelView, GLSMQueries.glGetInteger(GL11.GL_MODELVIEW_STACK_DEPTH));
        assertTrue(GL11.glIsEnabled(GL11.GL_DEPTH_TEST));
        assertEquals(0, GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING));
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void viewportFailureDoesNotReenterTheSameFlushDuringQuadRelease() {
        Runnable previous = BatchStateGuard.flush;
        IllegalStateException error = new IllegalStateException("viewport");
        AtomicInteger calls = new AtomicInteger();
        int projection = GLSMQueries.glGetInteger(GL11.GL_PROJECTION_STACK_DEPTH);
        int modelView = GLSMQueries.glGetInteger(GL11.GL_MODELVIEW_STACK_DEPTH);
        int[] viewport = new int[4];
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
        try {
            Throwable thrown = assertThrows(RuntimeException.class, () -> {
                FullScreenQuadRenderer.INSTANCE.renderPass(quad -> {
                    BatchStateGuard.flush = () -> {
                        calls.incrementAndGet();
                        throw error;
                    };
                    GLSMRasterizer.glViewport(viewport[0] + 1, viewport[1], viewport[2], viewport[3]);
                });
            });
            assertSame(error, thrown);
            assertEquals(1, calls.get());
            assertEquals(0, error.getSuppressed().length);
        } finally {
            BatchStateGuard.flush = previous;
            GLSMRasterizer.glViewport(viewport[0], viewport[1], viewport[2], viewport[3]);
        }
        assertFalse(BatchStateGuard.isSuspended());
        assertEquals(projection, GLSMQueries.glGetInteger(GL11.GL_PROJECTION_STACK_DEPTH));
        assertEquals(modelView, GLSMQueries.glGetInteger(GL11.GL_MODELVIEW_STACK_DEPTH));
        assertTrue(GL11.glIsEnabled(GL11.GL_DEPTH_TEST));
        assertEquals(0, GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING));
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void interruptedCompositeReleasesBothMatricesAndQuadBindings() {
        // One compute-only pass with no work. Resolving its absent stage fails inside the
        // actual pass loop, after the quad has acquired the projection and model-view stacks.
        RenderTargets targets = mock(RenderTargets.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        CompositeRenderer composite = new CompositeRenderer(new ProgramSource[]{null},
            new ComputeSource[][]{new ComputeSource[0]}, new BufferFlipper(),
            new ProgramBuildContext(targets, null, null, null, null, null, null, null, null, null, null),
            new Int2BooleanOpenHashMap(), null, "interrupted", null);
        assertTrue(composite.hasPasses());
        GLStateManager.enableDepthTest();
        GLSMVertexInput.glBindVertexArray(0);
        int projection = GLSMQueries.glGetInteger(GL11.GL_PROJECTION_STACK_DEPTH);
        int modelView = GLSMQueries.glGetInteger(GL11.GL_MODELVIEW_STACK_DEPTH);
        Matrix4f projectionMatrix = new Matrix4f(GLStateManager.getProjectionMatrix());
        Matrix4f viewMatrix = new Matrix4f(GLStateManager.getModelViewMatrix());
        for (int i = 0; i < 3; i++) {
            NullPointerException failure = assertThrows(NullPointerException.class, composite::renderAll);
            assertEquals(CompositeRenderer.class.getName(), failure.getStackTrace()[0].getClassName());
            assertEquals(0, failure.getSuppressed().length);
            assertAll(
                () -> assertEquals(projection, GLSMQueries.glGetInteger(GL11.GL_PROJECTION_STACK_DEPTH), "projection"),
                () -> assertEquals(modelView, GLSMQueries.glGetInteger(GL11.GL_MODELVIEW_STACK_DEPTH), "model-view"),
                () -> assertEquals(projectionMatrix, GLStateManager.getProjectionMatrix()),
                () -> assertEquals(viewMatrix, GLStateManager.getModelViewMatrix()),
                () -> assertTrue(GL11.glIsEnabled(GL11.GL_DEPTH_TEST), "depth test"),
                () -> assertEquals(0, GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING), "quad VAO"),
                () -> assertEquals(GL11.GL_NO_ERROR, GL11.glGetError()));
        }
    }

    @Test
    void shadowLightningRestoresAlbedoAcrossBatchOverrides() {
        var conditions = new DeferredWorldRenderingPipeline.PassConditions();
        int unit = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        int previous = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int entity = GLSMTextures.glGenTextures();
        int white = GLSMTextures.glGenTextures();
        int batched = GLSMTextures.glGenTextures();
        try {
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, white);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, entity);
            conditions.setSpecialCondition(SpecialCondition.LIGHTNING, false, white);
            assertEquals(entity, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
            conditions.setSpecialCondition(null, false, white);

            conditions.setSpecialCondition(SpecialCondition.LIGHTNING, true, white);
            assertEquals(white, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
            BatchStateGuard.suspend();
            try {
                conditions.setSpecialCondition(null, true, white);
                GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, batched);
                conditions.setSpecialCondition(SpecialCondition.LIGHTNING, true, white);
                assertEquals(batched, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
            } finally {
                BatchStateGuard.resume();
            }
            conditions.setSpecialCondition(null, true, white);
            assertEquals(entity, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
            assertEquals(RenderCondition.SHADOW_ENTITIES, conditions.select(WorldRenderingPhase.ENTITIES, true));
        } finally {
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, previous);
            GLSMTextures.glActiveTexture(unit);
            GLSMTextures.glDeleteTextures(white);
            GLSMTextures.glDeleteTextures(entity);
            GLSMTextures.glDeleteTextures(batched);
        }
    }

    @Test
    void abortRestoresTheMainTargetWithoutReenteringAFailedFlush() {
        var conditions = new DeferredWorldRenderingPipeline.PassConditions();
        int color = GLSMFramebuffer.glGenRenderbuffers();
        int oldColor = GL11.glGetInteger(GL30.GL_RENDERBUFFER_BINDING);
        int main = GLSMFramebuffer.glGenFramebuffers();
        int oldDraw = GLSMFramebuffer.getDrawFramebuffer();
        int oldRead = GLSMFramebuffer.getReadFramebuffer();
        int[] oldViewport = new int[4];
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, oldViewport);
        int texture = GL11.glGenTextures();
        Runnable previous = BatchStateGuard.flush;
        try {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, main);
            GLSMFramebuffer.glBindRenderbuffer(GL30.GL_RENDERBUFFER, color);
            GLSMFramebuffer.glRenderbufferStorage(GL30.GL_RENDERBUFFER, GL11.GL_RGBA8, 320, 180);
            GLSMFramebuffer.glFramebufferRenderbuffer(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
                GL30.GL_RENDERBUFFER, color);
            assertEquals(GL30.GL_FRAMEBUFFER_COMPLETE, GLSMFramebuffer.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER));
            for (SpecialCondition override : new SpecialCondition[]{SpecialCondition.ENTITY_EYES, SpecialCondition.GLINT}) {
                conditions.setDeclaredTranslucency(true);
                assertEquals(RenderCondition.ENTITIES_TRANSLUCENT, conditions.select(WorldRenderingPhase.ENTITIES, false));
                conditions.setSpecialCondition(override, false, 0);
                assertEquals(override == SpecialCondition.ENTITY_EYES ? RenderCondition.ENTITY_EYES : RenderCondition.GLINT,
                    conditions.select(WorldRenderingPhase.SKY, false));
                GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
                GLSMRasterizer.glViewport(7, 11, 29, 31);
                GLSMRasterizer.glPolygonMode(GL11.GL_FRONT_AND_BACK, GL11.GL_LINE);
                GLSMDepthStencilAlpha.glDepthMask(false);
                GLSMBlend.glColorMask(false, true, false, true);
                GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
                GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
                IllegalStateException failure = new IllegalStateException("persistent batch failure");
                BatchStateGuard.flush = () -> { throw failure; };
                assertSame(failure, assertThrows(IllegalStateException.class, BatchStateGuard::beforeChange));
                DeferredWorldRenderingPipeline.abortActivePass(conditions, BatchStateGuard::beforeChange, () -> {
                    GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, main);
                    GLSMRasterizer.glViewport(0, 0, 320, 180);
                });
                WorldRenderRecovery.restoreFill(failure);
                assertEquals(0, failure.getSuppressed().length);
                assertFalse(BatchStateGuard.isSuspended());
                assertSame(failure, assertThrows(IllegalStateException.class, BatchStateGuard::beforeChange));
                BatchStateGuard.flush = previous;
                assertEquals(RenderCondition.SKY, conditions.select(WorldRenderingPhase.SKY, false));
                assertEquals(RenderCondition.TERRAIN_OPAQUE, conditions.select(WorldRenderingPhase.TERRAIN_SOLID, false));
                GLStateManager.disableBlend();
                assertEquals(RenderCondition.ENTITIES, conditions.select(WorldRenderingPhase.ENTITIES, false));
                assertEquals(main, GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
                assertEquals(main, GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING));
                int[] viewport = new int[4];
                GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
                assertArrayEquals(new int[]{0, 0, 320, 180}, viewport);
                int[] polygon = new int[2];
                GL11.glGetIntegerv(GL11.GL_POLYGON_MODE, polygon);
                assertArrayEquals(new int[]{GL11.GL_FILL, GL11.GL_FILL}, polygon);
                assertTrue(GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK));
                var mask = BufferUtils.createByteBuffer(4);
                GL11.glGetBooleanv(GL11.GL_COLOR_WRITEMASK, mask);
                for (int i = 0; i < 4; i++) assertEquals(1, mask.get(i));
                assertEquals(GL13.GL_TEXTURE0, GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE));
                GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
                assertEquals(0, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
                GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
                FullScreenQuadRenderer.INSTANCE.renderPass(quad -> {
                    var rgba = BufferUtils.createFloatBuffer(4).put(new float[]{0, 1, 0, 1}).flip();
                    GL30.glClearBufferfv(GL11.GL_COLOR, 0, rgba);
                });
                var pixel = BufferUtils.createByteBuffer(4);
                GL11.glReadPixels(3, 3, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
                assertEquals(255, Byte.toUnsignedInt(pixel.get(1)));
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            }
        } finally {
            BatchStateGuard.flush = previous;
            GLSMFramebuffer.glBindRenderbuffer(GL30.GL_RENDERBUFFER, oldColor);
            GLSMFramebuffer.glDeleteRenderbuffers(color);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glDeleteTextures(texture);
            GLSMRasterizer.glPolygonMode(GL11.GL_FRONT_AND_BACK, GL11.GL_FILL);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, oldDraw);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, oldRead);
            GLSMFramebuffer.glDeleteFramebuffers(main);
            GLSMRasterizer.glViewport(oldViewport[0], oldViewport[1], oldViewport[2], oldViewport[3]);
        }
    }

    @Test
    void interruptedFinalPassReleasesOverridesAndRestoresWrites() {
        int texture = GL11.glGenTextures();
        try {
            GLStateManager.enableBlend();
            BlendModeOverride.OFF.apply();
            GLSMDepthStencilAlpha.glDepthMask(false);
            GLSMBlend.glColorMask(false, true, false, true);
            DepthColorStorage.disableDepthColor();
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
            assertFalse(GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK));
            assertFalse(GL11.glIsEnabled(GL11.GL_BLEND));
            assertEquals(texture, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));

            DeferredWorldRenderingPipeline.resetInterruptedPass();

            assertFalse(DepthColorStorage.isOverrideHeld());
            assertFalse(BlendModeStorage.isOverrideHeld());
            assertTrue(GL11.glIsEnabled(GL11.GL_BLEND));
            assertTrue(GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK));
            var mask = BufferUtils.createByteBuffer(4);
            GL11.glGetBooleanv(GL11.GL_COLOR_WRITEMASK, mask);
            for (int i = 0; i < 4; i++) assertEquals(1, mask.get(i));
            assertEquals(GL13.GL_TEXTURE0, GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE));
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
            assertEquals(0, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glDeleteTextures(texture);
            DepthColorStorage.unlockDepthColor();
            BlendModeOverride.restore();
            GLStateManager.disableBlend();
        }
    }

    @Test
    void fullScreenPassKeepsTheOriginalErrorAndAllowsAnotherPass() {
        int projection = GLSMQueries.glGetInteger(GL11.GL_PROJECTION_STACK_DEPTH);
        int modelView = GLSMQueries.glGetInteger(GL11.GL_MODELVIEW_STACK_DEPTH);
        Error failure = new LinkageError("composite");
        for (int i = 0; i < 3; i++) {
            boolean fail = i != 1;
            Runnable draw = () -> FullScreenQuadRenderer.INSTANCE.renderPass(quad -> {
                assertSame(FullScreenQuadRenderer.INSTANCE, quad);
                assertEquals(projection + 1, GLSMQueries.glGetInteger(GL11.GL_PROJECTION_STACK_DEPTH));
                assertEquals(modelView + 1, GLSMQueries.glGetInteger(GL11.GL_MODELVIEW_STACK_DEPTH));
                assertFalse(GL11.glIsEnabled(GL11.GL_DEPTH_TEST));
                if (fail) throw failure;
            });
            if (fail) assertSame(failure, assertThrows(LinkageError.class, draw::run));
            else draw.run();
            assertEquals(0, failure.getSuppressed().length);
            assertEquals(projection, GLSMQueries.glGetInteger(GL11.GL_PROJECTION_STACK_DEPTH));
            assertEquals(modelView, GLSMQueries.glGetInteger(GL11.GL_MODELVIEW_STACK_DEPTH));
            assertEquals(0, GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING));
            assertTrue(GL11.glIsEnabled(GL11.GL_DEPTH_TEST));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        }
    }
}

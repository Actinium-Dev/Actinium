package net.coderbot.iris.pipeline;

import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import it.unimi.dsi.fastutil.ints.Int2BooleanOpenHashMap;
import net.coderbot.iris.gl.blending.BlendModeOverride;
import net.coderbot.iris.gl.blending.BlendModeStorage;
import net.coderbot.iris.gl.blending.DepthColorStorage;
import net.coderbot.iris.postprocess.BufferFlipper;
import net.coderbot.iris.postprocess.FullScreenQuadRenderer;
import net.coderbot.iris.postprocess.CompositeRenderer;
import net.coderbot.iris.postprocess.ProgramBuildContext;
import net.coderbot.iris.shaderpack.ComputeSource;
import net.coderbot.iris.shaderpack.ProgramSource;
import org.joml.Matrix4f;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;

import static org.junit.jupiter.api.Assertions.*;

class ShaderPipelineStateIntegrationTest extends GLStateManagerIntegrationFixture {
    @BeforeAll
    static void init() {
        initializeDisplaySupport();
        installDefaultGlsmConfig();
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
        try (FullScreenQuadRenderer pass = quad.beginPass()) {
            assertSame(quad, pass);
            assertEquals(depth + 1, GLSMQueries.glGetInteger(GL11.GL_PROJECTION_STACK_DEPTH));
        }
        assertEquals(depth, GLSMQueries.glGetInteger(GL11.GL_PROJECTION_STACK_DEPTH));
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void interruptedCompositeReleasesBothMatricesAndQuadBindings() {
        // One compute-only pass with no work. Resolving its absent stage fails inside the
        // actual pass loop, after the quad has acquired the projection and model-view stacks.
        CompositeRenderer composite = new CompositeRenderer(new ProgramSource[]{null},
            new ComputeSource[][]{new ComputeSource[0]}, new BufferFlipper(),
            new ProgramBuildContext(null, null, null, null, null, null, null, null, null, null),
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
            try (FullScreenQuadRenderer quad = FullScreenQuadRenderer.INSTANCE.beginPass()) {
                assertSame(FullScreenQuadRenderer.INSTANCE, quad);
                assertEquals(projection + 1, GLSMQueries.glGetInteger(GL11.GL_PROJECTION_STACK_DEPTH));
                assertEquals(modelView + 1, GLSMQueries.glGetInteger(GL11.GL_MODELVIEW_STACK_DEPTH));
                assertFalse(GL11.glIsEnabled(GL11.GL_DEPTH_TEST));
                if (fail) throw failure;
            } catch (LinkageError thrown) {
                assertSame(failure, thrown);
            }
            assertEquals(0, failure.getSuppressed().length);
            assertEquals(projection, GLSMQueries.glGetInteger(GL11.GL_PROJECTION_STACK_DEPTH));
            assertEquals(modelView, GLSMQueries.glGetInteger(GL11.GL_MODELVIEW_STACK_DEPTH));
            assertEquals(0, GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING));
            assertTrue(GL11.glIsEnabled(GL11.GL_DEPTH_TEST));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        }
    }
}

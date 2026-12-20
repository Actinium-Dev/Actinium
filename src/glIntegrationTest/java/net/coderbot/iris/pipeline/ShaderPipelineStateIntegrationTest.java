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
import net.coderbot.iris.shaderpack.ComputeSource;
import net.coderbot.iris.shaderpack.ProgramSource;
import net.minecraft.client.Minecraft;
import net.minecraft.client.shader.Framebuffer;
import org.joml.Matrix4f;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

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
    void failedProjectionFlushDuringCloseStillReleasesTheQuad() {
        Runnable previous = BatchStateGuard.flush;
        IllegalStateException error = new IllegalStateException("failed close");
        AtomicInteger calls = new AtomicInteger();
        int projection = GLSMQueries.glGetInteger(GL11.GL_PROJECTION_STACK_DEPTH);
        int modelView = GLSMQueries.glGetInteger(GL11.GL_MODELVIEW_STACK_DEPTH);
        FullScreenQuadRenderer quad = FullScreenQuadRenderer.INSTANCE.beginPass();
        try {
            BatchStateGuard.flush = () -> {
                if (GLSMMatrices.getMatrixMode().getMode() == GL11.GL_PROJECTION) {
                    calls.incrementAndGet();
                    throw error;
                }
            };
            assertSame(error, assertThrows(IllegalStateException.class, quad::close));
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
    void abortRestoresTheMainTargetWithoutReenteringAFailedFlush() throws Exception {
        // The GL fixture has no game window or shader pack. Install just the two owners used
        // by the real abort path and drive their framebuffer and viewport through GLSM.
        Field access = Unsafe.class.getDeclaredField("theUnsafe");
        access.setAccessible(true);
        Unsafe allocator = (Unsafe) access.get(null);
        Field singleton = fieldOfType(Minecraft.class, Minecraft.class);
        Field target = fieldOfType(Minecraft.class, Framebuffer.class);
        Minecraft saved = Minecraft.getMinecraft();
        Minecraft game = (Minecraft) allocator.allocateInstance(Minecraft.class);
        int main = GLSMFramebuffer.glGenFramebuffers();
        int oldDraw = GLSMFramebuffer.getDrawFramebuffer();
        int oldRead = GLSMFramebuffer.getReadFramebuffer();
        int[] oldViewport = new int[4];
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, oldViewport);
        int texture = GL11.glGenTextures();
        Runnable previous = BatchStateGuard.flush;
        try {
            target.set(game, new Framebuffer(1, 1, false) {
                @Override public void createBindFramebuffer(int width, int height) {}
                @Override public void bindFramebuffer(boolean viewport) {
                    GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, main);
                    if (viewport) GLSMRasterizer.glViewport(0, 0, 320, 180);
                }
            });
            singleton.set(null, game);
            var type = DeferredWorldRenderingPipeline.class;
            var pipeline = (DeferredWorldRenderingPipeline) allocator.allocateInstance(type);
            set(pipeline, "programMatch", DeferredProgramMatch.forDisplayLists(pipeline, () -> false,
                () -> fail("Aborting must not select a world program")));
            var condition = type.getDeclaredMethod("getCondition", WorldRenderingPhase.class);
            condition.setAccessible(true);
            for (SpecialCondition override : new SpecialCondition[]{SpecialCondition.ENTITY_EYES, SpecialCondition.GLINT}) {
                set(pipeline, "special", override);
                set(pipeline, "declaredTranslucent", true);
                set(pipeline, "isRenderingWorld", true);
                set(pipeline, "overridePhase", WorldRenderingPhase.ENTITIES);
                assertEquals(override.name(), condition.invoke(pipeline, WorldRenderingPhase.SKY).toString());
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
                pipeline.abortLevelRendering();
                WorldRenderRecovery.restoreFill(failure);
                assertEquals(0, failure.getSuppressed().length);
                assertFalse(BatchStateGuard.isSuspended());
                assertSame(failure, assertThrows(IllegalStateException.class, BatchStateGuard::beforeChange));
                BatchStateGuard.flush = previous;
                assertEquals(RenderCondition.SKY, condition.invoke(pipeline, WorldRenderingPhase.SKY));
                assertEquals(RenderCondition.TERRAIN_OPAQUE, condition.invoke(pipeline, WorldRenderingPhase.TERRAIN_SOLID));
                Field declaration = type.getDeclaredField("declaredTranslucent");
                declaration.setAccessible(true);
                assertNull(declaration.get(pipeline));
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
                try (var next = FullScreenQuadRenderer.INSTANCE.beginPass()) {
                    assertSame(FullScreenQuadRenderer.INSTANCE, next);
                }
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            }
        } finally {
            BatchStateGuard.flush = previous;
            singleton.set(null, saved);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glDeleteTextures(texture);
            GLSMRasterizer.glPolygonMode(GL11.GL_FRONT_AND_BACK, GL11.GL_FILL);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, oldDraw);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, oldRead);
            GLSMFramebuffer.glDeleteFramebuffers(main);
            GLSMRasterizer.glViewport(oldViewport[0], oldViewport[1], oldViewport[2], oldViewport[3]);
        }
    }

    private static Field fieldOfType(Class<?> owner, Class<?> type) {
        Field field = Arrays.stream(owner.getDeclaredFields()).filter(f -> f.getType() == type).findFirst().orElseThrow();
        field.setAccessible(true);
        return field;
    }

    private static void set(DeferredWorldRenderingPipeline pipeline, String name, Object value) throws Exception {
        Field field = DeferredWorldRenderingPipeline.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(pipeline, value);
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

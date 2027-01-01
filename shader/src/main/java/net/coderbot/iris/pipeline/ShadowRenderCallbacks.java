package net.coderbot.iris.pipeline;

import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.StateSet;
import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import com.gtnewhorizons.angelica.glsm.hooks.DrawCallObserver;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import net.coderbot.iris.Iris;
import net.coderbot.iris.layer.GbufferPrograms;
import net.irisshaders.iris.api.v0.IrisShadowRenderCallback;
import org.joml.Matrix4f;
import org.joml.Matrix4fStack;
import org.joml.Matrix4fc;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;

import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

/** The API registrations belong to the client and survive pipeline replacement. */
public final class ShadowRenderCallbacks {
    public static final ShadowRenderCallbacks INSTANCE = new ShadowRenderCallbacks();
    private final CopyOnWriteArrayList<IrisShadowRenderCallback> callbacks = new CopyOnWriteArrayList<>();

    ShadowRenderCallbacks() {}

    public void register(IrisShadowRenderCallback callback) {
        callbacks.add(Objects.requireNonNull(callback, "callback"));
    }

    boolean isEmpty() {
        return callbacks.isEmpty();
    }

    void render(WorldRenderingPipeline pipeline, int depthTarget, int resolution, Matrix4fc modelView, Matrix4fc projection,
                double cameraX, double cameraY, double cameraZ, float tickDelta) {
        if (callbacks.isEmpty()) return;
        WorldRenderingPhase override = GbufferPrograms.getOverridePhase();
        try {
            if (override != null) GbufferPrograms.setOverridePhase(null);
            WorldRenderingPhase previous = pipeline.getPhase();
            try {
                for (var callback : callbacks) {
                    try (var state = new CallbackState(pipeline, depthTarget, resolution)) {
                        state.begin();
                        try {
                            callback.renderShadow(new Matrix4f(modelView), new Matrix4f(projection),
                                cameraX, cameraY, cameraZ, tickDelta);
                        } catch (Throwable failure) {
                            Iris.logger.error("Shadow render callback {} failed", callback.getClass().getName(), failure);
                        }
                    }
                }
            } finally {
                pipeline.setPhase(previous);
            }
        } finally {
            if (GbufferPrograms.getOverridePhase() != override) GbufferPrograms.setOverridePhase(override);
        }
    }

    /** Restores the pass before another mod can submit geometry, even when a callback throws. */
    private static final class CallbackState implements AutoCloseable, DrawCallObserver {
        private final WorldRenderingPipeline pipeline;
        private final int depthTarget;
        private final int resolution;
        private final GLContextState context = GLStateManager.ctx();
        private final DrawCallObserver previousObserver = GLSMHooks.drawCallObserver;
        private final int previousDraw = GLSMFramebuffer.getDrawFramebuffer();
        private final int previousRead = GLSMFramebuffer.getReadFramebuffer();
        private final int previousProgram = GLSMPrograms.getActiveProgram();
        private final int previousVao = GLSMVertexInput.getBoundVAO();
        private final int previousVbo = GLSMBuffers.getBoundVBO();
        private final int previousEbo = GLSMVertexInput.getBoundEBO();
        private final int previousMode = GLSMMatrices.getMatrixMode().getMode();
        private final int modelViewDepth = GLSMMatrices.getMatrixStackDepth(GLSMMatrices.getModelViewMatrix());
        private final int projectionDepth = GLSMMatrices.getMatrixStackDepth(GLSMMatrices.getProjectionMatrix());
        private final Matrix4f modelView = new Matrix4f(GLSMMatrices.getModelViewMatrix());
        private final Matrix4f projection = new Matrix4f(GLSMMatrices.getProjectionMatrix());
        private final int depth = GLSMAttribStack.pushState(StateSet.forMask(GL11.GL_ALL_ATTRIB_BITS));

        private CallbackState(WorldRenderingPipeline pipeline, int depthTarget, int resolution) {
            this.pipeline = pipeline;
            this.depthTarget = depthTarget;
            this.resolution = resolution;
        }

        private void begin() {
            if (GbufferPrograms.getOverridePhase() != null) GbufferPrograms.setOverridePhase(null);
            pipeline.setPhase(WorldRenderingPhase.TERRAIN_CUTOUT);
            pipeline.restorePassAfterForeignDraw();
            GLSMRasterizer.disableCull();
            bindShadowTarget();
            GLSMHooks.drawCallObserver = this;
        }

        @Override
        public void beforeDraw(int vertexFlags) {
            if (previousObserver != null) previousObserver.beforeDraw(vertexFlags);
            if (GLStateManager.ctx() == context) bindShadowTarget();
        }

        private void bindShadowTarget() {
            // An assigned shadow program can select different color attachments between draws.
            int target = pipeline.getShadowDrawFramebuffer(depthTarget);
            if (GLSMFramebuffer.getDrawFramebuffer() != target) {
                GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, target);
            }
            var viewport = GLSMRasterizer.getViewportState();
            if (viewport.x != 0 || viewport.y != 0 || viewport.width != resolution || viewport.height != resolution) {
                GLSMRasterizer.glViewport(0, 0, resolution, resolution);
            }
        }

        @Override
        public void close() {
            try {
                BatchStateGuard.beforeChange();
            } finally {
                GLSMHooks.drawCallObserver = previousObserver;
                restore();
            }
        }

        private void restore() {
            BatchStateGuard.suspend();
            try {
                try {
                    GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, previousDraw);
                    GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, previousRead);
                    GLSMVertexInput.glBindVertexArray(previousVao);
                    GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, previousVbo);
                    GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, previousEbo);
                    unwind(GL11.GL_MODELVIEW, GLSMMatrices.getModelViewMatrix(), modelViewDepth);
                    unwind(GL11.GL_PROJECTION, GLSMMatrices.getProjectionMatrix(), projectionDepth);
                    GLSMMatrices.setModelViewMatrix(modelView);
                    GLSMMatrices.setProjectionMatrix(projection);
                    GLSMMatrices.glMatrixMode(previousMode);
                } finally {
                    try {
                        GLSMAttribStack.popStateTo(depth);
                    } finally {
                        if (GLSMPrograms.getActiveProgram() != previousProgram) GLSMPrograms.glUseProgram(previousProgram);
                    }
                }
            } finally {
                BatchStateGuard.resume();
            }
        }

        private static void unwind(int mode, Matrix4fStack stack, int depth) {
            if (GLSMMatrices.getMatrixStackDepth(stack) <= depth) return;
            GLSMMatrices.glMatrixMode(mode);
            while (GLSMMatrices.getMatrixStackDepth(stack) > depth) GLSMMatrices.glPopMatrix();
        }
    }
}

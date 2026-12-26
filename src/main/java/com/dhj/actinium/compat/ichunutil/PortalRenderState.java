package com.dhj.actinium.compat.ichunutil;

import com.dhj.actinium.render.ActiveRenderInfoState;
import com.dhj.actinium.render.RenderWorldRecursionGuard;
import com.gtnewhorizons.angelica.rendering.RenderingState;
import org.joml.Matrix4f;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.Objects;

/**
 * Isolates the camera-state mirrors modified by iChun's recursive world rendering.
 */
public final class PortalRenderState {
    private static boolean renderingPortal;

    private PortalRenderState() {
    }

    /** Returns whether the render thread is drawing an iChunUtil portal view. */
    public static boolean isRenderingPortal() {
        return renderingPortal;
    }

    /**
     * Runs one recursive portal render and restores the caller's camera state even when rendering fails.
     */
    public static void preserve(
        FloatBuffer activeProjection,
        FloatBuffer activeModelView,
        FloatBuffer activeObjectCoords,
        IntBuffer activeViewport,
        Runnable portalRender
    ) {
        Objects.requireNonNull(portalRender, "portalRender");
        var state = RenderingState.INSTANCE;
        var projection = new Matrix4f(state.getProjectionMatrix());
        var modelView = new Matrix4f(state.getModelViewMatrix());
        boolean previous = renderingPortal;
        try (var buffers = ActiveRenderInfoState.saveBuffers(activeProjection, activeModelView, activeObjectCoords, activeViewport)) {
            renderingPortal = true;
            if (RenderWorldRecursionGuard.tracksTerrain()) {
                RenderWorldRecursionGuard.renderPortalSubviews(portalRender);
            } else {
                portalRender.run();
            }
        } finally {
            renderingPortal = previous;
            state.setProjectionMatrix(projection);
            state.setModelViewMatrix(modelView);
        }
    }
}

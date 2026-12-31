package net.irisshaders.iris.api.v0;

import org.joml.Matrix4f;

/**
 * Adds geometry to the shadow map after opaque terrain and before entities.
 * The terrain cutout phase is active with face culling disabled. Draws use the
 * shadow framebuffer selected by the active pass. Each invocation receives
 * independent matrices so a renderer can adjust them for its own geometry.
 *
 * @since API v0.4
 */
@FunctionalInterface
public interface IrisShadowRenderCallback {
    /**
     * Submits geometry in the coordinate system of the current shadow pass.
     *
     * @param modelView shadow model-view transform
     * @param projection shadow projection transform
     * @param cameraX world X coordinate of the player camera
     * @param cameraY world Y coordinate of the player camera
     * @param cameraZ world Z coordinate of the player camera
     * @param tickDelta partial tick used for this frame, including paused frames
     */
    void renderShadow(Matrix4f modelView, Matrix4f projection, double cameraX, double cameraY, double cameraZ, float tickDelta);
}

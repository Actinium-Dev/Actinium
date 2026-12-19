package net.coderbot.iris.rendertarget;

import net.minecraft.client.shader.Framebuffer;
import org.joml.Matrix4f;

/** Supplies the host's current world target and temporal projection operations. */
public interface WorldView {
    /** Returns the framebuffer that receives the current view's scene and final color. */
    Framebuffer framebuffer();

    /** Applies the current world frame's jitter to the active hand projection. */
    void applyHandJitter();

    /** Returns the unjittered scene projection for world-dependent culling. */
    Matrix4f stableProjection(Matrix4f actual);
}

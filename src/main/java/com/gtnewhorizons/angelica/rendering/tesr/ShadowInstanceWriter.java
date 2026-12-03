package com.gtnewhorizons.angelica.rendering.tesr;

/** Receives projected shadow rectangles without exposing the active rendering backend. */
public interface ShadowInstanceWriter {
    /** Returns the number of rectangles already queued in the current segment. */
    int size();

    /** Copies one receiver rectangle, its texture coordinates and its opacity into the instance stream. */
    void quad(float minX, float y, float minZ, float maxX, float maxZ,
              float u0, float v0, float u1, float v1, int colorABGR);
}

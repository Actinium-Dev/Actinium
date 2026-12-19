package com.gtnewhorizons.angelica.api.shadows;

/** Supplies geometry outside the chunk renderer to a shader pack's shadow map. */
@FunctionalInterface
public interface ShadowCaster {
    /**
     * Draw once per enabled stage on the render thread. Subtract the supplied camera position
     * from world coordinates before converting to floats. The shadow matrices and program are
     * active and face culling is disabled. Finish draws and restore any state you change.
     *
     * @param stage selects opaque depth or translucent shadow color
     * @param cameraX shadow origin X in world coordinates
     * @param cameraY shadow origin Y in world coordinates
     * @param cameraZ shadow origin Z in world coordinates
     * @param partialTicks interpolation fraction for the current view
     */
    void renderShadow(ShadowStage stage, double cameraX, double cameraY, double cameraZ, float partialTicks);
}

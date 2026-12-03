package com.gtnewhorizons.angelica.rendering.tesr;

/** Accepts sampled receiver geometry while the GPU computes shadow projection attributes. */
public interface ProjectedShadowWriter extends ShadowInstanceWriter {
    /** Reports whether the current shadow call accepts sampled receivers. */
    boolean projectsReceivers();

    /** Records one entity's render origin, fractional world position and shadow parameters. */
    void projection(float x, float y, float z, float fractionX, float fractionY, float fractionZ,
                    float size, float alpha);

    /** Records receiver-local bounds, its unshifted block height and sampled dimension brightness. */
    void receiver(float minX, float minY, float minZ, float maxX, float maxZ,
                  float blockY, float brightness);
}

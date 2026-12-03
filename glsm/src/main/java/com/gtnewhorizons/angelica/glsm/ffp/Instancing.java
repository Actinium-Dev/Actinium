package com.gtnewhorizons.angelica.glsm.ffp;

public enum Instancing {
    NONE(""),
    TEMPLATE("_instanced"),
    CUBE("_cubeinstanced"),
    PARTICLE("_particleinstanced"),
    WEATHER("_weatherinstanced"),
    SHADOW("_shadowinstanced"),
    SHARED_CUBE("_sharedcubeinstanced"),
    PROJECTED_SHADOW("_projectedshadowinstanced"),
    TEMPLATE_ATLAS("_atlasinstanced");

    public static final Instancing[] VALUES = values();

    public final String variantSuffix;

    Instancing(String variantSuffix) {
        this.variantSuffix = variantSuffix;
    }

    public boolean hasInstanceHead() {
        return this == TEMPLATE || this == TEMPLATE_ATLAS || isCube();
    }

    /** Identifies layouts which reconstruct the unit cube texture net. */
    public boolean isCube() {
        return this == CUBE || this == SHARED_CUBE;
    }

    /** Whether color overlays and owner IDs are supplied by instance attributes. */
    public boolean hasInstanceMaterial() {
        return hasInstanceHead() || isShadow();
    }

    /** Identifies projected receiver layouts sharing the parent draw's model-view. */
    public boolean isShadow() {
        return this == SHADOW || this == PROJECTED_SHADOW;
    }

    /** Identifies layouts that read storage directly from the vertex stage. */
    public boolean usesVertexStorage() {
        return this == SHARED_CUBE || this == PROJECTED_SHADOW;
    }
}

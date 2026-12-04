package com.dhj.actinium.render.translucency;

public enum TranslucentLayer {
    TERRAIN,
    BLOCK_ENTITIES,
    PARTICLES,
    WEATHER,
    CLOUDS;

    /**
     * Shared declaration-order values; callers must not modify this array.
     */
    public static final TranslucentLayer[] VALUES = values();
}

package com.dhj.actinium.render.entity;

/** Supplies the current terrain visibility graph without allocating a per-entity callback. */
public interface BoxVisibility {
    /** Returns whether the box intersects visible terrain or bypasses the terrain height limits. */
    boolean isBoxVisible(double minX, double minY, double minZ, double maxX, double maxY, double maxZ);
}

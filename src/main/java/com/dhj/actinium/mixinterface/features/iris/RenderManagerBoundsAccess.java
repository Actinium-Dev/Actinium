package com.dhj.actinium.mixinterface.features.iris;

import net.minecraft.entity.Entity;

/** Exposes the private debug draw while retaining primitive coordinates at the call site. */
public interface RenderManagerBoundsAccess {
    /** Draws the original manager's bounding boxes and look vector. */
    void actinium$renderDebugBoundingBox(Entity entity, double x, double y, double z, float yaw, float partialTicks);
}

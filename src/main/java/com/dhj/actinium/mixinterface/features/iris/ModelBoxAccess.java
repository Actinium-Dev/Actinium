package com.dhj.actinium.mixinterface.features.iris;

import net.minecraft.client.model.TexturedQuad;

/** Exposes immutable box faces to the batched model geometry writer. */
public interface ModelBoxAccess {
    /** Supplies the box's original UVs, winding and face geometry. */
    TexturedQuad[] actinium$getQuadList();
}

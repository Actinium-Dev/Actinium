package com.dhj.actinium.mixinterface.features.iris;

import com.dhj.actinium.render.entity.EntityRendererSelection;

/** Exposes manager-owned renderer selection without changing vanilla method signatures. */
public interface RenderManagerRendererAccess {
    /** Supplies reusable renderer scopes for primitive render manager calls. */
    EntityRendererSelection actinium$rendererSelection();

    /** Identifies the original outline loop when its static draw call is redirected. */
    boolean actinium$isRenderingOutlines();
}

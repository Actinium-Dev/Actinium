package com.dhj.actinium.api.render.upscaling;

import com.dhj.actinium.api.render.terrain.SolidTerrainPass;

/**
 * Receives render-thread callbacks around actual main-view SOLID terrain draws with a shader pack.
 * Only the active session with a processing frame plan participates. Shadow draws are excluded.
 *
 * <p>Use GLSM-tracked calls (including redirected calls) for ordinary draw state. Actinium restores
 * the GLSM attribute stack, framebuffer bindings, program, VAO and VBO after the pair or a declined draw.
 * Restore raw GL changes, untracked state and temporary object edits on every callback exit, including
 * exceptions. The addon owns any alternate targets, initialization, resolve and failure recovery.
 */
public interface SolidTerrainSession extends UpscalingSession {
    /**
     * Runs after the original target is bound and immediately before terrain submission.
     * Before returning true, restore all temporary state changes except those needed to switch targets
     * so terrain draws with the expected program and sampler bindings.
     *
     * @param pass borrowed snapshot for this draw
     * @return true to draw with the current bindings and receive {@link #afterSolid}, or false to
     *         restore state and draw normally without a post-draw callback. A nonfatal exception
     *         has the same effect as false and is logged.
     */
    boolean beforeSolid(SolidTerrainPass pass);

    /**
     * Runs once in the draw's finally block before state restoration. Write successful results back
     * to the original attachments before returning. Actinium logs nonfatal callback failures and
     * never replays the draw. Fatal errors propagate from either callback.
     *
     * @param pass the same snapshot accepted by {@link #beforeSolid}
     * @param completed true if terrain submission returned normally, false if it threw
     */
    void afterSolid(SolidTerrainPass pass, boolean completed);
}

package com.dhj.actinium.compat.dragoncore;

/** Owns nested native-parser scopes and captures only the selected renderer's audited glyphs. */
public interface DragonCoreFontSession {
    /** Opens a parser scope, submitting its parent's geometry before entering the child. */
    void enter(Object renderer, boolean eligible);

    /** Submits the scope's completed quads and restores the parent's renderer and eligibility. */
    void leave();

    /** Reports a parser scope so vanilla paths outside DragonCore stop at one null check. */
    boolean hasScope();

    /** Reports whether this renderer currently owns an enabled, unsuspended parser scope. */
    boolean isActive(Object renderer);

    /** Selects one audited renderChar invocation, draining before unknown glyph implementations. */
    void enterGlyph(Object renderer, boolean eligible);

    /** Ends that renderChar invocation, rejecting incomplete captured primitives. */
    void leaveGlyph();

    /** Drains before calling native code whose state changes or drawing are outside the audit. */
    void suspend();

    /** Restores capture after the corresponding native call finishes. */
    void resume();

    /** Accepts a glyph's native triangle strip when the active scope and runtime permit it. */
    boolean beginPrimitive(Object renderer, int mode);

    /** Records a captured texture coordinate; false keeps the native operation unchanged. */
    boolean texCoord(float u, float v);

    /** Records a captured vertex; false keeps the native operation unchanged. */
    boolean vertex(float x, float y, float z);

    /** Converts a complete captured glyph to an ordered quad, or keeps the native glEnd. */
    boolean endPrimitive();

    /** Appends an audited DragonCore icon, or drains before its native drawing path. */
    boolean icon(Object renderer, float x, float y, float u, float v, float width, float height,
                 float textureWidth, float textureHeight);
}

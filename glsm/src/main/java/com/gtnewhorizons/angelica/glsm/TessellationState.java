package com.gtnewhorizons.angelica.glsm;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL40;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

/** Limits triangular patch assembly to the draw or terrain pass that selected it. */
public final class TessellationState implements AutoCloseable {
    private static final int TRIANGLE_VERTICES = 3;
    private static final TessellationState UNCHANGED = new TessellationState(0);
    private static final TessellationState TRIANGLES = new TessellationState(TRIANGLE_VERTICES);

    private final int previousVertices;

    private TessellationState(int previousVertices) {
        this.previousVertices = previousVertices;
    }

    static TessellationState forDraw(int mode) {
        return begin(mode == GL11.GL_TRIANGLES && GLStateManager.ctx().effectiveProgramPatches);
    }

    public static TessellationState begin(boolean tessellated) {
        if (!tessellated) return UNCHANGED;
        int previous = GLStateManager.shouldBypassCache()
            ? RENDER_BACKEND.getInteger(GL40.GL_PATCH_VERTICES) : GLStateManager.ctx().patchVertices;
        if (previous == TRIANGLE_VERTICES) return TRIANGLES;
        TessellationState scope = new TessellationState(previous);
        GLSMDraws.applyPatchVertices(TRIANGLE_VERTICES);
        return scope;
    }

    public int mode(int original) {
        return this == UNCHANGED ? original : GL40.GL_PATCHES;
    }

    @Override
    public void close() {
        if (this != UNCHANGED && this != TRIANGLES) {
            GLSMDraws.applyPatchVertices(previousVertices);
        }
    }
}

package com.dhj.actinium.mixinterface.features.iris;

import com.dhj.actinium.render.model.ModelPartRenderer;

/** Supplies the per-part renderer and the original display-list entry points. */
public interface ModelPartAccess {
    /** Reuses rendering history and compiled geometry across frames. */
    ModelPartRenderer actinium$modelPartRenderer();

    /** Reports whether vanilla has compiled its geometry. */
    boolean actinium$isVanillaCompiled();

    /** Returns vanilla's compiled geometry handle. */
    int actinium$getVanillaDisplayList();

    /** Compiles vanilla geometry when the original display-list path is selected. */
    void actinium$compileVanillaDisplayList(float scale);
}

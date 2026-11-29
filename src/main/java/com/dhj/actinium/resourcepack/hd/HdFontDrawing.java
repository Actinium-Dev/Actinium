package com.dhj.actinium.resourcepack.hd;

import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.StateSet;
import org.lwjgl.opengl.GL11;

import java.util.function.Supplier;

/** Applies a font's blend setting for the complete string and restores the caller's blend state. */
public final class HdFontDrawing {
    private HdFontDrawing() {}

    public static <T> T draw(boolean blend, Supplier<T> draw) {
        if (!blend) return draw.get();
        int depth = GLSMAttribStack.pushState(StateSet.BLEND);
        try {
            GLStateManager.enableBlend();
            GLStateManager.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
            return draw.get();
        } finally {
            GLSMAttribStack.popStateTo(depth);
        }
    }
}

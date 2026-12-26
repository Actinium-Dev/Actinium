package com.dhj.actinium.compat.lumenized;

import com.gtnewhorizons.angelica.glsm.states.BlendState;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;

/** One world view. The preview and the bloom pass evaluate each ticket independently. */
final class BloomSubmissionState {
    private boolean group;
    private boolean empty;
    private long writesAtStart;

    void reset() {
        group = false;
        empty = false;
    }

    void beginTerrain(boolean passesEmpty, long writes) {
        empty = passesEmpty;
        writesAtStart = writes;
    }

    void finishSource(long writes) {
        // A layer callback or ticket predicate may submit work even without a visible pass or accepted ticket.
        empty &= writesAtStart == writes;
    }

    void beginGroup(long writes) {
        group = true;
        empty = true;
        writesAtStart = writes;
    }

    /** A later rejected ticket must not erase a preceding submission. */
    void accept(boolean renderable) {
        if (group && renderable) empty = false;
    }

    void requireFilter() { empty = false; }
    boolean isGroup() { return group; }
    boolean empty() { return empty; }

    static boolean masksWithZeroAlpha(boolean enabled, BlendState blend) {
        return enabled && blend.getEquationRgb() == GL14.GL_FUNC_ADD && blend.getEquationAlpha() == GL14.GL_FUNC_ADD
            && blend.getSrcRgb() == GL11.GL_DST_ALPHA && blend.getSrcAlpha() == GL11.GL_DST_ALPHA
            && blend.getDstRgb() == GL11.GL_ZERO && blend.getDstAlpha() == GL11.GL_ZERO;
    }

    /** A zero source still replaces destination alpha with separate ONE,ZERO blending. */
    static boolean transparentBlackIsIdentity(boolean enabled, BlendState blend) {
        return enabled && blend.getEquationRgb() == GL14.GL_FUNC_ADD && blend.getEquationAlpha() == GL14.GL_FUNC_ADD
            && preservesDestination(blend.getDstRgb()) && preservesDestination(blend.getDstAlpha());
    }

    private static boolean preservesDestination(int factor) {
        return factor == GL11.GL_ONE || factor == GL11.GL_ONE_MINUS_SRC_ALPHA || factor == GL11.GL_ONE_MINUS_SRC_COLOR;
    }
}

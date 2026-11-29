package com.gtnewhorizons.angelica.client.font;

import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.states.BlendState;
import org.lwjgl.opengl.GL11;

/** Retains the blend state of a queued font draw until the batch is submitted. */
final class FontBlendState {
    private final BlendState factors = new BlendState();
    private boolean enabled;

    void capture(boolean packFont, boolean forceBlend, int source, int destination) {
        GLStateManager.getEffectiveBlendState(factors);
        enabled = !packFont || forceBlend || GLSMEnable.glIsEnabled(GL11.GL_BLEND);
        if (forceBlend) {
            factors.setAll(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        } else if (!packFont) {
            factors.setAll(source, destination, GL11.GL_ONE, GL11.GL_ZERO);
        }
    }

    boolean sameAs(FontBlendState other) {
        return enabled == other.enabled && factors.sameAs(other.factors);
    }

    void apply() {
        if (enabled) GLSMEnable.glEnable(GL11.GL_BLEND);
        else GLSMEnable.glDisable(GL11.GL_BLEND);
        GLSMBlend.glBlendFuncSeparate(factors.getSrcRgb(), factors.getDstRgb(), factors.getSrcAlpha(), factors.getDstAlpha());
        GLSMBlend.glBlendEquationSeparate(factors.getEquationRgb(), factors.getEquationAlpha());
        GLSMBlend.glBlendColor(factors.getBlendColorR(), factors.getBlendColorG(), factors.getBlendColorB(), factors.getBlendColorA());
    }
}

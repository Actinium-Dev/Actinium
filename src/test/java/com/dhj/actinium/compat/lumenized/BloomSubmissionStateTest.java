package com.dhj.actinium.compat.lumenized;

import com.gtnewhorizons.angelica.glsm.states.BlendState;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BloomSubmissionStateTest {
    @Test
    void previewAndLaterGroupsDoNotShareTheFirstAcceptedTicket() {
        var view = new BloomSubmissionState();
        view.reset();
        view.accept(true);
        view.beginTerrain(true, 12);
        view.finishSource(12);
        assertTrue(view.empty());
        view.beginGroup(12);
        view.accept(false);
        assertTrue(view.empty());
        view.accept(true);
        view.accept(false);
        assertFalse(view.empty());
        view.beginGroup(12);
        assertTrue(view.empty());
        view.accept(true);
        assertFalse(view.empty());
        view.reset();
        view.accept(true);
        assertFalse(view.empty());
    }

    @Test
    void maxAndSeparateAlphaCannotUseTheEmptyInputShortcut() {
        var blend = new BlendState(GL11.GL_DST_ALPHA, GL11.GL_ZERO, GL11.GL_DST_ALPHA, GL11.GL_ZERO);
        assertTrue(BloomSubmissionState.masksWithZeroAlpha(true, blend));
        blend.setEquationRgb(GL14.GL_MAX);
        assertFalse(BloomSubmissionState.masksWithZeroAlpha(true, blend));
        blend.setEquationRgb(GL14.GL_FUNC_ADD);
        blend.setSrcAlpha(GL11.GL_ONE);
        assertFalse(BloomSubmissionState.masksWithZeroAlpha(true, blend));
    }

    @Test
    void foreignDrawAndUnknownTerrainEachPreventSkipping() {
        var view = new BloomSubmissionState();
        view.beginTerrain(true, 11);
        view.finishSource(12);
        assertFalse(view.empty());
        view.beginTerrain(false, 12);
        view.finishSource(12);
        assertFalse(view.empty());
    }

    @Test
    void transparentBlackMustPreserveBothColorAndAlpha() {
        var blend = new BlendState(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
        assertFalse(BloomSubmissionState.transparentBlackIsIdentity(true, blend));
        blend.setDstAlpha(GL11.GL_ONE);
        assertTrue(BloomSubmissionState.transparentBlackIsIdentity(true, blend));
        assertFalse(BloomSubmissionState.transparentBlackIsIdentity(false, blend));
        blend.setEquationAlpha(GL14.GL_FUNC_SUBTRACT);
        assertFalse(BloomSubmissionState.transparentBlackIsIdentity(true, blend));
    }
}

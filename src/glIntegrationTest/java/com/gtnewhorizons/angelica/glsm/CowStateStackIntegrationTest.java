package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.hooks.GLSMConfig;
import com.gtnewhorizons.angelica.glsm.stacks.IntegerStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.TextureUnitBooleanStateStack;
import com.gtnewhorizons.angelica.glsm.states.Color4;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class CowStateStackIntegrationTest extends GLStateManagerIntegrationFixture {
    @Test
    void currentColorScopeRestoresResetAndInvalidatesOnlyChangedDrawInputs() {
        final GLContextState glCtx = GLStateManager.ctx();
        final boolean previousBypass = GLStateManager.BYPASS_CACHE;
        final boolean previousHudOverride = GLSMConfig.hudCacheOverride;
        final var previousInvalidator = glCtx.modelDrawInputsInvalidator;
        final int[] invalidations = {0};
        GLStateManager.BYPASS_CACHE = false;
        GLSMConfig.hudCacheOverride = false;
        final int entryDepth = GLStateManager.pushState(StateSet.forMask(GL11.GL_CURRENT_BIT));
        try {
            GLStateManager.changeColor(0.5F, 0.25F, 0.75F, 0.0F);
            assertEquals(0.0F, glCtx.color.getAlpha());
            glCtx.modelDrawInputsInvalidator = () -> invalidations[0]++;
            GLStateManager.clearCurrentColor();
            assertEquals(1, invalidations[0]);
            invalidations[0] = 0;
            final Color4 white = new Color4(1.0F, 1.0F, 1.0F, 1.0F);
            assertTrue(glCtx.color.sameAs(white));
            final int colorDepth = GLStateManager.pushState(StateSet.forMask(GL11.GL_CURRENT_BIT));

            assertTrue(GLStateManager.changeColor(-0.16F, -0.16F, -0.13F, 2.0F));
            assertEquals(0.0F, glCtx.color.getRed());
            assertEquals(0.0F, glCtx.color.getGreen());
            assertEquals(0.0F, glCtx.color.getBlue());
            assertEquals(1.0F, glCtx.color.getAlpha());
            glCtx.modelDrawInputsInvalidator = () -> invalidations[0]++;
            assertFalse(GLStateManager.changeColor(0.0F, 0.0F, 0.0F, 1.0F));
            assertEquals(0, invalidations[0]);

            GLStateManager.popStateTo(colorDepth);
            assertTrue(glCtx.color.sameAs(white));

            invalidations[0] = 0;
            glCtx.modelDrawInputsInvalidator = () -> invalidations[0]++;
            assertTrue(GLStateManager.changeColor(1.0F, 1.0F, 1.0F, 1.0F));
            assertFalse(GLStateManager.changeColor(1.0F, 1.0F, 1.0F, 1.0F));
            GLStateManager.clearCurrentColor();
            assertEquals(0, invalidations[0]);
            assertTrue(GLStateManager.changeColor(0.25F, 0.5F, 0.75F, 1.0F));
            assertEquals(1, invalidations[0]);
        } finally {
            GLStateManager.popStateTo(entryDepth);
            glCtx.modelDrawInputsInvalidator = previousInvalidator;
            GLStateManager.BYPASS_CACHE = previousBypass;
            GLSMConfig.hudCacheOverride = previousHudOverride;
        }
    }

    @Test
    void directPushPopRestoresNestedValues() {
        IntegerStateStack stack = new IntegerStateStack(7, -1);
        stack.push();
        stack.setValue(11);
        stack.push();
        stack.setValue(13);

        stack.pop();
        assertEquals(11, stack.getValue());
        stack.pop();
        assertEquals(7, stack.getValue());
        assertTrue(stack.isEmpty());
    }

    @Test
    void nestedMemberScopesRestoreValuesAtEachDepth() {
        int entryDepth = GLStateManager.getAttribDepth();
        GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_LESS);
        try {
            GLSMAttribStack.glPushAttrib(GL11.GL_DEPTH_BUFFER_BIT);
            GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_ALWAYS);
            GLSMAttribStack.glPushAttrib(GL11.GL_DEPTH_BUFFER_BIT);
            GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_NEVER);

            GLSMAttribStack.glPopAttrib();
            assertEquals(GL11.GL_ALWAYS, GLStateManager.getDepthState().getFunc());
            assertEquals(GL11.GL_ALWAYS, GL11.glGetInteger(GL11.GL_DEPTH_FUNC));
            GLSMAttribStack.glPopAttrib();
            assertEquals(GL11.GL_LESS, GLStateManager.getDepthState().getFunc());
            assertEquals(GL11.GL_LESS, GL11.glGetInteger(GL11.GL_DEPTH_FUNC));
        } finally {
            while (GLStateManager.getAttribDepth() > entryDepth) {
                GLSMAttribStack.glPopAttrib();
            }
            GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_LESS);
        }
    }

    @Test
    void nonMemberChangeSurvivesNestedAttribPop() {
        int entryDepth = GLStateManager.getAttribDepth();
        GLSMEnable.glDisable(GL11.GL_CULL_FACE);
        try {
            GLSMAttribStack.glPushAttrib(GL11.GL_ENABLE_BIT);
            GLSMEnable.glEnable(GL11.GL_CULL_FACE);
            GLSMAttribStack.glPushAttrib(GL11.GL_DEPTH_BUFFER_BIT);
            GLSMEnable.glDisable(GL11.GL_CULL_FACE);

            GLSMAttribStack.glPopAttrib();
            assertFalse(GLStateManager.getCullState().isEnabled());

            GLSMAttribStack.glPopAttrib();
            assertFalse(GLStateManager.getCullState().isEnabled());
        } finally {
            while (GLStateManager.getAttribDepth() > entryDepth) {
                GLSMAttribStack.glPopAttrib();
            }
            GLSMEnable.glDisable(GL11.GL_CULL_FACE);
        }
    }

    @Test
    void textureUnitRestoreKeepsOriginalUnitActive() {
        assumeTrue(GLStateManager.MAX_TEXTURE_UNITS > 1);
        int entryDepth = GLStateManager.getAttribDepth();
        TextureUnitBooleanStateStack unit1 = GLStateManager.getTextures().getTextureUnitStates(1);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
        GLStateManager.disableTexture();
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        try {
            unit1.push();
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
            GLStateManager.enableTexture();
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            unit1.pop();
            assertFalse(unit1.isEnabled());
            assertEquals(0, GLStateManager.getActiveTextureUnit());
            assertEquals(GL13.GL_TEXTURE0, GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE));

            GLSMAttribStack.glPushAttrib(GL11.GL_ENABLE_BIT | GL11.GL_TEXTURE_BIT);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
            GLStateManager.enableTexture();
            GLSMAttribStack.glPopAttrib();
            assertFalse(unit1.isEnabled());
            assertEquals(0, GLStateManager.getActiveTextureUnit());
        } finally {
            while (GLStateManager.getAttribDepth() > entryDepth) {
                GLSMAttribStack.glPopAttrib();
            }
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
            GLStateManager.disableTexture();
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        }
    }
}

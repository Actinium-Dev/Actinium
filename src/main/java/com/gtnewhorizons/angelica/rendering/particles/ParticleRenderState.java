package com.gtnewhorizons.angelica.rendering.particles;

import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.states.AlphaState;
import com.gtnewhorizons.angelica.glsm.states.BlendState;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

/** State needed when a custom renderer changes material before submitting the shared buffer. */
public final class ParticleRenderState {

    private final BlendState scratch = new BlendState();
    private final AlphaState alpha = new AlphaState();
    private boolean alphaTest;
    private boolean textureEnabled;
    private boolean lightmapEnabled;
    private int lightmap;
    private boolean depthTest;
    private int depthFunc = GL11.GL_LESS;

    public int texture;
    public boolean blend;
    public int blendSrc;
    public int blendDst;
    public int blendSrcAlpha;
    public int blendDstAlpha;
    public boolean depthMask;

    public void sample() {
        texture = GLSMTextures.getBoundTextureForServerState(0);
        lightmap = GLSMTextures.getBoundTextureForServerState(1);
        textureEnabled = GLSMTextures.getTextures().getTextureUnitStates(0).isEnabled();
        lightmapEnabled = GLSMTextures.getTextures().getTextureUnitStates(1).isEnabled();
        alphaTest = GLSMDepthStencilAlpha.isEffectiveAlphaTestEnabled();
        GLSMDepthStencilAlpha.getEffectiveAlphaState(alpha);
        depthTest = GLSMDepthStencilAlpha.getDepthTest().isEnabled();
        depthFunc = GLSMDepthStencilAlpha.getDepthState().getFunc();
        blend = GLSMBlend.isEffectiveBlendEnabled();
        GLSMBlend.getEffectiveBlendState(scratch);
        blendSrc = scratch.getSrcRgb();
        blendDst = scratch.getDstRgb();
        blendSrcAlpha = scratch.getSrcAlpha();
        blendDstAlpha = scratch.getDstAlpha();
        depthMask = GLSMDepthStencilAlpha.isEffectiveDepthMaskEnabled();
    }

    public void set(ParticleRenderState other) {
        texture = other.texture;
        lightmap = other.lightmap;
        textureEnabled = other.textureEnabled;
        lightmapEnabled = other.lightmapEnabled;
        alphaTest = other.alphaTest;
        alpha.set(other.alpha);
        depthTest = other.depthTest;
        depthFunc = other.depthFunc;
        blend = other.blend;
        blendSrc = other.blendSrc;
        blendDst = other.blendDst;
        blendSrcAlpha = other.blendSrcAlpha;
        blendDstAlpha = other.blendDstAlpha;
        depthMask = other.depthMask;
    }

    public boolean matches(ParticleRenderState other) {
        return texture == other.texture && lightmap == other.lightmap
            && textureEnabled == other.textureEnabled && lightmapEnabled == other.lightmapEnabled
            && alphaTest == other.alphaTest && (!alphaTest || alpha.sameAs(other.alpha))
            && depthTest == other.depthTest && depthFunc == other.depthFunc && depthMask == other.depthMask
            && blend == other.blend
            && (!blend || (blendSrc == other.blendSrc && blendDst == other.blendDst
                && blendSrcAlpha == other.blendSrcAlpha && blendDstAlpha == other.blendDstAlpha));
    }

    public void apply() {
        if (GLSMTextures.getBoundTextureForServerState(1) != lightmap) {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, lightmap);
        }
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        GLStateManager.setTexture2DEnabled(0, textureEnabled);
        GLStateManager.setTexture2DEnabled(1, lightmapEnabled);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        if (alphaTest) {
            GLSMDepthStencilAlpha.enableAlphaTest();
            GLSMDepthStencilAlpha.glAlphaFunc(alpha.getFunction(), alpha.getReference());
        } else {
            GLSMDepthStencilAlpha.disableAlphaTest();
        }
        if (depthTest) GLSMDepthStencilAlpha.enableDepthTest();
        else GLSMDepthStencilAlpha.disableDepthTest();
        GLSMDepthStencilAlpha.glDepthFunc(depthFunc);
        if (blend) {
            GLSMEnable.glEnable(GL11.GL_BLEND);
            GLSMBlend.glBlendFuncSeparate(blendSrc, blendDst, blendSrcAlpha, blendDstAlpha);
        } else {
            GLSMEnable.glDisable(GL11.GL_BLEND);
        }
        GLSMDepthStencilAlpha.glDepthMask(depthMask);
    }
}

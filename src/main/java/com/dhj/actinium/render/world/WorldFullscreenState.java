package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.world.RenderSize;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;

import static com.mitchej123.lwjgl.LWJGLServiceProvider.LWJGL;

/**
 * Configures a fullscreen pass inside a WorldFramebufferState scope. The outer scope owns
 * framebuffer, program, texture and vertex bindings. This scope restores the additional state.
 */
final class WorldFullscreenState implements AutoCloseable {
    private final boolean discard = GLSMEnable.glIsEnabled(GL30.GL_RASTERIZER_DISCARD);
    private final boolean layerBlending = GLSMBlend.isLayerBlending();
    private final int textureUnits;
    private int[] samplers;

    WorldFullscreenState(int vao, RenderSize size, int textureUnits) {
        this.textureUnits = textureUnits;
        try {
            if (discard) GLSMEnable.glDisable(GL30.GL_RASTERIZER_DISCARD);
            GLSMRasterizer.glViewport(0, 0, size.width(), size.height());
            GLSMRasterizer.disableScissorTest();
            GLSMRasterizer.disableCull();
            GLSMRasterizer.glPolygonMode(GL11.GL_FRONT_AND_BACK, GL11.GL_FILL);
            GLSMEnable.glDisable(GL11.GL_STENCIL_TEST);
            GLSMEnable.glDisable(GL11.GL_COLOR_LOGIC_OP);
            GLSMDepthStencilAlpha.disableAlphaTest();
            GLSMDepthStencilAlpha.disableDepthTest();
            GLSMDepthStencilAlpha.glDepthMask(false);
            GLSMBlend.setLayerBlending(false);
            GLSMBlend.disableBlend();
            GLSMBlend.glColorMask(true, true, true, true);
            if (GLSMRasterizer.anyClipPlaneEnabled()) {
                for (int i = 0; i < GLStateManager.MAX_CLIP_PLANES; i++) {
                    GLSMEnable.glDisable(GL11.GL_CLIP_PLANE0 + i);
                }
            }
            GLSMVertexInput.glBindVertexArray(vao);
            if (RenderSystem.supportsSamplerObjects() || LWJGL.isOpenGLVersionSupported(3, 3)) unbindSamplers();
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    private void unbindSamplers() {
        int active = GLSMTextures.getActiveTextureUnit();
        try {
            for (int unit = 0; unit < textureUnits; unit++) {
                // ARB_sampler_objects exposes the binding of the active unit through glGetIntegerv.
                GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + unit);
                int sampler = GLSMQueries.glGetInteger(GL33.GL_SAMPLER_BINDING);
                if (sampler != 0) {
                    if (samplers == null) samplers = new int[textureUnits];
                    samplers[unit] = sampler;
                    GLSMTextures.glBindSampler(unit, 0);
                }
            }
        } finally {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + active);
        }
    }

    void bindTexture(int unit, int texture) {
        if (unit < 0 || unit >= textureUnits) throw new IllegalArgumentException("Unreserved texture unit " + unit);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + unit);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
    }

    @Override
    public void close() {
        if (samplers != null) {
            for (int unit = 0; unit < textureUnits; unit++) {
                if (samplers[unit] != 0) GLSMTextures.glBindSampler(unit, samplers[unit]);
            }
        }
        GLSMBlend.setLayerBlending(layerBlending);
        if (discard) GLSMEnable.glEnable(GL30.GL_RASTERIZER_DISCARD);
    }
}

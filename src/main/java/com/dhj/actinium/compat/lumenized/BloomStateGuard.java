package com.dhj.actinium.compat.lumenized;

import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.stacks.BlendStateStack;
import com.gtnewhorizons.angelica.glsm.states.Color4;
import net.minecraft.client.shader.Framebuffer;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;

import java.util.ArrayList;

/** Unreal enables units above the lightmap. Leaking those units darkens the hand and held items. */
public final class BloomStateGuard {

    private static final Logger LOGGER = LogManager.getLogger("ActiniumBloomStateGuard");

    private static final ArrayList<Saved> VIEWS = new ArrayList<>(2);
    private static int depth;
    private static boolean divergenceLogged;

    private BloomStateGuard() {
    }

    /** A nested invocation needs its own target so a resize or clear cannot destroy the outer image. */
    public static boolean push() {
        if (VIEWS.size() == depth) VIEWS.add(new Saved());
        final Saved saved = VIEWS.get(depth);
        saved.drawFramebuffer = GLSMQueries.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        saved.readFramebuffer = GLSMQueries.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        saved.program = GLSMPrograms.getActiveProgram();
        saved.activeUnit = GLStateManager.getActiveTextureUnit();
        var viewport = GLSMRasterizer.getViewportState();
        saved.x = viewport.x;
        saved.y = viewport.y;
        saved.width = viewport.width;
        saved.height = viewport.height;
        saved.clear.set(GLSMBlend.getClearColor());
        for (int unit = 0; unit < GLStateManager.MAX_TEXTURE_UNITS; unit++) {
            saved.bindings[unit] = GLStateManager.getBoundTextureForServerState(unit);
            saved.textures[unit] = textureEnabled(unit);
        }
        final BlendStateStack blend = GLStateManager.getBlendState();
        saved.blend = blend.isEnabled();
        saved.blendSrcRgb = blend.getSrcRgb();
        saved.blendDstRgb = blend.getDstRgb();
        saved.blendSrcAlpha = blend.getSrcAlpha();
        saved.blendDstAlpha = blend.getDstAlpha();
        saved.depthTest = GLStateManager.getDepthTest().isEnabled();
        saved.depthMask = GLStateManager.getDepthState().isMaskEnabled();
        saved.cull = GLStateManager.getCullState().isEnabled();
        saved.pass.reset();
        depth++;
        return depth > 1;
    }

    /** Restores a pass that did not allocate a private framebuffer. */
    public static void pop() {
        pop(null);
    }

    /** Releases a nested view's temporary image before restoring the enclosing bindings. */
    public static void pop(Framebuffer temporary) {
        if (depth == 0) {
            LOGGER.error("Bloom GL state pop without a matching push; skipping restore");
            return;
        }
        final Saved saved = VIEWS.get(--depth);
        try {
            try {
                logDivergenceOnce(saved);
            } finally {
                saved.pass.finish(depth == 0 ? null : VIEWS.get(depth - 1).pass);
            }
        } finally {
            try {
                if (temporary != null) temporary.deleteFramebuffer();
            } finally {
                restore(saved);
            }
        }
    }

    private static void restore(Saved saved) {
        GLSMPrograms.glUseProgram(saved.program);
        if (saved.drawFramebuffer == saved.readFramebuffer) {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, saved.drawFramebuffer);
        } else {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, saved.drawFramebuffer);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, saved.readFramebuffer);
        }
        var viewport = GLSMRasterizer.getViewportState();
        if (viewport.x != saved.x || viewport.y != saved.y || viewport.width != saved.width || viewport.height != saved.height) {
            GLSMRasterizer.glViewport(saved.x, saved.y, saved.width, saved.height);
        }
        GLSMBlend.glClearColor(saved.clear.getRed(), saved.clear.getGreen(), saved.clear.getBlue(), saved.clear.getAlpha());
        for (int unit = GLStateManager.MAX_TEXTURE_UNITS - 1; unit >= 0; unit--) {
            restoreUnit(unit, saved.bindings[unit], saved.textures[unit]);
        }
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + saved.activeUnit);
        if (saved.blend) {
            GLStateManager.enableBlend();
        } else {
            GLStateManager.disableBlend();
        }
        GLStateManager.tryBlendFuncSeparate(saved.blendSrcRgb, saved.blendDstRgb, saved.blendSrcAlpha, saved.blendDstAlpha);
        if (saved.depthTest) {
            GLStateManager.enableDepthTest();
        } else {
            GLStateManager.disableDepthTest();
        }
        GLSMDepthStencilAlpha.glDepthMask(saved.depthMask);
        if (saved.cull) {
            GLStateManager.enableCull();
        } else {
            GLStateManager.disableCull();
        }
    }

    private static boolean textureEnabled(int unit) {
        if (!GLStateManager.shouldBypassCache()) return GLStateManager.ctx().textures.getTextureUnitStates(unit).isEnabled();
        final int previous = GLStateManager.getActiveTextureUnit();
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + unit);
        final boolean enabled = GLSMEnable.glIsEnabled(GL11.GL_TEXTURE_2D);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + previous);
        return enabled;
    }

    private static void restoreUnit(int unit, int binding, boolean enabled) {
        if (!GLStateManager.shouldBypassCache() && textureEnabled(unit) == enabled
                && GLStateManager.getBoundTextureForServerState(unit) == binding) return;
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + unit);
        GLStateManager.bindTexture(binding);
        if (enabled) {
            GLStateManager.enableTexture();
        } else {
            GLStateManager.disableTexture();
        }
    }

    /** Logs the state fields the bloom pass actually disturbed, on the first restore only. */
    private static void logDivergenceOnce(Saved saved) {
        if (divergenceLogged) {
            return;
        }
        divergenceLogged = true;
        final StringBuilder report = new StringBuilder("Bloom pass GL state divergence on first frame:");
        appendDiff(report, "drawFramebuffer", saved.drawFramebuffer, GLSMQueries.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
        appendDiff(report, "readFramebuffer", saved.readFramebuffer, GLSMQueries.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING));
        appendDiff(report, "activeTextureUnit", saved.activeUnit, GLStateManager.getActiveTextureUnit());
        for (int unit = 0; unit < GLStateManager.MAX_TEXTURE_UNITS; unit++) {
            appendDiff(report, "textureBinding[" + unit + "]", saved.bindings[unit], GLStateManager.getBoundTextureForServerState(unit));
            appendDiff(report, "texture2D[" + unit + "]", saved.textures[unit], textureEnabled(unit));
        }
        final BlendStateStack blend = GLStateManager.getBlendState();
        appendDiff(report, "blend", saved.blend, blend.isEnabled());
        appendDiff(report, "depthTest", saved.depthTest, GLStateManager.getDepthTest().isEnabled());
        appendDiff(report, "depthMask", saved.depthMask, GLStateManager.getDepthState().isMaskEnabled());
        appendDiff(report, "cull", saved.cull, GLStateManager.getCullState().isEnabled());
        LOGGER.info(report.toString());
    }

    private static void appendDiff(StringBuilder report, String name, Object saved, Object current) {
        if (!saved.equals(current)) {
            report.append(' ').append(name).append('=').append(saved).append("->").append(current).append(';');
        }
    }

    /** Returns the state belonging to the current renderBloomBlockLayer invocation. */
    public static BloomPass current() {
        return VIEWS.get(depth - 1).pass;
    }

    private static final class Saved {
        final BloomPass pass = new BloomPass();
        final Color4 clear = new Color4();
        int x, y, width, height;
        int drawFramebuffer;
        int readFramebuffer;
        int program;
        int activeUnit;
        final int[] bindings = new int[GLStateManager.MAX_TEXTURE_UNITS];
        final boolean[] textures = new boolean[GLStateManager.MAX_TEXTURE_UNITS];
        boolean blend;
        int blendSrcRgb;
        int blendDstRgb;
        int blendSrcAlpha;
        int blendDstAlpha;
        boolean depthTest;
        boolean depthMask;
        boolean cull;
    }
}

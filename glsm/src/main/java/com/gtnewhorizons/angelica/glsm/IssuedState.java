package com.gtnewhorizons.angelica.glsm;

import org.lwjgl.opengl.GL14;

public final class IssuedState {
    public static final int SRC_RGB = 0;
    public static final int DST_RGB = 1;
    public static final int SRC_ALPHA = 2;
    public static final int DST_ALPHA = 3;

    public static final int MASK_RED = GLSMBlend.MASK_RED;
    public static final int MASK_GREEN = GLSMBlend.MASK_GREEN;
    public static final int MASK_BLUE = GLSMBlend.MASK_BLUE;
    public static final int MASK_ALPHA = GLSMBlend.MASK_ALPHA;

    private IssuedState() {}

    public static boolean blendEnabled(GLContextState c, int buf) {
        return GLSMEnable.isBufferBlendEnabled(c, buf);
    }

    public static int blendFactor(GLContextState c, int buf, int field) {
        final int src = GLSMBlend.getBufferBlendFactor(c, buf, GL14.GL_BLEND_SRC_RGB);
        final int dst = GLSMBlend.getBufferBlendFactor(c, buf, GL14.GL_BLEND_DST_RGB);
        if (field == SRC_RGB) return src;
        if (field == DST_RGB) return dst;
        final boolean coverage = GLSMBlend.accumulatingCoverage();
        final boolean preserve = coverage && GLSMBlend.preservesCoverage(src, dst);
        return field == SRC_ALPHA
            ? GLStateManager.emittedBlendSrcAlpha(coverage, preserve, GLSMBlend.getBufferBlendFactor(c, buf, GL14.GL_BLEND_SRC_ALPHA))
            : GLStateManager.emittedBlendDstAlpha(coverage, preserve, GLSMBlend.getBufferBlendFactor(c, buf, GL14.GL_BLEND_DST_ALPHA));
    }

    public static int blendEquation(GLContextState c, int buf, boolean alpha) {
        return GLSMBlend.bufferBlendEquation(c, buf, alpha);
    }

    public static int colorMask(GLContextState c, int buf) {
        return GLSMBlend.bufferColorMask(c, buf);
    }

    public static float viewport(GLContextState c, int i, int field) {
        return GLSMRasterizer.viewportValue(c, i, field);
    }

    public static int scissor(GLContextState c, int i, int field) {
        return GLSMRasterizer.scissorValue(c, i, field);
    }

    public static boolean scissorEnabled(GLContextState c, int i) {
        return GLSMEnable.isScissorEnabled(c, i);
    }

    public static double depthRange(GLContextState c, int i, boolean far) {
        return GLSMDepthStencilAlpha.depthRangeValue(c, i, far);
    }

    public static int provokingVertex(GLContextState c) {
        return GLSMDraws.issuedProvokingVertex(c);
    }

    public static int boundBuffer(GLContextState c, int target) {
        return GLSMBuffers.bufferForTarget(c, target);
    }

    public static int arrayFirst(GLContextState c) {
        return c.convertedDraws.arrayFirst;
    }

    public static int arrayCount(GLContextState c) {
        return c.convertedDraws.arrayCount;
    }
}

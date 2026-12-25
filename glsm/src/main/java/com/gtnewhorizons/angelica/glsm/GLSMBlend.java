package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.DisplayListManager.RecordMode;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureChanges;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureEvidence;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderCaptures;
import java.util.List;
import com.gtnewhorizons.angelica.glsm.hooks.DeferredBlendHandler;
import com.gtnewhorizons.angelica.glsm.hooks.DeferredDepthColorHandler;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMConfig;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.stacks.BlendStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.BooleanStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.Color4Stack;
import com.gtnewhorizons.angelica.glsm.stacks.ColorMaskStack;
import com.gtnewhorizons.angelica.glsm.stacks.IntegerStateStack;
import com.gtnewhorizons.angelica.glsm.states.BlendState;
import com.gtnewhorizons.angelica.glsm.states.ColorMask;
import net.minecraft.client.renderer.GlStateManager;
import org.lwjgl.opengl.GL11;

import static com.gtnewhorizons.angelica.glsm.GLStateManager.BYPASS_CACHE;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.beforeUncapturedStateChange;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.ctx;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.isCachingEnabled;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.issueBlendFunc;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.mod;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.postBlendFuncChange;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.postVanillaBlendChange;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.postVanillaBlendChangeIfMoved;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.rejectExitCapture;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.snapshotVanillaBlendFunc;
import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

public final class GLSMBlend {

    private GLSMBlend() {}

    private static int[] captureBlend() {
        if (!RenderCaptures.wants(CaptureEvidence.STATE_CHANGES)) return null;
        var blend = ctx().blendState;
        return new int[] { blend.getSrcRgb(), blend.getDstRgb(), blend.getSrcAlpha(), blend.getDstAlpha() };
    }

    private static int[] captureEquation() {
        if (!RenderCaptures.wants(CaptureEvidence.STATE_CHANGES)) return null;
        var blend = ctx().blendState;
        return new int[] { blend.getEquationRgb(), blend.getEquationAlpha() };
    }

    public static void glBlendColor(float red, float green, float blue, float alpha) {
        rejectExitCapture();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordBlendColor(red, green, blue, alpha);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        final boolean caching = isCachingEnabled();
        final boolean bypass = BYPASS_CACHE || !caching;
        if (bypass || red != ctx().blendState.getBlendColorR() || green != ctx().blendState.getBlendColorG() || blue != ctx().blendState.getBlendColorB() || alpha != ctx().blendState.getBlendColorA()) {
            beforeUncapturedStateChange();
            if (caching) {
                mod(ctx().blendState);
                ctx().blendState.setBlendColorR(red);
                ctx().blendState.setBlendColorG(green);
                ctx().blendState.setBlendColorB(blue);
                ctx().blendState.setBlendColorA(alpha);
            }
            RENDER_BACKEND.blendColor(red, green, blue, alpha);
        }
    }

    public static void glBlendFunc(int srcFactor, int dstFactor) {
        ctx().exitCapture.writeBlend();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordBlendFunc(srcFactor, dstFactor, srcFactor, dstFactor);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        final boolean snapshotted = snapshotVanillaBlendFunc();
        final DeferredBlendHandler bh = GLSMHooks.blendHandler;
        if (bh != null && bh.isBlendLocked()) {
            ctx().blendState.beforeModify();
            bh.deferBlendFunc(srcFactor, dstFactor, srcFactor, dstFactor);
            postVanillaBlendChangeIfMoved(snapshotted);
            return;
        }
        final boolean caching = isCachingEnabled();
        final boolean bypass = BYPASS_CACHE || !caching;
        if (bypass
                || ctx().blendState.isFuncUnknown()
                || ctx().blendState.getSrcRgb() != srcFactor
                || ctx().blendState.getDstRgb() != dstFactor
                || ctx().blendState.getSrcAlpha() != srcFactor
                || ctx().blendState.getDstAlpha() != dstFactor) {
            int[] previous = captureBlend();
            if (ctx().blendState.isFuncUnknown() || ctx().blendState.getSrcRgb() != srcFactor
                || ctx().blendState.getDstRgb() != dstFactor || ctx().blendState.getSrcAlpha() != srcFactor
                || ctx().blendState.getDstAlpha() != dstFactor) ctx().invalidateModelDrawInputs();
            if (caching) {
                final BlendStateStack blend = mod(ctx().blendState);
                blend.setAll(srcFactor, dstFactor, srcFactor, dstFactor);
                blend.clearFuncUnknownState();
            }
            issueBlendFunc(srcFactor, dstFactor, srcFactor, dstFactor);
            if (previous != null) CaptureChanges.values("blend_func", previous, new int[] { srcFactor, dstFactor, srcFactor, dstFactor });
            postBlendFuncChange(srcFactor, dstFactor, srcFactor, dstFactor);
        }
        postVanillaBlendChangeIfMoved(snapshotted);
    }

    public static void glBlendEquationSeparate(int modeRGB, int modeAlpha) {
        rejectExitCapture();
        if (DisplayListManager.isRecording()) {
            throw new UnsupportedOperationException("glBlendEquationSeparate in display lists not yet implemented - if you see this, please report!");
        }
        final boolean caching = isCachingEnabled();
        final boolean bypass = BYPASS_CACHE || !caching;
        if (bypass || ctx().blendState.getEquationRgb() != modeRGB || ctx().blendState.getEquationAlpha() != modeAlpha) {
            int[] previous = captureEquation();
            beforeUncapturedStateChange();
            if (caching) {
                mod(ctx().blendState);
                ctx().blendState.setEquationRgb(modeRGB);
                ctx().blendState.setEquationAlpha(modeAlpha);
            }
            RENDER_BACKEND.blendEquationSeparate(modeRGB, modeAlpha);
            if (previous != null) CaptureChanges.values("blend_equation", previous, new int[] { modeRGB, modeAlpha });
        }
    }

    public static void glBlendFuncSeparate(int srcRGB, int dstRGB, int srcAlpha, int dstAlpha) {
        tryBlendFuncSeparate(srcRGB, dstRGB, srcAlpha, dstAlpha);
    }

    public static void glColorMask(boolean red, boolean green, boolean blue, boolean alpha) {
        ctx().exitCapture.writeDepthColor(ExitStateCapture.COLOR_MASK);
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordColorMask(red, green, blue, alpha);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        final DeferredDepthColorHandler dch = GLSMHooks.depthColorHandler;
        if (dch != null && dch.isDepthColorLocked()) {
            ctx().colorMask.beforeModify();
            dch.deferColorMask(red, green, blue, alpha);
            return;
        }
        final boolean caching = isCachingEnabled();
        final boolean bypass = BYPASS_CACHE || !caching;
        if (bypass || red != ctx().colorMask.red || green != ctx().colorMask.green || blue != ctx().colorMask.blue || alpha != ctx().colorMask.alpha) {
            var mask = ctx().colorMask;
            List<Boolean> previous = RenderCaptures.wants(CaptureEvidence.STATE_CHANGES)
                ? List.of(mask.red, mask.green, mask.blue, mask.alpha) : null;
            if (red != ctx().colorMask.red || green != ctx().colorMask.green || blue != ctx().colorMask.blue || alpha != ctx().colorMask.alpha) ctx().invalidateModelDrawInputs();
            if (caching) mod(ctx().colorMask).setAll(red, green, blue, alpha);
            issueColorMask(red, green, blue, alpha);
            if (previous != null) CaptureChanges.values("color_mask", previous, List.of(red, green, blue, alpha));
        }
    }

    public static void glClearColor(float red, float green, float blue, float alpha) {
        rejectExitCapture();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordClearColor(red, green, blue, alpha);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        final boolean caching = isCachingEnabled();
        if (BYPASS_CACHE || !caching || red != ctx().clearColor.getRed() || green != ctx().clearColor.getGreen() || blue != ctx().clearColor.getBlue() || alpha != ctx().clearColor.getAlpha()) {
            if (caching) {
                mod(ctx().clearColor);
                ctx().clearColor.setRed(red);
                ctx().clearColor.setGreen(green);
                ctx().clearColor.setBlue(blue);
                ctx().clearColor.setAlpha(alpha);
            }
            RENDER_BACKEND.clearColor(red, green, blue, alpha);
        }
    }

    public static void glLogicOp(int opcode) {
        rejectExitCapture();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordLogicOp(opcode);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        if (!isCachingEnabled() || ctx().logicOpMode.getValue() != opcode) beforeUncapturedStateChange();
        if (isCachingEnabled()) mod(ctx().logicOpMode).setValue(opcode);
        RENDER_BACKEND.logicOp(opcode);
    }

    public static void glBlendFunc(GlStateManager.SourceFactor srcFactor,
                                   GlStateManager.DestFactor dstFactor) {
        glBlendFunc(srcFactor.factor, dstFactor.factor);
    }

    public static void glLogicOp(GlStateManager.LogicOp logicOperation) {
        glLogicOp(logicOperation.opcode);
    }

    public static void enableBlend() {
            final RecordMode mode = DisplayListManager.getRecordMode();
            if (mode != RecordMode.NONE) {
                DisplayListManager.recordEnable(GL11.GL_BLEND);
                if (mode == RecordMode.COMPILE) {
                    return;
                }
            }
            final boolean wasEnabled = ctx().blendMode.isEffectivelyEnabled();
            final DeferredBlendHandler bh = GLSMHooks.blendHandler;
            if (bh != null && bh.isBlendLocked()) {
                ctx().exitCapture.capability(GL11.GL_BLEND, -1);
                ctx().blendMode.beforeModify();
                bh.deferBlendModeToggle(true);
            } else {
                ctx().blendMode.enable();
            }
            if (GLSMConfig.hudCacheOverride) {
                GLSMConfig.hudCacheBlendEnabled = true;
            }
            if (!wasEnabled && ctx().blendMode.isEffectivelyEnabled()) {
                postVanillaBlendChange();
            }
        }

    public static void disableBlend() {
            final RecordMode mode = DisplayListManager.getRecordMode();
            if (mode != RecordMode.NONE) {
                DisplayListManager.recordDisable(GL11.GL_BLEND);
                if (mode == RecordMode.COMPILE) {
                    return;
                }
            }
            final boolean wasEnabled = ctx().blendMode.isEffectivelyEnabled();
            final DeferredBlendHandler bh = GLSMHooks.blendHandler;
            if (bh != null && bh.isBlendLocked()) {
                ctx().exitCapture.capability(GL11.GL_BLEND, -1);
                ctx().blendMode.beforeModify();
                bh.deferBlendModeToggle(false);
            } else {
                ctx().blendMode.disable();
            }
            if (GLSMConfig.hudCacheOverride) {
                GLSMConfig.hudCacheBlendEnabled = false;
            }
            if (wasEnabled && !ctx().blendMode.isEffectivelyEnabled()) {
                postVanillaBlendChange();
            }
        }

    public static boolean isEffectiveBlendEnabled() {
            return ctx().blendMode.isEffectivelyEnabled();
        }

    public static BlendState getEffectiveBlendState(BlendState out) {
            return ctx().blendState.readEffective(out);
        }

    public static ColorMask getEffectiveColorMask(ColorMask out) {
        return ctx().colorMask.readEffective(out);
    }

    public static void glBlendFuncSeparatei(int buf, int srcRGB, int dstRGB, int srcAlpha, int dstAlpha) {
        rejectExitCapture();
        ctx().invalidateModelDrawInputs();
        RENDER_BACKEND.blendFuncSeparatei(buf, srcRGB, dstRGB, srcAlpha, dstAlpha);
        ctx().blendState.setFuncUnknownState();
    }

    public static void setHudCacheOverride(boolean enabled) {
        if (GLSMConfig.hudCacheOverride == enabled) return;
        ctx().invalidateModelDrawInputs();
        GLSMConfig.hudCacheOverride = enabled;
        reissueBlendFunc();
    }

    /** Controls alpha coverage accumulation for the current context's translucency layer. */
    public static void setLayerBlending(boolean enabled) {
        final GLContextState glCtx = ctx();
        if (glCtx.layerBlending == enabled) return;
        GLStateManager.checkCompiling("setLayerBlending");
        beforeUncapturedStateChange();
        glCtx.layerBlending = enabled;
        reissueBlendFunc();
    }

    /** Returns whether the current context accumulates translucency layer coverage. */
    public static boolean isLayerBlending() {
        return ctx().layerBlending;
    }

    /** Keeps HUD coverage on one framebuffer while nested targets use their own alpha semantics. */
    public static void setCoverageFramebuffer(int framebuffer) {
        GLContextState context = ctx();
        if (context.coverageFramebuffer == framebuffer) return;
        if (framebuffer == 0) {
            try {
                beforeUncapturedStateChange();
            } finally {
                // A failed deferred HUD draw must not affect later world frames.
                changeCoverageFramebuffer(context, 0);
            }
        } else {
            beforeUncapturedStateChange();
            changeCoverageFramebuffer(context, framebuffer);
        }
    }

    private static void changeCoverageFramebuffer(GLContextState context, int framebuffer) {
        boolean previous = capturingUi(context);
        context.coverageFramebuffer = framebuffer;
        if (previous != capturingUi(context)) reissueCoverageState();
    }

    private static boolean capturingUi(GLContextState context) {
        return context.coverageFramebuffer != 0 && context.coverageFramebuffer == context.drawFramebuffer;
    }

    static boolean accumulatingCoverage() {
        GLContextState context = ctx();
        return context.layerBlending || capturingUi(context);
    }

    /** A multiplicative vignette has opaque source alpha even where it leaves the scene untouched. */
    static boolean preservesCoverage(int srcRgb, int dstRgb) {
        return dstRgb == GL11.GL_ONE || srcRgb == GL11.GL_ZERO
            && (dstRgb == GL11.GL_ONE_MINUS_SRC_COLOR || dstRgb == GL11.GL_SRC_COLOR) && capturingUi(ctx());
    }

    static void reissueCoverageState() {
        reissueBlendFunc();
        ColorMask mask = ctx().colorMask;
        if (mask.alpha != (mask.red || mask.green || mask.blue)) issueColorMask(mask);
    }

    static void issueColorMask(ColorMask mask) {
        issueColorMask(mask.red, mask.green, mask.blue, mask.alpha);
    }

    private static void issueColorMask(boolean red, boolean green, boolean blue, boolean alpha) {
        // HUD coverage follows visible writes. Alpha-only clears must not obscure the whole scene.
        RENDER_BACKEND.colorMask(red, green, blue, capturingUi(ctx()) ? red || green || blue : alpha);
    }

    private static void reissueBlendFunc() {
        final BlendStateStack blend = ctx().blendState;
        final DeferredBlendHandler bh = GLSMHooks.blendHandler;
        if (bh != null && bh.isOverrideHeld()) {
            blend.setFuncUnknownState();
            return;
        }
        issueBlendFunc(blend);
        blend.clearFuncUnknownState();
    }

    public static void glBlendEquation(int mode) {
        rejectExitCapture();
            if (DisplayListManager.isRecording()) {
                throw new UnsupportedOperationException("glBlendEquation in display lists not yet implemented - if you see this, please report!");
            }
            final boolean caching = isCachingEnabled();
            final boolean bypass = BYPASS_CACHE || !caching;
            if (bypass || ctx().blendState.getEquationRgb() != mode || ctx().blendState.getEquationAlpha() != mode) {
                int[] previous = captureEquation();
                // The batch records the blend factors per draw but not the equation, so changing it
                // has to drain what is already queued.
                beforeUncapturedStateChange();
                if (caching) {
                    mod(ctx().blendState);
                    ctx().blendState.setEquationRgb(mode);
                    ctx().blendState.setEquationAlpha(mode);
                }
                RENDER_BACKEND.blendEquation(mode);
                if (previous != null) CaptureChanges.values("blend_equation", previous, new int[] { mode, mode });
            }
        }

    public static void tryBlendFuncSeparate(int srcRgb, int dstRgb, int srcAlpha, int dstAlpha) {
            final GLContextState glCtx = ctx();
            glCtx.exitCapture.writeBlend();
            final RecordMode mode = DisplayListManager.getRecordMode();
            if (mode != RecordMode.NONE) {
                DisplayListManager.recordBlendFunc(srcRgb, dstRgb, srcAlpha, dstAlpha);
                if (mode == RecordMode.COMPILE) {
                    return;
                }
            }
            final boolean snapshotted = snapshotVanillaBlendFunc();
            final DeferredBlendHandler bh = GLSMHooks.blendHandler;
            if (bh != null && bh.isBlendLocked()) {
                ctx().blendState.beforeModify();
                bh.deferBlendFunc(srcRgb, dstRgb, srcAlpha, dstAlpha);
                postVanillaBlendChangeIfMoved(snapshotted);
                return;
            }
            final boolean caching = isCachingEnabled();
            final boolean bypass = BYPASS_CACHE || !caching;
            final BlendStateStack blend = glCtx.blendState;
            if (bypass || blend.isFuncUnknown() || blend.getSrcRgb() != srcRgb || blend.getDstRgb() != dstRgb
                || blend.getSrcAlpha() != srcAlpha || blend.getDstAlpha() != dstAlpha) {
                int[] previous = captureBlend();
                if (blend.isFuncUnknown() || blend.getSrcRgb() != srcRgb || blend.getDstRgb() != dstRgb
                    || blend.getSrcAlpha() != srcAlpha || blend.getDstAlpha() != dstAlpha) glCtx.invalidateModelDrawInputs();
                if (caching) {
                    mod(blend).setAll(srcRgb, dstRgb, srcAlpha, dstAlpha);
                    blend.clearFuncUnknownState();
                }
                issueBlendFunc(srcRgb, dstRgb, srcAlpha, dstAlpha);
                if (previous != null) CaptureChanges.values("blend_func", previous, new int[] { srcRgb, dstRgb, srcAlpha, dstAlpha });
                postBlendFuncChange(srcRgb, dstRgb, srcAlpha, dstAlpha);
            }
            postVanillaBlendChangeIfMoved(snapshotted);
        }

    public static void tryBlendFuncSeparate(GlStateManager.SourceFactor srcFactor,
                                                GlStateManager.DestFactor dstFactor,
                                                GlStateManager.SourceFactor srcFactorAlpha,
                                                GlStateManager.DestFactor dstFactorAlpha) {
            tryBlendFuncSeparate(srcFactor.factor, dstFactor.factor, srcFactorAlpha.factor, dstFactorAlpha.factor);
        }

    public static void defaultBlendFunc() {
            tryBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
        }

    public static BlendStateStack getBlendState() {
            return ctx().blendState;
        }

    public static BooleanStateStack getBlendMode() {
            return ctx().blendMode;
        }

    public static Color4Stack getClearColor() {
            return ctx().clearColor;
        }

    public static ColorMaskStack getColorMask() {
            return ctx().colorMask;
        }

    public static IntegerStateStack getLogicOpMode() {
            return ctx().logicOpMode;
        }

    public static BooleanStateStack getColorLogicOpState() {
            return ctx().colorLogicOpState;
        }

    public static BooleanStateStack getIndexLogicOpState() {
            return ctx().indexLogicOpState;
        }
}

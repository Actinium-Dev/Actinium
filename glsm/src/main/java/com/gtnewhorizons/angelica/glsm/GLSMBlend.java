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
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL33;

import static com.gtnewhorizons.angelica.glsm.GLStateManager.BYPASS_CACHE;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.beforeUncapturedStateChange;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.ctx;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.isCachingEnabled;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.issueBlendFunc;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.mod;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.recordError;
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
        if (!isBlendFactor(srcFactor) || !isBlendFactor(dstFactor)) {
            recordError(GL11.GL_INVALID_ENUM);
            return;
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
                || ctx().bufferBlendFuncs.hasOverrides()
                || ctx().blendState.isFuncUnknown()
                || ctx().blendState.getSrcRgb() != srcFactor
                || ctx().blendState.getDstRgb() != dstFactor
                || ctx().blendState.getSrcAlpha() != srcFactor
                || ctx().blendState.getDstAlpha() != dstFactor) {
            resetBufferBlendFuncs(ctx());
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
        if (bypass || ctx().bufferBlendEquations.hasOverrides() || ctx().blendState.getEquationRgb() != modeRGB || ctx().blendState.getEquationAlpha() != modeAlpha) {
            if (!isBlendEquation(modeRGB) || !isBlendEquation(modeAlpha)) {
                recordError(GL11.GL_INVALID_ENUM);
                return;
            }
            int[] previous = captureEquation();
            beforeUncapturedStateChange();
            if (caching) {
                ctx().bufferBlendEquations.resetOverrides();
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
        if (bypass || ctx().bufferColorMasks.hasOverrides() || red != ctx().colorMask.red || green != ctx().colorMask.green || blue != ctx().colorMask.blue || alpha != ctx().colorMask.alpha) {
            var mask = ctx().colorMask;
            List<Boolean> previous = RenderCaptures.wants(CaptureEvidence.STATE_CHANGES)
                ? List.of(mask.red, mask.green, mask.blue, mask.alpha) : null;
            if (red != ctx().colorMask.red || green != ctx().colorMask.green || blue != ctx().colorMask.blue || alpha != ctx().colorMask.alpha) ctx().invalidateModelDrawInputs();
            if (caching) {
                if (ctx().bufferColorMasks.hasOverrides()) beforeUncapturedStateChange();
                ctx().bufferColorMasks.resetOverrides();
                mod(ctx().colorMask).setAll(red, green, blue, alpha);
            }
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
        if (opcode < GL11.GL_CLEAR || opcode > GL11.GL_SET) {
            recordError(GL11.GL_INVALID_ENUM);
            return;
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
                setBlendEnabled(true);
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
                setBlendEnabled(false);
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

    record BlendFactors(int srcRgb, int dstRgb, int srcAlpha, int dstAlpha) {
        void apply(int buffer) {
            final boolean coverage = accumulatingCoverage();
            final boolean preserve = coverage && preservesCoverage(srcRgb, dstRgb);
            RENDER_BACKEND.blendFuncSeparatei(buffer, srcRgb, dstRgb,
                GLStateManager.emittedBlendSrcAlpha(coverage, preserve, srcAlpha),
                GLStateManager.emittedBlendDstAlpha(coverage, preserve, dstAlpha));
        }
    }

    static boolean validDrawBufferIndex(GLContextState glCtx, int index) {
        if (glCtx.maxBlendDrawBuffers < 0) {
            glCtx.maxBlendDrawBuffers = RENDER_BACKEND.getInteger(GL20.GL_MAX_DRAW_BUFFERS);
        }
        return index >= 0 && index < glCtx.maxBlendDrawBuffers;
    }

    static int getBufferBlendFactor(GLContextState glCtx, int index, int pname) {
        final BlendFactors indexed = glCtx.bufferBlendFuncs.get(index);
        final BlendStateStack blend = glCtx.blendState;
        return switch (pname) {
            case GL11.GL_BLEND_SRC, GL14.GL_BLEND_SRC_RGB -> indexed == null ? blend.getSrcRgb() : indexed.srcRgb();
            case GL11.GL_BLEND_DST, GL14.GL_BLEND_DST_RGB -> indexed == null ? blend.getDstRgb() : indexed.dstRgb();
            case GL14.GL_BLEND_SRC_ALPHA -> indexed == null ? blend.getSrcAlpha() : indexed.srcAlpha();
            case GL14.GL_BLEND_DST_ALPHA -> indexed == null ? blend.getDstAlpha() : indexed.dstAlpha();
            default -> throw new IllegalArgumentException("Not a blend factor query: " + pname);
        };
    }

    private static boolean isBlendFactor(int factor) {
        return switch (factor) {
            case GL11.GL_ZERO, GL11.GL_ONE, GL11.GL_SRC_COLOR, GL11.GL_ONE_MINUS_SRC_COLOR,
                 GL11.GL_DST_COLOR, GL11.GL_ONE_MINUS_DST_COLOR, GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA,
                 GL11.GL_DST_ALPHA, GL11.GL_ONE_MINUS_DST_ALPHA, GL11.GL_SRC_ALPHA_SATURATE,
                 GL14.GL_CONSTANT_COLOR, GL14.GL_ONE_MINUS_CONSTANT_COLOR,
                 GL14.GL_CONSTANT_ALPHA, GL14.GL_ONE_MINUS_CONSTANT_ALPHA -> true;
            case GL15.GL_SRC1_ALPHA, GL33.GL_SRC1_COLOR, GL33.GL_ONE_MINUS_SRC1_COLOR, GL33.GL_ONE_MINUS_SRC1_ALPHA ->
                GLStateManager.capabilities != null && GLStateManager.capabilities.OpenGL33
                    || GLStateManager.capabilities != null && GLStateManager.capabilities.GL_ARB_blend_func_extended
                    || RenderSystem.hasExtension(RenderSystem.isGLES()
                        ? "GL_EXT_blend_func_extended" : "GL_ARB_blend_func_extended");
            default -> false;
        };
    }

    private static boolean validBlendFactors(int srcRgb, int dstRgb, int srcAlpha, int dstAlpha) {
        if (isBlendFactor(srcRgb) && isBlendFactor(dstRgb) && isBlendFactor(srcAlpha) && isBlendFactor(dstAlpha)) return true;
        recordError(GL11.GL_INVALID_ENUM);
        return false;
    }

    public static void glBlendFunci(int buf, int src, int dst) {
        glBlendFuncSeparatei(buf, src, dst, src, dst);
    }

    public static void glBlendFuncSeparatei(int buf, int srcRGB, int dstRGB, int srcAlpha, int dstAlpha) {
        rejectExitCapture();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordStateCommand(() -> glBlendFuncSeparatei(buf, srcRGB, dstRGB, srcAlpha, dstAlpha));
            if (mode == RecordMode.COMPILE) return;
        }
        final GLContextState glCtx = ctx();
        if (!validateDrawBufferIndex(glCtx, buf)) return;
        if (!validBlendFactors(srcRGB, dstRGB, srcAlpha, dstAlpha)) return;
        final boolean caching = isCachingEnabled();
        if (!BYPASS_CACHE && caching && !glCtx.blendState.isFuncUnknown()
            && getBufferBlendFactor(glCtx, buf, GL14.GL_BLEND_SRC_RGB) == srcRGB
            && getBufferBlendFactor(glCtx, buf, GL14.GL_BLEND_DST_RGB) == dstRGB
            && getBufferBlendFactor(glCtx, buf, GL14.GL_BLEND_SRC_ALPHA) == srcAlpha
            && getBufferBlendFactor(glCtx, buf, GL14.GL_BLEND_DST_ALPHA) == dstAlpha) return;
        beforeUncapturedStateChange();
        final BlendFactors factors = new BlendFactors(srcRGB, dstRGB, srcAlpha, dstAlpha);
        if (caching) glCtx.bufferBlendFuncs.set(buf, factors);
        factors.apply(buf);
    }

    static boolean validateDrawBufferIndex(GLContextState glCtx, int buf) {
        if (validDrawBufferIndex(glCtx, buf)) return true;
        recordError(GL11.GL_INVALID_VALUE);
        return false;
    }

    record BlendEquation(int rgb, int alpha) {
        void apply(int buffer) {
            RENDER_BACKEND.blendEquationSeparatei(buffer, rgb, alpha);
        }
    }

    static int bufferBlendEquation(GLContextState glCtx, int buf, boolean alpha) {
        final BlendEquation equation = glCtx.bufferBlendEquations.get(buf);
        if (equation != null) return alpha ? equation.alpha() : equation.rgb();
        return alpha ? glCtx.blendState.getEquationAlpha() : glCtx.blendState.getEquationRgb();
    }

    public static void glBlendEquationi(int buf, int mode) {
        glBlendEquationSeparatei(buf, mode, mode);
    }

    public static void glBlendEquationSeparatei(int buf, int rgb, int alpha) {
        rejectExitCapture();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordStateCommand(() -> glBlendEquationSeparatei(buf, rgb, alpha));
            if (mode == RecordMode.COMPILE) return;
        }
        final GLContextState glCtx = ctx();
        if (!validateDrawBufferIndex(glCtx, buf)) return;
        if (!isBlendEquation(rgb) || !isBlendEquation(alpha)) {
            recordError(GL11.GL_INVALID_ENUM);
            return;
        }
        final boolean caching = isCachingEnabled();
        if (!BYPASS_CACHE && caching && bufferBlendEquation(glCtx, buf, false) == rgb && bufferBlendEquation(glCtx, buf, true) == alpha) return;
        beforeUncapturedStateChange();
        final BlendEquation equation = new BlendEquation(rgb, alpha);
        if (caching) glCtx.bufferBlendEquations.set(buf, equation);
        equation.apply(buf);
    }

    private static boolean isBlendEquation(int mode) {
        return switch (mode) {
            case GL14.GL_FUNC_ADD, GL14.GL_FUNC_SUBTRACT, GL14.GL_FUNC_REVERSE_SUBTRACT, GL14.GL_MIN, GL14.GL_MAX -> true;
            default -> false;
        };
    }

    static void replayBufferBlendEquations(GLContextState glCtx) {
        for (var iterator = glCtx.bufferBlendEquations.entries().fastIterator(); iterator.hasNext(); ) {
            final var entry = iterator.next();
            entry.getValue().apply(entry.getIntKey());
        }
    }

    static final int MASK_RED = 1;
    static final int MASK_GREEN = 2;
    static final int MASK_BLUE = 4;
    static final int MASK_ALPHA = 8;

    private static int maskBits(boolean red, boolean green, boolean blue, boolean alpha) {
        return (red ? MASK_RED : 0) | (green ? MASK_GREEN : 0) | (blue ? MASK_BLUE : 0) | (alpha ? MASK_ALPHA : 0);
    }

    static int bufferColorMask(GLContextState glCtx, int buf) {
        final Integer bits = glCtx.bufferColorMasks.get(buf);
        final ColorMask mask = glCtx.colorMask;
        return bits != null ? bits : maskBits(mask.red, mask.green, mask.blue, mask.alpha);
    }

    public static void glColorMaski(int buf, boolean red, boolean green, boolean blue, boolean alpha) {
        rejectExitCapture();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordStateCommand(() -> glColorMaski(buf, red, green, blue, alpha));
            if (mode == RecordMode.COMPILE) return;
        }
        final GLContextState glCtx = ctx();
        if (!validateDrawBufferIndex(glCtx, buf)) return;
        final boolean caching = isCachingEnabled();
        final int bits = maskBits(red, green, blue, alpha);
        if (!BYPASS_CACHE && caching && bufferColorMask(glCtx, buf) == bits) return;
        beforeUncapturedStateChange();
        if (caching) glCtx.bufferColorMasks.set(buf, bits);
        issueBufferColorMask(glCtx, buf, bits);
    }

    private static void issueBufferColorMask(GLContextState glCtx, int buf, int bits) {
        final boolean alpha = capturingUi(glCtx) ? (bits & (MASK_RED | MASK_GREEN | MASK_BLUE)) != 0 : (bits & MASK_ALPHA) != 0;
        RENDER_BACKEND.colorMaski(buf, (bits & MASK_RED) != 0, (bits & MASK_GREEN) != 0, (bits & MASK_BLUE) != 0, alpha);
    }

    static void restoreColorMasks(GLContextState glCtx) {
        issueColorMask(glCtx.colorMask);
        for (var iterator = glCtx.bufferColorMasks.entries().fastIterator(); iterator.hasNext(); ) {
            final var entry = iterator.next();
            issueBufferColorMask(glCtx, entry.getIntKey(), entry.getValue());
        }
    }

    static void replayBufferBlendFuncs(GLContextState glCtx) {
        if (!glCtx.bufferBlendFuncs.hasOverrides()) return;
        for (var iterator = glCtx.bufferBlendFuncs.entries().fastIterator(); iterator.hasNext(); ) {
            var entry = iterator.next();
            entry.getValue().apply(entry.getIntKey());
        }
    }

    private static void resetBufferBlendFuncs(GLContextState glCtx) {
        if (!glCtx.bufferBlendFuncs.hasOverrides()) return;
        beforeUncapturedStateChange();
        glCtx.bufferBlendFuncs.resetOverrides();
    }

    private static void setBlendEnabled(boolean enabled) {
        final GLContextState glCtx = ctx();
        if (glCtx.bufferBlendEnables.hasOverrides()) {
            beforeUncapturedStateChange();
            glCtx.bufferBlendEnables.resetOverrides();
            glCtx.blendMode.setUnknownState();
        }
        glCtx.blendMode.setEnabled(enabled);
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
        if (ctx().bufferColorMasks.hasOverrides() || mask.alpha != (mask.red || mask.green || mask.blue)) restoreColorMasks(ctx());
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
        replayBufferBlendFuncs(ctx());
        blend.clearFuncUnknownState();
    }

    public static void glBlendEquation(int mode) {
        rejectExitCapture();
            if (DisplayListManager.isRecording()) {
                throw new UnsupportedOperationException("glBlendEquation in display lists not yet implemented - if you see this, please report!");
            }
            final boolean caching = isCachingEnabled();
            final boolean bypass = BYPASS_CACHE || !caching;
            if (bypass || ctx().bufferBlendEquations.hasOverrides() || ctx().blendState.getEquationRgb() != mode || ctx().blendState.getEquationAlpha() != mode) {
                if (!isBlendEquation(mode)) {
                    recordError(GL11.GL_INVALID_ENUM);
                    return;
                }
                int[] previous = captureEquation();
                // The batch records the blend factors per draw but not the equation, so changing it
                // has to drain what is already queued.
                beforeUncapturedStateChange();
                if (caching) {
                    ctx().bufferBlendEquations.resetOverrides();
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
            if (!validBlendFactors(srcRgb, dstRgb, srcAlpha, dstAlpha)) return;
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
            if (bypass || glCtx.bufferBlendFuncs.hasOverrides() || blend.isFuncUnknown() || blend.getSrcRgb() != srcRgb || blend.getDstRgb() != dstRgb
                || blend.getSrcAlpha() != srcAlpha || blend.getDstAlpha() != dstAlpha) {
                resetBufferBlendFuncs(glCtx);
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

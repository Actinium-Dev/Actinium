package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.DisplayListManager.RecordMode;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureChanges;
import com.gtnewhorizons.angelica.glsm.hooks.DeferredAlphaHandler;
import com.gtnewhorizons.angelica.glsm.hooks.DeferredDepthColorHandler;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMConfig;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.stacks.AlphaStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.ArrayStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.BooleanStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.DepthStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.StencilStateStack;
import com.gtnewhorizons.angelica.glsm.states.AlphaState;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL30;

import java.nio.DoubleBuffer;

import static com.gtnewhorizons.angelica.glsm.GLStateManager.BYPASS_CACHE;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.beforeUncapturedStateChange;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.ctx;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.isCachingEnabled;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.mod;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.recordError;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.rejectExitCapture;
import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

public final class GLSMDepthStencilAlpha {

    private GLSMDepthStencilAlpha() {}

    static boolean isCompareFunc(int func) {
        return func >= GL11.GL_NEVER && func <= GL11.GL_ALWAYS;
    }

    private static boolean isStencilOp(int op) {
        return switch (op) {
            case GL11.GL_KEEP, GL11.GL_ZERO, GL11.GL_REPLACE, GL11.GL_INCR, GL11.GL_DECR, GL11.GL_INVERT,
                 GL14.GL_INCR_WRAP, GL14.GL_DECR_WRAP -> true;
            default -> false;
        };
    }

    public static void glClampColor(int target, int clamp) {
        rejectExitCapture();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordStateCommand(() -> glClampColor(target, clamp));
            if (mode == RecordMode.COMPILE) return;
        }
        if (target != GL30.GL_CLAMP_READ_COLOR || (clamp != GL30.GL_FIXED_ONLY && clamp != GL11.GL_TRUE && clamp != GL11.GL_FALSE)) {
            recordError(GL11.GL_INVALID_ENUM);
            return;
        }
        final GLContextState glCtx = ctx();
        final boolean caching = isCachingEnabled();
        if (caching && glCtx.clampReadColor.getValue() == clamp) return;
        beforeUncapturedStateChange();
        RENDER_BACKEND.clampColor(target, clamp);
        if (caching) mod(glCtx.clampReadColor).setValue(clamp);
    }

    public static void glDepthFunc(int func) {
        ctx().exitCapture.write(ExitStateCapture.DEPTH_FUNC);
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordDepthFunc(func);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        final boolean caching = isCachingEnabled();
        if (BYPASS_CACHE || !caching || func != ctx().depthState.getFunc()) {
            if (!isCompareFunc(func)) {
                recordError(GL11.GL_INVALID_ENUM);
                return;
            }
            int previous = ctx().depthState.getFunc();
            if (func != ctx().depthState.getFunc()) ctx().invalidateModelDrawInputs();
            if (caching) mod(ctx().depthState).setFunc(func);
            RENDER_BACKEND.depthFunc(func);
            CaptureChanges.integer("depth_func", previous, func);
        }
    }

    public static void glDepthMask(boolean mask) {
        // The deferred entity overlay replay keeps depth writes off for every caller, including a
        // layer that asks for them itself or a mod subclass that overrides the layer.
        if (mask && GLSMConfig.forceDepthMaskOff) {
            mask = false;
        }
        ctx().exitCapture.writeDepthColor(ExitStateCapture.DEPTH_MASK);
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordDepthMask(mask);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        final DeferredDepthColorHandler dch = GLSMHooks.depthColorHandler;
        if (dch != null && dch.isDepthColorLocked()) {
            ctx().depthState.beforeModify();
            dch.deferDepthEnable(mask);
            return;
        }
        final boolean caching = isCachingEnabled();
        if (BYPASS_CACHE || !caching || mask != ctx().depthState.isMaskEnabled()) {
            boolean previous = ctx().depthState.isMaskEnabled();
            if (mask != ctx().depthState.isMaskEnabled()) ctx().invalidateModelDrawInputs();
            if (caching) mod(ctx().depthState).setMaskEnabled(mask);
            RENDER_BACKEND.depthMask(mask);
            CaptureChanges.integer("depth_write", previous ? 1 : 0, mask ? 1 : 0);
        }
    }

    public static void glClearDepth(double depth) {
        rejectExitCapture();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordClearDepth(depth);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        if (isCachingEnabled()) mod(ctx().depthState).setClearValue(depth);
        RENDER_BACKEND.clearDepth(depth);
    }

    public static void glAlphaFunc(int function, float reference) {
        ctx().exitCapture.writeAlpha();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordAlphaFunc(function, reference);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        if (!isCompareFunc(function)) {
            recordError(GL11.GL_INVALID_ENUM);
            return;
        }
        final DeferredAlphaHandler ah = GLSMHooks.alphaHandler;
        if (ah != null && ah.isAlphaTestLocked()) {
            ctx().alphaState.beforeModify();
            ah.deferAlphaFunc(function, reference);
            return;
        }
        if (isCachingEnabled()
            && (function != ctx().alphaState.getFunction() || Float.compare(reference, ctx().alphaState.getReference()) != 0)) {
            ctx().invalidateModelDrawInputs();
            mod(ctx().alphaState);
            ctx().alphaState.setFunction(function);
            ctx().alphaState.setReference(reference);
            ctx().fragmentGeneration++;
            if (GLSMHooks.ALPHA_STATE_CHANGE.hasListeners()) {
                GLSMHooks.ALPHA_STATE_CHANGE.post(GLSMHooks.alphaStateChangeEvent);
            }
        }
    }

    public static void glStencilFunc(int func, int ref, int mask) {
        rejectExitCapture();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordStencilFunc(func, ref, mask);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        final boolean caching = isCachingEnabled();
        if (BYPASS_CACHE || !caching || ctx().stencilState.getFuncFront() != func || ctx().stencilState.getRefFront() != ref || ctx().stencilState.getValueMaskFront() != mask) {
            if (!isCompareFunc(func)) {
                recordError(GL11.GL_INVALID_ENUM);
                return;
            }
            beforeUncapturedStateChange();
            if (caching) {
                mod(ctx().stencilState).setFunc(func, ref, mask);
            }
            RENDER_BACKEND.stencilFunc(func, ref, mask);
        }
    }

    public static void glStencilMask(int mask) {
        rejectExitCapture();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordStencilMask(mask);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        final boolean caching = isCachingEnabled();
        if (BYPASS_CACHE || !caching || ctx().stencilState.getWriteMaskFront() != mask) {
            beforeUncapturedStateChange();
            if (caching) {
                mod(ctx().stencilState).setWriteMask(mask);
            }
            RENDER_BACKEND.stencilMask(mask);
        }
    }

    public static void glStencilOp(int fail, int zfail, int zpass) {
        rejectExitCapture();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordStencilOp(fail, zfail, zpass);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        final boolean caching = isCachingEnabled();
        if (BYPASS_CACHE || !caching || ctx().stencilState.getFailOpFront() != fail || ctx().stencilState.getZFailOpFront() != zfail || ctx().stencilState.getZPassOpFront() != zpass) {
            if (!isStencilOp(fail) || !isStencilOp(zfail) || !isStencilOp(zpass)) {
                recordError(GL11.GL_INVALID_ENUM);
                return;
            }
            beforeUncapturedStateChange();
            if (caching) {
                mod(ctx().stencilState).setOp(fail, zfail, zpass);
            }
            RENDER_BACKEND.stencilOp(fail, zfail, zpass);
        }
    }

    public static void glClearStencil(int s) {
        rejectExitCapture();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordClearStencil(s);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        final boolean caching = isCachingEnabled();
        if (BYPASS_CACHE || !caching || ctx().stencilState.getClearValue() != s) {
            if (caching) {
                mod(ctx().stencilState).setClearValue(s);
            }
            RENDER_BACKEND.clearStencil(s);
        }
    }

    public static void glStencilFuncSeparate(int face, int func, int ref, int mask) {
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordStencilFuncSeparate(face, func, ref, mask);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        if (!GLSMRasterizer.isFace(face) || !isCompareFunc(func)) {
            recordError(GL11.GL_INVALID_ENUM);
            return;
        }
        final boolean caching = isCachingEnabled();
        boolean needsUpdate = BYPASS_CACHE || !caching;
        if (!needsUpdate) {
            if (face == GL11.GL_FRONT || face == GL11.GL_FRONT_AND_BACK) {
                needsUpdate = ctx().stencilState.getFuncFront() != func || ctx().stencilState.getRefFront() != ref || ctx().stencilState.getValueMaskFront() != mask;
            }
            if (!needsUpdate && (face == GL11.GL_BACK || face == GL11.GL_FRONT_AND_BACK)) {
                needsUpdate = ctx().stencilState.getFuncBack() != func || ctx().stencilState.getRefBack() != ref || ctx().stencilState.getValueMaskBack() != mask;
            }
        }
        if (needsUpdate) {
            beforeUncapturedStateChange();
            if (caching) {
                if (face == GL11.GL_FRONT || face == GL11.GL_FRONT_AND_BACK) {
                    mod(ctx().stencilState).setFuncFront(func);
                    mod(ctx().stencilState).setRefFront(ref);
                    mod(ctx().stencilState).setValueMaskFront(mask);
                }
                if (face == GL11.GL_BACK || face == GL11.GL_FRONT_AND_BACK) {
                    mod(ctx().stencilState).setFuncBack(func);
                    mod(ctx().stencilState).setRefBack(ref);
                    mod(ctx().stencilState).setValueMaskBack(mask);
                }
            }
            RENDER_BACKEND.stencilFuncSeparate(face, func, ref, mask);
        }
    }

    public static void glStencilMaskSeparate(int face, int mask) {
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordStencilMaskSeparate(face, mask);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        if (!GLSMRasterizer.isFace(face)) {
            recordError(GL11.GL_INVALID_ENUM);
            return;
        }
        final boolean caching = isCachingEnabled();
        boolean needsUpdate = BYPASS_CACHE || !caching;
        if (!needsUpdate) {
            if (face == GL11.GL_FRONT || face == GL11.GL_FRONT_AND_BACK) {
                needsUpdate = ctx().stencilState.getWriteMaskFront() != mask;
            }
            if (!needsUpdate && (face == GL11.GL_BACK || face == GL11.GL_FRONT_AND_BACK)) {
                needsUpdate = ctx().stencilState.getWriteMaskBack() != mask;
            }
        }
        if (needsUpdate) {
            beforeUncapturedStateChange();
            if (caching) {
                if (face == GL11.GL_FRONT || face == GL11.GL_FRONT_AND_BACK) {
                    mod(ctx().stencilState).setWriteMaskFront(mask);
                }
                if (face == GL11.GL_BACK || face == GL11.GL_FRONT_AND_BACK) {
                    mod(ctx().stencilState).setWriteMaskBack(mask);
                }
            }
            RENDER_BACKEND.stencilMaskSeparate(face, mask);
        }
    }

    public static void glStencilOpSeparate(int face, int sfail, int dpfail, int dppass) {
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordStencilOpSeparate(face, sfail, dpfail, dppass);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        if (!GLSMRasterizer.isFace(face) || !isStencilOp(sfail) || !isStencilOp(dpfail) || !isStencilOp(dppass)) {
            recordError(GL11.GL_INVALID_ENUM);
            return;
        }
        final boolean caching = isCachingEnabled();
        boolean needsUpdate = BYPASS_CACHE || !caching;
        if (!needsUpdate) {
            if (face == GL11.GL_FRONT || face == GL11.GL_FRONT_AND_BACK) {
                needsUpdate = ctx().stencilState.getFailOpFront() != sfail || ctx().stencilState.getZFailOpFront() != dpfail || ctx().stencilState.getZPassOpFront() != dppass;
            }
            if (!needsUpdate && (face == GL11.GL_BACK || face == GL11.GL_FRONT_AND_BACK)) {
                needsUpdate = ctx().stencilState.getFailOpBack() != sfail || ctx().stencilState.getZFailOpBack() != dpfail || ctx().stencilState.getZPassOpBack() != dppass;
            }
        }
        if (needsUpdate) {
            beforeUncapturedStateChange();
            if (caching) {
                if (face == GL11.GL_FRONT || face == GL11.GL_FRONT_AND_BACK) {
                    mod(ctx().stencilState).setFailOpFront(sfail);
                    mod(ctx().stencilState).setZFailOpFront(dpfail);
                    mod(ctx().stencilState).setZPassOpFront(dppass);
                }
                if (face == GL11.GL_BACK || face == GL11.GL_FRONT_AND_BACK) {
                    mod(ctx().stencilState).setFailOpBack(sfail);
                    mod(ctx().stencilState).setZFailOpBack(dpfail);
                    mod(ctx().stencilState).setZPassOpBack(dppass);
                }
            }
            RENDER_BACKEND.stencilOpSeparate(face, sfail, dpfail, dppass);
        }
    }

    public static boolean isEffectiveDepthMaskEnabled() {
            return ctx().depthState.isEffectiveMaskEnabled();
        }

    public static boolean isEffectiveAlphaTestEnabled() {
            return ctx().alphaTest.isEffectivelyEnabled();
        }

    public static AlphaState getEffectiveAlphaState(AlphaState out) {
            return ctx().alphaState.readEffective(out);
        }

    public static void enableAlphaTest() {
            final RecordMode mode = DisplayListManager.getRecordMode();
            if (mode != RecordMode.NONE) {
                DisplayListManager.recordEnable(GL11.GL_ALPHA_TEST);
                if (mode == RecordMode.COMPILE) {
                    return;
                }
            }
            final DeferredAlphaHandler ah = GLSMHooks.alphaHandler;
            if (ah != null && ah.isAlphaTestLocked()) {
                ctx().exitCapture.capability(GL11.GL_ALPHA_TEST, -1);
                ctx().alphaTest.beforeModify();
                ah.deferAlphaTestToggle(true);
            } else {
                ctx().alphaTest.enable();
                if (GLSMHooks.ALPHA_STATE_CHANGE.hasListeners()) {
                    GLSMHooks.ALPHA_STATE_CHANGE.post(GLSMHooks.alphaStateChangeEvent);
                }
            }
            ctx().fragmentGeneration++;
        }

    public static void disableAlphaTest() {
            final RecordMode mode = DisplayListManager.getRecordMode();
            if (mode != RecordMode.NONE) {
                DisplayListManager.recordDisable(GL11.GL_ALPHA_TEST);
                if (mode == RecordMode.COMPILE) {
                    return;
                }
            }
            final DeferredAlphaHandler ah = GLSMHooks.alphaHandler;
            if (ah != null && ah.isAlphaTestLocked()) {
                ctx().exitCapture.capability(GL11.GL_ALPHA_TEST, -1);
                ctx().alphaTest.beforeModify();
                ah.deferAlphaTestToggle(false);
            } else {
                ctx().alphaTest.disable();
                if (GLSMHooks.ALPHA_STATE_CHANGE.hasListeners()) {
                    GLSMHooks.ALPHA_STATE_CHANGE.post(GLSMHooks.alphaStateChangeEvent);
                }
            }
            ctx().fragmentGeneration++;
        }

    public static void enableDepthTest() {
            final RecordMode mode = DisplayListManager.getRecordMode();
            if (mode != RecordMode.NONE) {
                DisplayListManager.recordEnable(GL11.GL_DEPTH_TEST);
                if (mode == RecordMode.COMPILE) {
                    return;
                }
            }
            ctx().depthTest.enable();
        }

    public static void disableDepthTest() {
            final RecordMode mode = DisplayListManager.getRecordMode();
            if (mode != RecordMode.NONE) {
                DisplayListManager.recordDisable(GL11.GL_DEPTH_TEST);
                if (mode == RecordMode.COMPILE) {
                    return;
                }
            }
            ctx().depthTest.disable();
        }

    public static void glDepthRange(double nearVal, double farVal) {
        rejectExitCapture();
        final double near = Math.clamp(nearVal, 0.0, 1.0);
        final double far = Math.clamp(farVal, 0.0, 1.0);
        final GLContextState glCtx = ctx();
        final boolean caching = isCachingEnabled();
        final boolean changed = !caching || glCtx.viewportState.depthRangeNear != near || glCtx.viewportState.depthRangeFar != far || glCtx.depthRanges.isSplit();
        if (changed) beforeUncapturedStateChange();
        if (caching) {
            mod(glCtx.viewportState).setDepthRange(near, far);
            glCtx.depthRanges.unsplit(glCtx);
        }
        RENDER_BACKEND.depthRange(near, far);
    }

    static double depthRangeValue(GLContextState glCtx, int index, boolean far) {
        if (index != 0 && glCtx.depthRanges.isSplit()) return glCtx.depthRanges.getDouble(index * 2 + (far ? 1 : 0));
        return far ? glCtx.viewportState.depthRangeFar : glCtx.viewportState.depthRangeNear;
    }

    private static boolean depthRangeMatches(GLContextState glCtx, int index, double near, double far) {
        return depthRangeValue(glCtx, index, false) == Math.clamp(near, 0.0, 1.0) && depthRangeValue(glCtx, index, true) == Math.clamp(far, 0.0, 1.0);
    }

    private static void depthRangeIndexed(GLContextState glCtx, int index, double near, double far) {
        final double n = Math.clamp(near, 0.0, 1.0);
        final double f = Math.clamp(far, 0.0, 1.0);
        final boolean caching = isCachingEnabled();
        if (caching && !BYPASS_CACHE && depthRangeMatches(glCtx, index, n, f)) return;
        RENDER_BACKEND.depthRangeIndexed(index, n, f);
        if (caching) {
            final ArrayStateStack ranges = glCtx.depthRanges;
            if (ranges.prepareWrite(index)) {
                ranges.setDouble(0, glCtx.viewportState.depthRangeNear);
                ranges.setDouble(1, glCtx.viewportState.depthRangeFar);
                ranges.splitFromFirst(2, GLSMRasterizer.maxViewports(glCtx));
            }
            if (index == 0) {
                mod(glCtx.viewportState).setDepthRange(n, f);
            } else {
                ranges.setDouble(index * 2, n);
                ranges.setDouble(index * 2 + 1, f);
            }
        }
    }

    public static void glDepthRangeIndexed(int index, double near, double far) {
        final RecordMode recordMode = DisplayListManager.getRecordMode();
        if (recordMode != RecordMode.NONE) {
            DisplayListManager.recordStateCommand(() -> glDepthRangeIndexed(index, near, far));
            if (recordMode == RecordMode.COMPILE) return;
        }
        if (!GLSMRasterizer.validViewportRange(index, 1)) return;
        final GLContextState glCtx = ctx();
        if (isCachingEnabled() && !BYPASS_CACHE && depthRangeMatches(glCtx, index, near, far)) return;
        beforeUncapturedStateChange();
        depthRangeIndexed(glCtx, index, near, far);
    }

    public static void glDepthRangeArrayv(int first, DoubleBuffer v) {
        if (DisplayListManager.isRecording()) {
            final int pos = v.position();
            if (!GLSMRasterizer.recordsViewportRange(first, v.remaining() / 2)) return;
            for (int i = 0, count = v.remaining() / 2; i < count; i++) glDepthRangeIndexed(first + i, v.get(pos + i * 2), v.get(pos + i * 2 + 1));
            return;
        }
        final int count = v.remaining() / 2;
        if (!GLSMRasterizer.validViewportRange(first, count)) return;
        final GLContextState glCtx = ctx();
        final int pos = v.position();
        boolean changed = BYPASS_CACHE || !isCachingEnabled();
        for (int i = 0; i < count && !changed; i++) changed = !depthRangeMatches(glCtx, first + i, v.get(pos + i * 2), v.get(pos + i * 2 + 1));
        if (!changed) return;
        beforeUncapturedStateChange();
        for (int i = 0; i < count; i++) depthRangeIndexed(glCtx, first + i, v.get(pos + i * 2), v.get(pos + i * 2 + 1));
    }

    public static void glDepthRangeArrayv(int first, double[] v) {
        if (DisplayListManager.isRecording()) {
            if (!GLSMRasterizer.recordsViewportRange(first, v.length / 2)) return;
            for (int i = 0, count = v.length / 2; i < count; i++) glDepthRangeIndexed(first + i, v[i * 2], v[i * 2 + 1]);
            return;
        }
        if (!GLSMRasterizer.validViewportRange(first, v.length / 2)) return;
        glDepthRangeArrayv(first, DoubleBuffer.wrap(v));
    }

    public static void glDepthRangeArray(int first, DoubleBuffer v) {
        glDepthRangeArrayv(first, v);
    }

    public static DepthStateStack getDepthState() {
            return ctx().depthState;
        }

    public static BooleanStateStack getDepthTest() {
            return ctx().depthTest;
        }

    public static AlphaStateStack getAlphaState() {
            return ctx().alphaState;
        }

    public static BooleanStateStack getAlphaTest() {
            return ctx().alphaTest;
        }

    public static BooleanStateStack getStencilTest() {
            return ctx().stencilTest;
        }

    public static StencilStateStack getStencilState() {
            return ctx().stencilState;
        }
}

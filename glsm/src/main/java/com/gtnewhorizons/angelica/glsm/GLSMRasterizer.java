package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.DisplayListManager.RecordMode;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureChanges;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureEvidence;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderCaptures;
import com.gtnewhorizons.angelica.glsm.stacks.ArrayStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.BooleanStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.IntegerStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.LineStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.PointStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.PolygonStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.ScissorStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.ViewPortStateStack;
import com.gtnewhorizons.angelica.glsm.states.ClipPlaneState;
import com.gtnewhorizons.angelica.glsm.states.ScissorState;
import com.gtnewhorizons.angelica.glsm.states.ViewportState;
import net.minecraft.client.renderer.GlStateManager;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL41;
import org.lwjgl.opengl.GL45;

import java.nio.ByteBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

import static com.gtnewhorizons.angelica.glsm.GLSMDraws.guardUnsupportedFFP;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.BYPASS_CACHE;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.MAX_CLIP_PLANES;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.beforeUncapturedStateChange;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.ctx;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.hintShift;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.isCachingEnabled;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.isDriverHint;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.isHintMode;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.lineWidthMax;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.lineWidthMin;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.mod;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.recordError;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.pointParameter;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.rejectExitCapture;
import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

public final class GLSMRasterizer {

    private GLSMRasterizer() {}

    public static void glClipControl(int origin, int depth) {
        rejectExitCapture();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordStateCommand(() -> glClipControl(origin, depth));
            if (mode == RecordMode.COMPILE) return;
        }
        if ((origin != GL20.GL_LOWER_LEFT && origin != GL20.GL_UPPER_LEFT)
            || (depth != GL45.GL_NEGATIVE_ONE_TO_ONE && depth != GL45.GL_ZERO_TO_ONE)) {
            recordError(GL11.GL_INVALID_ENUM);
            return;
        }
        final ArrayStateStack state = ctx().clipControl;
        final boolean caching = isCachingEnabled();
        if (caching && state.getInt(0) == origin && state.getInt(1) == depth) return;
        beforeUncapturedStateChange();
        RENDER_BACKEND.clipControl(origin, depth);
        if (caching) {
            state.beforeModify();
            state.setInt(0, origin);
            state.setInt(1, depth);
        }
    }

    public static void glSampleMaski(int index, int mask) {
        rejectExitCapture();
        if (index != 0) {
            recordError(GL11.GL_INVALID_VALUE);
            return;
        }
        final GLContextState glCtx = ctx();
        final boolean caching = isCachingEnabled();
        if (caching && glCtx.sampleMaskValue == mask) return;
        beforeUncapturedStateChange();
        RENDER_BACKEND.sampleMaski(index, mask);
        if (caching) glCtx.sampleMaskValue = mask;
    }

    public static void glMinSampleShading(float value) {
        rejectExitCapture();
        final float clamped = Math.clamp(value, 0.0f, 1.0f);
        final GLContextState glCtx = ctx();
        final boolean caching = isCachingEnabled();
        if (caching && glCtx.minSampleShadingValue == clamped) return;
        beforeUncapturedStateChange();
        RENDER_BACKEND.minSampleShading(clamped);
        if (caching) glCtx.minSampleShadingValue = clamped;
    }

    public static void glPointParameterf(int pname, float param) {
        pointParameter(pname, param, 0.0f, 0.0f);
    }

    public static void glPointParameteri(int pname, int param) {
        pointParameter(pname, param, 0.0f, 0.0f);
    }

    public static void glPointParameter(int pname, FloatBuffer params) {
        final int pos = params.position();
        final boolean attenuation = pname == GL14.GL_POINT_DISTANCE_ATTENUATION;
        pointParameter(pname, params.get(pos), attenuation ? params.get(pos + 1) : 0.0f, attenuation ? params.get(pos + 2) : 0.0f);
    }

    public static void glPointParameter(int pname, IntBuffer params) {
        final int pos = params.position();
        final boolean attenuation = pname == GL14.GL_POINT_DISTANCE_ATTENUATION;
        pointParameter(pname, params.get(pos), attenuation ? params.get(pos + 1) : 0.0f, attenuation ? params.get(pos + 2) : 0.0f);
    }

    public static void glShadeModel(int mode) {
        ctx().exitCapture.write(ExitStateCapture.SHADE_MODEL);
        final RecordMode recordMode = DisplayListManager.getRecordMode();
        if (recordMode != RecordMode.NONE) {
            DisplayListManager.recordShadeModel(mode);
            if (recordMode == RecordMode.COMPILE) {
                return;
            }
        }
        final boolean caching = isCachingEnabled();
        final int oldValue = ctx().shadeModelState.getValue();
        final boolean needsUpdate = BYPASS_CACHE || !caching || oldValue != mode;

        if (needsUpdate) {
            if (oldValue != mode) ctx().invalidateModelDrawInputs();
            if (caching) {
                mod(ctx().shadeModelState).setValue(mode);
            }
        }
    }

    public static void glViewport(int x, int y, int width, int height) {
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordViewport(x, y, width, height);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        if (width < 0 || height < 0) {
            recordError(GL11.GL_INVALID_VALUE);
            return;
        }
        beforeUncapturedStateChange();
        var viewport = ctx().viewportState;
        int[] previous = RenderCaptures.wants(CaptureEvidence.STATE_CHANGES)
            ? new int[] { viewport.x, viewport.y, viewport.width, viewport.height } : null;
        RENDER_BACKEND.viewport(x, y, width, height);
        if (isCachingEnabled()) {
            storeViewport(ctx(), x, y, width, height);
        }
        if (previous != null) CaptureChanges.values("viewport", previous, new int[] { x, y, width, height });
    }

    static void storeViewport(GLContextState glCtx, int x, int y, int width, int height) {
        glCtx.viewportState.beforeModify(glCtx);
        glCtx.viewportState.setViewPort(x, y, width, height);
        storeViewportFloats(glCtx, x, y, width, height);
        glCtx.viewportRects.unsplit(glCtx);
    }

    private static void storeViewportFloats(GLContextState glCtx, float x, float y, float width, float height) {
        final ArrayStateStack floats = glCtx.viewportFloats;
        if (floats.getFloat(0) == x && floats.getFloat(1) == y && floats.getFloat(2) == width && floats.getFloat(3) == height) return;
        floats.beforeModify(glCtx);
        floats.setFloat(0, x);
        floats.setFloat(1, y);
        floats.setFloat(2, width);
        floats.setFloat(3, height);
    }

    static float viewportValue(GLContextState glCtx, int index, int field) {
        if (index != 0 && glCtx.viewportRects.isSplit()) return glCtx.viewportRects.getFloat(index * 4 + field);
        return glCtx.viewportFloats.getFloat(field);
    }

    static boolean viewportFloatsIntegral(GLContextState glCtx) {
        final ViewportState viewport = glCtx.viewportState;
        final ArrayStateStack floats = glCtx.viewportFloats;
        return floats.getFloat(0) == viewport.x && floats.getFloat(1) == viewport.y && floats.getFloat(2) == viewport.width && floats.getFloat(3) == viewport.height;
    }

    static int scissorValue(GLContextState glCtx, int index, int field) {
        if (index != 0 && glCtx.scissorRects.isSplit()) return glCtx.scissorRects.getInt(index * 4 + field);
        final ScissorState scissor = glCtx.scissorState;
        return switch (field) {
            case 0 -> scissor.x;
            case 1 -> scissor.y;
            case 2 -> scissor.width;
            default -> scissor.height;
        };
    }

    static int maxViewports(GLContextState glCtx) {
        if (glCtx.maxIndexedViewports < 0) {
            glCtx.maxIndexedViewports = Math.max(1, RENDER_BACKEND.getInteger(GL41.GL_MAX_VIEWPORTS));
        }
        return glCtx.maxIndexedViewports;
    }

    private static boolean inViewportRange(int first, int count) {
        return first >= 0 && count >= 0 && count <= maxViewports(ctx()) - first;
    }

    static boolean validViewportRange(int first, int count) {
        if (inViewportRange(first, count)) return true;
        recordError(GL11.GL_INVALID_VALUE);
        return false;
    }

    static boolean recordsViewportRange(int first, int count) {
        if (inViewportRange(first, count)) return true;
        DisplayListManager.recordStateCommand(() -> recordError(GL11.GL_INVALID_VALUE));
        return false;
    }

    private static boolean hasNegativeSize(FloatBuffer v, int count) {
        final int pos = v.position();
        for (int i = 0; i < count; i++) {
            if (v.get(pos + i * 4 + 2) < 0.0f || v.get(pos + i * 4 + 3) < 0.0f) return true;
        }
        return false;
    }

    private static boolean hasNegativeSize(float[] v, int count) {
        for (int i = 0; i < count; i++) {
            if (v[i * 4 + 2] < 0.0f || v[i * 4 + 3] < 0.0f) return true;
        }
        return false;
    }

    private static boolean hasNegativeSize(IntBuffer v, int count) {
        final int pos = v.position();
        for (int i = 0; i < count; i++) {
            if (v.get(pos + i * 4 + 2) < 0 || v.get(pos + i * 4 + 3) < 0) return true;
        }
        return false;
    }

    private static boolean hasNegativeSize(int[] v, int count) {
        for (int i = 0; i < count; i++) {
            if (v[i * 4 + 2] < 0 || v[i * 4 + 3] < 0) return true;
        }
        return false;
    }

    private static boolean recordsNonNegativeSizes(boolean negative) {
        if (!negative) return true;
        DisplayListManager.recordStateCommand(() -> recordError(GL11.GL_INVALID_VALUE));
        return false;
    }

    private static boolean viewportMatches(GLContextState glCtx, int index, float x, float y, float width, float height) {
        return viewportValue(glCtx, index, 0) == x && viewportValue(glCtx, index, 1) == y && viewportValue(glCtx, index, 2) == width && viewportValue(glCtx, index, 3) == height;
    }

    private static void storeViewport(GLContextState glCtx, int index, float x, float y, float width, float height) {
        final ArrayStateStack rects = glCtx.viewportRects;
        if (rects.prepareWrite(index)) {
            final ArrayStateStack floats = glCtx.viewportFloats;
            for (int field = 0; field < 4; field++) rects.setFloat(field, floats.getFloat(field));
            rects.splitFromFirst(4, maxViewports(glCtx));
        }
        if (index == 0) {
            mod(glCtx.viewportState).setViewPort(LegacyQueries.lround(x), LegacyQueries.lround(y), LegacyQueries.lround(width), LegacyQueries.lround(height));
            storeViewportFloats(glCtx, x, y, width, height);
        } else {
            rects.setFloat(index * 4, x);
            rects.setFloat(index * 4 + 1, y);
            rects.setFloat(index * 4 + 2, width);
            rects.setFloat(index * 4 + 3, height);
        }
    }

    private static void viewportIndexed(GLContextState glCtx, int index, float x, float y, float width, float height) {
        final boolean caching = isCachingEnabled();
        if (caching && !BYPASS_CACHE && viewportMatches(glCtx, index, x, y, width, height)) return;
        RENDER_BACKEND.viewportIndexed(index, x, y, width, height);
        if (caching) storeViewport(glCtx, index, x, y, width, height);
    }

    public static void glViewportIndexedf(int index, float x, float y, float width, float height) {
        final RecordMode recordMode = DisplayListManager.getRecordMode();
        if (recordMode != RecordMode.NONE) {
            DisplayListManager.recordStateCommand(() -> glViewportIndexedf(index, x, y, width, height));
            if (recordMode == RecordMode.COMPILE) return;
        }
        if (!validViewportRange(index, 1)) return;
        if (width < 0.0f || height < 0.0f) {
            recordError(GL11.GL_INVALID_VALUE);
            return;
        }
        final GLContextState glCtx = ctx();
        if (isCachingEnabled() && !BYPASS_CACHE && viewportMatches(glCtx, index, x, y, width, height)) return;
        beforeUncapturedStateChange();
        viewportIndexed(glCtx, index, x, y, width, height);
    }

    public static void glViewportIndexedfv(int index, FloatBuffer v) {
        final int pos = v.position();
        glViewportIndexedf(index, v.get(pos), v.get(pos + 1), v.get(pos + 2), v.get(pos + 3));
    }

    public static void glViewportIndexedfv(int index, float[] v) {
        glViewportIndexedf(index, v[0], v[1], v[2], v[3]);
    }

    public static void glViewportIndexed(int index, FloatBuffer v) {
        glViewportIndexedfv(index, v);
    }

    public static void glViewportArrayv(int first, FloatBuffer v) {
        if (DisplayListManager.isRecording()) {
            final int pos = v.position();
            if (!recordsViewportRange(first, v.remaining() / 4) || !recordsNonNegativeSizes(hasNegativeSize(v, v.remaining() / 4))) return;
            for (int i = 0, count = v.remaining() / 4; i < count; i++) glViewportIndexedf(first + i, v.get(pos + i * 4), v.get(pos + i * 4 + 1), v.get(pos + i * 4 + 2), v.get(pos + i * 4 + 3));
            return;
        }
        final int count = v.remaining() / 4;
        if (!validViewportRange(first, count)) return;
        if (hasNegativeSize(v, count)) {
            recordError(GL11.GL_INVALID_VALUE);
            return;
        }
        final int pos = v.position();
        final GLContextState glCtx = ctx();
        boolean changed = BYPASS_CACHE || !isCachingEnabled();
        for (int i = 0; i < count; i++) {
            final int at = pos + i * 4;
            changed |= !viewportMatches(glCtx, first + i, v.get(at), v.get(at + 1), v.get(at + 2), v.get(at + 3));
        }
        if (!changed) return;
        beforeUncapturedStateChange();
        for (int i = 0; i < count; i++) {
            final int at = pos + i * 4;
            viewportIndexed(glCtx, first + i, v.get(at), v.get(at + 1), v.get(at + 2), v.get(at + 3));
        }
    }

    public static void glViewportArrayv(int first, float[] v) {
        if (DisplayListManager.isRecording()) {
            if (!recordsViewportRange(first, v.length / 4) || !recordsNonNegativeSizes(hasNegativeSize(v, v.length / 4))) return;
            for (int i = 0, count = v.length / 4; i < count; i++) glViewportIndexedf(first + i, v[i * 4], v[i * 4 + 1], v[i * 4 + 2], v[i * 4 + 3]);
            return;
        }
        if (!validViewportRange(first, v.length / 4)) return;
        glViewportArrayv(first, FloatBuffer.wrap(v));
    }

    public static void glViewportArray(int first, FloatBuffer v) {
        glViewportArrayv(first, v);
    }

    private static boolean scissorMatches(GLContextState glCtx, int index, int x, int y, int width, int height) {
        return scissorValue(glCtx, index, 0) == x && scissorValue(glCtx, index, 1) == y && scissorValue(glCtx, index, 2) == width && scissorValue(glCtx, index, 3) == height;
    }

    private static void storeScissor(GLContextState glCtx, int index, int x, int y, int width, int height) {
        final ArrayStateStack rects = glCtx.scissorRects;
        if (rects.prepareWrite(index)) {
            final ScissorState scissor = glCtx.scissorState;
            rects.setInt(0, scissor.x);
            rects.setInt(1, scissor.y);
            rects.setInt(2, scissor.width);
            rects.setInt(3, scissor.height);
            rects.splitFromFirst(4, maxViewports(glCtx));
        }
        if (index == 0) {
            mod(glCtx.scissorState).setScissor(x, y, width, height);
        } else {
            rects.setInt(index * 4, x);
            rects.setInt(index * 4 + 1, y);
            rects.setInt(index * 4 + 2, width);
            rects.setInt(index * 4 + 3, height);
        }
    }

    private static void scissorIndexed(GLContextState glCtx, int index, int x, int y, int width, int height) {
        final boolean caching = isCachingEnabled();
        if (caching && !BYPASS_CACHE && scissorMatches(glCtx, index, x, y, width, height)) return;
        RENDER_BACKEND.scissorIndexed(index, x, y, width, height);
        if (caching) storeScissor(glCtx, index, x, y, width, height);
    }

    public static void glScissorIndexed(int index, int left, int bottom, int width, int height) {
        final RecordMode recordMode = DisplayListManager.getRecordMode();
        if (recordMode != RecordMode.NONE) {
            DisplayListManager.recordStateCommand(() -> glScissorIndexed(index, left, bottom, width, height));
            if (recordMode == RecordMode.COMPILE) return;
        }
        if (!validViewportRange(index, 1)) return;
        if (width < 0 || height < 0) {
            recordError(GL11.GL_INVALID_VALUE);
            return;
        }
        final GLContextState glCtx = ctx();
        if (isCachingEnabled() && !BYPASS_CACHE && scissorMatches(glCtx, index, left, bottom, width, height)) return;
        beforeUncapturedStateChange();
        scissorIndexed(glCtx, index, left, bottom, width, height);
    }

    public static void glScissorIndexed(int index, IntBuffer v) {
        final int pos = v.position();
        glScissorIndexed(index, v.get(pos), v.get(pos + 1), v.get(pos + 2), v.get(pos + 3));
    }

    public static void glScissorIndexedv(int index, IntBuffer v) {
        glScissorIndexed(index, v);
    }

    public static void glScissorIndexedv(int index, int[] v) {
        glScissorIndexed(index, v[0], v[1], v[2], v[3]);
    }

    public static void glScissorArrayv(int first, IntBuffer v) {
        if (DisplayListManager.isRecording()) {
            final int pos = v.position();
            if (!recordsViewportRange(first, v.remaining() / 4) || !recordsNonNegativeSizes(hasNegativeSize(v, v.remaining() / 4))) return;
            for (int i = 0, count = v.remaining() / 4; i < count; i++) glScissorIndexed(first + i, v.get(pos + i * 4), v.get(pos + i * 4 + 1), v.get(pos + i * 4 + 2), v.get(pos + i * 4 + 3));
            return;
        }
        final int count = v.remaining() / 4;
        if (!validViewportRange(first, count)) return;
        if (hasNegativeSize(v, count)) {
            recordError(GL11.GL_INVALID_VALUE);
            return;
        }
        final int pos = v.position();
        final GLContextState glCtx = ctx();
        boolean changed = BYPASS_CACHE || !isCachingEnabled();
        for (int i = 0; i < count; i++) {
            final int at = pos + i * 4;
            changed |= !scissorMatches(glCtx, first + i, v.get(at), v.get(at + 1), v.get(at + 2), v.get(at + 3));
        }
        if (!changed) return;
        beforeUncapturedStateChange();
        for (int i = 0; i < count; i++) {
            final int at = pos + i * 4;
            scissorIndexed(glCtx, first + i, v.get(at), v.get(at + 1), v.get(at + 2), v.get(at + 3));
        }
    }

    public static void glScissorArrayv(int first, int[] v) {
        if (DisplayListManager.isRecording()) {
            if (!recordsViewportRange(first, v.length / 4) || !recordsNonNegativeSizes(hasNegativeSize(v, v.length / 4))) return;
            for (int i = 0, count = v.length / 4; i < count; i++) glScissorIndexed(first + i, v[i * 4], v[i * 4 + 1], v[i * 4 + 2], v[i * 4 + 3]);
            return;
        }
        if (!validViewportRange(first, v.length / 4)) return;
        glScissorArrayv(first, IntBuffer.wrap(v));
    }

    public static void glScissorArray(int first, IntBuffer v) {
        glScissorArrayv(first, v);
    }

    public static void glLineWidth(float width) {
        rejectExitCapture();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordLineWidth(width);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        final boolean caching = isCachingEnabled();
        if (BYPASS_CACHE || !caching || ctx().lineState.getWidth() != width) {
            if (width <= 0.0f) {
                recordError(GL11.GL_INVALID_VALUE);
                return;
            }
            if (caching) {
                mod(ctx().lineState).setWidth(width);
            }
            RENDER_BACKEND.lineWidth(Math.max(lineWidthMin, Math.min(lineWidthMax, width)));
        }
    }

    static boolean isFace(int face) {
        return face == GL11.GL_FRONT || face == GL11.GL_BACK || face == GL11.GL_FRONT_AND_BACK;
    }

    public static void glCullFace(int mode) {
        ctx().exitCapture.write(ExitStateCapture.CULL_FACE);
        final RecordMode recordMode = DisplayListManager.getRecordMode();
        if (recordMode != RecordMode.NONE) {
            DisplayListManager.recordCullFace(mode);
            if (recordMode == RecordMode.COMPILE) {
                return;
            }
        }
        final boolean caching = isCachingEnabled();
        if (BYPASS_CACHE || !caching || ctx().polygonState.getCullFaceMode() != mode) {
            if (!isFace(mode)) {
                recordError(GL11.GL_INVALID_ENUM);
                return;
            }
            if (ctx().polygonState.getCullFaceMode() != mode) ctx().invalidateModelDrawInputs();
            if (caching) {
                mod(ctx().polygonState).setCullFaceMode(mode);
            }
            RENDER_BACKEND.cullFace(mode);
        }
    }

    public static void glFrontFace(int mode) {
        ctx().exitCapture.write(ExitStateCapture.FRONT_FACE);
        final RecordMode recordMode = DisplayListManager.getRecordMode();
        if (recordMode != RecordMode.NONE) {
            DisplayListManager.recordFrontFace(mode);
            if (recordMode == RecordMode.COMPILE) {
                return;
            }
        }
        final boolean caching = isCachingEnabled();
        if (BYPASS_CACHE || !caching || ctx().polygonState.getFrontFace() != mode) {
            if (mode != GL11.GL_CW && mode != GL11.GL_CCW) {
                recordError(GL11.GL_INVALID_ENUM);
                return;
            }
            if (ctx().polygonState.getFrontFace() != mode) ctx().invalidateModelDrawInputs();
            if (caching) {
                mod(ctx().polygonState).setFrontFace(mode);
            }
            RENDER_BACKEND.frontFace(mode);
        }
    }

    public static void glHint(int target, int hint) {
        rejectExitCapture();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordHint(target, hint);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        final int shift = hintShift(target);
        if (shift < 0 || !isHintMode(hint)) {
            recordError(GL11.GL_INVALID_ENUM);
            return;
        }
        final IntegerStateStack hints = ctx().hintState;
        final int code = hint == GL11.GL_FASTEST ? 1 : hint == GL11.GL_NICEST ? 2 : 0;
        final int packed = hints.getValue() & ~(3 << shift) | code << shift;
        if (packed != hints.getValue()) mod(hints).setValue(packed);
        if (forwardHint(target, RenderSystem.isCoreProfile())) {
            RENDER_BACKEND.hint(target, hint);
        }
    }

    static boolean forwardHint(int target, boolean coreProfile) {
        return coreProfile ? isDriverHint(target) : !isDriverHint(target);
    }

    public static void glLineStipple(int factor, short pattern) {
        rejectExitCapture();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordLineStipple(factor, pattern);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        mod(ctx().lineState).setStippleFactor(factor);
        mod(ctx().lineState).setStipplePattern(pattern);
    }

    public static void glPointSize(float size) {
        rejectExitCapture();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordPointSize(size);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        final boolean caching = isCachingEnabled();
        if (BYPASS_CACHE || !caching || ctx().pointState.getSize() != size) {
            if (size <= 0.0f) {
                recordError(GL11.GL_INVALID_VALUE);
                return;
            }
            if (caching) {
                mod(ctx().pointState).setSize(size);
            }
            RENDER_BACKEND.pointSize(size);
        }
    }

    public static void glPolygonMode(int face, int polygonMode) {
        rejectExitCapture();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordPolygonMode(face, polygonMode);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        if (!isFace(face) || (polygonMode != GL11.GL_POINT && polygonMode != GL11.GL_LINE && polygonMode != GL11.GL_FILL)) {
            recordError(GL11.GL_INVALID_ENUM);
            return;
        }
        // Core profiles require GL_FRONT_AND_BACK even when legacy callers set one face.
        final boolean caching = isCachingEnabled();
        final boolean needsUpdate;
        if (face == GL11.GL_FRONT) {
            needsUpdate = BYPASS_CACHE || !caching || ctx().polygonState.getFrontMode() != polygonMode;
            if (caching && needsUpdate) mod(ctx().polygonState).setFrontMode(polygonMode);
        } else if (face == GL11.GL_BACK) {
            needsUpdate = BYPASS_CACHE || !caching || ctx().polygonState.getBackMode() != polygonMode;
            if (caching && needsUpdate) mod(ctx().polygonState).setBackMode(polygonMode);
        } else { // GL_FRONT_AND_BACK
            needsUpdate = BYPASS_CACHE || !caching || ctx().polygonState.getFrontMode() != polygonMode || ctx().polygonState.getBackMode() != polygonMode;
            if (caching && needsUpdate) {
                mod(ctx().polygonState).setFrontMode(polygonMode);
                mod(ctx().polygonState).setBackMode(polygonMode);
            }
        }
        if (needsUpdate) {
            beforeUncapturedStateChange();
            RENDER_BACKEND.polygonMode(GL11.GL_FRONT_AND_BACK, polygonMode);
        }
    }

    public static void glPolygonOffset(float factor, float units) {
        ctx().exitCapture.write(ExitStateCapture.OFFSET_VALUES);
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordPolygonOffset(factor, units);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        final boolean caching = isCachingEnabled();
        if (BYPASS_CACHE || !caching || ctx().polygonState.getOffsetFactor() != factor || ctx().polygonState.getOffsetUnits() != units) {
            if (ctx().polygonState.getOffsetFactor() != factor || ctx().polygonState.getOffsetUnits() != units) ctx().invalidateModelDrawInputs();
            if (caching) {
                mod(ctx().polygonState).setOffsetFactor(factor);
                mod(ctx().polygonState).setOffsetUnits(units);
            }
            RENDER_BACKEND.polygonOffset(factor, units);
        }
    }

    public static void glScissor(int x, int y, int width, int height) {
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordScissor(x, y, width, height);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        if (width < 0 || height < 0) {
            recordError(GL11.GL_INVALID_VALUE);
            return;
        }
        beforeUncapturedStateChange();
        RENDER_BACKEND.scissor(x, y, width, height);
        if (isCachingEnabled()) {
            mod(ctx().scissorState).setScissor(x, y, width, height);
            ctx().scissorRects.unsplit(ctx());
        }
    }

    public static void glClipPlane(int plane, DoubleBuffer equation) {
        rejectExitCapture();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            final int pos = equation.position();
            DisplayListManager.recordClipPlane(plane, equation.get(pos), equation.get(pos + 1), equation.get(pos + 2), equation.get(pos + 3));
            if (mode == RecordMode.COMPILE) return;
        }
        final int index = plane - GL11.GL_CLIP_PLANE0;
        if (index < 0 || index >= MAX_CLIP_PLANES) {
            recordError(GL11.GL_INVALID_ENUM);
            return;
        }
        final int pos = equation.position();
        beforeUncapturedStateChange();
        ctx().clipPlaneState.beforeModify();
        ctx().clipPlaneState.setPlane(index, equation.get(pos), equation.get(pos + 1), equation.get(pos + 2), equation.get(pos + 3), ctx().modelViewMatrix);
        ctx().clipPlaneGeneration++;
    }

    public static void glCullFace(GlStateManager.CullFace cullFace) {
        glCullFace(cullFace.mode);
    }

    public static void glGetClipPlane(int plane, DoubleBuffer equation) {
        rejectExitCapture();
            final int index = plane - GL11.GL_CLIP_PLANE0;
            if (index < 0 || index >= MAX_CLIP_PLANES) return;
            ctx().clipPlaneState.getEyePlane(index, equation);
        }

    public static void enableScissorTest() {
            final RecordMode mode = DisplayListManager.getRecordMode();
            if (mode != RecordMode.NONE) {
                DisplayListManager.recordEnable(GL11.GL_SCISSOR_TEST);
                if (mode == RecordMode.COMPILE) {
                    return;
                }
            }
            setScissorEnabled(true);
        }

    public static void disableScissorTest() {
            final RecordMode mode = DisplayListManager.getRecordMode();
            if (mode != RecordMode.NONE) {
                DisplayListManager.recordDisable(GL11.GL_SCISSOR_TEST);
                if (mode == RecordMode.COMPILE) {
                    return;
                }
            }
            setScissorEnabled(false);
        }

    private static void setScissorEnabled(boolean enabled) {
        final GLContextState glCtx = ctx();
        if (glCtx.scissorEnables.hasOverrides()) {
            beforeUncapturedStateChange();
            glCtx.scissorEnables.resetOverrides();
            glCtx.scissorTest.setUnknownState();
        }
        glCtx.scissorTest.setEnabled(enabled);
    }

    public static void enableCull() {
            final RecordMode mode = DisplayListManager.getRecordMode();
            if (mode != RecordMode.NONE) {
                DisplayListManager.recordEnable(GL11.GL_CULL_FACE);
                if (mode == RecordMode.COMPILE) {
                    return;
                }
            }
            ctx().cullState.enable();
        }

    public static void disableCull() {
            final RecordMode mode = DisplayListManager.getRecordMode();
            if (mode != RecordMode.NONE) {
                DisplayListManager.recordDisable(GL11.GL_CULL_FACE);
                if (mode == RecordMode.COMPILE) {
                    return;
                }
            }
            ctx().cullState.disable();
        }

    public static void glPolygonOffsetClamp(float factor, float units, float clamp) {
            if (clamp == 0.0f) {
                glPolygonOffset(factor, units);
                return;
            }
            if (DisplayListManager.isRecording()) {
                throw new UnsupportedOperationException("glPolygonOffsetClamp in display lists not yet implemented - if you see this, please report!");
            }
            ctx().exitCapture.write(ExitStateCapture.OFFSET_VALUES);
            final boolean caching = isCachingEnabled();
            if (BYPASS_CACHE || !caching || ctx().polygonState.getOffsetFactor() != factor || ctx().polygonState.getOffsetUnits() != units || ctx().polygonState.getOffsetClamp() != clamp) {
                if (ctx().polygonState.getOffsetFactor() != factor || ctx().polygonState.getOffsetUnits() != units || ctx().polygonState.getOffsetClamp() != clamp) ctx().invalidateModelDrawInputs();
                if (caching) {
                    mod(ctx().polygonState).setOffsetFactor(factor);
                    mod(ctx().polygonState).setOffsetUnits(units);
                    mod(ctx().polygonState).setOffsetClamp(clamp);
                }
                RENDER_BACKEND.polygonOffsetClamp(factor, units, clamp);
            }
        }

    public static boolean anyClipPlaneEnabled() {
            return ctx().clipPlaneEnabledMask != 0;
        }

    public static boolean anyClipPlaneEnabled(GLContextState glCtx) {
        return glCtx.clipPlaneEnabledMask != 0;
    }

    public static boolean clipEmulationActive() {
        return RenderSystem.isClipDistanceEmulated() && anyClipPlaneEnabled();
    }

    public static void glSampleCoverage(float value, boolean invert) {
        rejectExitCapture();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordStateCommand(() -> glSampleCoverage(value, invert));
            if (mode == RecordMode.COMPILE) return;
        }
        final float clamped = Math.clamp(value, 0.0f, 1.0f);
        final ArrayStateStack state = ctx().sampleCoverage;
        final int inversion = invert ? 1 : 0;
        final boolean caching = isCachingEnabled();
        if (caching && Float.compare(state.getFloat(0), clamped) == 0 && state.getInt(1) == inversion) return;
        beforeUncapturedStateChange();
        RENDER_BACKEND.sampleCoverage(clamped, invert);
        if (caching) {
            state.beforeModify();
            state.setFloat(0, clamped);
            state.setInt(1, inversion);
        }
    }

    public static void glPolygonStipple(ByteBuffer pattern) {
            guardUnsupportedFFP("glPolygonStipple", "glPolygonStipple is not available in GL 3.3 core profile.");
        }

    public static IntegerStateStack getShadeModelState() {
            return ctx().shadeModelState;
        }

    public static BooleanStateStack getScissorTest() {
            return ctx().scissorTest;
        }

    public static BooleanStateStack getCullState() {
            return ctx().cullState;
        }

    public static BooleanStateStack getDitherState() {
            return ctx().ditherState;
        }

    public static BooleanStateStack getLineSmoothState() {
            return ctx().lineSmoothState;
        }

    public static BooleanStateStack getLineStippleState() {
            return ctx().lineStippleState;
        }

    public static BooleanStateStack getPointSmoothState() {
            return ctx().pointSmoothState;
        }

    public static BooleanStateStack getPolygonSmoothState() {
            return ctx().polygonSmoothState;
        }

    public static BooleanStateStack getPolygonStippleState() {
            return ctx().polygonStippleState;
        }

    public static BooleanStateStack getMultisampleState() {
            return ctx().multisampleState;
        }

    public static BooleanStateStack getSampleAlphaToCoverageState() {
            return ctx().sampleAlphaToCoverageState;
        }

    public static BooleanStateStack getSampleAlphaToOneState() {
            return ctx().sampleAlphaToOneState;
        }

    public static BooleanStateStack getSampleCoverageState() {
            return ctx().sampleCoverageState;
        }

    public static BooleanStateStack getPolygonOffsetPointState() {
            return ctx().polygonOffsetPointState;
        }

    public static BooleanStateStack getPolygonOffsetLineState() {
            return ctx().polygonOffsetLineState;
        }

    public static BooleanStateStack getPolygonOffsetFillState() {
            return ctx().polygonOffsetFillState;
        }

    public static LineStateStack getLineState() {
            return ctx().lineState;
        }

    public static PointStateStack getPointState() {
            return ctx().pointState;
        }

    public static IntegerStateStack getHintState() {
            return ctx().hintState;
        }

    public static BooleanStateStack getPointSpriteState() {
            return ctx().pointSpriteState;
        }

    public static BooleanStateStack getEdgeFlagState() {
            return ctx().edgeFlagState;
        }

    public static PolygonStateStack getPolygonState() {
            return ctx().polygonState;
        }

    public static BooleanStateStack getAutoNormalState() {
            return ctx().autoNormalState;
        }

    public static BooleanStateStack getMap1Color4State() {
            return ctx().map1Color4State;
        }

    public static BooleanStateStack getMap1IndexState() {
            return ctx().map1IndexState;
        }

    public static BooleanStateStack getMap1NormalState() {
            return ctx().map1NormalState;
        }

    public static BooleanStateStack getMap1TextureCoord1State() {
            return ctx().map1TextureCoord1State;
        }

    public static BooleanStateStack getMap1TextureCoord2State() {
            return ctx().map1TextureCoord2State;
        }

    public static BooleanStateStack getMap1TextureCoord3State() {
            return ctx().map1TextureCoord3State;
        }

    public static BooleanStateStack getMap1TextureCoord4State() {
            return ctx().map1TextureCoord4State;
        }

    public static BooleanStateStack getMap1Vertex3State() {
            return ctx().map1Vertex3State;
        }

    public static BooleanStateStack getMap1Vertex4State() {
            return ctx().map1Vertex4State;
        }

    public static BooleanStateStack getMap2Color4State() {
            return ctx().map2Color4State;
        }

    public static BooleanStateStack getMap2IndexState() {
            return ctx().map2IndexState;
        }

    public static BooleanStateStack getMap2NormalState() {
            return ctx().map2NormalState;
        }

    public static BooleanStateStack getMap2TextureCoord1State() {
            return ctx().map2TextureCoord1State;
        }

    public static BooleanStateStack getMap2TextureCoord2State() {
            return ctx().map2TextureCoord2State;
        }

    public static BooleanStateStack getMap2TextureCoord3State() {
            return ctx().map2TextureCoord3State;
        }

    public static BooleanStateStack getMap2TextureCoord4State() {
            return ctx().map2TextureCoord4State;
        }

    public static BooleanStateStack getMap2Vertex3State() {
            return ctx().map2Vertex3State;
        }

    public static BooleanStateStack getMap2Vertex4State() {
            return ctx().map2Vertex4State;
        }

    public static BooleanStateStack[] getClipPlaneStates() {
            return ctx().clipPlaneStates;
        }

    public static ClipPlaneState getClipPlaneState() {
            return ctx().clipPlaneState;
        }

    public static ViewPortStateStack getViewportState() {
            return ctx().viewportState;
        }

    public static ScissorStateStack getScissorState() {
            return ctx().scissorState;
        }
}

package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizon.gtnhlib.client.renderer.DirectTessellator;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormat;
import com.gtnewhorizons.angelica.glsm.DisplayListManager.RecordMode;
import com.gtnewhorizons.angelica.glsm.backend.GLDebugMessageListener;
import com.gtnewhorizons.angelica.glsm.debug.GLSMDebug;
import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebug;
import com.gtnewhorizons.angelica.glsm.ffp.FfpExtendedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.VAOManager;
import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.hooks.GpuCommandType;
import com.gtnewhorizons.angelica.glsm.hooks.LineDrawHandler;
import com.gtnewhorizons.angelica.glsm.recording.CommandRecorder;
import com.gtnewhorizons.angelica.glsm.recording.CompiledDisplayList;
import com.gtnewhorizons.angelica.glsm.recording.ImmediateModeRecorder;
import com.gtnewhorizons.angelica.glsm.recording.commands.IndexedDrawCapture;
import com.gtnewhorizons.angelica.glsm.streaming.LineQuads;
import com.gtnewhorizons.angelica.glsm.streaming.TessellatorStreamingDrawer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.KHRDebugCallback;

import java.nio.Buffer;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;
import java.nio.charset.StandardCharsets;
import java.util.function.Supplier;

import static com.gtnewhorizons.angelica.glsm.GLStateManager.FFP_WARN_ON_UNSUPPORTED;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.beforeUncapturedStateChange;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.isCachingEnabled;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.recordError;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.LOGGER;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.PIXELTRANSFER_MSG;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.ctx;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.displayListIdAllocator;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.initConfig;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.isVBOBound;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.preDrawFFP;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.prepareClientArrays;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.prepareWideLineEmulation;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.recordGpuCommand;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.rejectExitCapture;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.selectWarned;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.setLineStippleActive;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.wideLineEmulationEnabled;
import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

public final class GLSMDraws {

    private static final class PackLineDraw {
        private final ByteBuffer packed;
        private final VertexFormat format;
        private final int vertexCount;

        private PackLineDraw(ByteBuffer packed, VertexFormat format, int vertexCount) {
            this.packed = packed;
            this.format = format;
            this.vertexCount = vertexCount;
        }
    }

    private GLSMDraws() {}

    /** Number of draw submissions issued through GLSM. */
    public static long drawCalls;
    public static long convertReadbackBytes;
    public static long convertRotatedBytes;

    public static boolean leaveOutUnbuiltDraws(boolean leaveOut) {
        final GLContextState context = ctx();
        final boolean before = context.leavesOutUnbuiltDraws;
        context.leavesOutUnbuiltDraws = leaveOut;
        return before;
    }

    public static boolean preparesDraws() { return RENDER_BACKEND.preparesDraws(); }

    public static void prepareDraw(int mode) {
        final GLContextState context = ctx();
        preDraw(context, mode);
        RENDER_BACKEND.prepareDraw(ConvertedDraws.issuedMode(context, mode));
    }

    /** Returns the backend's fixed provoking convention, or zero when the convention can be changed. */
    public static int fixedProvokingVertex() {
        return ProvokingVertexEmulation.FIXED_PROVOKING_VERTEX;
    }

    public static void glPatchParameteri(int pname, int value) {
        rejectExitCapture();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordStateCommand(() -> glPatchParameteri(pname, value));
            if (mode == RecordMode.COMPILE) return;
        }
        if (pname != GL40.GL_PATCH_VERTICES) {
            recordError(GL11.GL_INVALID_ENUM);
            return;
        }
        final GLContextState glCtx = ctx();
        if (glCtx.maxPatchVertices < 0) {
            glCtx.maxPatchVertices = RENDER_BACKEND.getInteger(GL40.GL_MAX_PATCH_VERTICES);
        }
        if (value < 1 || value > glCtx.maxPatchVertices) {
            recordError(GL11.GL_INVALID_VALUE);
            return;
        }
        if (isCachingEnabled() && glCtx.patchVertices == value) return;
        beforeUncapturedStateChange();
        applyPatchVertices(value);
    }

    /** Temporary draw state must not record display-list commands or flush another batch mid-submission. */
    static void applyPatchVertices(int value) {
        RENDER_BACKEND.patchParameteri(GL40.GL_PATCH_VERTICES, value);
        if (isCachingEnabled()) ctx().patchVertices = value;
    }

    static float[] patchLevels(GLContextState glCtx, int pname) {
        return switch (pname) {
            case GL40.GL_PATCH_DEFAULT_OUTER_LEVEL -> glCtx.patchDefaultOuterLevel;
            case GL40.GL_PATCH_DEFAULT_INNER_LEVEL -> glCtx.patchDefaultInnerLevel;
            default -> null;
        };
    }

    public static void glPatchParameterfv(int pname, FloatBuffer values) {
        rejectExitCapture();
        final GLContextState glCtx = ctx();
        final float[] levels = patchLevels(glCtx, pname);
        if (levels == null) {
            recordError(GL11.GL_INVALID_ENUM);
            return;
        }
        if (values.remaining() < levels.length) {
            recordError(GL11.GL_INVALID_VALUE);
            return;
        }
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            final float[] saved = new float[levels.length];
            values.get(values.position(), saved);
            DisplayListManager.recordStateCommand(() -> glPatchParameterfv(pname, saved));
            if (mode == RecordMode.COMPILE) return;
        }
        final boolean caching = isCachingEnabled();
        boolean same = caching;
        for (int i = 0; i < levels.length && same; i++) same = Float.compare(levels[i], values.get(values.position() + i)) == 0;
        if (same) return;
        beforeUncapturedStateChange();
        RENDER_BACKEND.patchParameterfv(pname, values);
        if (caching) values.get(values.position(), levels);
    }

    public static void glPatchParameterfv(int pname, float[] values) {
        final FloatBuffer scratch = ctx().patchLevelScratch;
        scratch.clear().put(values, 0, Math.min(values.length, scratch.capacity())).flip();
        glPatchParameterfv(pname, scratch);
    }

    public static void glPatchParameter(int pname, FloatBuffer values) {
        glPatchParameterfv(pname, values);
    }

    static void replayPatchParameters(GLContextState glCtx) {
        if (glCtx.patchVertices != 3) RENDER_BACKEND.patchParameteri(GL40.GL_PATCH_VERTICES, glCtx.patchVertices);
        replayPatchLevels(glCtx, GL40.GL_PATCH_DEFAULT_OUTER_LEVEL, glCtx.patchDefaultOuterLevel);
        replayPatchLevels(glCtx, GL40.GL_PATCH_DEFAULT_INNER_LEVEL, glCtx.patchDefaultInnerLevel);
    }

    private static void replayPatchLevels(GLContextState glCtx, int pname, float[] levels) {
        for (float level : levels) {
            if (level != 1) {
                final FloatBuffer scratch = glCtx.patchLevelScratch;
                scratch.clear().put(levels).flip();
                RENDER_BACKEND.patchParameterfv(pname, scratch);
                return;
            }
        }
    }

    private static boolean drawsConvertedClientElements(int mode, int count, int type, Buffer indices, long availableBytes) {
        final GLContextState glCtx = ctx();
        if (!ConvertedDraws.convertsClientElements(glCtx, mode, type)) return false;
        if (ConvertedDraws.rejectsNegative(count)) return true;
        if (glCtx.vaos.boundEBO != 0) {
            recordError(GL11.GL_INVALID_OPERATION);
        } else if (!indices.isDirect() || (long) count * GLTypes.sizeBytes(type) > availableBytes) {
            recordError(GL11.GL_INVALID_VALUE);
        } else {
            ConvertedDraws.drawClientElements(glCtx, ConvertedDraws.DrawKind.PLAIN, mode, count, type, MemoryUtilities.memAddress(indices), 0, 1);
        }
        return true;
    }

    private static boolean drawsConvertedElements(ConvertedDraws.DrawKind kind, int mode, int count, int type, long indices, int baseVertex, int primcount) {
        final GLContextState glCtx = ctx();
        final ConvertedDraws.ElementPlan plan = ConvertedDraws.planElements(glCtx, mode, type, indices);
        if (plan == ConvertedDraws.ElementPlan.FORWARD) return false;
        if (ConvertedDraws.rejectsNegative(count) || ConvertedDraws.rejectsNegative(primcount)) return true;
        if (plan == ConvertedDraws.ElementPlan.CLIENT) {
            recordError(GL11.GL_INVALID_OPERATION);
        } else {
            ConvertedDraws.drawElements(glCtx, kind, mode, count, type, indices, baseVertex, primcount);
        }
        return true;
    }

    private static boolean drawsConvertedArrays(int mode, int first, int count, int primcount, boolean instanced) {
        final GLContextState glCtx = ctx();
        if (!ConvertedDraws.convertsMode(glCtx, mode)) return false;
        if (!ConvertedDraws.rejectsNegative(first) && !ConvertedDraws.rejectsNegative(count) && !ConvertedDraws.rejectsNegative(primcount)) {
            ConvertedDraws.drawArrays(glCtx, mode, first, count, primcount, instanced);
        }
        return true;
    }

    /** Submits an already prepared VBO without running input setup or draw hooks a second time. */
    public static void drawPreparedArrays(int mode, int first, int count, boolean singleQuadFastPath) {
        if (ctx().effectiveProgramPatches) {
            if (drawsConvertedArrays(mode, first, count, 1, false)) return;
            try (var patch = TessellationState.forDraw(mode)) {
                RENDER_BACKEND.drawArrays(patch.mode(mode), first, count);
            }
            return;
        }
        switch (mode) {
            case GL11.GL_QUADS -> {
                if (singleQuadFastPath) RENDER_BACKEND.drawArrays(GL11.GL_TRIANGLE_FAN, first, 4);
                else QuadConverter.drawQuadsAsTriangles(first, count);
            }
            case GL11.GL_QUAD_STRIP -> RENDER_BACKEND.drawArrays(GL11.GL_TRIANGLE_STRIP, first, count & ~1);
            case GL11.GL_POLYGON -> RENDER_BACKEND.drawArrays(GL11.GL_TRIANGLE_FAN, first, count);
            default -> RENDER_BACKEND.drawArrays(mode, first, count);
        }
    }

    /** A single multi-draw submission may cover several draw calls. */
    public static void countDraws(int count) {
        if (BatchStateGuard.drawCounter != null && !BatchStateGuard.isSuspended() && GLStateManager.isMainThread()) {
            BatchStateGuard.drawCounter.accept(count);
        }
        drawCalls += count;
    }

    public static void glBegin(int mode) {
        rejectExitCapture();
        final boolean recording = DisplayListManager.isRecording();
        if (!recording) BatchStateGuard.beforeDraw();
        ctx().unit23TexCoordSetDuringDraw = false;
        if (recording) {
            ImmediateModeRecorder.begin(mode);
            return;
        }
        ImmediateModeRecorder.beginLive(mode);
    }

    public static void glEnd() {
        rejectExitCapture();
        if (DisplayListManager.isRecording()) {
            final DirectTessellator result = ImmediateModeRecorder.end();
            if (result != null) {
                if (DisplayListManager.isCompileAndExecute() && initConfig != null && initConfig.getDirectDrawer() != null) {
                    DisplayListManager.flushMatrix();
                    final var recorder = DisplayListManager.pauseRecording();
                    if (GLSMPerfDebug.isEnabled()) {
                        GLSMPerfDebug.count(GLSMPerfDebug.Source.DIRECT_COMPILE_EXECUTE);
                    }
                    initConfig.getDirectDrawer().accept(result);
                    DisplayListManager.resumeRecording(recorder);
                }
                DisplayListManager.addImmediateModeDraw(result);
            }
            return;
        }
        final DirectTessellator result = ImmediateModeRecorder.end();
        if (result != null && initConfig != null && initConfig.getDirectDrawer() != null) {
            if (GLSMPerfDebug.isEnabled()) {
                GLSMPerfDebug.count(GLSMPerfDebug.Source.DIRECT_LIVE_IMMEDIATE);
            }
            initConfig.getDirectDrawer().accept(result);
        }
    }

    public static void glVertex2f(float x, float y) {
        if (DisplayListManager.isRecording() || ImmediateModeRecorder.isDrawing()) {
            ImmediateModeRecorder.vertex(x, y, 0.0f);
        }
    }

    public static void glVertex3f(float x, float y, float z) {
        if (DisplayListManager.isRecording() || ImmediateModeRecorder.isDrawing()) {
            ImmediateModeRecorder.vertex(x, y, z);
        }
    }

    public static void glDrawElements(int mode, ByteBuffer indices) {
        rejectExitCapture();
        if (DepthEcho.skipsCall()) return;
        BatchStateGuard.beforePhysicalDraw();
        countDraws(1);
        CommandRecorder savedRecorder = null;
        final RecordMode recordMode = DisplayListManager.getRecordMode();
        if (recordMode != RecordMode.NONE) {
            final IndexedDrawCapture capture = IndexedDrawCapture.createFromClientIndices(mode, indices.remaining(), GL11.GL_UNSIGNED_BYTE, MemoryUtilities.memAddress(indices), indices.remaining());
            if (capture != null) {
                DisplayListManager.recordIndexedDrawCapture(capture);
            }
            if (recordMode == RecordMode.COMPILE) {
                return;
            }
            savedRecorder = DisplayListManager.pauseRecording();
        } else if (FeedbackManager.isFeedbackMode()) {
            FeedbackManager.processDrawElements(mode, indices);
            return;
        }
        try {
            prepareWideLineEmulation(mode);
            if (LineQuads.segmentCount(mode, indices.remaining()) > 0 && tryDrawIndexedPackLines(() -> ImmediateModeRecorder.processDrawElementsFromAttribs(mode, indices.remaining(), GL11.GL_UNSIGNED_BYTE, MemoryUtilities.memAddress(indices)))) {
                return;
            }
            if (widensLineDraw(mode, indices.remaining())) {
                drawLinesAsQuads(ctx(), ImmediateModeRecorder.processDrawElementsFromAttribs(mode, indices.remaining(), GL11.GL_UNSIGNED_BYTE, MemoryUtilities.memAddress(indices)));
                return;
            }
            preDrawFFP();
            prepareClientArrays();
            if (GLSMDebug.isEnabled()) {
                GLSMDebug.logDrawElements("byte-buffer", mode, indices.remaining(), GL11.GL_UNSIGNED_BYTE, -1L);
            }
            recordGpuCommand(GpuCommandType.DRAW_ELEMENTS, mode, indices.remaining());
            if (drawsConvertedClientElements(mode, indices.remaining(), GL11.GL_UNSIGNED_BYTE, indices, indices.remaining())) return;
            try (var patch = TessellationState.forDraw(mode)) {
                RENDER_BACKEND.drawElements(patch.mode(mode), indices);
            }
        } finally {
            if (savedRecorder != null) {
                DisplayListManager.resumeRecording(savedRecorder);
            }
        }
    }

    public static void glDrawElements(int mode, IntBuffer indices) {
        rejectExitCapture();
        if (DepthEcho.skipsCall()) return;
        BatchStateGuard.beforePhysicalDraw();
        countDraws(1);
        CommandRecorder savedRecorder = null;
        final RecordMode recordMode = DisplayListManager.getRecordMode();
        if (recordMode != RecordMode.NONE) {
            final IndexedDrawCapture capture = IndexedDrawCapture.createFromClientIndices(mode, indices.remaining(), GL11.GL_UNSIGNED_INT, MemoryUtilities.memAddress(indices), (long) indices.remaining() << 2);
            if (capture != null) {
                DisplayListManager.recordIndexedDrawCapture(capture);
            }
            if (recordMode == RecordMode.COMPILE) {
                return;
            }
            savedRecorder = DisplayListManager.pauseRecording();
        } else if (FeedbackManager.isFeedbackMode()) {
            FeedbackManager.processDrawElements(mode, indices);
            return;
        }
        try {
            prepareWideLineEmulation(mode);
            if (LineQuads.segmentCount(mode, indices.remaining()) > 0 && tryDrawIndexedPackLines(() -> ImmediateModeRecorder.processDrawElementsFromAttribs(mode, indices.remaining(), GL11.GL_UNSIGNED_INT, MemoryUtilities.memAddress(indices)))) {
                return;
            }
            if (widensLineDraw(mode, indices.remaining())) {
                drawLinesAsQuads(ctx(), ImmediateModeRecorder.processDrawElementsFromAttribs(mode, indices.remaining(), GL11.GL_UNSIGNED_INT, MemoryUtilities.memAddress(indices)));
                return;
            }
            preDrawFFP();
            prepareClientArrays();
            if (GLSMDebug.isEnabled()) {
                GLSMDebug.logDrawElements("int-buffer", mode, indices.remaining(), GL11.GL_UNSIGNED_INT, -1L);
            }
            recordGpuCommand(GpuCommandType.DRAW_ELEMENTS, mode, indices.remaining());
            if (drawsConvertedClientElements(mode, indices.remaining(), GL11.GL_UNSIGNED_INT, indices, (long) indices.remaining() << 2)) return;
            try (var patch = TessellationState.forDraw(mode)) {
                RENDER_BACKEND.drawElements(patch.mode(mode), indices);
            }
        } finally {
            if (savedRecorder != null) {
                DisplayListManager.resumeRecording(savedRecorder);
            }
        }
    }

    public static void glDrawElements(int mode, ShortBuffer indices) {
        rejectExitCapture();
        if (DepthEcho.skipsCall()) return;
        BatchStateGuard.beforePhysicalDraw();
        countDraws(1);
        CommandRecorder savedRecorder = null;
        final RecordMode recordMode = DisplayListManager.getRecordMode();
        if (recordMode != RecordMode.NONE) {
            final IndexedDrawCapture capture = IndexedDrawCapture.createFromClientIndices(mode, indices.remaining(), GL11.GL_UNSIGNED_SHORT, MemoryUtilities.memAddress(indices), (long) indices.remaining() << 1);
            if (capture != null) {
                DisplayListManager.recordIndexedDrawCapture(capture);
            }
            if (recordMode == RecordMode.COMPILE) {
                return;
            }
            savedRecorder = DisplayListManager.pauseRecording();
        } else if (FeedbackManager.isFeedbackMode()) {
            FeedbackManager.processDrawElements(mode, indices);
            return;
        }
        try {
            prepareWideLineEmulation(mode);
            if (LineQuads.segmentCount(mode, indices.remaining()) > 0 && tryDrawIndexedPackLines(() -> ImmediateModeRecorder.processDrawElementsFromAttribs(mode, indices.remaining(), GL11.GL_UNSIGNED_SHORT, MemoryUtilities.memAddress(indices)))) {
                return;
            }
            if (widensLineDraw(mode, indices.remaining())) {
                drawLinesAsQuads(ctx(), ImmediateModeRecorder.processDrawElementsFromAttribs(mode, indices.remaining(), GL11.GL_UNSIGNED_SHORT, MemoryUtilities.memAddress(indices)));
                return;
            }
            preDrawFFP();
            prepareClientArrays();
            if (GLSMDebug.isEnabled()) {
                GLSMDebug.logDrawElements("short-buffer", mode, indices.remaining(), GL11.GL_UNSIGNED_SHORT, -1L);
            }
            recordGpuCommand(GpuCommandType.DRAW_ELEMENTS, mode, indices.remaining());
            if (drawsConvertedClientElements(mode, indices.remaining(), GL11.GL_UNSIGNED_SHORT, indices, (long) indices.remaining() << 1)) return;
            try (var patch = TessellationState.forDraw(mode)) {
                RENDER_BACKEND.drawElements(patch.mode(mode), indices);
            }
        } finally {
            if (savedRecorder != null) {
                DisplayListManager.resumeRecording(savedRecorder);
            }
        }
    }

    public static void glDrawElements(int mode, int count, int type, ByteBuffer indices) {
        rejectExitCapture();
        if (DepthEcho.skipsCall()) return;
        BatchStateGuard.beforePhysicalDraw();
        countDraws(1);
        CommandRecorder savedRecorder = null;
        final RecordMode recordMode = DisplayListManager.getRecordMode();
        if (recordMode != RecordMode.NONE) {
            final IndexedDrawCapture capture = IndexedDrawCapture.createFromClientIndices(mode, count, type, MemoryUtilities.memAddress(indices), indices.remaining());
            if (capture != null) {
                DisplayListManager.recordIndexedDrawCapture(capture);
            }
            if (recordMode == RecordMode.COMPILE) {
                return;
            }
            savedRecorder = DisplayListManager.pauseRecording();
        } else if (FeedbackManager.isFeedbackMode()) {
            FeedbackManager.processDrawElements(mode, count, type, indices);
            return;
        }
        try {
            prepareWideLineEmulation(mode);
            if (LineQuads.segmentCount(mode, count) > 0 && tryDrawIndexedPackLines(() -> ImmediateModeRecorder.processDrawElementsFromAttribs(mode, count, type, MemoryUtilities.memAddress(indices)))) {
                return;
            }
            if (widensLineDraw(mode, count)) {
                drawLinesAsQuads(ctx(), ImmediateModeRecorder.processDrawElementsFromAttribs(mode, count, type, MemoryUtilities.memAddress(indices)));
                return;
            }
            preDrawFFP();
            prepareClientArrays();
            if (GLSMDebug.isEnabled()) {
                GLSMDebug.logDrawElements("typed-byte-buffer", mode, count, type, -1L);
            }
            recordGpuCommand(GpuCommandType.DRAW_ELEMENTS, mode, count);
            if (drawsConvertedClientElements(mode, count, type, indices, indices.remaining())) return;
            try (var patch = TessellationState.forDraw(mode)) {
                RENDER_BACKEND.drawElements(patch.mode(mode), count, type, indices);
            }
        } finally {
            if (savedRecorder != null) {
                DisplayListManager.resumeRecording(savedRecorder);
            }
        }
    }

    public static void glDrawElements(int mode, int count, ByteBuffer indices) {
        GLSMDraws.glDrawElements(mode, count, GL11.GL_UNSIGNED_BYTE, indices);
    }

    public static void glDrawElements(int mode, int indices_count, int type, long indices_buffer_offset) {
        rejectExitCapture();
        if (DepthEcho.skipsCall()) return;
        BatchStateGuard.beforePhysicalDraw();
        countDraws(1);
        CommandRecorder savedRecorder = null;
        final RecordMode recordMode = DisplayListManager.getRecordMode();
        if (recordMode != RecordMode.NONE) {
            // A VAO is always bound post-init (glBindVertexArray(0) redirects to the default
            // VAO), so EBO-backed draws are baked via IndexedDrawCapture. When baking is not
            // possible fall back to Actinium's immediate-mode VBO tessellation.
            final IndexedDrawCapture capture = IndexedDrawCapture.create(mode, indices_count, type, indices_buffer_offset, ctx().vaos.boundEBO);
            if (capture != null) {
                DisplayListManager.recordIndexedDrawCapture(capture);
            } else if (isVBOBound() || ctx().vaos.hasVBOBoundAttrib()) {
                final DirectTessellator result = ImmediateModeRecorder.processDrawElementsFromVBO(mode, indices_count, type, indices_buffer_offset, ctx().vaos.boundEBO);
                if (result != null) {
                    DisplayListManager.addImmediateModeDraw(result);
                }
            }
            if (recordMode == RecordMode.COMPILE) {
                return;
            }
            savedRecorder = DisplayListManager.pauseRecording();
        } else if (FeedbackManager.isFeedbackMode()) {
            FeedbackManager.processDrawElements(mode, indices_count, type, indices_buffer_offset);
            return;
        }
        try {
            prepareWideLineEmulation(mode);
            if (LineQuads.segmentCount(mode, indices_count) > 0 && tryDrawIndexedPackLines(() -> lineElementsFromBuffer(mode, indices_count, type, indices_buffer_offset))) {
                return;
            }
            if (widensLineDraw(mode, indices_count)) {
                drawLinesAsQuads(ctx(), lineElementsFromBuffer(mode, indices_count, type, indices_buffer_offset));
                return;
            }
            final boolean ffpExt = FfpExtendedAttribs.maybeBindIndexed(ctx(), mode, indices_count, type, indices_buffer_offset);
            try {
                preDrawFFP();
                prepareClientArrays();
                if (GLSMDebug.isEnabled()) {
                    GLSMDebug.logDrawElements("ebo-offset", mode, indices_count, type, indices_buffer_offset);
                }
                recordGpuCommand(GpuCommandType.DRAW_ELEMENTS, mode, indices_count);
                if (drawsConvertedElements(ConvertedDraws.DrawKind.PLAIN, mode, indices_count, type, indices_buffer_offset, 0, 1)) return;
                try (var patch = TessellationState.forDraw(mode)) {
                    RENDER_BACKEND.drawElements(patch.mode(mode), indices_count, type, indices_buffer_offset);
                }
            } finally {
                if (ffpExt) FfpExtendedAttribs.unbind();
            }
        } finally {
            if (savedRecorder != null) {
                DisplayListManager.resumeRecording(savedRecorder);
            }
        }
    }

    public static void glDrawArrays(int mode, int first, int count) {
        rejectExitCapture();
        if (DepthEcho.skipsCall()) return;
        BatchStateGuard.beforePhysicalDraw();
        countDraws(1);
        CommandRecorder savedRecorder = null;
        final RecordMode recordMode = DisplayListManager.getRecordMode();
        if (recordMode != RecordMode.NONE) {
            final DirectTessellator result = ImmediateModeRecorder.processDrawArraysFromAttribs(mode, first, count);
            if (result != null) {
                DisplayListManager.addImmediateModeDraw(result);
            }
            if (recordMode == RecordMode.COMPILE) {
                return;
            }
            savedRecorder = DisplayListManager.pauseRecording();
        } else if (FeedbackManager.isFeedbackMode()) {
            FeedbackManager.processDrawArrays(mode, first, count);
            return;
        }
        try {
            prepareWideLineEmulation(mode);
            if (LineQuads.segmentCount(mode, count) > 0 && tryDrawPackLines(
                () -> ImmediateModeRecorder.processDrawArraysFromAttribs(mode, first, count))) {
                return;
            }
            if (widensLineDraw(mode, count)) {
                drawLinesAsQuads(ctx(), ImmediateModeRecorder.processDrawArraysFromAttribs(mode, first, count));
                return;
            }
            final boolean ffpExt = FfpExtendedAttribs.maybeBind(ctx(), mode, first, count);
            try {
                preDrawFFP();
                prepareClientArrays(first, count);
                if (GLSMDebug.isEnabled()) {
                    GLSMDebug.logDrawArrays("draw-arrays", mode, first, count);
                }
                recordGpuCommand(GpuCommandType.DRAW_ARRAYS, mode, count);
                if (!drawsConvertedArrays(mode, first, count, 1, false)) {
                    try (var patch = TessellationState.forDraw(mode)) {
                        RENDER_BACKEND.drawArrays(patch.mode(mode), first, count);
                    }
                }
            } finally {
                if (ffpExt) FfpExtendedAttribs.unbind();
            }
        } finally {
            if (savedRecorder != null) DisplayListManager.resumeRecording(savedRecorder);
        }
    }

    public static void glNewList(int list, int mode) {
        DeferredTextureBinding.consume();
        rejectExitCapture();
        DisplayListManager.glNewList(list, mode);
    }

    public static void glEndList() {
        rejectExitCapture();
        DisplayListManager.glEndList();
    }

    public static int glGenLists(int range) {
        rejectExitCapture();
        return displayListIdAllocator.allocRange(range);
    }

    public static void glDeleteLists(int list, int range) {
        rejectExitCapture();
        DisplayListManager.glDeleteLists(list, range);
    }

    public static void glCallList(int list) {
        rejectExitCapture();
        if (!DisplayListManager.isRecording()) BatchStateGuard.beforeDraw();
        if (!GLDebug.isActive()) {
            DisplayListManager.glCallList(list);
            return;
        }
        GLDebug.pushGroup("glCallList ", list);
        try {
            DisplayListManager.glCallList(list);
        } finally {
            GLDebug.popGroup();
        }
    }

    public static void glDebugMessageCallback(KHRDebugCallback callback) {
        RENDER_BACKEND.debugMessageCallback(GLDebug.adaptDebugCallback(callback), 0L);
    }

    public static int glRenderMode(int mode) {
        rejectExitCapture();
        return FeedbackManager.glRenderMode(mode);
    }

    public static boolean displayListExists(int list) {
            return DisplayListManager.displayListExists(list);
        }

    public static void glPixelTransferf(int pname, float param) {
            guardUnsupportedFFP("glPixelTransfer", PIXELTRANSFER_MSG);
        }

    public static void glPixelTransferi(int pname, int param) {
            guardUnsupportedFFP("glPixelTransfer", PIXELTRANSFER_MSG);
        }

    private static final String RASTERPOS_MSG = "glRasterPos is not available in GL 3.3 core profile.";

    public static void glRasterPos2f(float x, float y) { guardUnsupportedFFP("glRasterPos", RASTERPOS_MSG); }
    public static void glRasterPos2d(double x, double y) { guardUnsupportedFFP("glRasterPos", RASTERPOS_MSG); }
    public static void glRasterPos2i(int x, int y) { guardUnsupportedFFP("glRasterPos", RASTERPOS_MSG); }
    public static void glRasterPos3f(float x, float y, float z) { guardUnsupportedFFP("glRasterPos", RASTERPOS_MSG); }
    public static void glRasterPos3d(double x, double y, double z) { guardUnsupportedFFP("glRasterPos", RASTERPOS_MSG); }
    public static void glRasterPos3i(int x, int y, int z) { guardUnsupportedFFP("glRasterPos", RASTERPOS_MSG); }
    public static void glRasterPos4f(float x, float y, float z, float w) { guardUnsupportedFFP("glRasterPos", RASTERPOS_MSG); }
    public static void glRasterPos4d(double x, double y, double z, double w) { guardUnsupportedFFP("glRasterPos", RASTERPOS_MSG); }
    public static void glRasterPos4i(int x, int y, int z, int w) { guardUnsupportedFFP("glRasterPos", RASTERPOS_MSG); }

    static boolean guardUnsupportedFFP(String function, String explanation) {
            if (!FFP_WARN_ON_UNSUPPORTED) {
                throw new UnsupportedOperationException(function + ": " + explanation);
            }
            LOGGER.warn("{}: {}", function, explanation, new Throwable("Stack trace"));
            return true;
        }

    public static void glVertex2i(int x, int y) {
            if (DisplayListManager.isRecording() || ImmediateModeRecorder.isDrawing()) {
                ImmediateModeRecorder.vertex((float) x, (float) y, 0.0f);
            }
        }

    public static void glVertex2d(double x, double y) {
            if (DisplayListManager.isRecording() || ImmediateModeRecorder.isDrawing()) {
                ImmediateModeRecorder.vertex((float) x, (float) y, 0.0f);
            }
        }

    public static void glVertex3d(double x, double y, double z) {
            if (DisplayListManager.isRecording() || ImmediateModeRecorder.isDrawing()) {
                ImmediateModeRecorder.vertex((float) x, (float) y, (float) z);
            }
        }

    public static void glVertex3i(int x, int y, int z) {
            if (DisplayListManager.isRecording() || ImmediateModeRecorder.isDrawing()) {
                ImmediateModeRecorder.vertex((float) x, (float) y, (float) z);
            }
        }

    public static void preDraw(int drawMode) {
            prepareWideLineEmulation(drawMode);
            preDrawFFP();
            prepareClientArrays();
        }

    public static void preDraw() {
            setLineStippleActive(false);
            preDrawFFP();
            prepareClientArrays();
        }

    public static void glMultiDrawElementsIndirect(int mode, int type, long indirect, int drawcount, int stride) {
        rejectExitCapture();
        if (DepthEcho.skipsCall()) return;
        BatchStateGuard.beforePhysicalDraw();
        countDraws(drawcount);
        prepareWideLineEmulation(mode);
        preDrawFFP();
        prepareClientArrays();
        recordGpuCommand(GpuCommandType.DRAW_ELEMENTS, mode, drawcount);
        final GLContextState glCtx = ctx();
        if (ConvertedDraws.convertsElementsIndirect(glCtx, mode, type, stride, false)) {
            ConvertedDraws.drawElementsIndirect(glCtx, mode, type, indirect, drawcount, stride);
        } else {
            try (var patch = TessellationState.forDraw(mode)) {
                RENDER_BACKEND.multiDrawElementsIndirect(patch.mode(mode), type, indirect, drawcount, stride);
            }
        }
    }

    public static void glMultiDrawElementsBaseVertex(int mode, long pCount, int type, long pIndices, int drawcount, long pBaseVertex) {
        rejectExitCapture();
        if (DepthEcho.skipsCall()) return;
        BatchStateGuard.beforePhysicalDraw();
        countDraws(drawcount);
        prepareWideLineEmulation(mode);
        preDrawFFP();
        prepareClientArrays();
        recordGpuCommand(GpuCommandType.DRAW_ELEMENTS, mode, drawcount);
        multiDrawElementsBaseVertex(mode, pCount, type, pIndices, drawcount, pBaseVertex);
    }

    private static void multiDrawElementsBaseVertex(int mode, long counts, int type, long indices, int drawcount, long baseVertices) {
        final GLContextState glCtx = ctx();
        if (ConvertedDraws.splitsMultiElements(glCtx, mode, type, indices, drawcount)) {
            ConvertedDraws.multiDrawElementsBaseVertex(glCtx, mode, counts, type, indices, drawcount, baseVertices);
        } else {
            try (var patch = TessellationState.forDraw(mode)) {
                RENDER_BACKEND.multiDrawElementsBaseVertex(patch.mode(mode), counts, type, indices, drawcount, baseVertices);
            }
        }
    }

    public static void glDrawElementsBaseVertex(int mode, int count, int type, long indices, int basevertex) {
        rejectExitCapture();
        if (DepthEcho.skipsCall()) return;
        BatchStateGuard.beforePhysicalDraw();
        countDraws(1);
        prepareWideLineEmulation(mode);
        preDrawFFP();
        prepareClientArrays();
        recordGpuCommand(GpuCommandType.DRAW_ELEMENTS, mode, count);
        if (drawsConvertedElements(ConvertedDraws.DrawKind.BASE_VERTEX, mode, count, type, indices, basevertex, 1)) return;
        try (var patch = TessellationState.forDraw(mode)) {
            RENDER_BACKEND.drawElementsBaseVertex(patch.mode(mode), count, type, indices, basevertex);
        }
    }

    public static void glDrawElementsInstanced(int mode, int count, int type, long indices, int primcount) {
        rejectExitCapture();
        if (DepthEcho.skipsCall()) return;
        BatchStateGuard.beforePhysicalDraw();
        countDraws(1);
        prepareWideLineEmulation(mode);
        warnIfInstancedWideLines(mode);
        preDrawFFP();
        prepareClientArrays();
        recordGpuCommand(GpuCommandType.DRAW_ELEMENTS, mode, count);
        if (drawsConvertedElements(ConvertedDraws.DrawKind.INSTANCED, mode, count, type, indices, 0, primcount)) return;
        try (var patch = TessellationState.forDraw(mode)) {
            RENDER_BACKEND.drawElementsInstanced(patch.mode(mode), count, type, indices, primcount);
        }
    }

    public static void glDrawArraysInstanced(int mode, int first, int count, int primcount) {
        rejectExitCapture();
        if (DepthEcho.skipsCall()) return;
        BatchStateGuard.beforePhysicalDraw();
        countDraws(1);
        prepareWideLineEmulation(mode);
        warnIfInstancedWideLines(mode);
        preDrawFFP();
        prepareClientArrays(first, count);
        recordGpuCommand(GpuCommandType.DRAW_ARRAYS, mode, count);
        if (!drawsConvertedArrays(mode, first, count, primcount, true)) {
            try (var patch = TessellationState.forDraw(mode)) {
                RENDER_BACKEND.drawArraysInstanced(patch.mode(mode), first, count, primcount);
            }
        }
    }

    public static void glDrawRangeElements(int mode, int start, int end, int count, int type, long indices) {
        rejectExitCapture();
        if (DepthEcho.skipsCall()) return;
        BatchStateGuard.beforePhysicalDraw();
        countDraws(1);
        prepareWideLineEmulation(mode);
        if (LineQuads.segmentCount(mode, count) > 0 && tryDrawIndexedPackLines(() -> lineElementsFromBuffer(mode, count, type, indices))) {
            return;
        }
        if (widensLineDraw(mode, count)) {
            drawLinesAsQuads(ctx(), lineElementsFromBuffer(mode, count, type, indices));
            return;
        }
        preDrawFFP();
        prepareClientArrays();
        recordGpuCommand(GpuCommandType.DRAW_ELEMENTS, mode, count);
        if (drawsConvertedElements(ConvertedDraws.DrawKind.PLAIN, mode, count, type, indices, 0, 1)) return;
        try (var patch = TessellationState.forDraw(mode)) {
            RENDER_BACKEND.drawRangeElements(patch.mode(mode), start, end, count, type, indices);
        }
    }

    public static void glDrawRangeElementsBaseVertex(int mode, int start, int end, int count, int type, long indices, int baseVertex) {
        rejectExitCapture();
        if (DepthEcho.skipsCall()) return;
        BatchStateGuard.beforePhysicalDraw();
        countDraws(1);
        preDrawFFP();
        prepareClientArrays();
        recordGpuCommand(GpuCommandType.DRAW_ELEMENTS, mode, count);
        if (drawsConvertedElements(ConvertedDraws.DrawKind.BASE_VERTEX, mode, count, type, indices, baseVertex, 1)) return;
        try (var patch = TessellationState.forDraw(mode)) {
            RENDER_BACKEND.drawRangeElementsBaseVertex(patch.mode(mode), start, end, count, type, indices, baseVertex);
        }
    }

    public static void glMultiDrawArrays(int mode, IntBuffer firsts, IntBuffer counts) {
        rejectExitCapture();
        if (DepthEcho.skipsCall()) return;
        BatchStateGuard.beforePhysicalDraw();
        countDraws(counts.remaining());
        prepareWideLineEmulation(mode);
        if (LineQuads.isLineMode(mode) && tryMultiDrawPackLines(mode, firsts, counts)) return;
        if (LineQuads.isLineMode(mode) && ffpWidensLineQuads()) {
            // Each range is its own line primitive; widening them as one draw would join the ranges
            for (int i = firsts.position(); i < firsts.limit(); i++) {
                final int count = counts.get(counts.position() + i - firsts.position());
                if (LineQuads.segmentCount(mode, count) == 0) continue;
                drawLinesAsQuads(ctx(), ImmediateModeRecorder.processDrawArraysFromAttribs(mode, firsts.get(i), count));
            }
            return;
        }
        preDrawFFP();
        prepareClientArrays();
        recordGpuCommand(GpuCommandType.DRAW_ARRAYS, mode, counts.remaining());
        if (!multiDrawConvertedArrays(mode, firsts, counts)) {
            try (var patch = TessellationState.forDraw(mode)) {
                RENDER_BACKEND.multiDrawArrays(patch.mode(mode), firsts, counts);
            }
        }
    }

    public static void glMultiDrawArrays(int mode, int[] firsts, int[] counts) {
        if (DepthEcho.skipsCall()) return;
        BatchStateGuard.beforePhysicalDraw();
        countDraws(counts.length);
        prepareWideLineEmulation(mode);
        if (LineQuads.isLineMode(mode) && GLSMHooks.lineDrawHandler != null
        && tryMultiDrawPackLines(mode, IntBuffer.wrap(firsts), IntBuffer.wrap(counts))) return;
        preDrawFFP();
        prepareClientArrays();
        recordGpuCommand(GpuCommandType.DRAW_ARRAYS, mode, counts.length);
        if (!ConvertedDraws.convertsMode(ctx(), mode)) {
            try (var patch = TessellationState.forDraw(mode)) {
                RENDER_BACKEND.multiDrawArrays(patch.mode(mode), firsts, counts);
            }
        } else {
            multiDrawConvertedArrays(mode, IntBuffer.wrap(firsts), IntBuffer.wrap(counts));
        }
    }

    private static boolean multiDrawConvertedArrays(int mode, IntBuffer firsts, IntBuffer counts) {
        final GLContextState glCtx = ctx();
        if (!ConvertedDraws.convertsMode(glCtx, mode)) return false;
        ConvertedDraws.multiDrawArrays(glCtx, mode, firsts, counts);
        return true;
    }

    public static void glPrimitiveRestartIndex(int index) {
        rejectExitCapture();
        if (isCachingEnabled()) {
            restorePrimitiveRestartIndex(ctx(), index);
        } else {
            final GLContextState glCtx = ctx();
            glCtx.primitiveRestartIndex = index;
            glCtx.updatePrimitiveRestart();
            RENDER_BACKEND.primitiveRestartIndex(index);
        }
    }

    static void restorePrimitiveRestartIndex(GLContextState glCtx, int index) {
        if (glCtx.primitiveRestartIndex == index) return;
        beforeUncapturedStateChange();
        glCtx.primitiveRestartIndex = index;
        glCtx.updatePrimitiveRestart();
        RENDER_BACKEND.primitiveRestartIndex(index);
    }

    public static void glProvokingVertex(int mode) {
        rejectExitCapture();
        final RecordMode recordMode = DisplayListManager.getRecordMode();
        if (recordMode != RecordMode.NONE) {
            DisplayListManager.recordStateCommand(() -> glProvokingVertex(mode));
            if (recordMode == RecordMode.COMPILE) return;
        }
        if (mode != GL32.GL_FIRST_VERTEX_CONVENTION && mode != GL32.GL_LAST_VERTEX_CONVENTION) {
            recordError(GL11.GL_INVALID_ENUM);
            return;
        }
        final GLContextState glCtx = ctx();
        if (isCachingEnabled() && glCtx.provokingVertex == mode) return;
        beforeUncapturedStateChange();
        glCtx.provokingVertex = mode;
        issueProvokingVertex(glCtx);
    }

    static int issuedProvokingVertex(GLContextState glCtx) {
        return GLStateManager.lineStippleActive ? GL32.GL_FIRST_VERTEX_CONVENTION : glCtx.provokingVertex;
    }

    static void issueProvokingVertex(GLContextState glCtx) {
        ProvokingVertexEmulation.update(glCtx);
        RENDER_BACKEND.provokingVertex(issuedProvokingVertex(glCtx));
    }

    public static boolean glIsList(int list) {
        rejectExitCapture();
        return displayListIdAllocator.isAllocated(list);
    }

    public static CompiledDisplayList getDisplayList(int list) {
            return DisplayListManager.getDisplayList(list);
        }

    public static int getListMode() {
            return DisplayListManager.getListMode();
        }

    public static void glFlush() {
        rejectExitCapture();
            RENDER_BACKEND.flush();
        }

    public static void glFinish() {
        rejectExitCapture();
            RENDER_BACKEND.finish();
        }

    public static void glMultiDrawArraysIndirect(int mode, long indirect, int drawcount, int stride) {
        rejectExitCapture();
        if (DepthEcho.skipsCall()) return;
        BatchStateGuard.beforePhysicalDraw();
        countDraws(drawcount);
        preDraw(mode);
        recordGpuCommand(GpuCommandType.DRAW_ARRAYS, mode, drawcount);
        final GLContextState glCtx = ctx();
        if (ConvertedDraws.convertsArraysIndirect(glCtx, mode, false)) {
            ConvertedDraws.drawArraysIndirect(glCtx, mode, indirect, drawcount, stride);
        } else {
            try (var patch = TessellationState.forDraw(mode)) {
                RENDER_BACKEND.multiDrawArraysIndirect(patch.mode(mode), indirect, drawcount, stride);
            }
        }
    }

    public static void glMultiDrawArraysIndirectCount(int mode, long indirect, long drawcount, int maxdrawcount, int stride) {
        rejectExitCapture();
        if (DepthEcho.skipsCall()) return;
        BatchStateGuard.beforePhysicalDraw();
        preDrawFFP();
        prepareClientArrays();
        recordGpuCommand(GpuCommandType.DRAW_ARRAYS, mode, maxdrawcount);
        final GLContextState glCtx = ctx();
        if (ConvertedDraws.convertsArraysIndirect(glCtx, mode, true)) {
            if (ConvertedDraws.rejectsNegative(maxdrawcount) || maxdrawcount == 0) return;
            final int draws = ConvertedDraws.readDrawCount(glCtx, drawcount, maxdrawcount);
            if (draws <= 0) return;
            countDraws(draws);
            ConvertedDraws.drawArraysIndirect(glCtx, mode, indirect, draws, stride);
        } else {
            try (var patch = TessellationState.forDraw(mode)) {
                RENDER_BACKEND.multiDrawArraysIndirectCount(patch.mode(mode), indirect, drawcount, maxdrawcount, stride);
            }
        }
    }

    public static void glMultiDrawElementsIndirectCount(int mode, int type, long indirect, long drawcount, int maxdrawcount, int stride) {
        rejectExitCapture();
        if (DepthEcho.skipsCall()) return;
        BatchStateGuard.beforePhysicalDraw();
        preDrawFFP();
        prepareClientArrays();
        recordGpuCommand(GpuCommandType.DRAW_ELEMENTS, mode, maxdrawcount);
        final GLContextState glCtx = ctx();
        if (ConvertedDraws.convertsElementsIndirect(glCtx, mode, type, stride, true)) {
            if (ConvertedDraws.rejectsNegative(maxdrawcount) || maxdrawcount == 0) return;
            final int draws = ConvertedDraws.readDrawCount(glCtx, drawcount, maxdrawcount);
            if (draws <= 0) return;
            countDraws(draws);
            ConvertedDraws.drawElementsIndirect(glCtx, mode, type, indirect, draws, stride);
        } else {
            try (var patch = TessellationState.forDraw(mode)) {
                RENDER_BACKEND.multiDrawElementsIndirectCount(patch.mode(mode), type, indirect, drawcount, maxdrawcount, stride);
            }
        }
    }

    public static void glCallLists(IntBuffer lists) {
            while (lists.hasRemaining()) {
                final int listId = lists.get() + ctx().listBase;
                glCallList(listId);
            }
        }

    public static void glCallLists(ShortBuffer lists) {
            while (lists.hasRemaining()) {
                final int listId = (lists.get() & 0xFFFF) + ctx().listBase;
                glCallList(listId);
            }
        }

    public static void glCallLists(ByteBuffer lists) {
            while (lists.hasRemaining()) {
                final int listId = (lists.get() & 0xFF) + ctx().listBase;
                glCallList(listId);
            }
        }

    public static void glListBase(int base) {
        rejectExitCapture();
            ctx().listBase = base;
        }

    public static void nglMultiDrawElementsBaseVertex(int mode, long count, int type, long indices, int primcount, long basevertex) {
        rejectExitCapture();
        if (DepthEcho.skipsCall()) return;
        multiDrawElementsBaseVertex(mode, count, type, indices, primcount, basevertex);
    }

    public static void glObjectLabel(int identifier, int name, CharSequence label) { RENDER_BACKEND.objectLabel(identifier, name, label); }

    public static String glGetObjectLabel(int identifier, int name, int bufSize) { rejectExitCapture(); return RENDER_BACKEND.getObjectLabel(identifier, name); }

    public static boolean ffpWidensLineQuads() {
        final GLContextState glCtx = ctx();
        return wideLineEmulationEnabled && glCtx.activeProgram == 0 && glCtx.lineState.getWidth() > 1.0f
            && !DisplayListManager.isRecording();
    }

    private static boolean tryDrawPackLines(Supplier<DirectTessellator> capture) {
        final LineDrawHandler handler = GLSMHooks.lineDrawHandler;
        if (handler == null || !handler.bindLineProgram()) return false;
        try {
            final DirectTessellator lines = capture.get();
            if (lines == null) return false;
            drawPackLines(lines);
            return true;
        } finally {
            handler.restoreProgram();
        }
    }

    private static boolean tryDrawIndexedPackLines(Supplier<DirectTessellator> capture) {
        return !ctx().restartEnabled() && tryDrawPackLines(capture);
    }

    private static boolean tryMultiDrawPackLines(int mode, IntBuffer firsts, IntBuffer counts) {
        final int draws = firsts.remaining();
        if (draws == 0 || counts.remaining() < draws) return false;
        final PackLineDraw[] lineDraws = new PackLineDraw[draws];
        try {
            for (int i = 0; i < draws; i++) {
                final int count = counts.get(counts.position() + i);
                if (LineQuads.segmentCount(mode, count) == 0) continue;
                final DirectTessellator lines = ImmediateModeRecorder.processDrawArraysFromAttribs(mode, firsts.get(firsts.position() + i), count);
                if (lines == null) return false;
                final VertexFormat format = lines.getVertexFormat();
                final int vertexCount = lines.getVertexCount();
                final int byteCount = vertexCount * format.getVertexSize();
                final ByteBuffer source = lines.getWriteBuffer().duplicate();
                source.position(0);
                source.limit(byteCount);
                final ByteBuffer packed = MemoryUtilities.memAlloc(byteCount);
                packed.put(source).flip();
                lineDraws[i] = new PackLineDraw(packed, format, vertexCount);
            }
            final LineDrawHandler handler = GLSMHooks.lineDrawHandler;
            if (handler == null || !handler.bindLineProgram()) return false;
            try {
                for (PackLineDraw lineDraw : lineDraws) {
                    if (lineDraw != null) drawPackLines(lineDraw.packed, lineDraw.format, mode, lineDraw.vertexCount);
                }
                return true;
            } finally {
                handler.restoreProgram();
            }
        } finally {
            for (PackLineDraw lineDraw : lineDraws) {
                if (lineDraw != null) MemoryUtilities.memFree(lineDraw.packed);
            }
        }
    }

    private static void drawPackLines(DirectTessellator lines) {
        final int vao = GLSMVertexInput.getBoundVAO();
        final int vbo = GLSMBuffers.getBoundVBO();
        try {
            TessellatorStreamingDrawer.drawPackLineQuads(lines);
        } finally {
            GLSMVertexInput.glBindVertexArray(vao);
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
        }
    }

    private static void drawPackLines(ByteBuffer packed, VertexFormat format, int mode, int count) {
        final int vao = GLSMVertexInput.getBoundVAO();
        final int vbo = GLSMBuffers.getBoundVBO();
        try {
            TessellatorStreamingDrawer.drawPackLineQuads(packed, format, mode, count);
        } finally {
            GLSMVertexInput.glBindVertexArray(vao);
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
        }
    }

    private static boolean widensLineDraw(int mode, int count) {
        return LineQuads.isLineMode(mode) && LineQuads.segmentCount(mode, count) > 0 && ffpWidensLineQuads();
    }

    /**
     * Widens a line draw by expanding it into quads and streaming them through the FFP program. The draw path
     * leaves the VAO and array buffer bound, so both are restored before control returns to the caller.
     */
    private static void drawLinesAsQuads(GLContextState glCtx, DirectTessellator lines) {
        if (lines == null) return;
        if (readsBufferObject(glCtx.vaos)) {
            GLStateManager.LOGGER.warn("Widening GL_LINES can wait for the GPU when the source buffer has no CPU copy");
        }
        final int vao = glCtx.boundVAO;
        final int vbo = glCtx.boundVBO;
        TessellatorStreamingDrawer.drawDirect(lines);
        GLSMVertexInput.glBindVertexArray(vao);
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
    }

    /** Reads an index range out of the bound element buffer so the indexed line draw can be expanded. */
    private static DirectTessellator lineElementsFromBuffer(int mode, int count, int type, long offset) {
        if (ctx().vaos.boundEBO == 0) return null;
        final ByteBuffer indices = MemoryUtilities.memAlloc(count * GLTypes.sizeBytes(type));
        try {
            GLSMBuffers.glGetBufferSubData(GL15.GL_ELEMENT_ARRAY_BUFFER, offset, indices);
            return ImmediateModeRecorder.processDrawElementsFromAttribs(mode, count, type, MemoryUtilities.memAddress0(indices));
        } finally {
            MemoryUtilities.memFree(indices);
        }
    }

    private static void warnIfInstancedWideLines(int mode) {
        if (LineQuads.isLineMode(mode) && ffpWidensLineQuads()) {
            GLStateManager.LOGGER.warn("Instanced wide GL_LINES are not widened and draw 1 px wide");
        }
    }

    private static boolean readsBufferObject(VAOManager vaos) {
        for (int i = 0; i < VAOManager.MAX_ATTRIBS; i++) {
            final VAOManager.Attrib attrib = vaos.attrib(i);
            if (attrib != null && attrib.enabled && attrib.vboId != 0) return true;
        }
        return false;
    }

    public static boolean isContinuousDraw(int drawMode) {
        return drawMode == GL11.GL_TRIANGLE_STRIP || drawMode == GL11.GL_TRIANGLE_FAN
            || drawMode == GL11.GL_LINE_STRIP || drawMode == GL11.GL_LINE_LOOP
            || drawMode == GL11.GL_QUAD_STRIP || drawMode == GL11.GL_POLYGON;
    }

    public static void preDraw(GLContextState glCtx, int drawMode) {
        prepareWideLineEmulation(drawMode);
        glCtx.ffp.preDraw();
        prepareClientArrays();
    }

    private static int maxDebugMessageLength = 1024;
    private static int maxDebugGroupDepth = 64;

    static void probeDebugGroupLimits() {
        if (!RENDER_BACKEND.supportsDebugGroups()) return;
        maxDebugMessageLength = RENDER_BACKEND.getInteger(GL43.GL_MAX_DEBUG_MESSAGE_LENGTH);
        maxDebugGroupDepth = RENDER_BACKEND.getInteger(GL43.GL_MAX_DEBUG_GROUP_STACK_DEPTH);
    }

    public static void glPushDebugGroup(int source, int id, CharSequence message) {
        pushDebugGroup(source, id, message, StandardCharsets.UTF_8.encode(message.toString()).remaining());
    }

    public static void glPushDebugGroup(int source, int id, ByteBuffer message) {
        pushDebugGroup(source, id, StandardCharsets.UTF_8.decode(message.duplicate()), message.remaining());
    }

    private static void pushDebugGroup(int source, int id, CharSequence message, int bytes) {
        rejectExitCapture();
        if (source != GL43.GL_DEBUG_SOURCE_APPLICATION && source != GL43.GL_DEBUG_SOURCE_THIRD_PARTY) {
            recordError(GL11.GL_INVALID_ENUM);
            return;
        }
        if (bytes >= maxDebugMessageLength) {
            recordError(GL11.GL_INVALID_VALUE);
            return;
        }
        final GLContextState glCtx = ctx();
        if (glCtx.debugGroupDepth + 1 >= maxDebugGroupDepth) {
            recordError(GL11.GL_STACK_OVERFLOW);
            return;
        }
        if (RENDER_BACKEND.supportsDebugGroups()) RENDER_BACKEND.pushDebugGroup(source, id, message);
        glCtx.debugGroupDepth++;
    }

    public static void glPopDebugGroup() {
        rejectExitCapture();
        final GLContextState glCtx = ctx();
        if (glCtx.debugGroupDepth == 0) {
            recordError(GL11.GL_STACK_UNDERFLOW);
            return;
        }
        if (RENDER_BACKEND.supportsDebugGroups()) RENDER_BACKEND.popDebugGroup();
        glCtx.debugGroupDepth--;
    }

    public static void glDebugMessageInsert(int source, int type, int id, int severity, CharSequence buf) { RENDER_BACKEND.debugMessageInsert(source, type, id, severity, buf); }

    public static void glDebugMessageControl(int source, int type, int severity, IntBuffer ids, boolean enabled) { RENDER_BACKEND.debugMessageControl(source, type, severity, ids, enabled); }

    public static int glGetDebugMessageLog(int count, IntBuffer sources, IntBuffer types, IntBuffer ids, IntBuffer severities, IntBuffer lengths, ByteBuffer messageLog) {
        rejectExitCapture();
            return RENDER_BACKEND.getDebugMessageLog(count, sources, types, ids, severities, lengths, messageLog);
        }

    public static void registerDebugMessageListener(GLDebugMessageListener listener, long userParam) {
            RENDER_BACKEND.debugMessageCallback(listener, userParam);
        }

    public static void glAccum(int op, float value) {
            guardUnsupportedFFP("glAccum", "The accumulation buffer is not available in GL 3.3 core profile.");
        }

    public static void glFeedbackBuffer(int type, FloatBuffer buffer) {
        rejectExitCapture();
            FeedbackManager.glFeedbackBuffer(type, buffer);
        }

    public static void glPassThrough(float token) {
        rejectExitCapture();
            FeedbackManager.glPassThrough(token);
        }

    public static void glSelectBuffer(IntBuffer buffer) {
        rejectExitCapture();
            if (!selectWarned) {
                LOGGER.warn("glSelectBuffer: selection mode not emulated");
                selectWarned = true;
            }
        }

    public static void glInitNames() { /* no-op: ignored outside GL_SELECT */ }

    public static void glPushName(int name) { /* no-op */ }

    public static void glPopName() { /* no-op */ }

    public static void glLoadName(int name) { /* no-op */ }
}

package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.backend.convert.PrimitiveConverter;
import com.gtnewhorizons.angelica.glsm.backend.convert.PrimitiveSupport;
import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebug;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL46;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.Arrays;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress0;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAlloc;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memGetAddress;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memGetInt;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memPutAddress;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memPutInt;
import static com.gtnewhorizon.gtnhlib.bytebuf.Pointer.POINTER_SIZE;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.recordError;
import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

final class ConvertedDraws {
    enum DrawKind { PLAIN, BASE_VERTEX, INSTANCED }

    enum ElementPlan { FORWARD, CONVERT, CLIENT }

    private static final int MODE_SLOTS = 16;
    private static final int ALIGN_MASK = 3;
    private static final int VALID_INDEX = 1 << 2;
    private static final int WIDEN = 1 << 3;
    private static final int REWRITE_RESTART = 1 << 4;
    private static final int NO_PATTERN = -1;
    private static final int PATTERN_TYPE = GL11.GL_UNSIGNED_INT;
    private static final int PATTERN_INDEX_BYTES = GLTypes.sizeBytes(PATTERN_TYPE);
    private static final int PATTERN_SLOTS = MODE_SLOTS * 4;
    private static final int MIN_PATTERN_VERTICES = 1024;
    private static final int MIN_SCRATCH_BYTES = 4096;
    static final int ELEMENTS_COMMAND_BYTES = 20;
    private static final int ARRAYS_COMMAND_BYTES = 16;

    private static final boolean[] CONVERTED_MODES = new boolean[MODE_SLOTS];
    private static final boolean[] PROVOKING_MODES = new boolean[MODE_SLOTS];
    private static final class BackendSupport {
        static final int FLAGS = RENDER_BACKEND.primitiveSupport();
        static final int[] INDEX_ACTIONS = indexActions(FLAGS);
    }
    private static final int[] PATTERN_PERIOD = new int[MODE_SLOTS];
    private static final int[] PATTERN_STEP_INDICES = new int[MODE_SLOTS];

    static final class TwinBinding {
        int buffer;
        int stride;
        int commandBuffer;
    }

    static final class Scratch {
        final TwinBinding twin = new TwinBinding();
        private int ebo;
        private ByteBuffer src;
        private ByteBuffer dst;
        private ByteBuffer commands;
        private ByteBuffer convertedCommands;
        private int indirectBuffer;
        private ByteBuffer offsets;
        private final int[] patternEbos = new int[PATTERN_SLOTS];
        private final int[] patternVertices = new int[PATTERN_SLOTS];
        int arrayFirst;
        int arrayCount = -1;
    }

    static {
        CONVERTED_MODES[GL11.GL_QUADS] = true;
        CONVERTED_MODES[GL11.GL_QUAD_STRIP] = true;
        CONVERTED_MODES[GL11.GL_POLYGON] = true;
        for (int mode : new int[] {GL11.GL_LINES, GL11.GL_LINE_LOOP, GL11.GL_LINE_STRIP, GL11.GL_TRIANGLES, GL11.GL_TRIANGLE_STRIP,
            GL11.GL_TRIANGLE_FAN, GL11.GL_QUADS, GL11.GL_QUAD_STRIP, GL11.GL_POLYGON}) {
            PROVOKING_MODES[mode] = true;
        }

        Arrays.fill(PATTERN_PERIOD, NO_PATTERN);
        pattern(GL11.GL_QUADS, 4, 6);
        pattern(GL11.GL_QUAD_STRIP, 2, 6);
        pattern(GL11.GL_POLYGON, 0, 0);
        pattern(GL11.GL_TRIANGLE_FAN, 0, 0);
        pattern(GL11.GL_LINES, 2, 2);
        pattern(GL11.GL_LINE_STRIP, 1, 2);
        pattern(GL11.GL_TRIANGLES, 3, 3);
        pattern(GL11.GL_TRIANGLE_STRIP, 2, 6);
    }

    private ConvertedDraws() {}

    static int[] indexActions(int support) {
        final int[] actions = new int[GLTypes.INDEX_TYPE_SLOTS];
        for (int slot = 0; slot < GLTypes.INDEX_TYPE_SLOTS; slot++) {
            final int type = GLTypes.indexTypeOfSlot(slot);
            int action = VALID_INDEX;
            if ((support & PrimitiveSupport.UNALIGNED_INDEX_OFFSETS) == 0) action |= GLTypes.sizeBytes(type) - 1;
            if (type == GL11.GL_UNSIGNED_BYTE && (support & PrimitiveSupport.UNSIGNED_BYTE_INDICES) == 0) action |= WIDEN;
            if ((support & PrimitiveSupport.ANY_RESTART_INDEX) == 0) action |= REWRITE_RESTART;
            actions[slot] = action;
        }
        return actions;
    }

    private static void pattern(int mode, int period, int stepIndices) {
        PATTERN_PERIOD[mode] = period;
        PATTERN_STEP_INDICES[mode] = stepIndices;
    }

    static int issuedMode(GLContextState glCtx, int mode) {
        return convertsMode(glCtx, mode) ? PrimitiveConverter.outputMode(mode) : mode;
    }

    static boolean convertsMode(GLContextState glCtx, int mode) {
        if ((mode & ~(MODE_SLOTS - 1)) != 0 || !PROVOKING_MODES[mode]) return false;
        return CONVERTED_MODES[mode] || ProvokingVertexEmulation.converts(glCtx)
            || glCtx.effectiveProgramPatches && (mode == GL11.GL_TRIANGLE_STRIP || mode == GL11.GL_TRIANGLE_FAN)
            || mode == GL11.GL_LINE_LOOP && (BackendSupport.FLAGS & PrimitiveSupport.LINE_LOOP) == 0
            || mode == GL11.GL_TRIANGLE_FAN && (BackendSupport.FLAGS & PrimitiveSupport.TRIANGLE_FAN) == 0;
    }

    private static int indexAction(int type) {
        final int slot = GLTypes.indexTypeSlot(type);
        return slot < 0 ? 0 : BackendSupport.INDEX_ACTIONS[slot];
    }

    private static boolean rewrites(GLContextState glCtx, int mode, int type, int action) {
        return (action & VALID_INDEX) != 0 && ((action & WIDEN) != 0 || convertsMode(glCtx, mode)
            || (action & REWRITE_RESTART) != 0 && rewritesRestartIndex(action, type, glCtx.restartActive(type), glCtx.restartIndex(type)));
    }

    static boolean rewritesRestartIndex(int action, int type, boolean restartActive, int restartIndex) {
        return (action & REWRITE_RESTART) != 0 && restartActive && restartIndex != PrimitiveConverter.allOnes(type);
    }

    static ElementPlan planElements(GLContextState glCtx, int mode, int type, long indices) {
        final int action = indexAction(type);
        if (rewrites(glCtx, mode, type, action) || (indices & action & ALIGN_MASK) != 0) {
            return glCtx.vaos.boundEBO != 0 ? ElementPlan.CONVERT : ElementPlan.CLIENT;
        }
        return ElementPlan.FORWARD;
    }

    static boolean convertsClientElements(GLContextState glCtx, int mode, int type) {
        return rewrites(glCtx, mode, type, indexAction(type));
    }

    static boolean splitsMultiElements(GLContextState glCtx, int mode, int type, long pIndices, int drawcount) {
        final int action = indexAction(type);
        if (rewrites(glCtx, mode, type, action)) return true;
        final int align = action & ALIGN_MASK;
        if (align == 0) return false;
        for (int i = 0; i < drawcount; i++) {
            if ((memGetAddress(pIndices + (long) i * POINTER_SIZE) & align) != 0) return true;
        }
        return false;
    }

    static boolean convertsElementsIndirect(GLContextState glCtx, int mode, int type, int stride, boolean countBuffer) {
        final int action = indexAction(type);
        if (action == 0 || glCtx.vaos.boundEBO == 0 || !readsIndirect(glCtx, countBuffer)) return false;
        return rewrites(glCtx, mode, type, action)
            || (BackendSupport.FLAGS & PrimitiveSupport.INDIRECT_RESTART) == 0 && glCtx.restartActive(type)
            || (BackendSupport.FLAGS & PrimitiveSupport.STRIDED_ELEMENTS_INDIRECT) == 0 && stride != 0 && stride != ELEMENTS_COMMAND_BYTES;
    }

    static boolean convertsArraysIndirect(GLContextState glCtx, int mode, boolean countBuffer) {
        return convertsMode(glCtx, mode) && readsIndirect(glCtx, countBuffer);
    }

    private static boolean readsIndirect(GLContextState glCtx, boolean countBuffer) {
        return glCtx.boundOtherBuffers.get(GL40.GL_DRAW_INDIRECT_BUFFER) != 0
            && (!countBuffer || glCtx.boundOtherBuffers.get(GL46.GL_PARAMETER_BUFFER) != 0);
    }

    static void drawArrays(GLContextState glCtx, int mode, int first, int count, int primcount, boolean instanced) {
        if (primcount == 0) return;
        final int out = PrimitiveConverter.outputCount(mode, count);
        if (out == 0) return;
        if ((long) first + count > Integer.MAX_VALUE) {
            recordError(GL11.GL_INVALID_VALUE);
            return;
        }
        glCtx.convertedDraws.arrayFirst = first;
        glCtx.convertedDraws.arrayCount = count;
        final int suspended = suspendRestart(glCtx);
        final long perfStart = mode == GL11.GL_QUADS && GLSMPerfDebug.isEnabled() ? GLSMPerfDebug.begin(GLSMPerfDebug.Stage.QUAD_ARRAYS) : 0L;
        try {
            final int outMode = PrimitiveConverter.outputMode(mode);
            if (mode == GL11.GL_QUADS && (first & 3) == 0
                && glCtx.provokingIn == GL32.GL_LAST_VERTEX_CONVENTION && glCtx.provokingOut == GL32.GL_LAST_VERTEX_CONVENTION) {
                QuadConverter.drawSharedQuads(first, count, primcount, instanced);
                return;
            }
            final int period = PATTERN_PERIOD[mode];
            if ((period > 0 && first % period == 0) || (period == 0 && first == 0)) {
                final long offset = period == 0 ? 0L : (long) (first / period) * PATTERN_STEP_INDICES[mode] * PATTERN_INDEX_BYTES;
                drawPattern(glCtx, instanced ? DrawKind.INSTANCED : DrawKind.PLAIN, mode, outMode, first + count, out, offset, 0, primcount);
            } else {
                final Scratch s = glCtx.convertedDraws;
                final int type = PrimitiveConverter.generatedIndexType(first, count);
                s.dst = scratch(s.dst, Math.multiplyExact(out, GLTypes.sizeBytes(type)));
                PrimitiveConverter.generate(mode, glCtx.provokingIn, glCtx.provokingOut, first, count, memAddress0(s.dst), type);
                drawScratch(glCtx, instanced ? DrawKind.INSTANCED : DrawKind.PLAIN, outMode, out, type, 0, primcount, mode == GL11.GL_QUADS);
            }
        } finally {
            glCtx.convertedDraws.arrayCount = -1;
            restoreRestart(glCtx, suspended);
            if (mode == GL11.GL_QUADS) GLSMPerfDebug.end(GLSMPerfDebug.Stage.QUAD_ARRAYS, perfStart);
        }
    }

    static void drawElements(GLContextState glCtx, DrawKind kind, int mode, int count, int type, long offset, int baseVertex, int primcount) {
        final long perfStart = mode == GL11.GL_QUADS && GLSMPerfDebug.isEnabled() ? GLSMPerfDebug.begin(GLSMPerfDebug.Stage.QUAD_ELEMENTS) : 0L;
        try {
            if (count <= 0 || primcount == 0) return;
            if (offset < 0 || (long) count * GLTypes.sizeBytes(type) > Integer.MAX_VALUE) {
                recordError(GL11.GL_INVALID_VALUE);
                return;
            }
            if (ProvokingVertexEmulation.twinsIndices(glCtx, mode, type) && drawsFromTwin(glCtx, kind, mode, count, type, offset, baseVertex, primcount)) return;
            final Scratch s = glCtx.convertedDraws;
            final int bytes = count * GLTypes.sizeBytes(type);
            s.src = scratch(s.src, bytes);
            if (!BufferContents.read(glCtx.vaos.boundEBO, offset, s.src) && !ProvokingVertexEmulation.copyElements(glCtx.vaos.boundEBO, offset, s.src)
                && !readRange(GL15.GL_ELEMENT_ARRAY_BUFFER, offset, bytes, s.src)) return;
            drawClientElements(glCtx, kind, mode, count, type, memAddress0(s.src), baseVertex, primcount);
        } finally {
            if (mode == GL11.GL_QUADS) GLSMPerfDebug.end(GLSMPerfDebug.Stage.QUAD_ELEMENTS, perfStart);
        }
    }

    static void drawClientElements(GLContextState glCtx, DrawKind kind, int mode, int count, int type, long src, int baseVertex, int primcount) {
        if (count <= 0 || primcount == 0) return;
        final Scratch s = glCtx.convertedDraws;
        final boolean restart = glCtx.restartActive(type);
        final int restartIndex = glCtx.restartIndex(type);
        final boolean mustRewriteRestart = rewritesRestartIndex(indexAction(type), type, restart, restartIndex);
        final boolean expands = convertsMode(glCtx, mode)
            || mustRewriteRestart && type == GL11.GL_UNSIGNED_INT && PrimitiveConverter.canExpand(mode);
        // Widening keeps a valid all-ones source vertex index distinct from the replacement restart index.
        final int outType = mustRewriteRestart && type == GL11.GL_UNSIGNED_SHORT && !expands
            ? GL11.GL_UNSIGNED_INT : PrimitiveConverter.translatedIndexType(type);
        final int outSize = GLTypes.sizeBytes(outType);
        final int outMode;
        final int written;
        final boolean keepsRestart;
        if (expands) {
            outMode = PrimitiveConverter.outputMode(mode);
            s.dst = scratch(s.dst, Math.multiplyExact(PrimitiveConverter.outputCount(mode, count), outSize));
            final long dst = memAddress0(s.dst);
            written = restart
                ? PrimitiveConverter.translateRestart(mode, glCtx.provokingIn, glCtx.provokingOut, src, type, count, restartIndex, dst, outType)
                : PrimitiveConverter.translate(mode, glCtx.provokingIn, glCtx.provokingOut, src, type, count, 0, dst, outType);
            keepsRestart = false;
        } else {
            outMode = mode;
            s.dst = scratch(s.dst, Math.multiplyExact(count, outSize));
            final long dst = memAddress0(s.dst);
            final boolean rewrite = glCtx.primitiveRestartFixedIndexState.isEnabled()
                ? outType != type
                : rewritesRestartIndex(indexAction(type), outType, restart, restartIndex);
            if (rewrite) {
                PrimitiveConverter.rewriteRestart(src, type, count, restartIndex, dst, outType);
            } else {
                PrimitiveConverter.widen(src, type, count, 0, dst, outType);
            }
            written = count;
            keepsRestart = restart;
        }
        if (written == 0) return;
        final int suspended = keepsRestart ? 0 : suspendRestart(glCtx);
        try {
            drawScratch(glCtx, kind, outMode, written, outType, baseVertex, primcount, mode == GL11.GL_QUADS);
        } finally {
            restoreRestart(glCtx, suspended);
        }
    }

    static void multiDrawElementsBaseVertex(GLContextState glCtx, int mode, long pCount, int type, long pIndices, int drawcount, long pBaseVertex) {
        if (rejectsNegative(drawcount) || drawcount == 0) return;
        for (int i = 0; i < drawcount; i++) {
            if (rejectsNegative(memGetInt(pCount + 4L * i))) return;
        }
        if (drawsMultiFromTwin(glCtx, mode, pCount, type, pIndices, drawcount, pBaseVertex)) return;
        final boolean restart = glCtx.restartActive(type);
        final boolean expands = convertsMode(glCtx, mode) || restart && PrimitiveConverter.canExpand(mode);
        final int outMode = expands ? PrimitiveConverter.outputMode(mode) : mode;
        final int indexSize = GLTypes.sizeBytes(type);
        final boolean hasEbo = glCtx.vaos.boundEBO != 0;
        final long size = hasEbo ? GLSMBuffers.glGetBufferParameteri(GL15.GL_ELEMENT_ARRAY_BUFFER, GL15.GL_BUFFER_SIZE) : 0L;
        long outputIndices = 0L;
        for (int i = 0; i < drawcount; i++) {
            final int count = memGetInt(pCount + (long) i * Integer.BYTES);
            if (count == 0) continue;
            final long offset = memGetAddress(pIndices + (long) i * POINTER_SIZE);
            if (hasEbo ? offset < 0 || offset > size - (long) count * indexSize : offset == 0L) {
                recordError(GL11.GL_INVALID_OPERATION);
                return;
            }
            outputIndices += expands ? PrimitiveConverter.outputCount(mode, count) : count;
        }
        if (!allocateMultiDraw(glCtx.convertedDraws, drawcount, outputIndices)) return;
        final Scratch s = glCtx.convertedDraws;
        final long offsets = memAddress0(s.offsets);
        final long counts = offsets + (long) drawcount * POINTER_SIZE;
        int written = 0;
        for (int i = 0; i < drawcount; i++) {
            final int count = memGetInt(pCount + (long) i * Integer.BYTES);
            int convertedCount = 0;
            if (count != 0) {
                final long indices = memGetAddress(pIndices + (long) i * POINTER_SIZE);
                final long src = hasEbo ? readIndices(glCtx, type, count, indices) : indices;
                final long dst = memAddress0(s.dst) + (long) written * Integer.BYTES;
                convertedCount = convertBatchIndices(glCtx, mode, type, count, src, dst, expands, restart);
            }
            memPutAddress(offsets + (long) i * POINTER_SIZE, (long) written * Integer.BYTES);
            memPutInt(counts + (long) i * Integer.BYTES, convertedCount);
            written += convertedCount;
        }
        issueMultiDraw(glCtx, outMode, drawcount, written, offsets, counts, pBaseVertex, restart && !expands);
    }

    static void multiDrawArrays(GLContextState glCtx, int mode, IntBuffer firsts, IntBuffer counts) {
        final int drawcount = firsts.remaining();
        if (drawcount > counts.remaining()) {
            recordError(GL11.GL_INVALID_VALUE);
            return;
        }
        final int firstPosition = firsts.position();
        final int countPosition = counts.position();
        long outputIndices = 0L;
        for (int i = 0; i < drawcount; i++) {
            final int first = firsts.get(firstPosition + i);
            final int count = counts.get(countPosition + i);
            if (rejectsNegative(first) || rejectsNegative(count)) return;
            if ((long) first + count > Integer.MAX_VALUE) {
                recordError(GL11.GL_INVALID_VALUE);
                return;
            }
            outputIndices += PrimitiveConverter.outputCount(mode, count);
        }
        if (!allocateMultiDraw(glCtx.convertedDraws, drawcount, outputIndices)) return;
        final Scratch s = glCtx.convertedDraws;
        final long offsets = memAddress0(s.offsets);
        final long outCounts = offsets + (long) drawcount * POINTER_SIZE;
        final long bases = outCounts + (long) drawcount * Integer.BYTES;
        int written = 0;
        for (int i = 0; i < drawcount; i++) {
            final int first = firsts.get(firstPosition + i);
            final int count = counts.get(countPosition + i);
            final int convertedCount = PrimitiveConverter.outputCount(mode, count);
            final long dst = memAddress0(s.dst) + (long) written * Integer.BYTES;
            PrimitiveConverter.generate(mode, glCtx.provokingIn, glCtx.provokingOut, first, count, dst, PATTERN_TYPE);
            memPutAddress(offsets + (long) i * POINTER_SIZE, (long) written * Integer.BYTES);
            memPutInt(outCounts + (long) i * Integer.BYTES, convertedCount);
            memPutInt(bases + (long) i * Integer.BYTES, 0);
            written += convertedCount;
        }
        issueMultiDraw(glCtx, PrimitiveConverter.outputMode(mode), drawcount, written, offsets, outCounts, bases, false);
    }

    private static boolean allocateMultiDraw(Scratch s, int draws, long indices) {
        if (indices == 0L) return false;
        final long indexBytes = indices * Integer.BYTES;
        final long drawBytes = (long) draws * (POINTER_SIZE + 2 * Integer.BYTES);
        if (indexBytes > Integer.MAX_VALUE || drawBytes > Integer.MAX_VALUE) {
            recordError(GL11.GL_INVALID_OPERATION);
            return false;
        }
        s.dst = scratch(s.dst, (int) indexBytes);
        s.offsets = scratch(s.offsets, (int) drawBytes);
        return true;
    }

    private static void issueMultiDraw(GLContextState glCtx, int mode, int draws, int written, long offsets, long counts, long bases, boolean keepsRestart) {
        if (written == 0) return;
        final Scratch s = glCtx.convertedDraws;
        if (s.ebo == 0) s.ebo = RENDER_BACKEND.genBuffers();
        final int previous = swapElementBuffer(glCtx, s.ebo);
        final int suspended = keepsRestart ? 0 : suspendRestart(glCtx);
        try {
            s.dst.limit(written * Integer.BYTES);
            RENDER_BACKEND.bufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, s.dst, GL15.GL_STREAM_DRAW);
            try (var patch = TessellationState.forDraw(mode)) {
                RENDER_BACKEND.multiDrawElementsBaseVertex(patch.mode(mode), counts, PATTERN_TYPE, offsets, draws, bases);
            }
        } finally {
            restoreElementBuffer(glCtx, previous);
            restoreRestart(glCtx, suspended);
        }
    }

    private static int swapElementBuffer(GLContextState glCtx, int buffer) {
        final int prev = glCtx.vaos.boundEBO;
        GLSMBuffers.bindBufferInternal(glCtx, GL15.GL_ELEMENT_ARRAY_BUFFER, buffer);
        return prev;
    }

    private static void restoreElementBuffer(GLContextState glCtx, int prev) {
        GLSMBuffers.bindBufferInternal(glCtx, GL15.GL_ELEMENT_ARRAY_BUFFER, prev);
    }

    private static long twinOffset(long offset, int indexSize, int stride) {
        return ProvokingVertexEmulation.sectionIndex(offset / indexSize, stride) * indexSize;
    }

    private static boolean drawsFromTwin(GLContextState glCtx, DrawKind kind, int mode, int count, int type, long offset, int baseVertex, int primcount) {
        final int indexSize = GLTypes.sizeBytes(type);
        if (offset % indexSize != 0) return false;
        final TwinBinding twin = glCtx.convertedDraws.twin;
        if (!ProvokingVertexEmulation.twin(glCtx, glCtx.vaos.boundEBO, type, ProvokingVertexEmulation.phase(offset / indexSize) + 1)) return false;
        if (offset / indexSize > (long) twin.stride - count) return false;
        final int prev = swapElementBuffer(glCtx, twin.buffer);
        try {
            issue(kind, mode, count, type, twinOffset(offset, indexSize, twin.stride), baseVertex, primcount);
        } finally {
            restoreElementBuffer(glCtx, prev);
        }
        return true;
    }

    private static boolean drawsMultiFromTwin(GLContextState glCtx, int mode, long pCount, int type, long pIndices, int drawcount, long pBaseVertex) {
        if (drawcount <= 0 || !ProvokingVertexEmulation.twinsIndices(glCtx, mode, type)) return false;
        final int indexSize = GLTypes.sizeBytes(type);
        int sections = 1;
        for (int i = 0; i < drawcount; i++) {
            final long offset = memGetAddress(pIndices + (long) i * POINTER_SIZE);
            if (offset % indexSize != 0) return false;
            sections = Math.max(sections, ProvokingVertexEmulation.phase(offset / indexSize) + 1);
        }
        final TwinBinding twin = glCtx.convertedDraws.twin;
        if (!ProvokingVertexEmulation.twin(glCtx, glCtx.vaos.boundEBO, type, sections)) return false;
        final Scratch s = glCtx.convertedDraws;
        s.offsets = scratch(s.offsets, Math.multiplyExact(drawcount, POINTER_SIZE));
        final long offsets = memAddress0(s.offsets);
        for (int i = 0; i < drawcount; i++) {
            final long offset = memGetAddress(pIndices + (long) i * POINTER_SIZE);
            final int count = memGetInt(pCount + 4L * i);
            if (offset < 0 || offset / indexSize > (long) twin.stride - count) return false;
            memPutAddress(offsets + (long) i * POINTER_SIZE, twinOffset(offset, indexSize, twin.stride));
        }
        final int prev = swapElementBuffer(glCtx, twin.buffer);
        try (var patch = TessellationState.forDraw(mode)) {
            RENDER_BACKEND.multiDrawElementsBaseVertex(patch.mode(mode), pCount, type, offsets, drawcount, pBaseVertex);
        } finally {
            restoreElementBuffer(glCtx, prev);
        }
        return true;
    }

    static void drawElementsIndirect(GLContextState glCtx, int mode, int type, long indirect, int drawcount, int stride) {
        if (rejectsNegative(drawcount) || drawcount == 0) return;
        final int step = indirectStep(indirect, stride, ELEMENTS_COMMAND_BYTES);
        if (step == 0) return;
        if (ProvokingVertexEmulation.twinsIndices(glCtx, mode, type) && drawsIndirectFromTwins(glCtx, mode, type, indirect, drawcount, stride, step)) return;
        final long commands = readCommands(glCtx, indirect, drawcount, step, ELEMENTS_COMMAND_BYTES);
        if (commands == 0L) return;
        drawConvertedIndirect(glCtx, mode, type, commands, drawcount, step);
    }

    private static boolean drawsIndirectFromTwins(GLContextState glCtx, int mode, int type, long indirect, int drawcount, int stride, int step) {
        if (step < ELEMENTS_COMMAND_BYTES || (step != ELEMENTS_COMMAND_BYTES
            && (BackendSupport.FLAGS & PrimitiveSupport.STRIDED_ELEMENTS_INDIRECT) == 0)) return false;
        final int commands = glCtx.boundOtherBuffers.get(GL40.GL_DRAW_INDIRECT_BUFFER);
        final TwinBinding twin = glCtx.convertedDraws.twin;
        if (!ProvokingVertexEmulation.indirectTwins(glCtx, glCtx.vaos.boundEBO, type, indirect, drawcount, step)) return false;
        final int prev = swapElementBuffer(glCtx, twin.buffer);
        GLSMBuffers.bindBufferInternal(glCtx, GL40.GL_DRAW_INDIRECT_BUFFER, twin.commandBuffer);
        try (var patch = TessellationState.forDraw(mode)) {
            RENDER_BACKEND.multiDrawElementsIndirect(patch.mode(mode), type, indirect, drawcount, stride);
        } finally {
            GLSMBuffers.bindBufferInternal(glCtx, GL40.GL_DRAW_INDIRECT_BUFFER, commands);
            restoreElementBuffer(glCtx, prev);
        }
        return true;
    }

    static void drawArraysIndirect(GLContextState glCtx, int mode, long indirect, int drawcount, int stride) {
        if (rejectsNegative(drawcount) || drawcount == 0) return;
        final int step = indirectStep(indirect, stride, ARRAYS_COMMAND_BYTES);
        if (step == 0) return;
        final long commands = readCommands(glCtx, indirect, drawcount, step, ARRAYS_COMMAND_BYTES);
        if (commands == 0L) return;
        drawConvertedIndirect(glCtx, mode, 0, commands, drawcount, step);
    }

    private static void drawConvertedIndirect(GLContextState glCtx, int mode, int type, long commands, int drawcount, int step) {
        final boolean indexed = type != 0;
        final int indexSize = indexed ? GLTypes.sizeBytes(type) : 0;
        final boolean restart = indexed && glCtx.restartActive(type);
        final boolean expands = !indexed || convertsMode(glCtx, mode) || restart && PrimitiveConverter.canExpand(mode);
        final int outMode = expands ? PrimitiveConverter.outputMode(mode) : mode;
        final long indexBufferSize = indexed ? GLSMBuffers.glGetBufferParameteri(GL15.GL_ELEMENT_ARRAY_BUFFER, GL15.GL_BUFFER_SIZE) : 0;
        long outputIndices = 0;
        for (int i = 0; i < drawcount; i++) {
            final long command = commands + (long) i * step;
            final int count = memGetInt(command);
            final int instances = memGetInt(command + 4);
            if (count == 0 || instances == 0) continue;
            final long first = Integer.toUnsignedLong(memGetInt(command + 8));
            if (count < 0 || instances < 0 || (!indexed && first + count > Integer.MAX_VALUE)) {
                recordError(GL11.GL_INVALID_OPERATION);
                return;
            }
            if (indexed && (first + count) * indexSize > indexBufferSize) {
                recordError(GL11.GL_INVALID_OPERATION);
                return;
            }
            outputIndices += expands ? PrimitiveConverter.outputCount(mode, count) : count;
            if (outputIndices * Integer.BYTES > Integer.MAX_VALUE) {
                recordError(GL11.GL_INVALID_OPERATION);
                return;
            }
        }
        if (outputIndices == 0) return;

        // Keep every command slot so gl_DrawID and Actinium's geometry replay see the original draw number.
        final Scratch s = glCtx.convertedDraws;
        s.dst = scratch(s.dst, (int) (outputIndices * Integer.BYTES));
        s.convertedCommands = scratch(s.convertedCommands, Math.multiplyExact(drawcount, ELEMENTS_COMMAND_BYTES));
        int written = 0;
        for (int i = 0; i < drawcount; i++) {
            final long command = commands + (long) i * step;
            final int count = memGetInt(command);
            final int instances = memGetInt(command + 4);
            final int first = memGetInt(command + 8);
            final long target = memAddress0(s.convertedCommands) + (long) i * ELEMENTS_COMMAND_BYTES;
            final long dst = memAddress0(s.dst) + (long) written * Integer.BYTES;
            int convertedCount = 0;
            if (count != 0 && instances != 0) {
                if (indexed) {
                    final long offset = Integer.toUnsignedLong(first) * indexSize;
                    final long src = readIndices(glCtx, type, count, offset);
                    convertedCount = convertBatchIndices(glCtx, mode, type, count, src, dst, expands, restart);
                } else {
                    PrimitiveConverter.generate(mode, glCtx.provokingIn, glCtx.provokingOut, first, count, dst, PATTERN_TYPE);
                    convertedCount = PrimitiveConverter.outputCount(mode, count);
                }
            }
            memPutInt(target, convertedCount);
            memPutInt(target + 4, instances);
            memPutInt(target + 8, written);
            memPutInt(target + 12, indexed ? memGetInt(command + 12) : 0);
            memPutInt(target + 16, memGetInt(command + (indexed ? 16 : 12)));
            written += convertedCount;
        }
        if (written == 0) return;

        if (s.ebo == 0) s.ebo = RENDER_BACKEND.genBuffers();
        if (s.indirectBuffer == 0) s.indirectBuffer = RENDER_BACKEND.genBuffers();
        final int previousIndirect = glCtx.boundOtherBuffers.get(GL40.GL_DRAW_INDIRECT_BUFFER);
        final int previousElements = swapElementBuffer(glCtx, s.ebo);
        final int suspended = !restart || expands ? suspendRestart(glCtx) : 0;
        try {
            s.dst.limit(written * Integer.BYTES);
            RENDER_BACKEND.bufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, s.dst, GL15.GL_STREAM_DRAW);
            GLSMBuffers.bindBufferInternal(glCtx, GL40.GL_DRAW_INDIRECT_BUFFER, s.indirectBuffer);
            RENDER_BACKEND.bufferData(GL40.GL_DRAW_INDIRECT_BUFFER, s.convertedCommands, GL15.GL_STREAM_DRAW);
            try (var patch = TessellationState.forDraw(outMode)) {
                RENDER_BACKEND.multiDrawElementsIndirect(patch.mode(outMode), PATTERN_TYPE, 0L, drawcount, 0);
            }
        } finally {
            GLSMBuffers.bindBufferInternal(glCtx, GL40.GL_DRAW_INDIRECT_BUFFER, previousIndirect);
            restoreElementBuffer(glCtx, previousElements);
            restoreRestart(glCtx, suspended);
        }
    }

    private static long readIndices(GLContextState glCtx, int type, int count, long offset) {
        final Scratch s = glCtx.convertedDraws;
        final int bytes = Math.multiplyExact(count, GLTypes.sizeBytes(type));
        s.src = scratch(s.src, bytes);
        if (!BufferContents.read(glCtx.vaos.boundEBO, offset, s.src) && !ProvokingVertexEmulation.copyElements(glCtx.vaos.boundEBO, offset, s.src)) {
            RENDER_BACKEND.getBufferSubData(GL15.GL_ELEMENT_ARRAY_BUFFER, offset, s.src);
            GLSMDraws.convertReadbackBytes += bytes;
        }
        return memAddress0(s.src);
    }

    private static int convertBatchIndices(GLContextState glCtx, int mode, int type, int count, long src, long dst,
                                           boolean expands, boolean restart) {
        final int restartIndex = restart ? glCtx.restartIndex(type) : 0;
        if (expands) {
            return restart
                ? PrimitiveConverter.translateRestart(mode, glCtx.provokingIn, glCtx.provokingOut, src, type, count, restartIndex, dst, PATTERN_TYPE)
                : PrimitiveConverter.translate(mode, glCtx.provokingIn, glCtx.provokingOut, src, type, count, 0, dst, PATTERN_TYPE);
        }
        if (restart && (glCtx.primitiveRestartFixedIndexState.isEnabled() || rewritesRestartIndex(indexAction(type), type, true, restartIndex))) {
            PrimitiveConverter.rewriteRestart(src, type, count, restartIndex, dst, PATTERN_TYPE);
        } else {
            PrimitiveConverter.widen(src, type, count, 0, dst, PATTERN_TYPE);
        }
        return count;
    }

    static int readDrawCount(GLContextState glCtx, long offset, int maxdrawcount) {
        final Scratch s = glCtx.convertedDraws;
        s.commands = scratch(s.commands, 4);
        if ((offset & 3) != 0) {
            recordError(GL11.GL_INVALID_VALUE);
            return -1;
        }
        if (!readRange(GL46.GL_PARAMETER_BUFFER, offset, Integer.BYTES, s.commands)) return -1;
        final int count = memGetInt(memAddress0(s.commands));
        return Integer.compareUnsigned(count, maxdrawcount) < 0 ? count : maxdrawcount;
    }

    private static long readCommands(GLContextState glCtx, long indirect, int drawcount, int step, int commandBytes) {
        final Scratch s = glCtx.convertedDraws;
        final long bytes = (long) (drawcount - 1) * step + commandBytes;
        if (bytes > Integer.MAX_VALUE) {
            recordError(GL11.GL_INVALID_OPERATION);
            return 0L;
        }
        s.commands = scratch(s.commands, (int) bytes);
        return readRange(GL40.GL_DRAW_INDIRECT_BUFFER, indirect, (int) bytes, s.commands) ? memAddress0(s.commands) : 0L;
    }

    private static int indirectStep(long indirect, int stride, int commandBytes) {
        if (indirect < 0 || (indirect & 3) != 0 || stride < 0 || (stride & 3) != 0) {
            recordError(GL11.GL_INVALID_VALUE);
            return 0;
        }
        return stride == 0 ? commandBytes : stride;
    }

    private static boolean readRange(int target, long offset, int bytes, ByteBuffer dst) {
        if (offset < 0 || offset > (long) RENDER_BACKEND.getBufferParameteri(target, GL15.GL_BUFFER_SIZE) - bytes) {
            recordError(GL11.GL_INVALID_OPERATION);
            return false;
        }
        RENDER_BACKEND.getBufferSubData(target, offset, dst);
        GLSMDraws.convertReadbackBytes += bytes;
        return true;
    }

    static boolean rejectsNegative(int value) {
        if (value >= 0) return false;
        recordError(GL11.GL_INVALID_VALUE);
        return true;
    }

    private static void drawPattern(GLContextState glCtx, DrawKind kind, int mode, int outMode, int vertices, int count, long offset, int baseVertex, int primcount) {
        final Scratch s = glCtx.convertedDraws;
        final int slot = mode * 4 + (glCtx.provokingIn == GL32.GL_FIRST_VERTEX_CONVENTION ? 0 : 2) + (glCtx.provokingOut == GL32.GL_FIRST_VERTEX_CONVENTION ? 0 : 1);
        if (s.patternEbos[slot] == 0) s.patternEbos[slot] = RENDER_BACKEND.genBuffers();
        final int prev = swapElementBuffer(glCtx, s.patternEbos[slot]);
        try {
            if (vertices > s.patternVertices[slot]) growPattern(s, slot, mode, glCtx.provokingIn, glCtx.provokingOut, vertices);
            issue(kind, outMode, count, PATTERN_TYPE, offset, baseVertex, primcount);
        } finally {
            restoreElementBuffer(glCtx, prev);
        }
    }

    private static void growPattern(Scratch s, int slot, int mode, int inPv, int outPv, int vertices) {
        int capacity = Math.max(MIN_PATTERN_VERTICES, s.patternVertices[slot]);
        while (capacity < vertices) capacity = capacity > Integer.MAX_VALUE / 2 ? vertices : capacity * 2;
        final ByteBuffer data = memAlloc(Math.multiplyExact(PrimitiveConverter.outputCount(mode, capacity), PATTERN_INDEX_BYTES));
        try {
            PrimitiveConverter.generate(mode, inPv, outPv, 0, capacity, memAddress0(data), PATTERN_TYPE);
            RENDER_BACKEND.bufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, data, GL15.GL_STATIC_DRAW);
        } finally {
            memFree(data);
        }
        s.patternVertices[slot] = capacity;
    }

    private static void drawScratch(GLContextState glCtx, DrawKind kind, int mode, int count, int type, int baseVertex, int primcount, boolean quad) {
        final Scratch s = glCtx.convertedDraws;
        if (s.ebo == 0) s.ebo = RENDER_BACKEND.genBuffers();
        final int prev = swapElementBuffer(glCtx, s.ebo);
        final long perfStart = quad && GLSMPerfDebug.isEnabled() ? GLSMPerfDebug.begin(GLSMPerfDebug.Stage.QUAD_SCRATCH_UPLOAD_DRAW) : 0L;
        try {
            s.dst.limit(count * GLTypes.sizeBytes(type));
            RENDER_BACKEND.bufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, s.dst, GL15.GL_STREAM_DRAW);
            issue(kind, mode, count, type, 0L, baseVertex, primcount);
        } finally {
            if (quad) GLSMPerfDebug.end(GLSMPerfDebug.Stage.QUAD_SCRATCH_UPLOAD_DRAW, perfStart);
            restoreElementBuffer(glCtx, prev);
        }
    }

    private static void issue(DrawKind kind, int mode, int count, int type, long offset, int baseVertex, int primcount) {
        try (var patch = TessellationState.forDraw(mode)) {
            int primitive = patch.mode(mode);
            switch (kind) {
                case PLAIN -> RENDER_BACKEND.drawElements(primitive, count, type, offset);
                case BASE_VERTEX -> RENDER_BACKEND.drawElementsBaseVertex(primitive, count, type, offset, baseVertex);
                case INSTANCED -> RENDER_BACKEND.drawElementsInstanced(primitive, count, type, offset, primcount);
            }
        }
    }

    private static int suspendRestart(GLContextState glCtx) {
        int suspended = 0;
        if (glCtx.primitiveRestartState.isEnabled()) {
            glCtx.primitiveRestartState.storeEnabled(false);
            RENDER_BACKEND.disable(GL31.GL_PRIMITIVE_RESTART);
            suspended |= 1;
        }
        if (glCtx.primitiveRestartFixedIndexState.isEnabled()) {
            glCtx.primitiveRestartFixedIndexState.storeEnabled(false);
            RENDER_BACKEND.disable(GL43.GL_PRIMITIVE_RESTART_FIXED_INDEX);
            suspended |= 2;
        }
        return suspended;
    }

    private static void restoreRestart(GLContextState glCtx, int suspended) {
        if ((suspended & 2) != 0) {
            glCtx.primitiveRestartFixedIndexState.storeEnabled(true);
            RENDER_BACKEND.enable(GL43.GL_PRIMITIVE_RESTART_FIXED_INDEX);
        }
        if ((suspended & 1) != 0) {
            glCtx.primitiveRestartState.storeEnabled(true);
            RENDER_BACKEND.enable(GL31.GL_PRIMITIVE_RESTART);
        }
    }

    static void releaseScratch(GLContextState glCtx, boolean deleteBuffers) {
        final Scratch s = glCtx.convertedDraws;
        if (deleteBuffers) {
            if (s.ebo != 0) RENDER_BACKEND.deleteBuffers(s.ebo);
            if (s.indirectBuffer != 0) RENDER_BACKEND.deleteBuffers(s.indirectBuffer);
            for (int buffer : s.patternEbos) {
                if (buffer != 0) RENDER_BACKEND.deleteBuffers(buffer);
            }
        }
        memFree(s.src);
        memFree(s.dst);
        memFree(s.commands);
        memFree(s.convertedCommands);
        memFree(s.offsets);
        s.src = s.dst = s.commands = s.convertedCommands = s.offsets = null;
        s.ebo = s.indirectBuffer = 0;
        Arrays.fill(s.patternEbos, 0);
        Arrays.fill(s.patternVertices, 0);
    }

    private static ByteBuffer scratch(ByteBuffer buffer, int bytes) {
        if (buffer != null && buffer.capacity() >= bytes) {
            buffer.clear();
            buffer.limit(bytes);
            return buffer;
        }
        int capacity = Math.max(MIN_SCRATCH_BYTES, buffer == null ? 0 : buffer.capacity());
        while (capacity < bytes) {
            capacity = capacity > Integer.MAX_VALUE / 2 ? bytes : capacity * 2;
        }
        final ByteBuffer grown = memAlloc(capacity);
        if (buffer != null) memFree(buffer);
        grown.limit(bytes);
        return grown;
    }
}

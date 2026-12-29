package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.debug.GLSMDebug;
import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebug;
import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.backend.convert.PrimitiveConverter;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL32;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress0;
import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAlloc;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memGetByte;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memGetInt;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memGetShort;

/**
 * Shared quad-to-triangle EBO for core profile GL_QUADS emulation.
 *
 * <p>Maintains a single growable element buffer with pre-computed indices mapping
 * GL_QUADS vertex order to GL_TRIANGLES: {@code (0,1,3, 1,2,3)} per quad.
 * Uses {@code GL_LAST_VERTEX_CONVENTION} winding (Mesa {@code do_quad} LAST path)
 * so both emitted triangles share the quad's provoking vertex (v3).
 */
public final class QuadConverter {
    public static final int INDEX_TYPE = GL11.GL_UNSIGNED_INT;

    private static int eboId;
    private static int maxQuads;

    private QuadConverter() {}

    private static void ensureCapacity(int quadCount) {
        if (quadCount <= maxQuads) return;

        // Round up to power of 2 for amortized growth
        int newMaxQuads = Math.max(256, maxQuads);
        while (newMaxQuads < quadCount) {
            newMaxQuads *= 2;
        }

        if (eboId == 0) {
            eboId = RENDER_BACKEND.genBuffers();
        }

        final ByteBuffer indexData = memAlloc(Math.multiplyExact(newMaxQuads, 6 * Integer.BYTES));
        try {
            PrimitiveConverter.generate(GL11.GL_QUADS, GL32.GL_LAST_VERTEX_CONVENTION, GL32.GL_LAST_VERTEX_CONVENTION,
                0, newMaxQuads * 4, memAddress0(indexData), INDEX_TYPE);
            GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, eboId);
            RENDER_BACKEND.bufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, indexData, GL15.GL_STATIC_DRAW);
        } finally {
            memFree(indexData);
        }
        maxQuads = newMaxQuads;
    }

    /**
     * Attach the shared quad index buffer to the currently bound Actinium-owned VAO.
     * The caller must have selected the VAO before invoking this method.
     */
    public static synchronized void attachSharedEboToCurrentVao() {
        ensureCapacity(1);
        GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, eboId);
    }

    static boolean needsSharedEboBind(int currentEbo, int sharedEbo) {
        return currentEbo != sharedEbo;
    }

    public static void drawQuadsAsTriangles(int first, int vertexCount) {
        final GLContextState glCtx = GLStateManager.ctx();
        ProvokingVertexEmulation.refreshIfRelinked(glCtx);
        ConvertedDraws.drawArrays(glCtx, GL11.GL_QUADS, first, vertexCount, 1, false);
    }

    public static void drawQuadsAsTrianglesInstanced(int first, int vertexCount, int primcount) {
        final GLContextState glCtx = GLStateManager.ctx();
        ProvokingVertexEmulation.refreshIfRelinked(glCtx);
        ConvertedDraws.drawArrays(glCtx, GL11.GL_QUADS, first, vertexCount, primcount, true);
    }

    static synchronized void drawSharedQuads(int first, int vertexCount, int primcount, boolean instanced) {
        final int quadCount = vertexCount / 4;
        final int prevEbo = GLStateManager.getBoundEBO();
        try {
            ensureCapacity(first / 4 + quadCount);
            // Native callers can detach the EBO without updating the cached binding.
            GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, eboId);
            final long offset = (long) (first / 4) * 6 * Integer.BYTES;
            if (GLSMDebug.isEnabled()) GLSMDebug.logQuadConversion(first, vertexCount, eboId, prevEbo, offset);
            try (var patch = TessellationState.forDraw(GL11.GL_TRIANGLES)) {
                int mode = patch.mode(GL11.GL_TRIANGLES);
                if (instanced) {
                    RENDER_BACKEND.drawElementsInstanced(mode, quadCount * 6, INDEX_TYPE, offset, primcount);
                } else {
                    RENDER_BACKEND.drawElements(mode, quadCount * 6, INDEX_TYPE, offset);
                }
            }
        } finally {
            if (needsSharedEboBind(prevEbo, eboId)) GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, prevEbo);
        }
    }

    public static void drawQuadElementsAsTriangles(int indexCount, int type, long offset) {
        if (indexCount == 0) {
            final long perfStart = GLSMPerfDebug.isEnabled() ? GLSMPerfDebug.begin(GLSMPerfDebug.Stage.QUAD_ELEMENTS) : 0L;
            GLSMPerfDebug.end(GLSMPerfDebug.Stage.QUAD_ELEMENTS, perfStart);
            return;
        }
        ConvertedDraws.drawElements(GLStateManager.ctx(), ConvertedDraws.DrawKind.PLAIN, GL11.GL_QUADS, indexCount, type, offset, 0, 1);
    }

    public static void drawQuadElementsAsTriangles(IntBuffer indices) {
        drawClientQuads(indices.remaining(), GL11.GL_UNSIGNED_INT, MemoryUtilities.memAddress(indices));
    }

    public static void drawQuadElementsAsTriangles(ShortBuffer indices) {
        drawClientQuads(indices.remaining(), GL11.GL_UNSIGNED_SHORT, MemoryUtilities.memAddress(indices));
    }

    public static void drawQuadElementsAsTriangles(int count, int type, ByteBuffer indices) {
        if (count < 0 || (long) count * GLTypes.sizeBytes(type) > indices.remaining()) {
            throw new IllegalArgumentException("Quad indices exceed the client buffer");
        }
        drawClientQuads(count, type, MemoryUtilities.memAddress(indices));
    }

    private static void drawClientQuads(int count, int type, long indices) {
        final GLContextState glCtx = GLStateManager.ctx();
        ProvokingVertexEmulation.refreshIfRelinked(glCtx);
        ConvertedDraws.drawClientElements(glCtx, ConvertedDraws.DrawKind.PLAIN, GL11.GL_QUADS, count, type, indices, 0, 1);
    }

    public static void triangulateQuads(long srcAddr, int srcType, long dstAddr, int dstType, int quadCount) {
        triangulateQuads(srcAddr, srcType, dstAddr, dstType, quadCount, 0);
    }

    public static void triangulateQuads(long srcAddr, int srcType, long dstAddr, int dstType, int quadCount, int minVtx) {
        PrimitiveConverter.translate(GL11.GL_QUADS, GL32.GL_LAST_VERTEX_CONVENTION, GL32.GL_LAST_VERTEX_CONVENTION,
            srcAddr, srcType, quadCount * 4, minVtx, dstAddr, dstType);
    }

    public static void widenIndices(long srcAddr, int srcType, long dstAddr, int dstType, int count) {
        widenIndices(srcAddr, srcType, dstAddr, dstType, count, 0);
    }

    public static void widenIndices(long srcAddr, int srcType, long dstAddr, int dstType, int count, int minVtx) {
        PrimitiveConverter.widen(srcAddr, srcType, count, minVtx, dstAddr, dstType);
    }

    /**
     * Scan {@code count} indices at {@code srcAddr} of {@code srcType}. Returns
     * {@code (max << 32) | (min & 0xFFFFFFFFL)} or {@code -1L} for an unsupported
     * type or empty range.
     */
    public static long scanMinMaxIndex(long srcAddr, int srcType, int count) {
        if (count <= 0) return -1L;
        long min = Long.MAX_VALUE;
        long max = Long.MIN_VALUE;
        switch (srcType) {
            case GL11.GL_UNSIGNED_BYTE -> {
                for (int i = 0; i < count; i++) {
                    final int v = memGetByte(srcAddr + i) & 0xFF;
                    if (v < min) min = v;
                    if (v > max) max = v;
                }
            }
            case GL11.GL_UNSIGNED_SHORT -> {
                for (int i = 0; i < count; i++) {
                    final int v = memGetShort(srcAddr + i * 2L) & 0xFFFF;
                    if (v < min) min = v;
                    if (v > max) max = v;
                }
            }
            case GL11.GL_UNSIGNED_INT -> {
                for (int i = 0; i < count; i++) {
                    final long v = memGetInt(srcAddr + i * 4L) & 0xFFFFFFFFL;
                    if (v < min) min = v;
                    if (v > max) max = v;
                }
                // readIndex / writeIndex / rebase all route UINT through signed int.
                // Reject the > 2^31 slice so the caller bails rather than silently
                // emitting negative indices. MC never hits this in practice.
                if (max > Integer.MAX_VALUE) return -1L;
            }
            default -> {
                return -1L;
            }
        }
        return (max << 32) | (min & 0xFFFFFFFFL);
    }

    /**
     * Clean up the shared EBO.
     */
    public static synchronized void destroy() {
        if (eboId != 0) {
            GLSMBuffers.glDeleteBuffers(eboId);
            eboId = 0;
            maxQuads = 0;
        }
    }
}

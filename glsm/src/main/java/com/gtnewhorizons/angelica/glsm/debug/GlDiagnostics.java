package com.gtnewhorizons.angelica.glsm.debug;

import java.nio.ByteBuffer;

/** Receives explicit GL diagnostic requests from rendering code. */
public interface GlDiagnostics {

    /** Reports whether diagnostic requests are enabled. */
    boolean isEnabled();

    /** Records the requested draw state while diagnostics are enabled. */
    void logStreamingDraw(int drawMode, int flags, int vertexSize, int vertexCount, int byteCount, int firstVertex, boolean persistent, int vao, int bufferId, ByteBuffer packed);

    /** Records the requested draw state while diagnostics are enabled. */
    void logQuadConversion(int firstVertex, int vertexCount, int eboId, int prevEbo, long indexOffset);

    /** Records the requested draw state while diagnostics are enabled. */
    void logFfpPreDraw(int flags);

    /** Records the requested draw state while diagnostics are enabled. */
    void logDrawArrays(String path, int mode, int first, int count);

    /** Records the requested draw state while diagnostics are enabled. */
    void logDrawElements(String path, int mode, int count, int type, long offset);

    /** Records the requested draw state while diagnostics are enabled. */
    void logClientArrayUpload(int totalBytes, int capacity, int targetVbo, int savedVbo, int[] offsets);

    /** Records the requested draw state while diagnostics are enabled. */
    void logBufferBuilderUpload(String format, int drawMode, int vertexFlags, int stride, int vertexCount, int byteCount, int vao, int vbo);

    /** Records the requested draw state while diagnostics are enabled. */
    void logVertexBufferUpload(String format, int vertexFlags, int stride, int byteCount, int vbo, int vao);

    /** Records the requested draw state while diagnostics are enabled. */
    void logVertexBufferDraw(String format, int drawMode, int vertexFlags, int stride, int vertexCount, int vbo, int vao);

    /** Records the requested draw state while diagnostics are enabled. */
    void logDrawOnActiveProgram(String path, int drawMode, int flags, int vertexCount, int program);

    /** Reports whether diagnostic requests are enabled. */
    boolean shouldLogDrawDiagnostics();
}

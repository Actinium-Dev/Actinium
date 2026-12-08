package com.gtnewhorizons.angelica.glsm.debug;

import java.nio.ByteBuffer;
import java.util.Objects;

/** Keeps ordinary rendering independent of the optional diagnostic implementation. */
public final class GLSMDebug {
    private static volatile GlDiagnostics diagnostics;

    private GLSMDebug() {}

    /** Installs the DEBUG implementation before diagnostic requests can be enabled. */
    public static void install(GlDiagnostics implementation) {
        diagnostics = Objects.requireNonNull(implementation, "implementation");
    }

    public static boolean isEnabled() {
        GlDiagnostics active = diagnostics;
        return active != null && active.isEnabled();
    }

    public static void logStreamingDraw(int drawMode, int flags, int vertexSize, int vertexCount, int byteCount, int firstVertex, boolean persistent, int vao, int bufferId, ByteBuffer packed) {
        GlDiagnostics active = diagnostics;
        if (active != null) active.logStreamingDraw(drawMode, flags, vertexSize, vertexCount, byteCount, firstVertex, persistent, vao, bufferId, packed);
    }

    public static void logQuadConversion(int firstVertex, int vertexCount, int eboId, int prevEbo, long indexOffset) {
        GlDiagnostics active = diagnostics;
        if (active != null) active.logQuadConversion(firstVertex, vertexCount, eboId, prevEbo, indexOffset);
    }

    public static void logFfpPreDraw(int flags) {
        GlDiagnostics active = diagnostics;
        if (active != null) active.logFfpPreDraw(flags);
    }

    public static void logDrawArrays(String path, int mode, int first, int count) {
        GlDiagnostics active = diagnostics;
        if (active != null) active.logDrawArrays(path, mode, first, count);
    }

    public static void logDrawElements(String path, int mode, int count, int type, long offset) {
        GlDiagnostics active = diagnostics;
        if (active != null) active.logDrawElements(path, mode, count, type, offset);
    }

    public static void logClientArrayUpload(int totalBytes, int capacity, int targetVbo, int savedVbo, int[] offsets) {
        GlDiagnostics active = diagnostics;
        if (active != null) active.logClientArrayUpload(totalBytes, capacity, targetVbo, savedVbo, offsets);
    }

    public static void logBufferBuilderUpload(String format, int drawMode, int vertexFlags, int stride, int vertexCount, int byteCount, int vao, int vbo) {
        GlDiagnostics active = diagnostics;
        if (active != null) active.logBufferBuilderUpload(format, drawMode, vertexFlags, stride, vertexCount, byteCount, vao, vbo);
    }

    public static void logVertexBufferUpload(String format, int vertexFlags, int stride, int byteCount, int vbo, int vao) {
        GlDiagnostics active = diagnostics;
        if (active != null) active.logVertexBufferUpload(format, vertexFlags, stride, byteCount, vbo, vao);
    }

    public static void logVertexBufferDraw(String format, int drawMode, int vertexFlags, int stride, int vertexCount, int vbo, int vao) {
        GlDiagnostics active = diagnostics;
        if (active != null) active.logVertexBufferDraw(format, drawMode, vertexFlags, stride, vertexCount, vbo, vao);
    }

    public static void logDrawOnActiveProgram(String path, int drawMode, int flags, int vertexCount, int program) {
        GlDiagnostics active = diagnostics;
        if (active != null) active.logDrawOnActiveProgram(path, drawMode, flags, vertexCount, program);
    }

    public static boolean shouldLogDrawDiagnostics() {
        GlDiagnostics active = diagnostics;
        return active != null && active.shouldLogDrawDiagnostics();
    }
}

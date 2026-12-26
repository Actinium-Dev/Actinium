package com.gtnewhorizons.angelica.glsm.hooks;

import com.gtnewhorizons.angelica.glsm.DeferredTextureBinding;
import com.gtnewhorizons.angelica.glsm.DisplayListManager;
import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.recording.CommandRecorder;
import org.lwjgl.opengl.GL15;

import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;

/** Drains deferred geometry before changing state that is not stored with each batch. */
public final class BatchStateGuard {
    public static Runnable flush;
    /** Drains deferred geometry before the host submits a blended immediate draw. */
    public static Runnable drawFlush;
    /** Reports physical submissions while an entity renderer tracks immediate draw ordering. */
    public static IntConsumer drawCounter;
    /** A contiguous draw that still depends on the current GL state, including the model-view matrix. */
    public static Runnable liveDraw;
    /** A vertex stream whose textures and framebuffer attachments must remain valid until submission. */
    public static Runnable framebufferDraw;
    /** A program change must wait while the host can batch the current draw. */
    public static volatile BooleanSupplier batchingAllowed = () -> false;
    private static int suspended;

    private BatchStateGuard() {}

    public static void suspend() { suspended++; }
    public static void resume() { suspended--; }
    public static boolean isSuspended() { return suspended != 0; }

    /** Whether the renderer currently in control defers its draws into a batch. */
    public static boolean isBatching() { return batchingAllowed.getAsBoolean(); }

    public static void beforeChange() {
        run(flush);
    }

    /** Lets the host submit deferred geometry before an immediate draw. */
    public static void beforeDraw() {
        beforePhysicalDraw();
        DeferredTextureBinding.consume();
    }

    /** Orders deferred geometry without consuming the texture binding needed by FFP. */
    public static void beforePhysicalDraw() {
        flushLiveDraw();
        run(drawFlush);
    }

    /** Completes the live draw before its inputs change or another command observes its result. */
    public static void flushLiveDraw() {
        if (liveDraw != null) run(liveDraw);
    }

    /** Preserve draw order across texture updates, attachment changes and readbacks. */
    public static void beforeTextureOrFramebufferAccess() {
        flushLiveDraw();
        if (framebufferDraw != null) run(framebufferDraw);
    }

    private static void run(Runnable action) {
        if (action == null || suspended != 0 || !GLStateManager.isMainThread()
            || DisplayListManager.getRecordMode() == DisplayListManager.RecordMode.COMPILE) return;
        final CommandRecorder recorder = DisplayListManager.isRecording() ? DisplayListManager.pauseRecording() : null;
        suspend();
        try {
            flushPreservingVertexBindings(action);
        } finally {
            resume();
            if (recorder != null) DisplayListManager.resumeRecording(recorder);
        }
    }

    private static void flushPreservingVertexBindings(Runnable action) {
        final GLContextState context = GLStateManager.ctx();
        final int vao = context.boundVAO;
        final int ebo = context.vaos.boundEBO;
        final int vbo = context.boundVBO;
        try {
            action.run();
        } finally {
            // An indexed draw may already hold a byte offset into the caller's VAO-specific element buffer.
            if (context.boundVAO != vao) GLSMVertexInput.glBindVertexArray(vao);
            if (context.vaos.boundEBO != ebo) GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, ebo);
            if (context.boundVBO != vbo) GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
        }
    }
}

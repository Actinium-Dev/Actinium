package com.gtnewhorizons.angelica.debugger.scene;

import com.gtnewhorizons.angelica.glsm.debug.capture.RenderCapture;
import java.nio.file.Path;
import java.util.Map;
import java.util.function.Supplier;

/** Owns manual recording requests, frame boundaries and terminal recording state. */
public interface CaptureSession extends RenderCapture, AutoCloseable {
    enum Mode { NEXT_FRAME, CONTINUOUS }

    /** Creates a recording destination that stays unopened until a manual request executes. */
    static CaptureSession create(Path directory) {
        return new CaptureSessionImpl(JsonLineCaptureOutputImpl.factory(directory), System::nanoTime);
    }

    /** Adds optional graphics queries performed only inside selected operations. */
    static CaptureSession create(Path directory, CaptureGraphics graphics) {
        return new CaptureSessionImpl(JsonLineCaptureOutputImpl.factory(directory), System::nanoTime, graphics);
    }

    /** Applies future selections; disabling ends an active recording. */
    void configure(CaptureOptions options);
    /** Arms a recording for the next eligible frame, rejecting concurrent requests. */
    boolean request(Mode mode);
    /** Indicates that the host must supply a frame boundary; disabled hooks require no game metadata. */
    boolean needsFrame();
    /** Starts the requested recording and extracts environment data once, when opening its file. */
    void beginFrame(long frameId, Supplier<Map<String, ?>> environment);
    /** Flushes a completed frame and finishes single-frame or failed recordings. */
    void endFrame(boolean successful);
    /** Ends recording on manual stop, world exit or renderer shutdown. */
    void stop(String reason);
    /** Returns current progress or the terminal outcome of the last request. */
    CaptureStatus status();
    /** Ends recording and rejects further requests. */
    @Override void close();
}

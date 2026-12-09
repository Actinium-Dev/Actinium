package net.coderbot.iris.debug.flight;

import com.gtnewhorizons.angelica.glsm.hooks.GpuCheckpointType;
import com.gtnewhorizons.angelica.glsm.hooks.GpuCommandPhase;
import com.gtnewhorizons.angelica.glsm.hooks.GpuCommandType;
import com.gtnewhorizons.angelica.glsm.profiling.PresentationDiagnostics;
import com.gtnewhorizons.angelica.glsm.profiling.PresentationTrace;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.Objects;
import java.util.function.BooleanSupplier;

/**
 * Exposes the single process-wide flight recording lifecycle to Minecraft and Iris render hooks.
 */
public final class GlFlightRecordingImpl implements GlFlightEvents, PresentationDiagnostics {
    private volatile GlFlightRecordingSession state;
    private final ThreadLocal<GlFlightRecordingSession> presentationSession = new ThreadLocal<>();
    private final BooleanSupplier enabled;
    private final Path directory;

    public GlFlightRecordingImpl(BooleanSupplier enabled, Path directory) {
        this.enabled = Objects.requireNonNull(enabled, "enabled");
        this.directory = Objects.requireNonNull(directory, "directory");
    }


    /** Starts the next client frame when recording is enabled. */
    public synchronized void beginFrame(long frameId) {
        if (enabled.getAsBoolean()) {
            if (state == null) state = initialize();
        } else if (state != null) {
            closeNormally();
        }
        GlFlightRecordingSession state = this.state;
        if (state != null) {
            state.beginFrame(frameId);
        }
    }

    /** Finishes the active client frame when recording is enabled. */
    public void endFrame() {
        GlFlightRecordingSession state = this.state;
        if (state != null) {
            state.endFrame();
        }
    }

    /** Marks entry into the native window buffer swap. */
    public void beginSwap() {
        GlFlightRecordingSession state = activeSession();
        if (state != null) {
            state.beginSwap();
        }
    }

    /** Marks successful return from the native window buffer swap. */
    public void endSwap() {
        GlFlightRecordingSession state = activeSession();
        if (state != null) {
            state.endSwap();
        }
    }

    /**
     * Records an existing Iris stage label as a coarse stage plus stable numeric hash.
     *
     * @param label existing stage label; this method does not retain or transform it into new text
     */
    public void markStage(String label) {
        GlFlightRecordingSession state = activeSession();
        if (state != null) {
            state.markStage(label);
        }
    }

    /** Returns whether command breadcrumbs have an enabled process-wide destination. */
    public boolean isEnabled() {
        return activeSession() != null;
    }

    @Override
    public void requestCheckpoint(int commandCode) {
        GlFlightRecordingSession session = activeSession();
        if (session != null) session.requestCheckpoint(commandCode);
    }

    /** Records a GPU command immediately before GLSM submits it to the native driver. */
    public void gpuCommand(
        GpuCommandType type,
        GpuCommandPhase phase,
        int program,
        int drawFramebuffer,
        int operand0,
        int operand1
    ) {
        GlFlightRecordingSession state = activeSession();
        if (state != null) {
            state.gpuCommand(type, phase, program, drawFramebuffer, operand0, operand1);
        }
    }

    /** Records lifecycle state for a non-blocking GPU completion checkpoint. */
    public void gpuCheckpoint(GpuCheckpointType type, long checkpointId, int commandCode) {
        GlFlightRecordingSession state = activeSession();
        if (state != null) {
            state.gpuCheckpoint(type, checkpointId, commandCode);
        }
    }

    /** Records entry into a persistent streaming source's frame-completion synchronization. */
    public void beginStreamingSync(GlFlightStreamingSource source) {
        GlFlightRecordingSession state = activeSession();
        if (state != null) {
            state.beginStreamingSync(source);
        }
    }

    /** Records successful return from a persistent streaming source's frame-completion synchronization. */
    public void endStreamingSync(GlFlightStreamingSource source) {
        GlFlightRecordingSession state = activeSession();
        if (state != null) {
            state.endStreamingSync(source);
        }
    }

    /**
     * Records a dimension transition before the previous shader pipeline is destroyed.
     *
     * @param previousDimension previous dimension key
     * @param currentDimension new dimension key
     */
    public void dimensionChange(String previousDimension, String currentDimension) {
        GlFlightRecordingSession state = activeSession();
        if (state != null) {
            state.dimensionChange(previousDimension, currentDimension);
        }
    }

    /** Records entry into shader-pipeline creation for the supplied dimension key. */
    public void beginPipelineCreate(String dimension) {
        GlFlightRecordingSession state = activeSession();
        if (state != null) {
            state.beginPipelineCreate(dimension);
        }
    }

    /** Records successful completion of shader-pipeline creation. */
    public void endPipelineCreate(String dimension) {
        GlFlightRecordingSession state = activeSession();
        if (state != null) {
            state.endPipelineCreate(dimension);
        }
    }

    /** Records entry into shader-pipeline destruction for the supplied dimension key. */
    public void beginPipelineDestroy(String dimension) {
        GlFlightRecordingSession state = activeSession();
        if (state != null) {
            state.beginPipelineDestroy(dimension);
        }
    }

    /** Records successful completion of shader-pipeline destruction. */
    public void endPipelineDestroy(String dimension) {
        GlFlightRecordingSession state = activeSession();
        if (state != null) {
            state.endPipelineDestroy(dimension);
        }
    }

    /**
     * Explicitly closes a normal client recording; persistence failures are logged without breaking shutdown.
     */
    public synchronized void closeNormally() {
        GlFlightRecordingSession state = this.state;
        if (state == null) {
            return;
        }
        this.state = null;
        try {
            try {
                state.closeGpuContext();
            } finally {
                state.retire();
            }
        } catch (IOException | RuntimeException e) {
            Logging.LOGGER.error("Failed to close the GL flight recording", e);
        }
    }

    @Override
    public synchronized PresentationTrace capture(long frameId, long submissionId, long requestedNanos, boolean loading) {
        GlFlightRecordingSession session = state;
        if (session == null) return null;
        session.retain();
        try {
            return new GlFlightPresentationTraceImpl(this, session, frameId, submissionId, requestedNanos, loading);
        } catch (RuntimeException | Error failure) {
            release(session);
            throw failure;
        }
    }

    GlFlightRecordingSession bindSession(GlFlightRecordingSession session) {
        GlFlightRecordingSession previous = presentationSession.get();
        if (session == null) presentationSession.remove();
        else presentationSession.set(session);
        return previous;
    }

    void release(GlFlightRecordingSession session) {
        try {
            session.release();
        } catch (IOException | RuntimeException failure) {
            Logging.LOGGER.error("Failed to release the GL flight recording after presentation", failure);
        }
    }

    private GlFlightRecordingSession activeSession() {
        GlFlightRecordingSession bound = presentationSession.get();
        return bound != null ? bound : state;
    }

    private GlFlightRecordingSession initialize() {
        try {
            GlFlightRecorder recorder = GlFlightRecorder.open(
                directory.resolve("gl-flight-" + System.currentTimeMillis() + "-" + System.nanoTime() + ".bin"),
                GlFlightRecorderMode.CRASH, 16_384);
            GlFlightRecordingSession state = GlFlightRecordingSession.create(recorder);
            if (state != null) {
                Logging.LOGGER.info("GL flight recorder enabled: mode={} file={}", recorder.mode(), recorder.recordingPath().orElseThrow());
            }
            return state;
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to initialize explicitly enabled GL flight recorder", e);
        }
    }

    private static final class Logging {
        private static final Logger LOGGER = LogManager.getLogger("ActiniumGlFlightRecorder");
    }
}

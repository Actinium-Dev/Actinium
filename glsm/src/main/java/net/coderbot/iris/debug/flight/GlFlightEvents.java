package net.coderbot.iris.debug.flight;

import com.gtnewhorizons.angelica.glsm.hooks.GpuCheckpointType;
import com.gtnewhorizons.angelica.glsm.hooks.GpuCommandPhase;
import com.gtnewhorizons.angelica.glsm.hooks.GpuCommandType;

/** Receives rendering lifecycle events without exposing the recorder implementation. */
public interface GlFlightEvents {

    /** Records the corresponding lifecycle boundary or command. */
    void beginFrame(long frameId);

    /** Records the corresponding lifecycle boundary or command. */
    void endFrame();

    /** Records the corresponding lifecycle boundary or command. */
    void beginSwap();

    /** Records the corresponding lifecycle boundary or command. */
    void endSwap();

    /** Records the corresponding lifecycle boundary or command. */
    void markStage(String label);

    /** Reports the active recording state. */
    boolean isEnabled();

    /** Polls and allocates native fences in the active session and current context. */
    void requestCheckpoint(int commandCode);

    /** Records the corresponding lifecycle boundary or command. */
    void gpuCommand(GpuCommandType type, GpuCommandPhase phase, int program, int drawFramebuffer, int operand0, int operand1);

    /** Records the corresponding lifecycle boundary or command. */
    void gpuCheckpoint(GpuCheckpointType type, long checkpointId, int commandCode);

    /** Records the corresponding lifecycle boundary or command. */
    void beginStreamingSync(GlFlightStreamingSource source);

    /** Records the corresponding lifecycle boundary or command. */
    void endStreamingSync(GlFlightStreamingSource source);

    /** Records the corresponding lifecycle boundary or command. */
    void dimensionChange(String previousDimension, String currentDimension);

    /** Records the corresponding lifecycle boundary or command. */
    void beginPipelineCreate(String dimension);

    /** Records the corresponding lifecycle boundary or command. */
    void endPipelineCreate(String dimension);

    /** Records the corresponding lifecycle boundary or command. */
    void beginPipelineDestroy(String dimension);

    /** Records the corresponding lifecycle boundary or command. */
    void endPipelineDestroy(String dimension);

    /** Records the corresponding lifecycle boundary or command. */
    void closeNormally();
}

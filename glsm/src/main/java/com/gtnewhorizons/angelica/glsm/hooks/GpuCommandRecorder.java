package com.gtnewhorizons.angelica.glsm.hooks;

/**
 * Receives allocation-free GPU command breadcrumbs immediately before native submission.
 */
public interface GpuCommandRecorder {
    /** Gates metadata collection and native fences before recording callbacks are invoked. */
    default boolean isEnabled() {
        return true;
    }

    /** Allows a diagnostic implementation to own native fences for the active recording. */
    default void requestCheckpoint(int commandCode) {}

    /**
     * Records one command with the GLSM state active at submission time.
     *
     * @param type stable command type
     * @param phase submission boundary represented by this breadcrumb
     * @param program active GLSL program requested through GLSM
     * @param drawFramebuffer active draw framebuffer
     * @param operand0 command-specific first operand
     * @param operand1 command-specific second operand
     */
    void record(
        GpuCommandType type,
        GpuCommandPhase phase,
        int program,
        int drawFramebuffer,
        int operand0,
        int operand1
    );

    /**
     * Records a checkpoint lifecycle event without performing any native operation.
     *
     * @param type checkpoint lifecycle type
     * @param checkpointId monotonically increasing per-context checkpoint id
     * @param commandCode command or pass-boundary code associated with the fence
     */
    void checkpoint(GpuCheckpointType type, long checkpointId, int commandCode);
}

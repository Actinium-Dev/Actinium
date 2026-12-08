package com.gtnewhorizons.angelica.debugger.cpu;

/** Tracks optional frame stages whose boundaries come from separate injection callbacks. */
public interface CpuStageRecorder {
    /** Starts a stage once; repeated queue-condition callbacks preserve its original timestamp. */
    void begin(String stage);
    /** Finishes a started stage; a skipped optional branch has no interval. */
    void end(String stage);
    /** Closes stages interrupted by a frame exception and clears their state for the next frame. */
    void finish();
}

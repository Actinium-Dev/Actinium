package com.gtnewhorizons.angelica.debugger.low;

import com.gtnewhorizons.angelica.glsm.profiling.CpuTiming;
import com.gtnewhorizons.angelica.glsm.profiling.GpuTiming;
import com.gtnewhorizons.angelica.glsm.profiling.ProfileSnapshot;
import com.gtnewhorizons.angelica.glsm.profiling.TaskEvent;
import java.util.Map;

/** Detects abnormal gameplay frames and retains bounded evidence from independent producers. */
public interface LowFrameMonitor extends AutoCloseable {
    /** Starts or reconfigures a session at a frame boundary; null settings disable collection. */
    void beginFrame(long frameId, LowFrameSettings settings, FrameSample.State state, Map<String, String> environment);
    /** Finishes the frame after CPU intervals and nonblocking GPU result polling. */
    void endFrame(boolean successful);
    /** Returns the active session identity, or zero while disabled. */
    long sessionId();
    /** Accepts a completed CPU interval on its issuing thread. */
    void cpu(CpuTiming timing);
    /** Accepts a task transition on either executor or render threads. */
    void task(TaskEvent event);
    /** Accepts a GPU result without changing its original frame identity. */
    void gpu(GpuTiming timing);
    /** Retains periodic counters and gauges with their observation timestamp. */
    void metrics(ProfileSnapshot snapshot);
    /** Accepts a retained presentation only in its original monitoring session. */
    void presentation(long sessionId, PresentationSample sample);
    /** Exports a pending partial capture and drains accepted reports. */
    @Override void close();
}

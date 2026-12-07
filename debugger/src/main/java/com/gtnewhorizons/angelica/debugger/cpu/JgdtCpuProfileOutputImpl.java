package com.gtnewhorizons.angelica.debugger.cpu;

import com.google.gson.JsonObject;
import com.gtnewhorizons.angelica.glsm.profiling.CpuTiming;
import com.gtnewhorizons.angelica.glsm.profiling.ProfileSnapshot;
import com.gtnewhorizons.angelica.glsm.profiling.TaskEvent;
import com.gtnewhorizons.angelica.glsm.profiling.RenderWorkload;
import java.util.Map;
import net.morphismmc.jgdt.profiler.Profiler;

/** Publishes game correlation data alongside JGDT zones and numeric plots. */
public final class JgdtCpuProfileOutputImpl implements CpuProfileOutput {
    @Override
    public boolean capturesTimings() { return true; }

    @Override
    public void timing(CpuTiming timing) {
        JsonObject event = new JsonObject();
        event.addProperty("type", "cpu_interval");
        event.addProperty("token", timing.token());
        event.addProperty("parentToken", timing.parentToken());
        event.addProperty("frameId", timing.frameId());
        event.addProperty("threadId", timing.threadId());
        event.addProperty("point", timing.point().name());
        event.addProperty("samplePeriod", timing.point().samplePeriod());
        event.addProperty("startNanos", timing.startNanos());
        event.addProperty("endNanos", timing.endNanos());
        event.addProperty("queueWaitNanos", timing.queueWaitNanos());
        event.addProperty("taskId", timing.taskId());
        event.addProperty("detail", timing.detail());
        Profiler.mark(event.toString());
        if (timing.queueWaitNanos() >= 0) {
            Profiler.plot(timing.point().name() + ".queue_wait_ms", timing.queueWaitNanos() / 1_000_000.0);
        }
    }

    @Override
    public void task(TaskEvent task) {
        JsonObject event = new JsonObject();
        event.addProperty("type", "cpu_task");
        event.addProperty("taskId", task.task().id());
        event.addProperty("point", task.task().point().name());
        event.addProperty("submittedFrameId", task.task().frameId());
        event.addProperty("submittedNanos", task.task().submittedNanos());
        event.addProperty("stage", task.stage().name());
        event.addProperty("frameId", task.frameId());
        event.addProperty("threadId", task.threadId());
        event.addProperty("timestampNanos", task.timestampNanos());
        event.addProperty("cpuToken", task.cpuToken());
        event.addProperty("uploadBytes", task.uploadBytes());
        Profiler.mark(event.toString());
    }

    @Override
    public void snapshot(ProfileSnapshot snapshot) {
        snapshot.counters().forEach((key, value) -> Profiler.plot(key.name(), value));
        snapshot.gauges().forEach((key, value) -> Profiler.plot(key.name(), value));
    }

    /** Sends source measurements with their numeric type and unit retained in the metric name. */
    public static void metrics(Map<String, Number> values) {
        values.forEach((name, value) -> {
            if (value instanceof Double || value instanceof Float) Profiler.plot(name, value.doubleValue());
            else Profiler.plot(name, value.longValue());
        });
    }

    /** Publishes work quantities separately from continuous CPU intervals. */
    public static void workload(RenderWorkload workload) {
        String prefix = workload.category() + "." + workload.stage() + ".pass." + workload.pass()
            + ".thread." + workload.threadId() + ".";
        Profiler.plot(prefix + "firstFrame", workload.firstFrame());
        Profiler.plot(prefix + "lastFrame", workload.lastFrame());
        Profiler.plot(prefix + "samples", workload.samples());
        workload.totals().forEach((name, value) -> Profiler.plot(prefix + name + ".total", value));
        workload.maxima().forEach((name, value) -> Profiler.plot(prefix + name + ".max", value));
    }
}

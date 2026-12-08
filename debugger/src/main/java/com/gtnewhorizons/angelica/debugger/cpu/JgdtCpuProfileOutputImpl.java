package com.gtnewhorizons.angelica.debugger.cpu;

import com.gtnewhorizons.angelica.glsm.profiling.CpuTiming;
import com.gtnewhorizons.angelica.glsm.profiling.ProfileSnapshot;
import com.gtnewhorizons.angelica.glsm.profiling.TaskEvent;
import com.gtnewhorizons.angelica.glsm.profiling.RenderWorkload;
import java.util.Map;
import net.morphismmc.jgdt.profiler.Profiler;

/** Publishes game correlation data alongside JGDT zones and numeric plots. */
public final class JgdtCpuProfileOutputImpl implements CpuProfileOutput {
    private static final String HEX_DIGITS = "0123456789abcdef";
    private final ThreadLocal<StringBuilder> messages = ThreadLocal.withInitial(() -> new StringBuilder(512));

    @Override
    public boolean capturesTimings() { return true; }

    @Override
    public void timing(CpuTiming timing) {
        StringBuilder event = messages.get();
        event.setLength(0);
        event.append("{\"type\":\"cpu_interval\",\"token\":").append(timing.token())
            .append(",\"parentToken\":").append(timing.parentToken())
            .append(",\"frameId\":").append(timing.frameId())
            .append(",\"threadId\":").append(timing.threadId())
            .append(",\"point\":");
        appendString(event, timing.point().name());
        event.append(",\"samplePeriod\":").append(timing.point().samplePeriod())
            .append(",\"startNanos\":").append(timing.startNanos())
            .append(",\"endNanos\":").append(timing.endNanos())
            .append(",\"queueWaitNanos\":").append(timing.queueWaitNanos())
            .append(",\"taskId\":").append(timing.taskId())
            .append(",\"detail\":");
        appendString(event, timing.detail());
        Profiler.mark(event.append('}').toString());
        if (timing.queueWaitNanos() >= 0) {
            Profiler.plot(timing.point().name() + ".queue_wait_ms", timing.queueWaitNanos() / 1_000_000.0);
        }
    }

    @Override
    public void task(TaskEvent task) {
        StringBuilder event = messages.get();
        event.setLength(0);
        event.append("{\"type\":\"cpu_task\",\"taskId\":").append(task.task().id())
            .append(",\"point\":");
        appendString(event, task.task().point().name());
        event.append(",\"submittedFrameId\":").append(task.task().frameId())
            .append(",\"submittedNanos\":").append(task.task().submittedNanos())
            .append(",\"stage\":");
        appendString(event, task.stage().name());
        event.append(",\"frameId\":").append(task.frameId())
            .append(",\"threadId\":").append(task.threadId())
            .append(",\"timestampNanos\":").append(task.timestampNanos())
            .append(",\"cpuToken\":").append(task.cpuToken())
            .append(",\"uploadBytes\":").append(task.uploadBytes());
        Profiler.mark(event.append('}').toString());
    }

    /** Matches JsonObject.toString() escaping without constructing a JSON object tree. */
    private static void appendString(StringBuilder target, String value) {
        if (value == null) {
            target.append("null");
            return;
        }
        target.append('"');
        int start = 0;
        for (int i = 0; i < value.length(); i++) {
            char character = value.charAt(i);
            if (character >= 32 && character != '"' && character != '\\'
                    && character != '\u2028' && character != '\u2029') continue;
            target.append(value, start, i);
            switch (character) {
                case '"' -> target.append("\\\"");
                case '\\' -> target.append("\\\\");
                case '\b' -> target.append("\\b");
                case '\f' -> target.append("\\f");
                case '\n' -> target.append("\\n");
                case '\r' -> target.append("\\r");
                case '\t' -> target.append("\\t");
                default -> target.append("\\u")
                    .append(HEX_DIGITS.charAt(character >>> 12))
                    .append(HEX_DIGITS.charAt(character >>> 8 & 15))
                    .append(HEX_DIGITS.charAt(character >>> 4 & 15))
                    .append(HEX_DIGITS.charAt(character & 15));
            }
            start = i + 1;
        }
        target.append(value, start, value.length()).append('"');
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

package com.dhj.actinium.debug.cpu;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.gtnewhorizons.angelica.debugger.cpu.CpuProfileOutput;
import com.gtnewhorizons.angelica.debugger.cpu.JgdtCpuProfileOutputImpl;
import com.gtnewhorizons.angelica.glsm.profiling.CpuTiming;
import com.gtnewhorizons.angelica.glsm.profiling.ProfilePoint;
import com.gtnewhorizons.angelica.glsm.profiling.TaskEvent;
import com.gtnewhorizons.angelica.glsm.profiling.TaskTrace;
import java.util.ArrayList;
import java.util.List;
import net.morphismmc.jgdt.profiler.Profiler;
import net.morphismmc.jgdt.profiler.ProfilerBackend;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JgdtCpuProfileOutputTest {
    private final CpuProfileOutput output = new JgdtCpuProfileOutputImpl();
    private final ProfilerBackend backend = mock(ProfilerBackend.class);
    private final List<String> messages = new ArrayList<>();

    @BeforeEach
    void registerBackend() {
        when(backend.getName()).thenReturn("cpu-json-test");
        when(backend.isAvailable()).thenReturn(true);
        doAnswer(call -> {
            messages.add(call.getArgument(0));
            return null;
        }).when(backend).mark(anyString(), anyInt());
        Profiler.registerBackend(backend);
    }

    @AfterEach
    void unregisterBackend() {
        Profiler.unregisterBackend(backend);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"section=5,6,7", "quotes=\"value\"; path=D:\\capture\\trace",
        "line\nreturn\rtab\tbackspace\bformfeed\f", "中文 / <tag>&='value'", "\u2028\u2029", "\uD83D\uDE80"})
    void intervalEncodingMatchesGsonAndPreservesDetails(String detail) {
        CpuTiming timing = new CpuTiming(Long.MAX_VALUE, 0, 9007199254740993L, 43,
            new ProfilePoint("point\"\\\n中文\u2028", 256), Long.MIN_VALUE, Long.MAX_VALUE, -1, detail, Long.MAX_VALUE);
        output.timing(timing);
        assertEquals(intervalJson(timing).toString(), messages.getFirst());
        JsonObject decoded = JsonParser.parseString(messages.getFirst()).getAsJsonObject();
        assertEquals(timing.point().name(), decoded.get("point").getAsString());
        assertEquals(timing.frameId(), decoded.get("frameId").getAsLong());
        assertEquals(timing.startNanos(), decoded.get("startNanos").getAsLong());
        assertEquals(detail, decoded.get("detail").isJsonNull() ? null : decoded.get("detail").getAsString());
    }

    @Test
    void everyControlCharacterRoundTripsInNamesAndDetails() {
        StringBuilder text = new StringBuilder("controls:");
        for (char value = 0; value < 32; value++) text.append(value);
        String value = text.toString();
        CpuTiming timing = new CpuTiming(1, 0, 1, 43, new ProfilePoint(value), 10, 20, -1, value, 0);
        output.timing(timing);
        assertEquals(intervalJson(timing).toString(), messages.getFirst());
        JsonObject decoded = JsonParser.parseString(messages.getFirst()).getAsJsonObject();
        assertEquals(value, decoded.get("point").getAsString());
        assertEquals(value, decoded.get("detail").getAsString());
    }

    @ParameterizedTest
    @EnumSource(TaskEvent.Stage.class)
    void taskEncodingPreservesEveryTransitionAndSubmissionIdentity(TaskEvent.Stage stage) {
        TaskTrace trace = new TaskTrace(Long.MAX_VALUE, 9007199254740993L,
            new ProfilePoint("chunk\"\\\n中文\u2029"), Long.MIN_VALUE);
        TaskEvent event = new TaskEvent(trace, stage, 71, 43, Long.MAX_VALUE, 123, -1);
        output.task(event);
        assertEquals(taskJson(event).toString(), messages.getFirst());
        JsonObject decoded = JsonParser.parseString(messages.getFirst()).getAsJsonObject();
        assertEquals(trace.point().name(), decoded.get("point").getAsString());
        assertEquals(stage.name(), decoded.get("stage").getAsString());
        assertEquals(trace.frameId(), decoded.get("submittedFrameId").getAsLong());
        assertEquals(trace.submittedNanos(), decoded.get("submittedNanos").getAsLong());
    }

    @Test
    void alternatingLongIntervalsAndTasksKeepsPreviouslyPublishedMessagesIntact() {
        CpuTiming longInterval = new CpuTiming(1, 0, 7, 43, ProfilePoint.WORLD, 10, 20, -1,
            "long\"\\\n中文".repeat(2048), 2);
        TaskEvent task = new TaskEvent(new TaskTrace(2, 7, ProfilePoint.CHUNK_BUILD, 10),
            TaskEvent.Stage.UPLOAD_SUBMITTED, 8, 43, 30, 1, Long.MAX_VALUE);
        CpuTiming shortInterval = new CpuTiming(3, 1, 8, 43, ProfilePoint.TICK, 30, 40, 2_000_000, null, 2);
        output.timing(longInterval);
        output.task(task);
        output.timing(shortInterval);
        output.timing(longInterval);
        assertEquals(List.of(intervalJson(longInterval).toString(), taskJson(task).toString(),
            intervalJson(shortInterval).toString(), intervalJson(longInterval).toString()), messages);
        verify(backend).plot(ProfilePoint.TICK.name() + ".queue_wait_ms", 2.0);
    }

    private static JsonObject intervalJson(CpuTiming timing) {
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
        return event;
    }

    private static JsonObject taskJson(TaskEvent task) {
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
        return event;
    }
}

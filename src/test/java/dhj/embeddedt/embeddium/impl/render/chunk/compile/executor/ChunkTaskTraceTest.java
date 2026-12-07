package dhj.embeddedt.embeddium.impl.render.chunk.compile.executor;

import com.gtnewhorizons.angelica.debugger.cpu.CpuProfileOutput;
import com.gtnewhorizons.angelica.debugger.cpu.JgdtRenderProfilerImpl;
import com.gtnewhorizons.angelica.glsm.profiling.CpuTiming;
import com.gtnewhorizons.angelica.glsm.profiling.ProfilePoint;
import com.gtnewhorizons.angelica.glsm.profiling.ProfileSnapshot;
import com.gtnewhorizons.angelica.glsm.profiling.RenderFrames;
import com.gtnewhorizons.angelica.glsm.profiling.RenderProfiling;
import com.gtnewhorizons.angelica.glsm.profiling.TaskEvent;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkBuildContext;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkBuildOutput;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkTaskOutput;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.tasks.ChunkBuilderTask;
import dhj.embeddedt.embeddium.impl.util.task.CancellationToken;
import it.unimi.dsi.fastutil.objects.Reference2ReferenceMaps;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(10)
class ChunkTaskTraceTest {
    private static final AtomicBoolean ENABLED = new AtomicBoolean();
    private static final Output OUTPUT = new Output();

    @BeforeAll
    static void install() {
        RenderProfiling.install(new JgdtRenderProfilerImpl(ENABLED::get, System::nanoTime, OUTPUT));
    }

    @BeforeEach
    void start() {
        OUTPUT.events.clear();
        OUTPUT.timings.clear();
        ENABLED.set(true);
        RenderFrames.begin();
    }

    @AfterEach
    void stop() {
        ENABLED.set(false);
        RenderFrames.end();
    }

    @Test
    void workerResultRetainsIdentityThroughMainThreadUpload() throws Exception {
        Task task = new Task();
        var delivered = new AtomicReference<ChunkJobResult<ChunkTaskOutput>>();
        var job = new ChunkJobTyped<>(task, delivered::set);
        var submitted = OUTPUT.events.getFirst().task();
        long uploadFrame = RenderFrames.begin();
        Thread worker = new Thread(() -> job.execute(null));
        worker.start();
        worker.join();
        var result = assertInstanceOf(ChunkJobResult.Success.class, delivered.get());
        var output = (ChunkTaskOutput) result.output();
        long upload = RenderProfiling.beginCpu(ProfilePoint.CHUNK_UPLOAD);
        output.beginProfileUpload(upload);
        output.finishProfileTask(TaskEvent.Stage.UPLOAD_SUBMITTED, upload, output.uploadBytes());
        RenderProfiling.endCpu(upload);
        output.finishProfileTask(TaskEvent.Stage.DISCARDED_ABORTED, 0, -1);
        assertEquals(List.of(TaskEvent.Stage.QUEUED, TaskEvent.Stage.EXECUTION_STARTED, TaskEvent.Stage.EXECUTED,
            TaskEvent.Stage.UPLOAD_STARTED, TaskEvent.Stage.UPLOAD_SUBMITTED), stages());
        assertTrue(OUTPUT.events.stream().allMatch(event -> event.task().equals(submitted)));
        assertEquals(uploadFrame, OUTPUT.events.getLast().frameId());
        assertEquals(upload, OUTPUT.events.getLast().cpuToken());
        assertEquals(0, OUTPUT.events.getLast().uploadBytes());
        CpuTiming execution = OUTPUT.timings.getFirst();
        assertEquals(worker.threadId(), execution.threadId());
        assertEquals(submitted.id(), execution.taskId());
        assertEquals(submitted.frameId(), execution.frameId());
        assertTrue(execution.queueWaitNanos() >= 0);
        assertFalse(output.hasProfileTask());
    }

    @Test
    void queuedCancellationRetainsTerminalEventAfterDisable() {
        Task task = new Task();
        var job = new ChunkJobTyped<>(task, result -> assertNull(result));
        ENABLED.set(false);
        job.setCancelled();
        job.execute(null);
        assertEquals(List.of(TaskEvent.Stage.QUEUED, TaskEvent.Stage.CANCELLED), stages());
        assertEquals(1, task.releases);
        assertFalse(job.isStarted());
        assertTrue(OUTPUT.timings.isEmpty());
    }

    @Test
    void executionCancellationHasNoUploadResult() {
        Task task = new Task();
        task.cancel = true;
        new ChunkJobTyped<>(task, result -> assertNull(result)).execute(null);
        assertEquals(List.of(TaskEvent.Stage.QUEUED, TaskEvent.Stage.EXECUTION_STARTED, TaskEvent.Stage.CANCELLED), stages());
        assertEquals(0, task.releases);
    }

    @Test
    void executionFailureKeepsOriginalExceptionAndEndsCpuInterval() {
        Task task = new Task();
        task.failure = new IllegalStateException("build failed");
        var delivered = new AtomicReference<ChunkJobResult<ChunkTaskOutput>>();
        new ChunkJobTyped<>(task, delivered::set).execute(null);
        var result = assertInstanceOf(ChunkJobResult.Failure.class, delivered.get());
        assertSame(task.failure, result.throwable());
        assertEquals(List.of(TaskEvent.Stage.QUEUED, TaskEvent.Stage.EXECUTION_STARTED, TaskEvent.Stage.FAILED), stages());
        assertEquals(1, OUTPUT.timings.size());
    }

    @Test
    void successfulResultStillClosesAfterDisableAndReenable() {
        var delivered = new AtomicReference<ChunkJobResult<ChunkTaskOutput>>();
        var job = new ChunkJobTyped<>(new Task(), delivered::set);
        ENABLED.set(false);
        job.execute(null);
        var result = (ChunkTaskOutput) assertInstanceOf(ChunkJobResult.Success.class, delivered.get()).output();
        ENABLED.set(true);
        result.beginProfileUpload(0);
        result.finishProfileTask(TaskEvent.Stage.UPLOAD_BATCH_FAILED, 0, -1);
        result.finishProfileTask(TaskEvent.Stage.DISCARDED_SHUTDOWN, 0, -1);
        assertEquals(5, OUTPUT.events.size());
        assertEquals(TaskEvent.Stage.UPLOAD_BATCH_FAILED, OUTPUT.events.getLast().stage());
        assertEquals(-1, OUTPUT.events.getLast().uploadBytes());
        assertTrue(OUTPUT.timings.isEmpty());
    }

    @Test
    void enablingAfterSubmissionLeavesQueueTimeAndTaskIdentityMissing() {
        ENABLED.set(false);
        var delivered = new AtomicReference<ChunkJobResult<ChunkTaskOutput>>();
        var job = new ChunkJobTyped<>(new Task(), delivered::set);
        ENABLED.set(true);
        job.execute(null);
        var result = (ChunkTaskOutput) assertInstanceOf(ChunkJobResult.Success.class, delivered.get()).output();
        assertFalse(result.hasProfileTask());
        assertTrue(OUTPUT.events.isEmpty());
        assertEquals(-1, OUTPUT.timings.getFirst().queueWaitNanos());
        assertEquals(0, OUTPUT.timings.getFirst().taskId());
    }

    @Test
    void consumerFailureTerminatesResultExactlyOnce() {
        var failure = new IllegalStateException("consumer failed");
        var job = new ChunkJobTyped<>(new Task(), result -> { throw failure; });
        assertSame(failure, assertThrows(RuntimeException.class, () -> job.execute(null)).getCause());
        assertEquals(TaskEvent.Stage.DISCARDED_ABORTED, OUTPUT.events.getLast().stage());
        assertEquals(4, OUTPUT.events.size());
    }

    private static List<TaskEvent.Stage> stages() { return OUTPUT.events.stream().map(TaskEvent::stage).toList(); }

    private static final class Task extends ChunkBuilderTask<ChunkTaskOutput> {
        boolean cancel;
        RuntimeException failure;
        int releases;
        @Override public ChunkTaskOutput execute(ChunkBuildContext context, CancellationToken cancellation) {
            if (failure != null) throw failure;
            return cancel ? null : new ChunkBuildOutput(null, null, Reference2ReferenceMaps.emptyMap(), 0);
        }
        @Override public void releaseUnstartedContext() { releases++; }
    }

    private static final class Output implements CpuProfileOutput {
        @Override public boolean capturesTimings() { return true; }
        final List<TaskEvent> events = new ArrayList<>();
        final List<CpuTiming> timings = new ArrayList<>();
        @Override public synchronized void task(TaskEvent event) { events.add(event); }
        @Override public synchronized void timing(CpuTiming timing) { timings.add(timing); }
        @Override public void snapshot(ProfileSnapshot snapshot) { assertNotNull(snapshot); }
    }
}

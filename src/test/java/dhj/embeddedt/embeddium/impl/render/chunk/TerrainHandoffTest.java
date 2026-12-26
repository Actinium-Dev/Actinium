package dhj.embeddedt.embeddium.impl.render.chunk;

import com.dhj.actinium.render.terrain.deferred.DeferredMeshScheduler;
import com.dhj.actinium.render.terrain.deferred.DeferredSectionMesh;
import com.dhj.actinium.render.terrain.deferred.RecordingDeferredSlice;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainJob;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainOrder;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainPipeline;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainScope;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainWork;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkBuildContext;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkBuildOutput;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkTaskOutput;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.executor.ChunkBuilder;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.executor.ChunkJobCollector;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.executor.ChunkJobResult;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.tasks.ChunkBuilderTask;
import dhj.embeddedt.embeddium.impl.render.chunk.region.TestRegions;
import dhj.embeddedt.embeddium.impl.util.task.CancellationToken;
import it.unimi.dsi.fastutil.objects.Reference2ReferenceMaps;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Drive the real executor, render-thread capture and finish queue with one admission per section. */
@Timeout(10)
class TerrainHandoffTest {
    private final Queue<TerrainTask> abandoned = new ArrayDeque<>();
    private final Queue<Runnable> captures = new ArrayDeque<>();
    private final Queue<ChunkJobResult<? extends ChunkTaskOutput>> results = new ArrayDeque<>();
    private final List<Integer> claimed = new ArrayList<>();
    private final ChunkBuilder builder = new ChunkBuilder(done -> {
        if (!done.getAsBoolean()) throw new AssertionError("A blocking finish lost its permit");
    }, () -> new ChunkBuildContext(null), -1);
    private final DeferredMeshScheduler scheduler = new DeferredMeshScheduler(null, builder, RecordingDeferredSlice::new,
        captures::add, captures::remove, results);
    private final TerrainPipeline pipeline = new TerrainPipeline() {
        @Override
        public TerrainOrder order(TerrainOrder.Stage stage, boolean blocking) {
            if (stage != TerrainOrder.Stage.DEFERRED) return null;
            return new TerrainOrder() {
                @Override
                public long rank(RenderSection section, ChunkUpdateType type, TerrainWork work, long priority, long sequence) {
                    return -section.getChunkX();
                }

                @Override
                public void claimed(TerrainWork work) {
                    claimed.add(((Build) work).section.getChunkX());
                }
            };
        }

        @Override
        public TerrainJob job(TerrainWork work, TerrainWork.Phase phase) {
            var task = (Build) work;
            task.events.add("scheduled " + phase);
            return output -> {
                task.events.add(output == null ? "no output" : "delivered");
                task.failAt(Fault.DELIVERY);
                return () -> task.events.add("released " + phase);
            };
        }
    };

    TerrainHandoffTest() {
        builder.setTerrainPipeline(pipeline);
    }

    @AfterEach
    void release() {
        scheduler.markDestroyed();
        builder.shutdown();
        scheduler.releaseOrphans();
        for (var result : results) {
            if (result instanceof ChunkJobResult.Success<? extends ChunkTaskOutput> success) success.output().delete();
        }
    }

    @Test
    void blockingCaptureReusesTheAdmissionAndReleasesOutputOnlyOnDelete() {
        var first = submit(1, true, null);
        var second = submit(2, true, null);
        assertTrue(captures.isEmpty());
        scheduler.runImportant();
        assertEquals(List.of(2, 1), claimed);
        assertEquals(0, scheduler.pendingCount());
        assertEquals(0, scheduler.finishingCount());
        for (var task : List.of(second, first)) {
            var success = assertInstanceOf(ChunkJobResult.Success.class, results.remove());
            var output = assertInstanceOf(ChunkBuildOutput.class, success.output());
            assertSame(task.terrainTask(), output.terrainTask());
            assertTrue(output.terrainTask().owns(output));
            assertEquals(1, task.slice.releaseCount());
            output.terrainTask().finish(TerrainWork.Outcome.PUBLISHED);
            assertNull(task.section.getBuildCancellationToken());
            assertFalse(task.events.contains("released FINISH"));
            output.delete();
            assertEquals(List.of("scheduled BUILD", "enter BUILD", "leave BUILD", "no output", "released BUILD",
                "handoff", "enter CAPTURE", "captured", "leave CAPTURE", "scheduled FINISH", "enter FINISH",
                "encoded", "leave FINISH", "delivered", "PUBLISHED", "released FINISH"), task.events);
        }
        assertTrue(abandoned.isEmpty());
    }

    @Test
    void immediateCapturesCannotOvertakeImportantRebuildsInTheSameBlockingQueue() {
        submit(1, true, null, ChunkUpdateType.IMPORTANT_REBUILD);
        submit(2, true, null, ChunkUpdateType.IMPORTANT_REBUILD);
        submit(3, true, null);
        submit(4, true, null);
        scheduler.runImportant();
        assertEquals(List.of(2, 1, 4, 3), claimed);
        assertEquals(4, results.size());
        assertEquals(0, scheduler.pendingCount());
        assertEquals(0, scheduler.finishingCount());
    }

    @Test
    void normalQueueKeepsTheRankedMeshesAndNeverClaimsAnObsoleteCapture() {
        var trimmed = submit(1, false, null);
        var obsolete = submit(2, false, null);
        var selected = submit(3, false, null);
        scheduler.update();
        assertTrue(trimmed.retried);
        assertEquals(1, trimmed.slice.releaseCount());
        obsolete.section.getBuildCancellationToken().setCancelled();
        captures.remove().run();
        assertEquals(List.of(3), claimed);
        scheduler.update();
        builder.tick();
        assertEquals(1, results.size());
        assertEquals(1, selected.slice.releaseCount());
        assertEquals(1, obsolete.slice.releaseCount());
        assertEquals(0, scheduler.pendingCount());
        assertEquals(2, abandoned.size());
        while (!abandoned.isEmpty()) abandoned.remove().completeAbandoned(false);
        assertNull(trimmed.section.getBuildCancellationToken());
        assertNull(obsolete.section.getBuildCancellationToken());
    }

    @ParameterizedTest
    @EnumSource(Fault.class)
    void failedHandoffsReleaseTheSnapshotAndCompleteOnlyOnce(Fault fault) {
        var task = submit(1, true, fault);
        scheduler.runImportant();
        assertTrue(results.isEmpty());
        assertEquals(0, scheduler.pendingCount());
        assertEquals(0, scheduler.finishingCount());
        assertEquals(1, task.slice.releaseCount());
        assertSame(task.terrainTask(), abandoned.peek());
        abandoned.remove().completeAbandoned(false);
        assertTrue(abandoned.isEmpty());
        assertSame(task.problem, task.failure);
        assertNull(task.section.getBuildCancellationToken());
        assertEquals("FAILED", task.events.get(task.events.size() - 1));
        if (fault == Fault.BUILD_CLOSE || fault == Fault.DELIVERY) {
            assertTrue(claimed.isEmpty());
            assertFalse(task.events.contains("handoff"));
        } else {
            assertEquals(List.of(1), claimed);
        }
    }

    private Build submit(int x, boolean blocking, Fault fault) {
        return submit(x, blocking, fault, ChunkUpdateType.REBUILD);
    }

    private Build submit(int x, boolean blocking, Fault fault, ChunkUpdateType type) {
        var task = new Build(x, blocking, fault, type);
        var group = new ChunkJobCollector(1, results::add);
        var job = builder.scheduleTask(task, type.isImportant(), x, group::onTerrainJobFinished);
        task.terrainTask().bind(job);
        task.section.setBuildCancellationToken(job);
        group.addSubmittedJob(job);
        group.awaitCompletion(builder);
        return task;
    }

    private enum Fault { BUILD_CLOSE, DELIVERY, CAPTURE, FINISH }

    private final class Build extends ChunkBuilderTask<ChunkBuildOutput> implements DeferredSectionMesh.Handler, TerrainWork {
        final RenderSection section;
        final List<String> events = new ArrayList<>();
        final Fault fault;
        final RuntimeException problem = new IllegalStateException("handoff failure");
        RecordingDeferredSlice slice;
        DeferredSectionMesh staged;
        boolean retried;
        Throwable failure;

        Build(int x, boolean blocking, Fault fault, ChunkUpdateType type) {
            this.fault = fault;
            var region = TestRegions.create(0);
            section = new RenderSection(region, x, 0, 0);
            section.attachTerrain(new TerrainSection());
            region.addSection(section);
            attachTerrainTask(new TerrainTask(pipeline, this, section, type, blocking, x, abandoned));
        }

        void failAt(Fault point) {
            if (point == fault) throw problem;
        }

        @Override
        public TerrainScope enter(Phase phase) {
            events.add("enter " + phase);
            return () -> {
                events.add("leave " + phase);
                if (phase == Phase.BUILD) failAt(Fault.BUILD_CLOSE);
            };
        }

        @Override
        public ChunkBuildOutput execute(ChunkBuildContext context, CancellationToken token) {
            slice = ((RecordingDeferredSlice) scheduler.acquireSlice()).attachSnapshot();
            staged = new DeferredSectionMesh(this, token, scheduler.acquireBuffers(), slice,
                terrainTask().blocking(), section.getChunkX(), 1);
            return null;
        }

        @Override public boolean captureDeferred() { return staged != null; }
        @Override public boolean isObsolete() { return staged.token.isCancelled(); }
        @Override public void retryLater(DeferredSectionMesh mesh) { retried = true; }
        @Override public boolean recover(Throwable cause) { return cause == problem; }

        @Override
        public void publishTerrainHandoff() {
            events.add("handoff");
            scheduler.submit(staged);
        }

        @Override
        public void abortTerrainHandoff(Throwable cause) {
            scheduler.releaseUnsubmitted(staged, cause);
            staged = null;
        }

        @Override
        public ChunkJobResult<ChunkBuildOutput> captureDeferred(DeferredSectionMesh mesh) {
            events.add("captured");
            failAt(Fault.CAPTURE);
            return null;
        }

        @Override
        public ChunkBuildOutput finishDeferred(DeferredSectionMesh mesh, ChunkBuildContext context) {
            events.add("encoded");
            failAt(Fault.FINISH);
            return new ChunkBuildOutput(section, RenderSection.EMPTY_DATA, Reference2ReferenceMaps.emptyMap(), 1);
        }

        @Override
        public void finished(Outcome outcome, Throwable failure) {
            this.failure = failure;
            events.add(outcome.name());
        }
    }
}

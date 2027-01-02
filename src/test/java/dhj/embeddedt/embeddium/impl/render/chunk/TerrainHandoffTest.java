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
import dhj.embeddedt.embeddium.impl.render.chunk.compile.executor.ChunkJob;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.executor.ChunkJobCollector;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.executor.ChunkJobResult;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.tasks.ChunkBuilderTask;
import dhj.embeddedt.embeddium.impl.render.chunk.region.TestRegions;
import dhj.embeddedt.embeddium.impl.util.task.CancellationToken;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.Reference2ReferenceMaps;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.TimeUnit;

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
    private final List<Integer> scored = new ArrayList<>();
    private final List<Integer> retries = new ArrayList<>();
    private Object rankingKey;
    private boolean reorder = true;
    private boolean timedCaptures;
    private final ChunkBuilder builder = new ChunkBuilder(done -> {
        if (!done.getAsBoolean()) throw new AssertionError("A blocking finish lost its permit");
    }, () -> new ChunkBuildContext(null), -1);
    private final DeferredMeshScheduler scheduler = new DeferredMeshScheduler(null, builder, RecordingDeferredSlice::new,
        captures::add, captures::remove, results);
    private final TerrainPipeline pipeline = new TerrainPipeline() {
        @Override
        public long captureDeadlineNanos() {
            return timedCaptures ? System.nanoTime() - TimeUnit.MILLISECONDS.toNanos(1) : 0;
        }

        @Override
        public TerrainOrder order(TerrainOrder.Stage stage, boolean blocking) {
            if (stage != TerrainOrder.Stage.DEFERRED) return null;
            return new TerrainOrder() {
                @Override public boolean reorders() { return reorder; }
                @Override public Object rankKey() { return rankingKey; }

                @Override
                public long rank(RenderSection section, ChunkUpdateType type, TerrainWork work, long priority, long sequence) {
                    scored.add(section.getChunkX());
                    if (!reorder) throw new AssertionError("Native capture must skip ranking");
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
            assertEquals(List.of("queued BUILD", "claimed BUILD", "queued CAPTURE", "claimed CAPTURE",
                "queued FINISH", "claimed FINISH"), task.queueEvents);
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
    void managedFrameBatchStillCompletesLateBlockingRebuildsBeforeTheNextGameLoop() {
        scheduler.bindFrameCaptures(pipeline);
        submit(1, false, null);
        submit(2, false, null);
        boolean batch = scheduler.beginFrameCapture(7);
        assertTrue(batch);
        submit(3, false, null);
        submit(4, true, null, ChunkUpdateType.IMPORTANT_REBUILD);
        submit(5, true, null); // An immediate blocking rebuild of the ordinary type.
        scheduler.update(batch);
        scheduler.endFrameCapture(batch);
        assertEquals(List.of(4, 5, 2, 1), claimed);
        assertTrue(captures.isEmpty());

        batch = scheduler.beginFrameCapture(7);
        assertFalse(batch);
        submit(6, true, null);
        scheduler.update(batch);
        scheduler.endFrameCapture(batch);
        assertEquals(List.of(4, 5, 2, 1, 6), claimed);

        batch = scheduler.beginFrameCapture(8);
        assertTrue(batch);
        scheduler.update(batch);
        scheduler.endFrameCapture(batch);
        assertEquals(List.of(4, 5, 2, 1, 6, 3), claimed);
        builder.tick();
        assertEquals(6, results.size());
        assertEquals(0, scheduler.pendingCount());
        assertTrue(abandoned.isEmpty());
    }

    @Test
    void immediateViewJoinsOnlyPreviouslySubmittedVisibleCapturesAndFinishes() {
        reorder = false;
        timedCaptures = true;
        scheduler.bindFrameCaptures(pipeline);
        Build finishing = submit(1, false, null);
        Build waiting = submit(2, false, null);
        Build invisible = submit(3, false, null);
        boolean batch = scheduler.beginFrameCapture(1);
        scheduler.update(batch);
        scheduler.endFrameCapture(batch);
        assertEquals(List.of(1), claimed);
        assertTrue(results.isEmpty());

        Build late = new Build(4, false, null, ChunkUpdateType.REBUILD);
        var lateCollector = new ChunkJobCollector(1, results::add);
        var lateJob = builder.scheduleTask(late, false, 4, lateCollector::onTerrainJobFinished);
        late.terrainTask().bind(lateJob);
        late.section.setBuildCancellationToken(lateJob);
        lateCollector.addSubmittedJob(lateJob);
        ObjectArrayList<ChunkJob> originalJobs = new ObjectArrayList<>();
        originalJobs.add(lateJob);
        builder.awaitExistingJobs(originalJobs);
        assertTrue(late.events.contains("handoff"));

        scheduler.runVisible(Set.of(finishing.terrainTask(), waiting.terrainTask(), late.terrainTask()));
        assertEquals(List.of(1, 2, 4), claimed);
        assertEquals(2, results.size());
        originalJobs.clear();
        originalJobs.add(finishing.terrainTask().deferredFinish());
        builder.awaitExistingJobs(originalJobs);
        assertEquals(3, results.size());
        assertEquals(1, scheduler.pendingCount());
        assertFalse(invisible.events.contains("captured"));
        assertFalse(invisible.retried);
        assertEquals(0, scheduler.finishingCount());
    }

    @Test
    void nativeCaptureNotifiesInBlockingRegistrationAndNormalDistanceOrder() {
        reorder = false;
        submit(1, true, null);
        submit(2, true, null);
        submit(5, false, null);
        submit(4, false, null);
        submit(3, false, null);
        scheduler.update();
        assertEquals(List.of(1, 2), claimed);
        captures.remove().run();
        builder.tick();
        assertEquals(List.of(1, 2, 3), claimed);
        scheduler.update();
        captures.remove().run();
        builder.tick();
        assertEquals(List.of(1, 2, 3, 4), claimed);
        assertEquals(0, scheduler.pendingCount());
        assertTrue(scored.isEmpty());
    }

    @Test
    void normalCaptureReusesRetentionScoresAndOnlyRanksNewArrivals() {
        rankingKey = new Object();
        var trimmed = submit(1, false, null);
        submit(2, false, null);
        submit(3, false, null);
        scheduler.update();
        assertTrue(trimmed.retried);
        assertEquals(List.of(1, 2, 3), scored);
        captures.remove().run();
        builder.tick();
        assertEquals(List.of(3), claimed);
        assertEquals(List.of(1, 2, 3), scored);
        submit(4, false, null);
        captures.remove().run();
        builder.tick();
        assertEquals(List.of(3, 4), claimed);
        assertEquals(List.of(1, 2, 3, 4), scored);
        rankingKey = new Object();
        scheduler.update();
        captures.remove().run();
        builder.tick();
        assertEquals(List.of(3, 4, 2), claimed);
        assertEquals(List.of(1, 2, 3, 4, 2), scored);
        assertEquals(0, scheduler.pendingCount());
    }

    @Test
    void idleUpdatesRotateThroughUnselectedCapturesWithoutCancellationEvents() {
        var near = submit(1, false, null);
        var far = submit(2, false, null);
        scheduler.update();
        assertEquals(1, near.inspections + far.inspections);
        far.valid = false;
        scheduler.update();
        assertEquals(1, far.slice.releaseCount());
        assertEquals(1, scheduler.pendingCount());
        assertTrue(retries.isEmpty());
        assertTrue(claimed.isEmpty());
        assertSame(far.terrainTask(), abandoned.remove());
        captures.remove().run();
        builder.tick();
        assertEquals(List.of(1), claimed);
        assertEquals(0, scheduler.pendingCount());
    }

    @Test
    void explicitCancellationReleasesEveryCancelledCaptureAtTheNextUpdate() {
        var first = submit(1, false, null);
        var second = submit(2, false, null);
        scheduler.update();
        first.section.getBuildCancellationToken().setCancelled();
        second.section.getBuildCancellationToken().setCancelled();
        scheduler.update();
        assertEquals(0, scheduler.pendingCount());
        assertEquals(1, first.slice.releaseCount());
        assertEquals(1, second.slice.releaseCount());
        assertSame(first.terrainTask(), abandoned.remove());
        assertSame(second.terrainTask(), abandoned.remove());
        assertTrue(retries.isEmpty());
        assertTrue(claimed.isEmpty());
    }

    @Test
    void cancellationBeforeHandoffRegistrationDoesNotWaitForTheInspectionCursor() {
        submit(1, false, null);
        var second = submit(2, false, null);
        second.section.getBuildCancellationToken().setCancelled();
        scheduler.update();
        assertEquals(1, scheduler.pendingCount());
        assertEquals(1, second.slice.releaseCount());
        assertSame(second.terrainTask(), abandoned.remove());
        assertTrue(retries.isEmpty());
    }

    @Test
    void invalidCapturesCannotDisplaceLiveOnesWhenTheQueueOverflows() {
        var first = submit(1, false, null);
        submit(2, false, null);
        var third = submit(3, false, null);
        submit(4, false, null);
        first.valid = third.valid = false;
        scheduler.update();
        assertEquals(2, scheduler.pendingCount());
        assertTrue(retries.isEmpty());
        assertTrue(scored.isEmpty());
        assertEquals(1, first.slice.releaseCount());
        assertEquals(1, third.slice.releaseCount());
        assertSame(first.terrainTask(), abandoned.remove());
        assertSame(third.terrainTask(), abandoned.remove());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void mixedTrimRanksOnlyTheSplitRunAndDetachesAllRetriesBeforeReentry(boolean cache) {
        if (cache) rankingKey = new Object();
        submit(1, false, null, ChunkUpdateType.IMPORTANT_REBUILD);
        submit(2, false, null);
        var third = submit(3, false, null);
        submit(4, false, null);
        submit(5, false, null, ChunkUpdateType.IMPORTANT_REBUILD);
        submit(6, false, null);
        third.onRetry = scheduler::update;
        scheduler.update();
        assertEquals(List.of(2, 3, 4), scored);
        assertEquals(List.of(3, 2, 5, 6), retries);
        assertEquals(2, scheduler.pendingCount());
        assertEquals(4, abandoned.size());
        captures.remove().run();
        builder.tick();
        assertEquals(List.of(4), claimed);
        if (cache) assertEquals(List.of(2, 3, 4, 1), scored);
        scheduler.update();
        captures.remove().run();
        builder.tick();
        assertEquals(List.of(4, 1), claimed);
        assertEquals(0, scheduler.pendingCount());
    }

    @Test
    void cutBetweenGroupsDoesNotRankEitherSide() {
        rankingKey = new Object();
        submit(1, false, null);
        submit(2, false, null);
        submit(3, false, null, ChunkUpdateType.IMPORTANT_REBUILD);
        submit(4, false, null, ChunkUpdateType.IMPORTANT_REBUILD);
        scheduler.update();
        assertEquals(List.of(3, 4), retries);
        assertTrue(scored.isEmpty());
    }

    @Test
    void cancellationAfterRetentionDropsTheCachedWinnerWithoutClaimingIt() {
        rankingKey = new Object();
        submit(1, false, null);
        submit(2, false, null);
        var stale = submit(3, false, null);
        scheduler.update();
        stale.section.getBuildCancellationToken().setCancelled();
        captures.remove().run();
        builder.tick();
        assertEquals(List.of(2), claimed);
        assertEquals(1, stale.slice.releaseCount());
        assertEquals(0, scheduler.pendingCount());
        assertEquals(List.of(1, 2, 3), scored);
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
        final List<String> queueEvents = new ArrayList<>();
        final Fault fault;
        final RuntimeException problem = new IllegalStateException("handoff failure");
        RecordingDeferredSlice slice;
        DeferredSectionMesh staged;
        boolean retried;
        boolean valid = true;
        int inspections;
        Runnable onRetry;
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
        public void queued(Phase phase) {
            queueEvents.add("queued " + phase);
        }

        @Override
        public void claimed(Phase phase) {
            queueEvents.add("claimed " + phase);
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
        @Override public boolean valid() { return valid; }
        @Override public boolean isObsolete() {
            inspections++;
            return staged.token.isCancelled();
        }
        @Override public void retryLater(DeferredSectionMesh mesh) {
            retried = true;
            retries.add(section.getChunkX());
            if (onRetry != null) onRetry.run();
        }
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

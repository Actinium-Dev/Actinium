package dhj.embeddedt.embeddium.impl.render.chunk;

import dhj.embeddedt.embeddium.api.render.chunk.TerrainJob;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainOrder;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainPipeline;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainScope;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainWork;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkBuildContext;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkBuildOutput;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkSortOutput;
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
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Drive both executor selection paths with deterministic queue contents and real collector permits. */
@Timeout(10)
class TerrainTaskTest {
    private final Queue<TerrainTask> abandoned = new ConcurrentLinkedQueue<>();
    private final List<String> claims = new ArrayList<>();
    private final List<ChunkTaskOutput> outputs = Collections.synchronizedList(new ArrayList<>());
    private final ChunkBuilder builder = new ChunkBuilder(done -> {
        if (!done.getAsBoolean()) throw new AssertionError("A synchronous job did not return its completion permit");
    }, () -> new ChunkBuildContext(null), -1);

    private final TerrainPipeline pipeline = new TerrainPipeline() {
        @Override
        public TerrainOrder order(TerrainOrder.Stage stage, boolean blocking) {
            return new TerrainOrder() {
                @Override
                public long rank(RenderSection section, ChunkUpdateType type, TerrainWork work, long priority, long sequence) {
                    return -section.getChunkX();
                }

                @Override
                public void claimed(TerrainWork work) {
                    var item = (Work) work;
                    claims.add((blocking ? "collector " : "queue ") + item.section.getChunkX());
                    if (item.claimFailure != null) throw item.claimFailure;
                }
            };
        }

        @Override
        public TerrainJob job(TerrainWork work, TerrainWork.Phase phase) {
            var item = (Work) work;
            item.events.add("scheduled");
            return output -> {
                item.events.add(output == null ? "cancelled" : "delivered");
                return () -> item.events.add("released");
            };
        }
    };

    TerrainTaskTest() {
        builder.setTerrainPipeline(pipeline);
    }

    @AfterEach
    void release() {
        builder.shutdown();
        for (var output : outputs) output.delete();
    }

    @Test
    void collectorRanksOnlyItsOwnJobsAndPollingRanksTheRest() {
        var blocking = collector();
        var background = collector();
        var first = submit(blocking, 1, true);
        submit(background, 3, false);
        submit(background, 5, false);
        var second = submit(blocking, 2, true);

        blocking.awaitCompletion(builder);
        assertEquals(List.of("collector 2", "collector 1"), claims);
        assertSame(second.section, outputs.get(0).render);
        assertSame(first.section, outputs.get(1).render);
        builder.tick();
        assertEquals(List.of("collector 2", "collector 1", "queue 5", "queue 3"), claims);
        background.awaitCompletion(builder);
        assertEquals(4, outputs.size());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void nativeSelectionStillNotifiesOnlyValidClaims(boolean blocking) {
        var observed = new ArrayList<Integer>();
        var policy = new TerrainPipeline() {
            @Override
            public TerrainOrder order(TerrainOrder.Stage stage, boolean collector) {
                return new TerrainOrder() {
                    @Override public boolean reorders() { return false; }

                    @Override
                    public long rank(RenderSection section, ChunkUpdateType type, TerrainWork work, long priority, long sequence) {
                        throw new AssertionError("Native selection must not score a job");
                    }

                    @Override
                    public void claimed(TerrainWork work) {
                        assertEquals(blocking, collector);
                        observed.add(((Work) work).section.getChunkX());
                    }
                };
            }
        };
        var executor = new ChunkBuilder(TerrainTaskTest::awaitWorker, () -> new ChunkBuildContext(null), -1);
        try {
            executor.setTerrainPipeline(policy);
            var group = collector();
            schedule(executor, policy, group, new Work(3), blocking, 1);
            var stale = new Work(2);
            schedule(executor, policy, group, stale, blocking, 2);
            schedule(executor, policy, group, new Work(1), blocking, 3);
            stale.valid = false;
            if (!blocking) executor.tick();
            group.awaitCompletion(executor);
            assertEquals(blocking ? List.of(3, 1) : List.of(1, 3), observed);
            abandoned.remove().completeAbandoned(false);
            assertEquals(List.of("snapshot released", "STALE"), stale.events);
            assertTrue(abandoned.isEmpty());
        } finally {
            executor.shutdown();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void alternatingOrdersReuseScoresAndValidateTheWinnerAtClaimTime(boolean blocking) {
        var descending = new Object();
        var ascending = new Object();
        var observed = new ArrayList<Integer>();
        var highScores = new ArrayList<Integer>();
        var lowScores = new ArrayList<Integer>();
        var stale = new Work(5);
        var policy = new TerrainPipeline() {
            @Override
            public TerrainOrder order(TerrainOrder.Stage stage, boolean collector) {
                boolean high = observed.size() % 2 == 0;
                return new TerrainOrder() {
                    @Override public Object rankKey() { return high ? descending : ascending; }

                    @Override
                    public long rank(RenderSection section, ChunkUpdateType type, TerrainWork work, long priority, long sequence) {
                        int x = section.getChunkX();
                        (high ? highScores : lowScores).add(x);
                        return high ? -x : x;
                    }

                    @Override
                    public void claimed(TerrainWork work) {
                        assertEquals(high, observed.size() % 2 == 0);
                        observed.add(((Work) work).section.getChunkX());
                        if (observed.size() == 2) stale.valid = false;
                    }
                };
            }
        };
        var executor = new ChunkBuilder(TerrainTaskTest::awaitWorker, () -> new ChunkBuildContext(null), -1);
        try {
            executor.setTerrainPipeline(policy);
            var group = collector();
            for (int x = 1; x <= 6; x++) schedule(executor, policy, group, x == 5 ? stale : new Work(x), blocking, x);
            if (!blocking) executor.tick();
            group.awaitCompletion(executor);
            assertEquals(List.of(6, 1, 4, 2, 3), observed);
            assertEquals(List.of(1, 2, 3, 4, 5, 6), highScores.stream().sorted().toList());
            assertEquals(List.of(1, 2, 3, 4, 5), lowScores.stream().sorted().toList());
            abandoned.remove().completeAbandoned(false);
            assertEquals(List.of("snapshot released", "STALE"), stale.events);
            assertTrue(executor.isBuildQueueEmpty());
        } finally {
            executor.shutdown();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void nativeAndRankedClaimsCanAlternateWhileCachedJobsAreCancelled(boolean blocking) {
        var observed = new ArrayList<Integer>();
        var scored = new ArrayList<Integer>();
        var cancelled = new Work(1);
        var stale = new Work(2);
        var policy = new TerrainPipeline() {
            final Object key = new Object();

            @Override
            public TerrainOrder order(TerrainOrder.Stage stage, boolean collector) {
                boolean nativeTurn = observed.size() == 1;
                return new TerrainOrder() {
                    @Override public boolean reorders() { return !nativeTurn; }
                    @Override public Object rankKey() { return key; }

                    @Override
                    public long rank(RenderSection section, ChunkUpdateType type, TerrainWork work, long priority, long sequence) {
                        scored.add(section.getChunkX());
                        return -section.getChunkX();
                    }

                    @Override
                    public void claimed(TerrainWork work) {
                        observed.add(((Work) work).section.getChunkX());
                        if (observed.size() == 2) {
                            cancelled.section.getBuildCancellationToken().setCancelled();
                            stale.valid = false;
                        } else if (observed.size() == 3) {
                            assertTrue(cancelled.events.contains("snapshot released"));
                        }
                    }
                };
            }
        };
        var executor = new ChunkBuilder(TerrainTaskTest::awaitWorker, () -> new ChunkBuildContext(null), -1);
        try {
            executor.setTerrainPipeline(policy);
            var group = collector();
            for (var work : List.of(new Work(3), stale, new Work(4), cancelled, new Work(5), new Work(0))) {
                schedule(executor, policy, group, work, blocking, work.section.getChunkX() + 1);
            }
            if (!blocking) executor.tick();
            group.awaitCompletion(executor);
            assertEquals(blocking ? List.of(5, 3, 4, 0) : List.of(5, 0, 4, 3), observed);
            assertEquals(List.of(0, 1, 2, 3, 4, 5), scored.stream().sorted().toList());
            assertEquals(2, abandoned.size());
            while (!abandoned.isEmpty()) abandoned.remove().completeAbandoned(false);
            assertEquals(List.of("snapshot released", "CANCELLED"), cancelled.events);
            assertEquals(List.of("snapshot released", "STALE"), stale.events);
        } finally {
            executor.shutdown();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void rankingStaysInsideTheLeadingBuildSortOrFinishGroup(boolean blocking) {
        var group = collector();
        schedule(group, 1, ChunkUpdateType.IMPORTANT_REBUILD, TerrainWork.Phase.BUILD);
        schedule(group, 2, ChunkUpdateType.IMPORTANT_REBUILD, TerrainWork.Phase.BUILD);
        schedule(group, 3, ChunkUpdateType.IMPORTANT_SORT, TerrainWork.Phase.SORT);
        schedule(group, 4, ChunkUpdateType.IMPORTANT_SORT, TerrainWork.Phase.SORT);
        schedule(group, 5, ChunkUpdateType.REBUILD, TerrainWork.Phase.FINISH);
        schedule(group, 6, ChunkUpdateType.REBUILD, TerrainWork.Phase.FINISH);
        schedule(group, 7, ChunkUpdateType.REBUILD, TerrainWork.Phase.BUILD);
        if (!blocking) builder.tick();
        group.awaitCompletion(builder);
        var prefix = blocking ? "collector " : "queue ";
        assertEquals(List.of(2, 1, 4, 3, 6, 5, 7).stream().map(x -> prefix + x).toList(), claims);
        assertEquals(7, outputs.size());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aBlockingFinishAndAnUnboundJobKeepTheirNativePositions(boolean blocking) {
        var group = collector();
        schedule(group, 1, ChunkUpdateType.IMPORTANT_REBUILD, TerrainWork.Phase.BUILD);
        schedule(group, 2, ChunkUpdateType.IMPORTANT_REBUILD, TerrainWork.Phase.FINISH);
        schedule(group, 3, ChunkUpdateType.IMPORTANT_REBUILD, TerrainWork.Phase.BUILD);
        var unbound = new ChunkBuilderTask<ChunkBuildOutput>() {
            @Override
            public ChunkBuildOutput execute(ChunkBuildContext context, CancellationToken token) {
                claims.add("unbound");
                return null;
            }
        };
        group.addSubmittedJob(builder.scheduleTask(unbound, true, 0, group::onTerrainJobFinished));
        schedule(group, 4, ChunkUpdateType.IMPORTANT_REBUILD, TerrainWork.Phase.BUILD);
        if (!blocking) builder.tick();
        group.awaitCompletion(builder);
        var prefix = blocking ? "collector " : "queue ";
        assertEquals(List.of(prefix + 1, prefix + 2, prefix + 3, "unbound", prefix + 4), claims);
    }

    private void schedule(ChunkJobCollector group, int x, ChunkUpdateType type, TerrainWork.Phase phase) {
        schedule(builder, pipeline, group, x, type, phase);
    }

    private void schedule(ChunkBuilder executor, TerrainPipeline policy, ChunkJobCollector group,
                          int x, ChunkUpdateType type, TerrainWork.Phase phase) {
        var work = new Work(x);
        var admission = new TerrainTask(policy, work, work.section, type, type.isImportant(), x, abandoned);
        var task = new ChunkBuilderTask<ChunkTaskOutput>() {
            @Override public TerrainWork.Phase terrainPhase() { return phase; }

            @Override
            public ChunkTaskOutput execute(ChunkBuildContext context, CancellationToken token) {
                return type.isSort() ? new ChunkSortOutput(work.section, 1, Reference2ReferenceMaps.emptyMap())
                    : new ChunkBuildOutput(work.section, RenderSection.EMPTY_DATA, Reference2ReferenceMaps.emptyMap(), 1);
            }
        };
        task.attachTerrainTask(admission);
        var job = executor.scheduleTask(task, type.isImportant(), phase == TerrainWork.Phase.FINISH ? -1 : x,
            group::onTerrainJobFinished);
        admission.bind(job);
        group.addSubmittedJob(job);
        work.section.setBuildCancellationToken(job);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aSortArrivingInsideTheRankedPrefixRestoresItsNativePosition(boolean cached) throws InterruptedException {
        var queued = new CountDownLatch(1);
        var ranked = new CountDownLatch(1);
        var inserted = new CountDownLatch(1);
        var delivered = new CountDownLatch(3);
        var policy = new TerrainPipeline() {
            private final Object key = new Object();

            @Override
            public TerrainOrder order(TerrainOrder.Stage stage, boolean blocking) {
                awaitWorker(() -> queued.getCount() == 0);
                return new TerrainOrder() {
                    @Override public Object rankKey() { return cached ? key : null; }

                    @Override
                    public long rank(RenderSection section, ChunkUpdateType type, TerrainWork work, long priority, long sequence) {
                        if (section.getChunkX() == 3) {
                            ranked.countDown();
                            awaitWorker(() -> inserted.getCount() == 0);
                        }
                        return -priority;
                    }
                };
            }
        };
        var executor = new ChunkBuilder(TerrainTaskTest::awaitWorker, () -> new ChunkBuildContext(null), 1);
        var group = new ChunkJobCollector(3, result -> {
            if (result instanceof ChunkJobResult.Success<? extends ChunkTaskOutput> success) outputs.add(success.output());
            delivered.countDown();
        });
        try {
            executor.setTerrainPipeline(policy);
            schedule(executor, policy, group, 1, ChunkUpdateType.REBUILD, TerrainWork.Phase.BUILD);
            schedule(executor, policy, group, 3, ChunkUpdateType.REBUILD, TerrainWork.Phase.BUILD);
            queued.countDown();
            assertTrue(ranked.await(5, TimeUnit.SECONDS));
            schedule(executor, policy, group, 2, ChunkUpdateType.SORT, TerrainWork.Phase.SORT);
            inserted.countDown();
            assertTrue(delivered.await(5, TimeUnit.SECONDS));
            group.awaitCompletion(executor);
            assertEquals(List.of(1, 2, 3), outputs.stream().map(output -> output.render.getChunkX()).toList());
            assertTrue(abandoned.isEmpty());
        } finally {
            queued.countDown();
            inserted.countDown();
            executor.shutdown();
        }
    }

    @Test
    void workerReselectsWhenTheCollectorTakesItsRankedJob() throws InterruptedException {
        var ranking = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        var delivered = new CountDownLatch(1);
        var claimed = new ConcurrentLinkedQueue<String>();
        var policy = new TerrainPipeline() {
            @Override
            public TerrainOrder order(TerrainOrder.Stage stage, boolean blocking) {
                return new TerrainOrder() {
                    @Override
                    public long rank(RenderSection section, ChunkUpdateType type, TerrainWork work, long priority, long sequence) {
                        if (!blocking && section.getChunkX() == 1) {
                            ranking.countDown();
                            try {
                                assertTrue(resume.await(5, TimeUnit.SECONDS));
                            } catch (InterruptedException interrupted) {
                                Thread.currentThread().interrupt();
                                throw new AssertionError(interrupted);
                            }
                        }
                        return priority;
                    }

                    @Override
                    public void claimed(TerrainWork work) {
                        claimed.add((blocking ? "collector " : "worker ") + ((Work) work).section.getChunkX());
                    }
                };
            }
        };
        var executor = new ChunkBuilder(TerrainTaskTest::awaitWorker, () -> new ChunkBuildContext(null), 1);
        try {
            executor.setTerrainPipeline(policy);
            var blocking = collector();
            var background = new ChunkJobCollector(1, result -> {
                if (result instanceof ChunkJobResult.Success<? extends ChunkTaskOutput> success) outputs.add(success.output());
                delivered.countDown();
            });
            schedule(executor, policy, blocking, new Work(1), true, 1);
            assertTrue(ranking.await(5, TimeUnit.SECONDS));
            schedule(executor, policy, background, new Work(2), false, 2);
            blocking.awaitCompletion(executor);
            assertEquals(List.of("collector 1"), List.copyOf(claimed));
            resume.countDown();
            assertTrue(delivered.await(5, TimeUnit.SECONDS));
            background.awaitCompletion(executor);
            assertEquals(List.of("collector 1", "worker 2"), List.copyOf(claimed));
            assertEquals(2, outputs.size());
            assertTrue(executor.isBuildQueueEmpty());
            assertTrue(abandoned.isEmpty());
        } finally {
            resume.countDown();
            executor.shutdown();
        }
    }

    @Test
    void failingCancellationConsumerCannotStrandALaterSnapshotOrTheLocalContext() {
        var failedDelivery = new IllegalStateException("consumer failed");
        var failedDestroy = new IllegalStateException("context failed");
        var executor = new ChunkBuilder(TerrainTaskTest::awaitWorker, () -> new ChunkBuildContext(null) {
            @Override
            public void destroy() {
                super.destroy();
                throw failedDestroy;
            }
        }, -1);
        executor.setTerrainPipeline(pipeline);
        var unbound = new ChunkBuilderTask<ChunkBuildOutput>() {
            @Override
            public ChunkBuildOutput execute(ChunkBuildContext context, CancellationToken token) {
                throw new AssertionError("A cancelled job ran");
            }
        };
        executor.scheduleTask(unbound, true, 0, ignored -> { throw failedDelivery; });
        var waiting = collector();
        var work = new Work(1);
        schedule(executor, pipeline, waiting, work, false, 1);
        var failure = assertThrows(RuntimeException.class, executor::shutdown);
        assertSame(failedDelivery, failure.getCause());
        assertSame(failedDestroy, failure.getSuppressed()[0]);
        waiting.awaitCompletion(executor);
        abandoned.remove().completeAbandoned(true);
        assertEquals(List.of("scheduled", "snapshot released", "cancelled", "released", "SHUTDOWN"), work.events);
        assertTrue(abandoned.isEmpty());
    }

    @Test
    void shutdownCancelsAQueuedJobEvenWhenAWorkerAlreadyReservedItsPermit() throws InterruptedException {
        var ranking = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        var policy = new TerrainPipeline() {
            @Override
            public TerrainOrder order(TerrainOrder.Stage stage, boolean blocking) {
                return (section, type, work, priority, sequence) -> {
                    ranking.countDown();
                    try {
                        assertTrue(resume.await(5, TimeUnit.SECONDS));
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new AssertionError(interrupted);
                    }
                    return priority;
                };
            }

            @Override
            public TerrainJob job(TerrainWork work, TerrainWork.Phase phase) {
                return pipeline.job(work, phase);
            }
        };
        var executor = new ChunkBuilder(done -> {
            resume.countDown();
            awaitWorker(done);
        }, () -> new ChunkBuildContext(null), 1);
        var group = collector();
        var work = new Work(1);
        try {
            executor.setTerrainPipeline(policy);
            schedule(executor, policy, group, work, false, 1);
            assertTrue(ranking.await(5, TimeUnit.SECONDS));
        } finally {
            executor.shutdown();
        }
        group.awaitCompletion(executor);
        abandoned.remove().completeAbandoned(true);
        assertTrue(abandoned.isEmpty());
        assertTrue(outputs.isEmpty());
        assertEquals(List.of("scheduled", "snapshot released", "cancelled", "released", "SHUTDOWN"), work.events);
    }

    private static void awaitWorker(BooleanSupplier done) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!done.getAsBoolean()) {
            if (System.nanoTime() >= deadline) throw new AssertionError("Worker did not deliver or stop");
            LockSupport.parkNanos(100_000);
        }
    }

    @Test
    void cancelledAndObsoleteJobsReleaseExactlyOnceWithoutClaiming() {
        var group = collector();
        var cancelled = submit(group, 1, true);
        var stale = submit(group, 2, true);
        cancelled.section.getBuildCancellationToken().setCancelled();
        stale.valid = false;
        group.awaitCompletion(builder);
        assertTrue(claims.isEmpty());
        assertTrue(outputs.isEmpty());
        assertEquals(2, abandoned.size());
        while (!abandoned.isEmpty()) abandoned.remove().completeAbandoned(false);
        assertEquals(List.of("scheduled", "snapshot released", "cancelled", "released", "CANCELLED"), cancelled.events);
        assertEquals(List.of("scheduled", "snapshot released", "cancelled", "released", "STALE"), stale.events);
        assertNull(cancelled.section.getBuildCancellationToken());
        assertNull(stale.section.getBuildCancellationToken());
    }

    @Test
    void failedClaimRetainsTheCauseAndDoesNotStrandOtherCompletions() {
        var group = collector();
        var rejected = submit(group, 2, true);
        rejected.claimFailure = new IllegalStateException("claim failed");
        var accepted = submit(group, 1, true);
        group.awaitCompletion(builder);
        assertEquals(1, outputs.size());
        assertSame(accepted.section, outputs.get(0).render);
        abandoned.remove().completeAbandoned(false);
        assertSame(rejected.claimFailure, rejected.failure);
        assertEquals(List.of("scheduled", "snapshot released", "cancelled", "released", "FAILED"), rejected.events);
    }

    @Test
    void publishedOutputRetainsItsJobUntilActualDeletion() {
        var group = collector();
        var work = submit(group, 0, true);
        group.awaitCompletion(builder);
        var output = outputs.remove(0);
        var task = output.terrainTask();
        assertTrue(task.owns(output));
        task.finish(TerrainWork.Outcome.PUBLISHED);
        task.finish(TerrainWork.Outcome.STALE);
        assertEquals(List.of("scheduled", "BUILD", "executed", "scope closed", "delivered", "PUBLISHED"), work.events);
        output.delete();
        assertEquals(List.of("scheduled", "BUILD", "executed", "scope closed", "delivered", "PUBLISHED", "released"),
            work.events);
    }

    @Test
    void sameFrameReplacementCannotLoseItsTokenToAnEarlierCompletion() {
        var group = collector();
        var work = submit(group, 1, false);
        builder.tick();
        var old = outputs.get(0);
        var replacement = schedule(group, work, false, 2);
        assertFalse(old.terrainTask().owns(old));
        old.terrainTask().finish(TerrainWork.Outcome.STALE);
        assertSame(replacement, work.section.getBuildCancellationToken());
        builder.tick();
        var latest = outputs.get(1);
        assertEquals(old.buildTime, latest.buildTime);
        assertTrue(latest.terrainTask().owns(latest));
    }

    @Test
    void sortRequiresTheCapturedGeometryAndTheSameRegionOwner() {
        var work = new Work(1);
        var section = work.section;
        section.terrain().geometryId = 3;
        var task = new TerrainTask(pipeline, work, section, ChunkUpdateType.SORT, false, 4, abandoned);
        var output = new ChunkSortOutput(section, 1, Reference2ReferenceMaps.emptyMap());
        output.attachTerrainTask(task);
        assertTrue(task.owns(output));
        section.terrain().geometryId++;
        assertFalse(task.owns(output));
        section.terrain().geometryId--;
        var region = section.getRegion();
        region.removeSection(section);
        region.addSection(new RenderSection(region, 1, 0, 0));
        assertFalse(task.owns(output));
    }

    private ChunkJobCollector collector() {
        return new ChunkJobCollector(Integer.MAX_VALUE, result -> {
            if (result instanceof ChunkJobResult.Success<? extends ChunkTaskOutput> success) outputs.add(success.output());
            else if (result instanceof ChunkJobResult.Failure<?> failure) failure.abort();
        });
    }

    private Work submit(ChunkJobCollector group, int x, boolean blocking) {
        var work = new Work(x);
        schedule(group, work, blocking, 1);
        return work;
    }

    private CancellationToken schedule(ChunkJobCollector group, Work work, boolean blocking, long serial) {
        return schedule(builder, pipeline, group, work, blocking, serial);
    }

    private CancellationToken schedule(ChunkBuilder executor, TerrainPipeline policy, ChunkJobCollector group,
                                       Work work, boolean blocking, long serial) {
        var admission = new TerrainTask(policy, work, work.section, ChunkUpdateType.REBUILD, blocking, serial, abandoned);
        var task = new ChunkBuilderTask<ChunkBuildOutput>() {
            @Override
            public ChunkBuildOutput execute(ChunkBuildContext context, CancellationToken token) {
                work.events.add("executed");
                return new ChunkBuildOutput(work.section, RenderSection.EMPTY_DATA, Reference2ReferenceMaps.emptyMap(), 1);
            }

            @Override
            public void releaseUnstartedContext() {
                work.events.add("snapshot released");
            }
        };
        task.attachTerrainTask(admission);
        var job = executor.scheduleTask(task, false, work.section.getChunkX(), group::onTerrainJobFinished);
        admission.bind(job);
        group.addSubmittedJob(job);
        work.section.setBuildCancellationToken(job);
        return job;
    }

    private static final class Work implements TerrainWork {
        final RenderSection section;
        final List<String> events = new ArrayList<>();
        boolean valid = true;
        RuntimeException claimFailure;
        Throwable failure;

        Work(int x) {
            var region = TestRegions.create(0);
            this.section = new RenderSection(region, x, 0, 0);
            this.section.attachTerrain(new TerrainSection());
            region.addSection(section);
        }

        @Override public boolean valid() { return valid; }
        @Override public boolean recover(Throwable cause) { return cause == claimFailure; }

        @Override
        public TerrainScope enter(Phase phase) {
            events.add(phase.name());
            return () -> events.add("scope closed");
        }

        @Override
        public void finished(Outcome outcome, Throwable failure) {
            events.add(outcome.name());
            this.failure = failure;
        }
    }
}

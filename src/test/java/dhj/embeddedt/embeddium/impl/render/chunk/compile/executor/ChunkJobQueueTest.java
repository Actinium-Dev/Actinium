package dhj.embeddedt.embeddium.impl.render.chunk.compile.executor;

import dhj.embeddedt.embeddium.api.render.chunk.TerrainPipeline;
import dhj.embeddedt.embeddium.impl.render.chunk.TerrainTask;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkBuildContext;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.tasks.ChunkBuilderTask;
import dhj.embeddedt.embeddium.impl.util.task.CancellationToken;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChunkJobQueueTest {
    @Test
    void blockedWorkerWakesAndReceivesAddedJob() throws Exception {
        ChunkJobQueue queue = new ChunkJobQueue();
        CountDownLatch workerStarted = new CountDownLatch(1);
        AtomicReference<ChunkJob> returnedJob = new AtomicReference<>();

        Thread worker = new Thread(() -> {
            workerStarted.countDown();
            try {
                returnedJob.set(queue.waitForNextJob());
            } catch (InterruptedException interruptedException) {
                Thread.currentThread().interrupt();
            }
        });
        worker.setDaemon(true);

        try {
            worker.start();
            assertTrue(workerStarted.await(1, TimeUnit.SECONDS));

            // Semaphore.acquire parks the worker; wait until it is actually blocked before adding work.
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(1);
            boolean workerWaiting = false;
            while (System.nanoTime() < deadline) {
                if (worker.getState() == Thread.State.WAITING) {
                    workerWaiting = true;
                    break;
                }
                Thread.yield();
            }

            assertTrue(workerWaiting, "The worker did not block on the empty queue before the deadline");

            var job = newJob();
            queue.add(job, 0L);

            worker.join(1_000);
            assertFalse(worker.isAlive());
            assertSame(job, returnedJob.get());
            assertTrue(queue.isEmpty());
        } finally {
            queue.shutdown();
            worker.join(1_000);
        }
    }

    @Test
    void pollsJobsInPriorityOrder() {
        ChunkJobQueue queue = new ChunkJobQueue();

        try {
            var far = newJob();
            var near = newJob();
            var important = newJob();

            queue.add(far, 100L);
            queue.add(near, 5L);
            queue.add(important, ChunkJobQueue.IMPORTANT_PRIORITY);

            assertSame(important, queue.pollJob());
            assertSame(near, queue.pollJob());
            assertSame(far, queue.pollJob());
            assertTrue(queue.isEmpty());
        } finally {
            queue.shutdown();
        }
    }

    @Test
    void cancelledSubmissionsKeepTheirCancellationOrderAndRemainingJobsKeepNativeOrder() {
        var queue = new ChunkJobQueue();
        queue.setTerrainPipeline(new TerrainPipeline() {});
        try {
            var firstCancelled = newJob();
            var secondCancelled = newJob();
            var first = newJob();
            var second = newJob();
            var important = newJob();
            queue.add(secondCancelled, 10);
            queue.add(first, 20);
            queue.add(firstCancelled, 30);
            queue.add(second, 20);
            queue.add(important, ChunkJobQueue.IMPORTANT_PRIORITY);

            firstCancelled.setCancelled();
            secondCancelled.setCancelled();
            assertSame(firstCancelled, queue.pollJob());
            assertSame(secondCancelled, queue.pollJob());
            assertSame(important, queue.pollJob());
            assertSame(first, queue.pollJob());
            assertSame(second, queue.pollJob());
            assertTrue(queue.isEmpty());
        } finally {
            queue.shutdown();
        }
    }

    @Test
    void producerPublishesWhileWorkerIsHeldInsidePriorityIndex() throws InterruptedException {
        var queue = new ChunkJobQueue();
        queue.setTerrainPipeline(new TerrainPipeline() {});
        var inIndex = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        var published = new CountDownLatch(1);
        var once = new AtomicBoolean();
        var first = new ChunkJobTyped<>(new StubTask(), result -> {}) {
            @Override public TerrainTask terrainTask() {
                if (once.compareAndSet(false, true)) {
                    inIndex.countDown();
                    try {
                        assertTrue(resume.await(5, TimeUnit.SECONDS));
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new AssertionError(interrupted);
                    }
                }
                return super.terrainTask();
            }
        };
        var next = newJob();
        var returned = new AtomicReference<ChunkJob>();
        var worker = new Thread(() -> {
            try {
                returned.set(queue.waitForNextJob());
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        });
        var firstProducer = new Thread(() -> queue.add(first, 0));
        var producer = new Thread(() -> {
            queue.add(next, 1);
            published.countDown();
        });
        worker.setDaemon(true);
        firstProducer.setDaemon(true);
        producer.setDaemon(true);
        try {
            worker.start();
            firstProducer.start();
            assertTrue(inIndex.await(1, TimeUnit.SECONDS));
            producer.start();
            assertTrue(published.await(1, TimeUnit.SECONDS));
            resume.countDown();
            worker.join(1_000);
            assertSame(first, returned.get());
            assertSame(next, queue.pollJob());
        } finally {
            resume.countDown();
            firstProducer.join(1_000);
            producer.join(1_000);
            queue.shutdown();
            worker.join(1_000);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void concurrentWorkersReceiveEachSubmissionExactlyOnce(boolean indexed) throws InterruptedException {
        var queue = new ChunkJobQueue();
        if (indexed) queue.setTerrainPipeline(new TerrainPipeline() {});
        int count = 500;
        Set<ChunkJob> received = ConcurrentHashMap.newKeySet();
        var completed = new CountDownLatch(count);
        var duplicate = new AtomicReference<ChunkJob>();
        var workers = new Thread[Math.min(2, Runtime.getRuntime().availableProcessors())];
        for (int i = 0; i < workers.length; i++) {
            var worker = new Thread(() -> {
                try {
                    while (queue.isRunning()) {
                        var job = queue.waitForNextJob();
                        if (job == null) continue;
                        if (!received.add(job)) duplicate.set(job);
                        completed.countDown();
                    }
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            });
            worker.setDaemon(true);
            workers[i] = worker;
            worker.start();
        }
        try {
            for (int i = 0; i < count; i++) queue.add(newJob(), i % 11);
            assertTrue(completed.await(5, TimeUnit.SECONDS));
            assertEquals(count, received.size());
            assertNull(duplicate.get());
            assertTrue(queue.isEmpty());
        } finally {
            assertTrue(queue.shutdown().isEmpty());
            for (var worker : workers) {
                worker.join(1_000);
                assertFalse(worker.isAlive());
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shutdownReturnsAllUnclaimedSubmissionsAfterDirectSteal(boolean indexed) {
        var queue = new ChunkJobQueue();
        if (indexed) queue.setTerrainPipeline(new TerrainPipeline() {});
        var stolen = newJob();
        var retained = newJob();
        var pending = newJob();
        queue.add(stolen, 10);
        queue.add(retained, 20);
        assertTrue(queue.stealJob(stolen));
        assertFalse(queue.stealJob(stolen));
        queue.add(pending, 30);
        assertEquals(List.of(retained, pending), List.copyOf(queue.shutdown()));
        assertThrows(IllegalStateException.class, () -> queue.add(newJob(), 0));
    }

    private static ChunkJobTyped<ChunkBuilderTask<Object>, Object> newJob() {
        return new ChunkJobTyped<>(new StubTask(), result -> {
        });
    }

    private static final class StubTask extends ChunkBuilderTask<Object> {
        @Override
        public Object execute(ChunkBuildContext context, CancellationToken cancellationToken) {
            return null;
        }
    }
}

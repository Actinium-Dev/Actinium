package dhj.embeddedt.embeddium.impl.render.chunk.lists;

import dhj.embeddedt.embeddium.impl.render.chunk.occlusion.AsyncOcclusionMode;
import org.joml.Vector3i;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The lattice window is shared by every pass of a frame and a search reads it for its whole duration, so the window
 * may only be moved while no search is in flight. Rebasing it under a running search clears the cells that search's
 * queue still points at, and the traversal then classifies a slot whose region id is the empty-cell sentinel.
 */
class SectionGraphWindowPreparationTest {
    private static final float SEARCH_DISTANCE = 256.0F;

    @Test
    void joiningQueuedShadowAlsoRunsUnclaimedTerrainInOrderOnlyOnce() {
        var calls = new AtomicInteger();
        var terrain = new SectionGraph.Search<>(null, calls::incrementAndGet);
        var shadow = new SectionGraph.Search<>(terrain, calls::incrementAndGet);
        assertEquals(2, shadow.join());
        terrain.run();
        shadow.run();
        assertEquals(1, terrain.join());
        assertEquals(2, calls.get());
    }

    @Test
    void executorCannotAdvanceShadowPastTerrainClaimedByTheJoiningThread() throws Exception {
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var calls = new AtomicInteger();
        var terrain = new SectionGraph.Search<>(null, () -> {
            started.countDown();
            awaitUninterruptibly(release);
            return calls.incrementAndGet();
        });
        var shadow = new SectionGraph.Search<>(terrain, calls::incrementAndGet);
        var joining = CompletableFuture.supplyAsync(terrain::join);
        try {
            assertTrue(started.await(10, TimeUnit.SECONDS));
            terrain.run();
            var executor = CompletableFuture.runAsync(shadow);
            release.countDown();
            executor.get(10, TimeUnit.SECONDS);
            assertEquals(1, joining.get(10, TimeUnit.SECONDS));
            assertEquals(2, shadow.join());
            assertEquals(2, calls.get());
        } finally {
            release.countDown();
        }
    }

    @Test
    void failedTerrainReportsThroughItsOwnJoin() {
        var cause = new IllegalStateException("terrain");
        var terrain = new SectionGraph.Search<>(null, () -> { throw cause; });
        var shadow = new SectionGraph.Search<>(terrain, () -> 1);
        assertEquals(1, shadow.join());
        assertSame(cause, assertThrows(CompletionException.class, terrain::join).getCause());
    }

    @Test
    void windowCannotBePreparedWhileASearchIsInFlight() throws Exception {
        SectionGraph graph = new SectionGraph(0, 15, AsyncOcclusionMode.EVERYTHING, false, false);

        try {
            CountDownLatch searchStarted = new CountDownLatch(1);
            CountDownLatch releaseSearch = new CountDownLatch(1);

            CompletableFuture<Void> search = graph.submit(() -> {
                searchStarted.countDown();
                awaitUninterruptibly(releaseSearch);
                return null;
            }, true);

            assertTrue(searchStarted.await(10, TimeUnit.SECONDS), "the search never started");

            assertThrows(IllegalStateException.class,
                    () -> graph.prepareWindow(SEARCH_DISTANCE, new Vector3i(0, 0, 0), new Vector3i(40, 0, 40)));

            releaseSearch.countDown();
            search.join();
            graph.onSearchJoined();

            assertDoesNotThrow(
                    () -> graph.prepareWindow(SEARCH_DISTANCE, new Vector3i(0, 0, 0), new Vector3i(40, 0, 40)));
        } finally {
            graph.destroy();
        }
    }

    private static void awaitUninterruptibly(CountDownLatch latch) {
        boolean interrupted = false;

        while (true) {
            try {
                latch.await();
                break;
            } catch (InterruptedException e) {
                interrupted = true;
            }
        }

        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}

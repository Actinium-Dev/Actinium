package dhj.embeddedt.embeddium.impl.render.chunk.map;

import dhj.embeddedt.embeddium.api.render.chunk.TerrainColumns;
import it.unimi.dsi.fastutil.longs.LongCollection;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChunkTrackerSubscriptionTest {
    @Test
    void replacementRetiresTheOldOwnerBeforeReloadEvenWhenGenerationsCompareEqual() {
        var tracker = new ChunkTracker(0);
        var first = tracker.subscribe();
        var second = tracker.subscribe();
        tracker.onChunkStatusAdded(4, -2, ChunkStatus.FLAG_ALL);
        first.snapshotReadyChunks();
        second.snapshotReadyChunks();

        record Generation(int version) {}
        var old = new Generation(1);
        var next = new Generation(1);
        var columns = tracker.track(() -> {}, 0);
        assertTrue(columns.replace(4, -2, null, old, TerrainColumns.FLAG_ALL));
        assertTrue(columns.replace(4, -2, old, next, TerrainColumns.FLAG_ALL));
        assertFalse(columns.replace(4, -2, old, null, 0));
        tracker.onChunkStatusRemoved(4, -2, ChunkStatus.FLAG_ALL);
        assertEquals(List.of("unload:4,-2", "load:4,-2", "unload:4,-2", "load:4,-2"), drain(first));
        assertEquals(List.of("chunk:4,-2"), chunks(second.snapshotReadyChunks()));
        assertEquals(List.of(), drain(second));

        columns.close();
        tracker.onChunkStatusAdded(4, -2, ChunkStatus.FLAG_ALL);
        assertFalse(columns.replace(4, -2, next, null, 0));
        assertEquals(List.of("unload:4,-2", "load:4,-2"), drain(second));
    }

    @Test
    void reconciliationAndNeighborChangesOnlyPublishCentersWithTheirOwnInputs() {
        var tracker = new ChunkTracker(0);
        var subscription = tracker.subscribe();
        class Inputs implements TerrainColumns.Source {
            TerrainColumns columns;
            boolean available;
            final Object generation = new Object();

            @Override
            public void reconcile() {
                columns.replace(0, 0, null, generation, TerrainColumns.FLAG_HAS_BLOCK_DATA);
            }

            @Override
            public boolean supplies(int x, int z, int neighborX, int neighborZ) {
                return available || neighborX != -1 || neighborZ != 0;
            }
        }
        var inputs = new Inputs();
        try (var columns = tracker.track(inputs, 1)) {
            inputs.columns = columns;
            tracker.reconcile(new LongOpenHashSet());
            assertEquals(List.of(), drain(subscription));
            assertTrue(columns.replace(0, 0, inputs.generation, inputs.generation, TerrainColumns.FLAG_ALL));
            assertEquals(List.of(), drain(subscription));
            inputs.available = true;
            columns.inputChanged(3, 0);
            assertEquals(List.of(), drain(subscription));
            columns.inputChanged(-1, 0);
            assertEquals(List.of("load:0,0"), drain(subscription));
            inputs.available = false;
            columns.inputChanged(-1, 0);
            assertEquals(List.of("unload:0,0"), drain(subscription));
        }
    }

    @Test
    void broadcastsEventsToRenderersRegardlessOfConsumptionOrder() {
        ChunkTracker tracker = new ChunkTracker(0);
        ChunkTracker.Subscription first = tracker.subscribe();
        ChunkTracker.Subscription second = tracker.subscribe();

        tracker.onChunkStatusAdded(2, 3, ChunkStatus.FLAG_ALL);
        assertEquals(List.of("load:2,3"), drain(first));
        assertEquals(List.of("load:2,3"), drain(second));

        tracker.onChunkStatusRemoved(2, 3, ChunkStatus.FLAG_ALL);
        assertEquals(List.of("unload:2,3"), drain(second));
        assertEquals(List.of("unload:2,3"), drain(first));
    }

    @Test
    void reloadSnapshotRebasesOnlyItsOwnPendingEvents() {
        ChunkTracker tracker = new ChunkTracker(0);
        ChunkTracker.Subscription reloading = tracker.subscribe();
        ChunkTracker.Subscription other = tracker.subscribe();

        tracker.onChunkStatusAdded(4, 5, ChunkStatus.FLAG_ALL);
        assertEquals(List.of("chunk:4,5"), chunks(reloading.snapshotReadyChunks()));
        assertEquals(List.of(), drain(reloading));
        assertEquals(List.of("load:4,5"), drain(other));

        tracker.onChunkStatusAdded(6, 7, ChunkStatus.FLAG_ALL);
        assertEquals(List.of("chunk:4,5", "chunk:6,7"), chunks(reloading.snapshotReadyChunks()).stream().sorted().toList());
        assertEquals(List.of(), drain(reloading));
        assertEquals(List.of("load:6,7"), drain(other));

        tracker.onChunkStatusRemoved(4, 5, ChunkStatus.FLAG_ALL);
        assertEquals(List.of("unload:4,5"), drain(reloading));
        assertEquals(List.of("unload:4,5"), drain(other));
    }

    @Test
    void unsubscribeStopsDeliveryWithoutAffectingOtherRenderers() {
        ChunkTracker tracker = new ChunkTracker(0);
        ChunkTracker.Subscription removed = tracker.subscribe();
        ChunkTracker.Subscription active = tracker.subscribe();

        removed.unsubscribe();
        tracker.onChunkStatusAdded(-2, 8, ChunkStatus.FLAG_ALL);

        assertThrows(IllegalStateException.class, () -> drain(removed));
        assertEquals(List.of("load:-2,8"), drain(active));
    }

    private static List<String> drain(ChunkTracker.Subscription subscription) {
        List<String> events = new ArrayList<>();
        subscription.forEachEvent(
            (x, z) -> events.add("load:" + x + "," + z),
            (x, z) -> events.add("unload:" + x + "," + z)
        );
        return events;
    }

    private static List<String> chunks(LongCollection chunks) {
        List<String> positions = new ArrayList<>();
        ChunkTracker.forEachChunk(chunks, (x, z) -> positions.add("chunk:" + x + "," + z));
        return positions;
    }
}

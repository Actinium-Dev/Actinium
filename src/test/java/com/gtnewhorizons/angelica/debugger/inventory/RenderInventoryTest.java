package com.gtnewhorizons.angelica.debugger.inventory;

import com.gtnewhorizons.angelica.glsm.debug.TerrainInventory;
import com.gtnewhorizons.angelica.glsm.debug.WorldInventory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RenderInventoryTest {
    @TempDir
    Path directory;

    @Test
    void terrainRetainsReplacedBlocksWithoutAliasingInputOrCountingRebuildsTwice() {
        TerrainInventory terrain = new RenderInventoryFactoryImpl().createTerrain();
        BitSet input = positions(1, 2);
        terrain.recordInstalled(10, Map.of("stone", input));
        long revision = terrain.revision();
        terrain.recordInstalled(10, Map.of("stone", input));
        assertEquals(revision, terrain.revision());
        input.set(3);
        assertEquals(List.of("installedSections=1 drawCandidateSections=0", "TERRAIN_MESH\t2\tstone"),
            terrain.export().lines().toList());
        terrain.recordInstalled(10, Map.of("stone", input, "dirt", positions(1)));
        terrain.recordInstalled(11, Map.of("stone", positions(1)));
        terrain.recordDrawCandidate(10, Map.of("stone", positions(2)));
        terrain.recordDrawCandidate(10, Map.of("stone", positions(2)));
        assertEquals(List.of("installedSections=2 drawCandidateSections=1", "TERRAIN_MESH\t1\tdirt",
            "TERRAIN_MESH\t4\tstone", "TERRAIN_DRAW_CANDIDATE\t1\tstone"), terrain.export().lines().toList());
    }

    @Test
    void emptyMeshesDoNotCreateHistoryEntries() {
        TerrainInventory terrain = new RenderInventoryFactoryImpl().createTerrain();
        long revision = terrain.revision();
        terrain.recordInstalled(1, Map.of());
        terrain.recordInstalled(2, Map.of("empty", positions()));
        terrain.recordDrawCandidate(2, Map.of("empty", positions()));
        assertEquals(revision, terrain.revision());
        assertEquals("installedSections=0 drawCandidateSections=0", terrain.export());
    }

    @Test
    void worldReportDeduplicatesIdentitiesAndPreservesUtf8Metadata() throws IOException {
        WorldInventory session = builder("世界\tМир\n", new RenderInventoryFactoryImpl().createTerrain())
            .writer(Runnable::run).build();
        session.recordEntity(1, "zombie", "RendererZ");
        session.recordEntity(1, "replaced", "OtherRenderer");
        session.recordEntity(2, "zombie", "RendererZ");
        session.recordEntity(3, "bat", "RendererB");
        session.recordBlockEntity(7, "chest", "Chest", "RendererC");
        session.recordBlockEntity(7, "changed", "Changed", "RendererD");
        assertTrue(session.hasEntity(1));
        assertTrue(session.hasBlockEntity(7));
        session.close();
        assertEquals(List.of("# world=世界 Мир  dimension=-1 entities=3 blockEntities=1 installedSections=0 drawCandidateSections=0",
            "ENTITY\t1\tbat\t\tRendererB", "ENTITY\t2\tzombie\t\tRendererZ", "TESR\t1\tchest\tChest\tRendererC"), report());
        session.recordEntity(4, "late", "LateRenderer");
        session.poll();
        session.close();
        assertFalse(session.isRecording());
        assertFalse(session.hasEntity(4));
        assertEquals(4, report().size());
    }

    @Test
    void queuedSnapshotsAreImmutableAndChangesWaitForWriterAvailability() throws IOException {
        AtomicLong clock = new AtomicLong();
        ArrayDeque<Runnable> jobs = new ArrayDeque<>();
        WorldInventory session = builder("queued", new RenderInventoryFactoryImpl().createTerrain())
            .clock(clock::get).writer(jobs::add).build();
        session.recordEntity(1, "first", "R1");
        session.poll();
        session.recordEntity(2, "second", "R2");
        clock.set(TimeUnit.SECONDS.toNanos(20));
        session.poll();
        assertEquals(1, jobs.size());
        jobs.remove().run();
        assertEquals(List.of("ENTITY\t1\tfirst\t\tR1"), report().subList(1, report().size()));
        session.poll();
        assertEquals(1, jobs.size());
        jobs.remove().run();
        session.close();
        assertEquals(List.of("ENTITY\t1\tfirst\t\tR1", "ENTITY\t1\tsecond\t\tR2"), report().subList(1, report().size()));
        assertTrue(jobs.isEmpty());
    }

    @Test
    void terrainOnlyChangesTriggerAnotherSnapshotAfterTheInterval() throws IOException {
        AtomicLong clock = new AtomicLong();
        TerrainInventory terrain = new RenderInventoryFactoryImpl().createTerrain();
        WorldInventory session = builder("terrain", terrain).clock(clock::get).writer(Runnable::run).build();
        session.poll();
        terrain.recordInstalled(1, Map.of("stone", positions(1, 2)));
        clock.set(TimeUnit.SECONDS.toNanos(1));
        session.poll();
        assertEquals(1, report().size());
        clock.set(TimeUnit.SECONDS.toNanos(10));
        session.poll();
        assertEquals("TERRAIN_MESH\t2\tstone", report().get(1));
        session.close();
    }

    @Test
    void closeWaitsForThePendingSnapshotAndFlushesNewerChanges() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (var writer = Executors.newSingleThreadExecutor(); var closing = Executors.newSingleThreadExecutor()) {
            CompletableFuture<Void> blocker = CompletableFuture.runAsync(() -> {
                started.countDown();
                try {
                    if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("Test writer was not released");
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(exception);
                }
            }, writer);
            try {
                assertTrue(started.await(5, TimeUnit.SECONDS));
                WorldInventory session = builder("closing", new RenderInventoryFactoryImpl().createTerrain())
                    .writer(writer).build();
                session.poll();
                session.recordEntity(1, "during-write", "Renderer");
                CompletableFuture<Void> close = CompletableFuture.runAsync(session::close, closing);
                release.countDown();
                blocker.get(5, TimeUnit.SECONDS);
                close.get(5, TimeUnit.SECONDS);
                assertFalse(session.isRecording());
                assertEquals("ENTITY\t1\tduring-write\t\tRenderer", report().get(1));
            } finally {
                release.countDown();
            }
        }
    }

    @Test
    void ioFailureReportsTheCauseAndStopsTheSession() throws IOException {
        Path occupied = directory.resolve("file");
        Files.writeString(occupied, "existing");
        List<Exception> failures = new ArrayList<>();
        WorldInventory session = new WorldInventoryImpl.Builder("failure", 0,
            new RenderInventoryFactoryImpl().createTerrain(), occupied).writer(Runnable::run)
            .failureOutput((path, failure) -> {
                assertEquals(occupied, path);
                failures.add(failure);
            }).build();
        session.poll();
        assertFalse(session.isRecording());
        assertEquals(1, failures.size());
        assertInstanceOf(IOException.class, failures.getFirst());
        session.close();
        assertEquals("existing", Files.readString(occupied));
    }

    @Test
    void rejectedWriterReportsTheFailureWithoutEscapingIntoRendering() {
        List<Exception> failures = new ArrayList<>();
        WorldInventory session = builder("rejected", new RenderInventoryFactoryImpl().createTerrain())
            .writer(task -> { throw new RejectedExecutionException("stopped"); })
            .failureOutput((path, failure) -> failures.add(failure)).build();
        session.poll();
        session.close();
        assertFalse(session.isRecording());
        assertEquals(1, failures.size());
        assertInstanceOf(RejectedExecutionException.class, failures.getFirst());
    }

    private WorldInventoryImpl.Builder builder(String name, TerrainInventory terrain) {
        return new WorldInventoryImpl.Builder(name, -1, terrain, directory);
    }

    private List<String> report() throws IOException {
        try (var files = Files.list(directory)) {
            List<Path> paths = files.toList();
            assertEquals(1, paths.size());
            return Files.readAllLines(paths.getFirst());
        }
    }

    private static BitSet positions(int... positions) {
        BitSet bits = new BitSet();
        for (int position : positions) bits.set(position);
        return bits;
    }
}

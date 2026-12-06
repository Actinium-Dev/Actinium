package com.gtnewhorizons.angelica.debugger.inventory;

import com.gtnewhorizons.angelica.glsm.debug.TerrainInventory;
import com.gtnewhorizons.angelica.glsm.debug.WorldInventory;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.LongSupplier;

public final class WorldInventoryImpl implements WorldInventory {
    private static final Logger LOGGER = LogManager.getLogger("ActiniumRenderInventory");
    private static final long SNAPSHOT_INTERVAL = TimeUnit.SECONDS.toNanos(5);
    private static final Executor REPORT_WRITER = Executors.newSingleThreadExecutor(
        Thread.ofPlatform().name("Actinium Render Inventory Writer").daemon().factory());

    private final String worldName;
    private final int dimension;
    private final TerrainInventory terrain;
    private final Path directory;
    private final LongSupplier clock;
    private final Executor writer;
    private final BiConsumer<Path, Exception> failureOutput;
    private final IntOpenHashSet entities = new IntOpenHashSet();
    private final LongOpenHashSet blockEntities = new LongOpenHashSet();
    private final Map<String, Long> entityTypes = new TreeMap<>();
    private final Map<String, Long> blockEntityTypes = new TreeMap<>();
    private Path report;
    private CompletableFuture<Void> lastWrite;
    private volatile boolean writeFailed;
    private boolean closed;
    private boolean dirty = true;
    private long submittedTerrainRevision;
    private long lastSnapshot;

    private WorldInventoryImpl(Builder builder) {
        worldName = builder.worldName.replace('\t', ' ').replace('\r', ' ').replace('\n', ' ');
        dimension = builder.dimension;
        terrain = builder.terrain;
        directory = builder.directory;
        clock = builder.clock;
        writer = builder.writer;
        failureOutput = builder.failureOutput;
    }

    @Override
    public boolean isRecording() {
        return !closed && !writeFailed;
    }

    @Override
    public boolean hasEntity(int id) {
        return entities.contains(id);
    }

    @Override
    public boolean hasBlockEntity(long position) {
        return blockEntities.contains(position);
    }

    @Override
    public void recordEntity(int id, String type, String renderer) {
        if (isRecording() && entities.add(id)) {
            entityTypes.merge(type + "\t\t" + renderer, 1L, Long::sum);
            dirty = true;
        }
    }

    @Override
    public void recordBlockEntity(long position, String block, String type, String renderer) {
        if (isRecording() && blockEntities.add(position)) {
            blockEntityTypes.merge(block + "\t" + type + "\t" + renderer, 1L, Long::sum);
            dirty = true;
        }
    }

    @Override
    public void poll() {
        if (isRecording() && (lastWrite == null
                || (lastWrite.isDone() && clock.getAsLong() - lastSnapshot >= SNAPSHOT_INTERVAL))) {
            submitSnapshot();
        }
    }

    @Override
    public void close() {
        if (closed) return;
        awaitLastWrite();
        submitSnapshot();
        closed = true;
        awaitLastWrite();
    }

    private void awaitLastWrite() {
        if (lastWrite != null) lastWrite.join();
    }

    private void submitSnapshot() {
        long revision = terrain.revision();
        if (writeFailed || (!dirty && submittedTerrainRevision == revision)) return;
        String snapshot = buildSnapshot();
        try {
            lastWrite = CompletableFuture.runAsync(() -> writeSnapshot(snapshot), writer);
        } catch (RuntimeException exception) {
            fail(exception);
            return;
        }
        submittedTerrainRevision = revision;
        dirty = false;
        lastSnapshot = clock.getAsLong();
    }

    private String buildSnapshot() {
        StringBuilder snapshot = new StringBuilder("# world=").append(worldName)
            .append(" dimension=").append(dimension)
            .append(" entities=").append(entities.size())
            .append(" blockEntities=").append(blockEntities.size())
            .append(' ').append(terrain.export()).append('\n');
        entityTypes.forEach((type, count) -> snapshot.append("ENTITY\t").append(count).append('\t').append(type).append('\n'));
        blockEntityTypes.forEach((type, count) -> snapshot.append("TESR\t").append(count).append('\t').append(type).append('\n'));
        return snapshot.toString();
    }

    private void writeSnapshot(String snapshot) {
        try {
            if (report == null) {
                Files.createDirectories(directory);
                report = Files.createTempFile(directory, "render-inventory-", ".tsv");
                LOGGER.info("Writing world render inventory to {}", report);
            }
            Path temporary = Files.createTempFile(directory, "render-inventory-", ".tmp");
            try {
                Files.writeString(temporary, snapshot, StandardCharsets.UTF_8);
                Files.move(temporary, report, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(temporary);
            }
        } catch (IOException | RuntimeException exception) {
            fail(exception);
        }
    }

    private void fail(Exception exception) {
        writeFailed = true;
        failureOutput.accept(directory, exception);
    }

    /** Supplies copied world metadata, clock, and report execution policy for one session. */
    public static final class Builder {
        private final String worldName;
        private final int dimension;
        private final TerrainInventory terrain;
        private final Path directory;
        private LongSupplier clock = System::nanoTime;
        private Executor writer = REPORT_WRITER;
        private BiConsumer<Path, Exception> failureOutput =
            (path, failure) -> LOGGER.warn("Could not write the world render inventory to {}", path, failure);

        /** Associates the world report with the terrain history and destination directory. */
        public Builder(String worldName, int dimension, TerrainInventory terrain, Path directory) {
            this.worldName = Objects.requireNonNull(worldName);
            this.dimension = dimension;
            this.terrain = Objects.requireNonNull(terrain);
            this.directory = Objects.requireNonNull(directory);
        }

        /** Supplies the monotonic clock used to schedule changed snapshots. */
        public Builder clock(LongSupplier value) {
            clock = Objects.requireNonNull(value);
            return this;
        }

        /** Selects the executor that writes immutable snapshots. */
        public Builder writer(Executor value) {
            writer = Objects.requireNonNull(value);
            return this;
        }

        /** Reports the original failure and directory when collection has to stop. */
        public Builder failureOutput(BiConsumer<Path, Exception> value) {
            failureOutput = Objects.requireNonNull(value);
            return this;
        }

        /** Creates the session without submitting a report or starting a worker. */
        public WorldInventory build() {
            return new WorldInventoryImpl(this);
        }
    }
}

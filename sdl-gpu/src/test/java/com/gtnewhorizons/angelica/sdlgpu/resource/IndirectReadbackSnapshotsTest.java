package com.gtnewhorizons.angelica.sdlgpu.resource;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class IndirectReadbackSnapshotsTest {
    @Test
    void regionReadsShareOneDownloadUntilTheCommandsChange() {
        ByteBuffer commands = ByteBuffer.allocate(40);
        commands.putInt(8, 7).putInt(28, 13);
        AtomicInteger downloads = new AtomicInteger();
        try (var snapshots = new IndirectReadbackSnapshots((handle, offset, size, out) -> {
            downloads.incrementAndGet();
            out.put(commands.duplicate().position(offset).limit(offset + size));
        })) {
            ByteBuffer result = ByteBuffer.allocate(12);
            result.position(4).limit(8);
            snapshots.read(1, 10, 40, 8, result);
            assertEquals(8, result.position());
            assertEquals(7, result.getInt(4));
            result.position(4);
            snapshots.read(1, 10, 40, 28, result);
            assertEquals(13, result.getInt(4));
            assertEquals(1, downloads.get());

            commands.putInt(28, 21);
            snapshots.invalidate(1);
            result.position(4);
            snapshots.read(1, 10, 40, 28, result);
            assertEquals(21, result.getInt(4));
            assertEquals(2, downloads.get());
            snapshots.invalidate(2);
            result.position(4);
            snapshots.read(1, 10, 40, 8, result);
            assertEquals(7, result.getInt(4));
            assertEquals(2, downloads.get());
        }
    }

    @Test
    void replacementAndDeletionRefreshTheDownloadedContents() {
        AtomicInteger downloads = new AtomicInteger();
        try (var snapshots = new IndirectReadbackSnapshots((handle, offset, size, out) -> {
            downloads.incrementAndGet();
            while (out.hasRemaining()) out.put((byte) handle);
        })) {
            ByteBuffer result = ByteBuffer.allocate(4);
            snapshots.read(1, 10, 8, 0, result);
            snapshots.read(1, 11, 8, 0, result.clear());
            assertEquals(11, result.get(0));
            snapshots.read(1, 11, 16, 12, result.clear());
            assertEquals(3, downloads.get());
            snapshots.release(1);
            snapshots.read(1, 11, 16, 12, result.clear());
            assertEquals(4, downloads.get());
        }
    }

    @Test
    void failedDownloadsAndInvalidRangesNeverProduceAValidSnapshot() {
        AtomicInteger downloads = new AtomicInteger();
        try (var snapshots = new IndirectReadbackSnapshots((handle, offset, size, out) -> {
            if (downloads.incrementAndGet() == 1) out.put((byte) 1);
            else while (out.hasRemaining()) out.put((byte) 2);
        })) {
            ByteBuffer result = ByteBuffer.allocate(4);
            assertThrows(IllegalArgumentException.class, () -> snapshots.read(1, 10, 4, 1, result));
            assertThrows(IllegalArgumentException.class, () -> snapshots.read(1, 10, 4, -1, result));
            assertEquals(0, downloads.get());
            assertThrows(IllegalStateException.class, () -> snapshots.read(1, 10, 4, 0, result));
            assertEquals(0, result.position());
            snapshots.read(1, 10, 4, 0, result);
            assertEquals(2, result.get(0));
            assertEquals(2, downloads.get());
        }
    }
}

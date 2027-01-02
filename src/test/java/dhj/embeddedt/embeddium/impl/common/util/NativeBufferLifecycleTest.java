package dhj.embeddedt.embeddium.impl.common.util;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.junit.jupiter.api.Test;

import java.lang.ref.WeakReference;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NativeBufferLifecycleTest {
    @Test
    void explicitFreeUnregistersEvenWhileTheJavaObjectsStayReachable() {
        int trackedBefore = NativeBuffer.getTrackedBufferCount();
        long allocatedBefore = NativeBuffer.getTotalAllocated();
        List<NativeBuffer> retained = new ObjectArrayList<>();
        for (int i = 0; i < 128; i++) {
            NativeBuffer buffer = new NativeBuffer(64);
            retained.add(buffer);
            buffer.free();
        }
        assertEquals(128, retained.size());
        assertEquals(trackedBefore, NativeBuffer.getTrackedBufferCount());
        assertEquals(allocatedBefore, NativeBuffer.getTotalAllocated());
        assertThrows(IllegalStateException.class, retained.getFirst()::getDirectBuffer);
        assertThrows(IllegalStateException.class, retained.getFirst()::free);
    }

    @Test
    void growthTracksOnlyTheReplacementUntilExplicitFree() {
        int trackedBefore = NativeBuffer.getTrackedBufferCount();
        long allocatedBefore = NativeBuffer.getTotalAllocated();
        NativeBuffer buffer = new NativeBuffer(4);
        try {
            buffer.getDirectBuffer().putInt(0, 0x12345678);
            buffer.ensureCapacity(64);
            assertEquals(0x12345678, buffer.getDirectBuffer().getInt(0));
            assertEquals(trackedBefore + 1, NativeBuffer.getTrackedBufferCount());
            assertEquals(allocatedBefore + 64, NativeBuffer.getTotalAllocated());
        } finally {
            buffer.free();
        }
        assertEquals(trackedBefore, NativeBuffer.getTrackedBufferCount());
        assertEquals(allocatedBefore, NativeBuffer.getTotalAllocated());
    }

    @Test
    void workerAllocationsAndMainThreadFreesKeepAccurateAccounting() throws Exception {
        long allocatedBefore = NativeBuffer.getTotalAllocated();
        int trackedBefore = NativeBuffer.getTrackedBufferCount();
        ObjectArrayList<NativeBuffer> buffers = new ObjectArrayList<>();
        try (var workers = Executors.newFixedThreadPool(4)) {
            ObjectArrayList<Future<NativeBuffer>> results = new ObjectArrayList<>();
            for (int i = 0; i < 256; i++) {
                results.add(workers.submit(() -> new NativeBuffer(128)));
            }
            final var resultsValues1Size = results.size();
            final Object[] resultsValues1Array = results.elements();
            for (int resultsValues1Index = 0; resultsValues1Index < resultsValues1Size; resultsValues1Index++) {
                Future<NativeBuffer> result = (Future<NativeBuffer>) resultsValues1Array[resultsValues1Index];
                buffers.add(result.get());

            }
            assertEquals(allocatedBefore + 256 * 128, NativeBuffer.getTotalAllocated());
        } finally {
            final var size = buffers.size();
            final Object[] array = buffers.elements();
            for (int i = 0; i < size; i++) {
                ((NativeBuffer) array[i]).free();
            }
        }
        assertEquals(allocatedBefore, NativeBuffer.getTotalAllocated());
        assertEquals(trackedBefore, NativeBuffer.getTrackedBufferCount());
    }

    @Test
    void concurrentExplicitFreeReclaimsExactlyOnce() throws Exception {
        int trackedBefore = NativeBuffer.getTrackedBufferCount();
        long allocatedBefore = NativeBuffer.getTotalAllocated();
        NativeBuffer buffer = new NativeBuffer(64);
        CyclicBarrier start = new CyclicBarrier(2);

        try (var workers = Executors.newFixedThreadPool(2)) {
            Future<Boolean> first = workers.submit(() -> freeAtBarrier(buffer, start));
            Future<Boolean> second = workers.submit(() -> freeAtBarrier(buffer, start));
            assertTrue(first.get() ^ second.get());
        }

        assertThrows(IllegalStateException.class, buffer::getDirectBuffer);
        assertThrows(IllegalStateException.class, () -> buffer.ensureCapacity(128));
        assertEquals(64, buffer.getLength());
        assertEquals(trackedBefore, NativeBuffer.getTrackedBufferCount());
        assertEquals(allocatedBefore, NativeBuffer.getTotalAllocated());
    }

    private static boolean freeAtBarrier(NativeBuffer buffer, CyclicBarrier start) throws Exception {
        start.await();
        try {
            buffer.free();
            return true;
        } catch (IllegalStateException alreadyFreed) {
            return false;
        }
    }

    @Test
    void concurrentGrowthAndFreeDoNotLeaveTheReplacementRegistered() throws Exception {
        int trackedBefore = NativeBuffer.getTrackedBufferCount();
        long allocatedBefore = NativeBuffer.getTotalAllocated();
        NativeBuffer buffer = new NativeBuffer(64);
        CyclicBarrier start = new CyclicBarrier(2);

        try (var workers = Executors.newFixedThreadPool(2)) {
            Future<?> grow = workers.submit(() -> {
                start.await();
                try {
                    buffer.ensureCapacity(256);
                } catch (IllegalStateException alreadyFreed) {
                    assertThrows(IllegalStateException.class, buffer::getDirectBuffer);
                }
                return null;
            });
            Future<Boolean> release = workers.submit(() -> freeAtBarrier(buffer, start));
            grow.get();
            assertTrue(release.get());
        }

        assertThrows(IllegalStateException.class, buffer::getDirectBuffer);
        assertEquals(trackedBefore, NativeBuffer.getTrackedBufferCount());
        assertEquals(allocatedBefore, NativeBuffer.getTotalAllocated());
    }

    @Test
    void registryHandlesConcurrentAllocationGrowthAndRelease() throws Exception {
        int trackedBefore = NativeBuffer.getTrackedBufferCount();
        long allocatedBefore = NativeBuffer.getTotalAllocated();
        CyclicBarrier start = new CyclicBarrier(5);
        ObjectArrayList<NativeBuffer> buffers = new ObjectArrayList<>();
        for (int i = 0; i < 256; i++) {
            buffers.add(new NativeBuffer(64));
        }

        try (var workers = Executors.newFixedThreadPool(4)) {
            ObjectArrayList<Future<?>> results = new ObjectArrayList<>();
            for (int i = 0; i < 4; i++) {
                results.add(workers.submit(() -> {
                    start.await();
                    for (int j = 0; j < 256; j++) {
                        NativeBuffer buffer = new NativeBuffer(32);
                        try {
                            buffer.getDirectBuffer().putInt(0, j);
                            buffer.ensureCapacity(128);
                            assertEquals(j, buffer.getDirectBuffer().getInt(0));
                        } finally {
                            buffer.free();
                        }
                    }
                    return null;
                }));
            }
            start.await();
            final Object[] retained = buffers.elements();
            final int retainedSize = buffers.size();
            for (int i = 0; i < retainedSize; i++) {
                ((NativeBuffer) retained[i]).free();
            }
            final Object[] futures = results.elements();
            final int resultSize = results.size();
            for (int i = 0; i < resultSize; i++) {
                ((Future<?>) futures[i]).get();
            }
        }

        assertEquals(trackedBefore, NativeBuffer.getTrackedBufferCount());
        assertEquals(allocatedBefore, NativeBuffer.getTotalAllocated());
    }

    @Test
    void leakRecoveryReclaimsTheGrownAllocationWithTracingEnabled() throws Exception {
        int trackedBefore = NativeBuffer.getTrackedBufferCount();
        long allocatedBefore = NativeBuffer.getTotalAllocated();
        boolean previousTracing = NativeBuffer.ENABLE_MEMORY_TRACING;
        NativeBuffer.ENABLE_MEMORY_TRACING = true;
        try {
            WeakReference<NativeBuffer> leaked = leakGrownBuffer();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            do {
                NativeBuffer.reclaim(true);
                if (leaked.get() == null && NativeBuffer.getTrackedBufferCount() == trackedBefore) {
                    break;
                }
                Thread.sleep(20);
            } while (System.nanoTime() < deadline);

            assertNull(leaked.get());
            assertEquals(trackedBefore, NativeBuffer.getTrackedBufferCount());
            assertEquals(allocatedBefore, NativeBuffer.getTotalAllocated());
            NativeBuffer.reclaim(false);
            assertEquals(allocatedBefore, NativeBuffer.getTotalAllocated());
        } finally {
            NativeBuffer.ENABLE_MEMORY_TRACING = previousTracing;
        }
    }

    private static WeakReference<NativeBuffer> leakGrownBuffer() {
        NativeBuffer buffer = new NativeBuffer(32);
        buffer.ensureCapacity(256);
        return new WeakReference<>(buffer);
    }
}

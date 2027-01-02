package dhj.embeddedt.embeddium.impl.common.util;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.ref.PhantomReference;
import java.lang.ref.ReferenceQueue;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

public class NativeBuffer {
    private static final Logger LOGGER = LogManager.getLogger(NativeBuffer.class);

    private static final ReferenceQueue<NativeBuffer> RECLAIM_QUEUE = new ReferenceQueue<>();
    private static final Set<ReclaimHandle> ACTIVE_BUFFERS = ConcurrentHashMap.newKeySet();
    private static final AtomicLong ALLOCATED = new AtomicLong();

    private final ReclaimHandle reclaimHandle;

    public static volatile boolean ENABLE_MEMORY_TRACING = false;

    public NativeBuffer(int capacity) {
        this.reclaimHandle = new ReclaimHandle(this, capacity);
    }

    public static NativeBuffer copy(ByteBuffer src) {
        int length = src.remaining();
        NativeBuffer dst = new NativeBuffer(length);
        try {
            MemoryUtilities.memCopy(MemoryUtilities.memAddress(src), dst.reclaimHandle.allocation.address, length);
            return dst;
        } catch (RuntimeException | Error failure) {
            dst.free();
            throw failure;
        }
    }

    public ByteBuffer getDirectBuffer() {
        try {
            return this.reclaimHandle.getDirectBuffer();
        } finally {
            ReachabilityFence.accept(this);
        }
    }

    public void free() {
        try {
            if (this.reclaimHandle.release() == null) {
                throw new IllegalStateException("Buffer has been deleted");
            }
        } finally {
            ReachabilityFence.accept(this);
        }
    }

    /**
     * Ensures the buffer can hold at least the given number of bytes, copying the existing
     * contents into the enlarged block. The buffer is never shrunk: when the current capacity
     * already covers the request this is a no-op, so scratch buffers can be reused across work
     * units without paying for repeated allocation and copy cycles.
     */
    public void ensureCapacity(int capacity) {
        try {
            this.reclaimHandle.ensureCapacity(capacity);
        } finally {
            ReachabilityFence.accept(this);
        }
    }

    public int getLength() {
        return this.reclaimHandle.length;
    }

    public static void reclaim(boolean forceGc) {
        if (forceGc) {
            System.gc();
        }

        ReclaimHandle handle;
        while ((handle = (ReclaimHandle) RECLAIM_QUEUE.poll()) != null) {
            Allocation buf = handle.release();
            if (buf == null) {
                continue;
            }

            if (buf.allocationSite != null) {
                LOGGER.warn("Reclaimed {} bytes at address {} that were leaked from allocation site:\n{}",
                        buf.length, buf.address,
                        Arrays.stream(buf.allocationSite)
                                .map(StackTraceElement::toString)
                                .collect(Collectors.joining("\n")));
            } else {
                LOGGER.warn("Reclaimed {} bytes at address {} that were leaked from an unknown location (logging is disabled)",
                        buf.length, buf.address);
            }
        }
    }

    public static long getTotalAllocated() {
        return ALLOCATED.get();
    }

    /** Number of allocations still registered for leak recovery, including live scratch buffers. */
    static int getTrackedBufferCount() {
        return ACTIVE_BUFFERS.size();
    }

    private static StackTraceElement[] getStackTrace() {
        return ENABLE_MEMORY_TRACING ? Thread.currentThread().getStackTrace() : null;
    }

    private static final int MAX_ALLOCATION_ATTEMPTS = 3;

    private static Allocation allocate(int bytes) {
        long address = 0;
        int attempts = 0;

        while (++attempts <= MAX_ALLOCATION_ATTEMPTS) {
            address = MemoryUtilities.nmemAlloc(bytes);
            if (address != MemoryUtilities.NULL) {
                break;
            }
            LOGGER.error("EMERGENCY: Tried to allocate {} bytes but the allocator reports failure", bytes);
            LOGGER.error("EMERGENCY: ... Attempting to force a garbage collection cycle (attempt {}/{})", attempts, MAX_ALLOCATION_ATTEMPTS);

            // If memory allocation fails, force a garbage collection
            reclaim(true);
        }

        if (address == MemoryUtilities.NULL) {
            throw new OutOfMemoryError("Couldn't allocate %s bytes after %s attempts".formatted(bytes, attempts));
        }

        Allocation allocation;
        try {
            allocation = new Allocation(address, bytes, getStackTrace());
        } catch (RuntimeException | Error failure) {
            MemoryUtilities.nmemFree(address);
            throw failure;
        }
        ALLOCATED.addAndGet(bytes);

        return allocation;
    }

    private static void deallocate(Allocation allocation) {
        MemoryUtilities.nmemFree(allocation.address);
        ALLOCATED.addAndGet(-allocation.length);
    }

    private static final class ReclaimHandle extends PhantomReference<NativeBuffer> {
        // The registry retains this handle but never its owner. The handle monitor serializes
        // replacement and release of its native allocation, including queue-driven reclamation.
        private Allocation allocation;
        private volatile int length;

        private ReclaimHandle(NativeBuffer owner, int capacity) {
            super(owner, RECLAIM_QUEUE);

            synchronized (this) {
                this.allocation = allocate(capacity);
                this.length = capacity;
                try {
                    ACTIVE_BUFFERS.add(this);
                } catch (RuntimeException | Error failure) {
                    this.release();
                    throw failure;
                }
            }
            ReachabilityFence.accept(owner);
        }

        private Allocation requireAllocation() {
            if (this.allocation == null) {
                throw new IllegalStateException("Buffer has been deleted");
            }
            return this.allocation;
        }

        private synchronized ByteBuffer getDirectBuffer() {
            Allocation current = this.requireAllocation();
            return MemoryUtilities.memByteBuffer(current.address, current.length);
        }

        private synchronized void ensureCapacity(int capacity) {
            Allocation previous = this.requireAllocation();
            if (capacity <= previous.length) {
                return;
            }

            Allocation replacement = allocate(capacity);
            try {
                MemoryUtilities.memCopy(previous.address, replacement.address, previous.length);
            } catch (RuntimeException | Error failure) {
                deallocate(replacement);
                throw failure;
            }

            this.allocation = replacement;
            this.length = capacity;
            deallocate(previous);
        }

        private synchronized Allocation release() {
            Allocation current = this.allocation;
            if (current == null) {
                return null;
            }

            // Once claimed, even a handle already queued by the GC cannot release this block again.
            this.allocation = null;
            ACTIVE_BUFFERS.remove(this);
            this.clear();
            deallocate(current);
            return current;
        }
    }

    private static final class Allocation {
        private final long address;
        private final int length;
        private final StackTraceElement[] allocationSite;

        private Allocation(long address, int length, StackTraceElement[] allocationSite) {
            this.address = address;
            this.length = length;
            this.allocationSite = allocationSite;
        }
    }
}

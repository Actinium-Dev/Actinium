package dhj.embeddedt.embeddium.impl.gl.arena;

import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import dhj.embeddedt.embeddium.impl.gl.arena.staging.StagingBuffer;
import dhj.embeddedt.embeddium.impl.gl.buffer.GlBuffer;
import dhj.embeddedt.embeddium.impl.gl.buffer.GlBufferUsage;
import dhj.embeddedt.embeddium.impl.gl.buffer.GlMutableBuffer;
import dhj.embeddedt.embeddium.impl.gl.device.CommandList;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;

import java.nio.ByteBuffer;
import java.util.LinkedList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public class GlBufferArena {
    static final boolean CHECK_ASSERTIONS = false;

    private static final GlBufferUsage BUFFER_USAGE = GlBufferUsage.STATIC_DRAW;

    private static final int LARGE_ARENA_THRESHOLD_BYTES = 4 * 1024 * 1024;

    private static final int LARGE_GROWTH_FACTOR = 2;

    private final StagingBuffer stagingBuffer;
    private final @Nullable TerrainRetirement retirement;
    private final @Nullable Runnable buffersMoved;
    private GlMutableBuffer arenaBuffer;

    private GlBufferSegment head;

    private int capacity;
    private int used;

    private final int stride;
    private final int minimumCapacity;
    private final int maximumCapacity;

    public GlBufferArena(CommandList commands, int stride, int minimumCapacityBytes, StagingBuffer stagingBuffer) {
        this(commands, stride, minimumCapacityBytes, Long.MAX_VALUE, stagingBuffer);
    }

    public GlBufferArena(CommandList commands, int stride, int minimumCapacityBytes, long maximumCapacityBytes,
                         StagingBuffer stagingBuffer) {
        this(commands, stride, minimumCapacityBytes, maximumCapacityBytes, stagingBuffer, null, null);
    }

    public GlBufferArena(CommandList commands, int stride, int minimumCapacityBytes, long maximumCapacityBytes,
                         StagingBuffer stagingBuffer, @Nullable TerrainRetirement retirement, @Nullable Runnable buffersMoved) {
        if (stride <= 0 || maximumCapacityBytes < stride) {
            throw new IllegalArgumentException("Arena capacity must fit at least one element of positive stride");
        }

        this.stride = stride;
        this.maximumCapacity = (int) Math.min(maximumCapacityBytes / stride, Integer.MAX_VALUE);
        this.minimumCapacity = Math.min(this.elementsFor(minimumCapacityBytes), this.maximumCapacity);

        this.capacity = 0;
        this.head = null;

        this.stagingBuffer = stagingBuffer;
        this.retirement = retirement;
        this.buffersMoved = buffersMoved;
        this.arenaBuffer = commands.createMutableBuffer();
        if (retirement == null) {
            commands.allocateStorage(this.arenaBuffer, 0L, BUFFER_USAGE);
        } else {
            try {
                commands.allocateStorage(this.arenaBuffer, 0L, BUFFER_USAGE);
                checkGlError("Terrain buffer creation failed");
            } catch (RuntimeException | Error failure) {
                retirement.retire(this.arenaBuffer);
                throw failure;
            }
        }
    }

    private void resize(CommandList commandList, int newCapacity) {
        if (this.used > newCapacity) {
            throw new UnsupportedOperationException("New capacity must be larger than used size");
        }

        this.checkAssertions();

        int tail = newCapacity - this.used;

        ObjectArrayList<GlBufferSegment> usedSegments = this.getUsedSegments();
        boolean deferRelocation = this.retirement != null;
        ObjectArrayList<PendingBufferCopyCommand> pendingCopies = this.buildTransferList(usedSegments, tail, deferRelocation);
        GlBufferSegment freeHead = tail == 0 ? null : new GlBufferSegment(this, 0, tail);

        this.transferSegments(commandList, pendingCopies, newCapacity);

        if (deferRelocation) {
            int size = usedSegments.size();
            Object[] segments = usedSegments.elements();
            int writeOffset = tail;
            for (int i = 0; i < size; i++) {
                GlBufferSegment segment = (GlBufferSegment) segments[i];
                relocateSegment(segments, size, i, segment, writeOffset);
                writeOffset += segment.getLength();
            }
        }

        if (freeHead == null) {
            this.head = usedSegments.isEmpty() ? null : usedSegments.get(0);

            if (this.head != null) {
                this.head.setPrev(null);
            }
        } else {
            this.head = freeHead;
            this.head.setFree(true);

            if (usedSegments.isEmpty()) {
                this.head.setNext(null);
            } else {
                this.head.setNext(usedSegments.get(0));
                this.head.getNext()
                        .setPrev(this.head);
            }
        }

        if (this.buffersMoved != null) {
            this.buffersMoved.run();
        }

        this.checkAssertions();
    }

    private ObjectArrayList<PendingBufferCopyCommand> buildTransferList(ObjectArrayList<GlBufferSegment> usedSegments,
                                                                       int base, boolean deferRelocation) {
        ObjectArrayList<PendingBufferCopyCommand> pendingCopies = new ObjectArrayList<>();
        PendingBufferCopyCommand currentCopyCommand = null;

        int writeOffset = base;

        final var size = usedSegments.size();
        final Object[] array = usedSegments.elements();
        for (int i = 0; i < size; i++) {
            GlBufferSegment s = (GlBufferSegment) array[i];

            if (currentCopyCommand == null || currentCopyCommand.readOffset + currentCopyCommand.length != s.getOffset()) {
                if (currentCopyCommand != null) {
                    pendingCopies.add(currentCopyCommand);
                }

                currentCopyCommand = new PendingBufferCopyCommand(s.getOffset(), writeOffset, s.getLength());
            } else {
                currentCopyCommand.length += s.getLength();
            }

            if (!deferRelocation) {
                relocateSegment(array, size, i, s, writeOffset);
            }

            writeOffset += s.getLength();
        }

        if (currentCopyCommand != null) {
            pendingCopies.add(currentCopyCommand);
        }

        return pendingCopies;
    }

    private static void relocateSegment(Object[] segments, int size, int index, GlBufferSegment segment, int offset) {
        segment.setOffset(offset);
        segment.setNext(index + 1 < size ? (GlBufferSegment) segments[index + 1] : null);
        segment.setPrev(index > 0 ? (GlBufferSegment) segments[index - 1] : null);
    }

    private void transferSegments(CommandList commandList, ObjectArrayList<PendingBufferCopyCommand> list, int capacity) {
        GlMutableBuffer srcBufferObj = this.arenaBuffer;
        GlMutableBuffer dstBufferObj = commandList.createMutableBuffer();

        if (this.retirement == null) {
            this.copySegments(commandList, srcBufferObj, dstBufferObj, list, capacity);
            commandList.deleteBuffer(srcBufferObj);
        } else {
            boolean transferred = false;
            try {
                this.copySegments(commandList, srcBufferObj, dstBufferObj, list, capacity);
                checkGlError("Terrain buffer migration failed");
                this.retirement.retire(srcBufferObj);
                transferred = true;
            } finally {
                if (!transferred) {
                    this.retirement.retire(dstBufferObj);
                }
            }
        }

        this.arenaBuffer = dstBufferObj;
        this.capacity = capacity;
    }

    private void copySegments(CommandList commandList, GlBuffer srcBufferObj, GlMutableBuffer dstBufferObj,
                              ObjectArrayList<PendingBufferCopyCommand> list, int capacity) {
        commandList.allocateStorage(dstBufferObj, (long)capacity * this.stride, BUFFER_USAGE);

        final var cmdCount = list.size();
        final Object[] cmdArray = list.elements();
        for (int i = 0; i < cmdCount; i++) {
            PendingBufferCopyCommand cmd = (PendingBufferCopyCommand) cmdArray[i];
            commandList.copyBufferSubData(srcBufferObj, dstBufferObj,
                    (long)cmd.readOffset * this.stride,
                    (long)cmd.writeOffset * this.stride,
                    (long)cmd.length * this.stride);
        }
    }

    private static void checkGlError(String operation) {
        int error = GLSMQueries.glGetError();
        if (error != GL11.GL_NO_ERROR) {
            throw new IllegalStateException(operation + " with GL error 0x" + Integer.toHexString(error));
        }
    }

    private ObjectArrayList<GlBufferSegment> getUsedSegments() {
        ObjectArrayList<GlBufferSegment> used = new ObjectArrayList<>();
        GlBufferSegment seg = this.head;

        while (seg != null) {
            GlBufferSegment next = seg.getNext();

            if (!seg.isFree()) {
                used.add(seg);
            }

            seg = next;
        }

        return used;
    }

    @Deprecated
    public int getDeviceUsedMemory() {
        return this.used * this.stride;
    }

    @Deprecated
    public int getDeviceAllocatedMemory() {
        return this.capacity * this.stride;
    }

    public long getDeviceUsedMemoryL() {
        return (long)this.used * this.stride;
    }

    public long getDeviceAllocatedMemoryL() {
        return (long)this.capacity * this.stride;
    }

    private GlBufferSegment alloc(int size) {
        GlBufferSegment a = this.findFree(size);

        if (a == null) {
            return null;
        }

        GlBufferSegment result;

        if (a.getLength() == size) {
            a.setFree(false);

            result = a;
        } else {
            GlBufferSegment b = new GlBufferSegment(this, a.getEnd() - size, size);
            b.setNext(a.getNext());
            b.setPrev(a);

            if (b.getNext() != null) {
                b.getNext()
                        .setPrev(b);
            }

            a.setLength(a.getLength() - size);
            a.setNext(b);

            result = b;
        }

        this.used += result.getLength();
        this.checkAssertions();

        return result;
    }

    private GlBufferSegment findFree(int size) {
        GlBufferSegment entry = this.head;
        GlBufferSegment best = null;

        while (entry != null) {
            if (entry.isFree()) {
                if (entry.getLength() == size) {
                    return entry;
                } else if (entry.getLength() >= size) {
                    if (best == null || best.getLength() > entry.getLength()) {
                        best = entry;
                    }
                }
            }

            entry = entry.getNext();
        }

        return best;
    }

    public void free(GlBufferSegment entry) {
        if (entry.isFree()) {
            throw new IllegalStateException("Already freed");
        }

        entry.setFree(true);

        this.used -= entry.getLength();

        GlBufferSegment next = entry.getNext();

        if (next != null && next.isFree()) {
            entry.mergeInto(next);
        }

        GlBufferSegment prev = entry.getPrev();

        if (prev != null && prev.isFree()) {
            prev.mergeInto(entry);
        }

        this.checkAssertions();
    }

    public void delete(CommandList commands) {
        if (this.retirement == null) {
            commands.deleteBuffer(this.arenaBuffer);
        } else {
            this.retirement.retire(this.arenaBuffer);
        }
        this.capacity = -1;
    }

    public boolean isDeleted() {
        return this.capacity < 0;
    }

    public boolean isEmpty() {
        return this.used <= 0;
    }

    public GlBuffer getBufferObject() {
        return this.arenaBuffer;
    }

    public boolean upload(CommandList commandList, Stream<PendingUpload> stream) {
        List<PendingUpload> queue = stream.collect(Collectors.toCollection(LinkedList::new));
        boolean changed = this.uploadAvailable(commandList, queue);
        if (!queue.isEmpty()) {
            throw new IllegalStateException("Uploads exceed the arena's capacity");
        }
        return changed;
    }

    /** Uploads the meshes this page can fit and leaves the rest in the queue for the next page. */
    public boolean uploadAvailable(CommandList commandList, List<PendingUpload> queue) {
        GlBuffer buffer = this.arenaBuffer;
        this.tryUploads(commandList, queue);

        int available = this.maximumCapacity - this.used;
        int requested = 0;
        for (var upload : queue) {
            int elements = this.elementsFor(upload.getLength());
            if (elements <= available - requested) {
                requested += elements;
            }
        }

        if (requested > 0) {
            this.ensureCapacity(commandList, requested);
            this.tryUploads(commandList, queue);
        }

        return this.arenaBuffer != buffer;
    }

    private void tryUploads(CommandList commandList, List<PendingUpload> queue) {
        if (this.retirement == null) {
            queue.removeIf(upload -> this.tryUpload(commandList, upload));
            this.stagingBuffer.flush(commandList);
            return;
        }

        try {
            queue.removeIf(upload -> this.tryUpload(commandList, upload));
            this.stagingBuffer.flush(commandList);
        } catch (RuntimeException | Error failure) {
            try {
                this.stagingBuffer.abortPendingCopies(commandList);
            } catch (RuntimeException | Error abortFailure) {
                failure.addSuppressed(abortFailure);
            }
            throw failure;
        }
    }

    private boolean tryUpload(CommandList commandList, PendingUpload upload) {
        ByteBuffer data = upload.getDataBuffer()
                .getDirectBuffer();

        int elementCount = this.elementsFor(data.remaining());
        if (elementCount == 0 && this.retirement != null) {
            throw new IllegalArgumentException("A terrain buffer upload requires at least one byte");
        }

        GlBufferSegment dst = this.alloc(elementCount);

        if (dst == null) {
            return false;
        }

        // A managed transfer must retain its reservation for rollback even if enqueueCopy throws.
        if (this.retirement != null) upload.setResult(dst);
        this.stagingBuffer.enqueueCopy(commandList, data, this.arenaBuffer, (long)dst.getOffset() * this.stride);
        if (this.retirement == null) upload.setResult(dst);

        return true;
    }

    private int elementsFor(int byteLength) {
        return (int)(((long)byteLength + this.stride - 1) / this.stride);
    }

    public void ensureCapacity(CommandList commandList, int elementCount) {
        long required = (long)this.used + elementCount;

        if (required > this.maximumCapacity) {
            throw new IllegalArgumentException("Arena capacity exceeds " + this.maximumCapacity + " elements");
        }

        if (required * 2 <= this.capacity) {
            this.resize(commandList, this.capacity);
            return;
        }

        this.resize(commandList, this.growthTargetFor(required));
    }

    private int growthTargetFor(long required) {
        long base = Math.max(required, this.capacity);
        long baseBytes = base * this.stride;

        long increment = baseBytes < LARGE_ARENA_THRESHOLD_BYTES ? base : base / LARGE_GROWTH_FACTOR;

        long target = Math.max(base + increment, this.minimumCapacity);

        return (int)Math.min(target, this.maximumCapacity);
    }

    private void checkAssertions() {
        if (CHECK_ASSERTIONS) {
            this.checkAssertions0();
        }
    }

    private void checkAssertions0() {
        GlBufferSegment seg = this.head;
        int used = 0;

        while (seg != null) {
            if (seg.getOffset() < 0) {
                throw new IllegalStateException("segment.start < 0: out of bounds");
            } else if (seg.getEnd() > this.capacity) {
                throw new IllegalStateException("segment.end > arena.capacity: out of bounds");
            }

            if (!seg.isFree()) {
                used += seg.getLength();
            }

            GlBufferSegment next = seg.getNext();

            if (next != null) {
                if (next.getOffset() < seg.getEnd()) {
                    throw new IllegalStateException("segment.next.start < segment.end: overlapping segments (corrupted)");
                } else if (next.getOffset() > seg.getEnd()) {
                    throw new IllegalStateException("segment.next.start > segment.end: not truly connected (sparsity error)");
                }

                if (next.isFree() && next.getNext() != null) {
                    if (next.getNext().isFree()) {
                        throw new IllegalStateException("segment.free && segment.next.free: not merged consecutive segments");
                    }
                }
            }

            GlBufferSegment prev = seg.getPrev();

            if (prev != null) {
                if (prev.getEnd() > seg.getOffset()) {
                    throw new IllegalStateException("segment.prev.end > segment.start: overlapping segments (corrupted)");
                } else if (prev.getEnd() < seg.getOffset()) {
                    throw new IllegalStateException("segment.prev.end < segment.start: not truly connected (sparsity error)");
                }

                if (prev.isFree() && prev.getPrev() != null) {
                    if (prev.getPrev().isFree()) {
                        throw new IllegalStateException("segment.free && segment.prev.free: not merged consecutive segments");
                    }
                }
            }

            seg = next;
        }

        if (this.used < 0) {
            throw new IllegalStateException("arena.used < 0: failure to track");
        } else if (this.used > this.capacity) {
            throw new IllegalStateException("arena.used > arena.capacity: failure to track");
        }

        if (this.used != used) {
            throw new IllegalStateException("arena.used is invalid");
        }
    }

}

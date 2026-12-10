package dhj.embeddedt.embeddium.impl.gl.arena;

import dhj.embeddedt.embeddium.impl.gl.arena.staging.StagingBuffer;
import dhj.embeddedt.embeddium.impl.gl.buffer.GlBuffer;
import dhj.embeddedt.embeddium.impl.gl.buffer.GlBufferUsage;
import dhj.embeddedt.embeddium.impl.gl.buffer.GlMutableBuffer;
import dhj.embeddedt.embeddium.impl.gl.device.CommandList;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;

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
        if (stride <= 0 || maximumCapacityBytes < stride) {
            throw new IllegalArgumentException("Arena capacity must fit at least one element of positive stride");
        }

        this.stride = stride;
        this.maximumCapacity = (int) Math.min(maximumCapacityBytes / stride, Integer.MAX_VALUE);
        this.minimumCapacity = Math.min(this.elementsFor(minimumCapacityBytes), this.maximumCapacity);

        this.capacity = 0;
        this.head = null;

        this.arenaBuffer = commands.createMutableBuffer();
        commands.allocateStorage(this.arenaBuffer, 0L, BUFFER_USAGE);

        this.stagingBuffer = stagingBuffer;
    }

    private void resize(CommandList commandList, int newCapacity) {
        if (this.used > newCapacity) {
            throw new UnsupportedOperationException("New capacity must be larger than used size");
        }

        this.checkAssertions();

        int tail = newCapacity - this.used;

        ObjectArrayList<GlBufferSegment> usedSegments = this.getUsedSegments();
        ObjectArrayList<PendingBufferCopyCommand> pendingCopies = this.buildTransferList(usedSegments, tail);

        this.transferSegments(commandList, pendingCopies, newCapacity);

        if (tail == 0) {
            this.head = usedSegments.isEmpty() ? null : usedSegments.get(0);

            if (this.head != null) {
                this.head.setPrev(null);
            }
        } else {
            this.head = new GlBufferSegment(this, 0, tail);
            this.head.setFree(true);

            if (usedSegments.isEmpty()) {
                this.head.setNext(null);
            } else {
                this.head.setNext(usedSegments.get(0));
                this.head.getNext()
                        .setPrev(this.head);
            }
        }

        this.checkAssertions();
    }

    private ObjectArrayList<PendingBufferCopyCommand> buildTransferList(ObjectArrayList<GlBufferSegment> usedSegments, int base) {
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

            s.setOffset(writeOffset);

            if (i + 1 < size) {
                s.setNext((GlBufferSegment) array[i + 1]);
            } else {
                s.setNext(null);
            }

            if (i - 1 < 0) {
                s.setPrev(null);
            } else {
                s.setPrev((GlBufferSegment) array[i - 1]);
            }

            writeOffset += s.getLength();
        }

        if (currentCopyCommand != null) {
            pendingCopies.add(currentCopyCommand);
        }

        return pendingCopies;
    }

    private void transferSegments(CommandList commandList, ObjectArrayList<PendingBufferCopyCommand> list, int capacity) {
        GlMutableBuffer srcBufferObj = this.arenaBuffer;
        GlMutableBuffer dstBufferObj = commandList.createMutableBuffer();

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

        commandList.deleteBuffer(srcBufferObj);

        this.arenaBuffer = dstBufferObj;
        this.capacity = capacity;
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
        commands.deleteBuffer(this.arenaBuffer);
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
        queue.removeIf(upload -> this.tryUpload(commandList, upload));
        this.stagingBuffer.flush(commandList);
    }

    private boolean tryUpload(CommandList commandList, PendingUpload upload) {
        ByteBuffer data = upload.getDataBuffer()
                .getDirectBuffer();

        int elementCount = this.elementsFor(data.remaining());

        GlBufferSegment dst = this.alloc(elementCount);

        if (dst == null) {
            return false;
        }

        this.stagingBuffer.enqueueCopy(commandList, data, this.arenaBuffer, (long)dst.getOffset() * this.stride);

        upload.setResult(dst);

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

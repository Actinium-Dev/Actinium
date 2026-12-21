package com.gtnewhorizons.angelica.glsm.streaming;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import org.joml.Matrix4fc;

import java.nio.ByteBuffer;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress0;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAlloc;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memCalloc;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memCopy;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memGetInt;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memPutInt;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memRealloc;

/** Collects source ranges and tiled transform commands without expanding output vertices on the CPU. */
public final class SoftwareVertexBatch {
    /** The borrowed packed format stores eight 32-bit words per source vertex. */
    public static final int SOURCE_STRIDE = 32;
    /** The existing software batch output stores float light coordinates in nine words. */
    public static final int OUTPUT_STRIDE = 36;
    /** One command includes an affine pose, optional UV transform and per-instance attributes. */
    public static final int COMMAND_STRIDE = SoftwareVertexCommandLayout.STRIDE;
    /** One workgroup processes this many consecutive vertices from one command. */
    public static final int TILE_VERTICES = 64;
    /** A tile references its command and its first vertex within that command. */
    public static final int TILE_STRIDE = 8;

    private static final class Source {
        final int handle;
        final int offset;
        final int vertices;

        Source(int handle, int offset, int vertices) {
            this.handle = handle;
            this.offset = offset;
            this.vertices = vertices;
        }
    }

    private final int maxBytes;
    private final Reference2ObjectOpenHashMap<Object, Source> sources = new Reference2ObjectOpenHashMap<>();
    private final Int2ObjectOpenHashMap<Source> byHandle = new Int2ObjectOpenHashMap<>();
    private final IntArrayList freeOffsets = new IntArrayList();
    private final IntArrayList freeLengths = new IntArrayList();
    private final IntArrayList pendingOffsets = new IntArrayList();
    private final IntArrayList pendingLengths = new IntArrayList();
    private final IntArrayList dirtyOffsets = new IntArrayList();
    private final IntArrayList dirtyLengths = new IntArrayList();
    private ByteBuffer staticData;
    private ByteBuffer dynamicData;
    private ByteBuffer commands;
    private ByteBuffer tiles;
    private int staticBytes;
    private int dynamicBytes;
    private int expectedVertices;
    private int expectedCommands;
    private int writtenVertices;
    private int commandCount;
    private int tileCount;
    private int nextHandle = 1;
    private long sourceRevision;
    private long sourceAllocationGeneration;

    public SoftwareVertexBatch(int maxBytes) {
        this.maxBytes = maxBytes;
        staticData = memCalloc(Integer.BYTES);
        dynamicData = memCalloc(Integer.BYTES);
        commands = memCalloc(Integer.BYTES);
        tiles = memCalloc(Integer.BYTES);
    }

    public int maxVertices() { return maxBytes / OUTPUT_STRIDE; }

    public int register(Object key, int[] packed, int vertices) {
        final Source previous = sources.get(key);
        if (previous != null) return previous.handle;
        checkSourceRange(packed, 0, vertices);
        final int bytes = Math.multiplyExact(vertices, SOURCE_STRIDE);
        int offset = -1;
        for (int i = 0; i < freeOffsets.size(); i++) {
            if (freeLengths.getInt(i) < bytes) continue;
            offset = freeOffsets.getInt(i);
            if (freeLengths.getInt(i) == bytes) {
                freeOffsets.removeInt(i);
                freeLengths.removeInt(i);
            } else {
                freeOffsets.set(i, offset + bytes);
                freeLengths.set(i, freeLengths.getInt(i) - bytes);
            }
            break;
        }
        if (offset < 0) {
            if (bytes > maxBytes - staticBytes) return 0;
            offset = staticBytes;
            staticBytes += bytes;
        }
        staticData = grow(staticData, staticBytes);
        copy(packed, 0, vertices, memAddress0(staticData) + offset);
        recordDirtyRange(offset, bytes);
        final Source source = new Source(nextHandle++, offset, vertices);
        sources.put(key, source);
        byHandle.put(source.handle, source);
        sourceRevision++;
        return source.handle;
    }

    public void invalidate(Object key) {
        final Source source = sources.remove(key);
        if (source == null) return;
        byHandle.remove(source.handle);
        pendingOffsets.add(source.offset);
        pendingLengths.add(source.vertices * SOURCE_STRIDE);
    }

    public void begin(int vertices, int count) {
        if (vertices <= 0 || vertices > maxVertices() || count <= 0 || count > vertices
            || (long) count * COMMAND_STRIDE > maxBytes) {
            throw new IllegalArgumentException("Software transform batch exceeds its storage capacity");
        }
        expectedVertices = vertices;
        expectedCommands = count;
        writtenVertices = 0;
        commandCount = 0;
        tileCount = 0;
        dynamicBytes = 0;
        commands = grow(commands, count * COMMAND_STRIDE);
    }

    public int addStatic(int handle, Matrix4fc pose, int color, int light, Matrix4fc textureMatrix, boolean instance) {
        final Source source = byHandle.get(handle);
        if (source == null) throw new IllegalArgumentException("Software transform source was invalidated");
        return add(source.offset, source.vertices, true, pose, color, light, textureMatrix, instance);
    }

    public int addDynamic(int[] packed, int firstVertex, int vertices, Matrix4fc pose, int color, int light,
                          Matrix4fc textureMatrix, boolean instance) {
        checkSourceRange(packed, firstVertex, vertices);
        final int offset = dynamicBytes;
        dynamicBytes = Math.addExact(dynamicBytes, Math.multiplyExact(vertices, SOURCE_STRIDE));
        if (dynamicBytes > maxBytes) throw new IllegalArgumentException("Software transform dynamic source is too large");
        dynamicData = grow(dynamicData, dynamicBytes);
        copy(packed, firstVertex, vertices, memAddress0(dynamicData) + offset);
        return add(offset, vertices, false, pose, color, light, textureMatrix, instance);
    }

    /** Appends final command records; dynamic source offsets address the original packed array in words. */
    public int addEncoded(ByteBuffer records, int count, int[] packed, int firstVertex, int vertices) {
        return addEncoded(records, count, null, packed, firstVertex, vertices);
    }

    /** Resolves retained source indices while copying the final command records into this batch. */
    public int addEncoded(ByteBuffer records, int count, int[] sourceHandles, int[] packed, int firstVertex, int vertices) {
        if (count <= 0 || count > expectedCommands - commandCount || records.remaining() != (long) count * COMMAND_STRIDE) {
            throw new IllegalArgumentException("Encoded software commands do not match the declared command range");
        }
        final int dynamicOffset = dynamicBytes;
        if (vertices != 0) {
            checkSourceRange(packed, firstVertex, vertices);
            dynamicBytes = Math.addExact(dynamicBytes, Math.multiplyExact(vertices, SOURCE_STRIDE));
            if (dynamicBytes > maxBytes) throw new IllegalArgumentException("Software transform dynamic source is too large");
            dynamicData = grow(dynamicData, dynamicBytes);
            copy(packed, firstVertex, vertices, memAddress0(dynamicData) + dynamicOffset);
        }
        final int firstOutput = writtenVertices;
        final long destination = memAddress0(commands) + (long) commandCount * COMMAND_STRIDE;
        memCopy(memAddress(records), destination, (long) count * COMMAND_STRIDE);
        for (int index = 0; index < count; index++) {
            final long pointer = destination + (long) index * COMMAND_STRIDE;
            int source = memGetInt(pointer);
            final int sourceVertices = memGetInt(pointer + 8);
            if (sourceVertices <= 0 || sourceVertices > expectedVertices - writtenVertices) {
                throw new IllegalArgumentException("Encoded software vertices exceed begin counts");
            }
            final int flags = memGetInt(pointer + 12);
            boolean stored = (flags & SoftwareVertexCommandLayout.STATIC) != 0;
            if (stored && sourceHandles != null) {
                source = sourceHandles[source];
                if (source < 0) {
                    source = ~source;
                    stored = false;
                    memPutInt(pointer + 12, flags & ~SoftwareVertexCommandLayout.STATIC);
                }
            }
            if (stored) {
                final Source registered = byHandle.get(source);
                if (registered == null || registered.vertices != sourceVertices) {
                    throw new IllegalArgumentException("Encoded software source handle does not match its vertex range");
                }
                memPutInt(pointer, registered.offset / Integer.BYTES);
            } else {
                final int relativeWord = source - Math.multiplyExact(firstVertex, SOURCE_STRIDE / Integer.BYTES);
                if (relativeWord < 0 || (long) relativeWord + (long) sourceVertices * 8 > (long) vertices * 8) {
                    throw new IllegalArgumentException("Encoded software source exceeds its borrowed vertex range");
                }
                memPutInt(pointer, dynamicOffset / Integer.BYTES + relativeWord);
            }
            memPutInt(pointer + 4, writtenVertices);
            appendTiles(commandCount, sourceVertices);
            writtenVertices += sourceVertices;
            commandCount++;
        }
        return firstOutput;
    }

    private int add(int sourceOffset, int vertices, boolean stored, Matrix4fc pose, int color, int light,
                    Matrix4fc texture, boolean instance) {
        if (commandCount >= expectedCommands || vertices > expectedVertices - writtenVertices) {
            throw new IllegalStateException("Software transform submissions exceed begin counts");
        }
        final int first = writtenVertices;
        final long pointer = memAddress0(commands) + (long) commandCount * COMMAND_STRIDE;
        SoftwareVertexCommandLayout.write(pointer, sourceOffset / Integer.BYTES, first, vertices, stored,
            pose, color, light, texture, instance);
        appendTiles(commandCount, vertices);
        commandCount++;
        writtenVertices += vertices;
        return first;
    }

    private void appendTiles(int command, int vertices) {
        final int count = (vertices + TILE_VERTICES - 1) / TILE_VERTICES;
        final int required = Math.multiplyExact(tileCount + count, TILE_STRIDE);
        if (required > maxBytes) throw new IllegalArgumentException("Software transform tile table is too large");
        tiles = grow(tiles, required);
        long tile = memAddress0(tiles) + (long) tileCount * TILE_STRIDE;
        for (int vertex = 0; vertex < vertices; vertex += TILE_VERTICES, tile += TILE_STRIDE) {
            memPutInt(tile, command);
            memPutInt(tile + 4, vertex);
        }
        tileCount += count;
    }

    public void finish() {
        if (writtenVertices != expectedVertices || commandCount != expectedCommands) {
            throw new IllegalStateException("Software transform submissions do not match begin counts");
        }
    }

    /** Reclaims retired source ranges after all reads from this frame have been encoded. */
    public void endFrame() {
        if (!pendingOffsets.isEmpty()) sourceAllocationGeneration++;
        for (int i = 0; i < pendingOffsets.size(); i++) release(pendingOffsets.getInt(i), pendingLengths.getInt(i));
        pendingOffsets.clear();
        pendingLengths.clear();
    }

    public ByteBuffer staticData() { return bytes(staticData, staticBytes); }
    public ByteBuffer dynamicData() { return bytes(dynamicData, dynamicBytes); }
    public ByteBuffer commands() { return bytes(commands, commandCount * COMMAND_STRIDE); }
    public ByteBuffer tiles() { return bytes(tiles, tileCount * TILE_STRIDE); }
    public int vertexCount() { return writtenVertices; }
    public int tileCount() { return tileCount; }
    public long sourceRevision() { return sourceRevision; }
    /** Reports newly reusable source capacity without invalidating surviving registrations. */
    public long sourceAllocationGeneration() { return sourceAllocationGeneration; }
    /** Returns the backing offsets array for source changes not yet uploaded. */
    public int[] sourceDirtyOffsets() { return dirtyOffsets.elements(); }
    /** Returns the backing byte lengths array paired with sourceDirtyOffsets. */
    public int[] sourceDirtyLengths() { return dirtyLengths.elements(); }
    /** Counts valid entries in the dirty offsets and byte lengths arrays. */
    public int sourceDirtyCount() { return dirtyOffsets.size(); }

    /** Completes an upload without changing source handles or the retained storage budget. */
    public void sourcesUploaded() {
        dirtyOffsets.clear();
        dirtyLengths.clear();
    }

    public long allocatedBytes() {
        return capacity(staticData) + capacity(dynamicData) + capacity(commands) + capacity(tiles);
    }

    public void destroy() {
        memFree(staticData);
        memFree(dynamicData);
        memFree(commands);
        memFree(tiles);
        staticData = dynamicData = commands = tiles = null;
        sources.clear();
        byHandle.clear();
        freeOffsets.clear();
        freeLengths.clear();
        pendingOffsets.clear();
        pendingLengths.clear();
        dirtyOffsets.clear();
        dirtyLengths.clear();
    }

    private void recordDirtyRange(int offset, int bytes) {
        final int last = dirtyOffsets.size() - 1;
        if (last >= 0 && dirtyOffsets.getInt(last) + dirtyLengths.getInt(last) == offset) {
            dirtyLengths.set(last, dirtyLengths.getInt(last) + bytes);
        } else {
            dirtyOffsets.add(offset);
            dirtyLengths.add(bytes);
        }
    }

    private void release(int offset, int bytes) {
        int first = 0;
        int last = freeOffsets.size();
        while (first < last) {
            final int middle = (first + last) >>> 1;
            if (freeOffsets.getInt(middle) < offset) first = middle + 1;
            else last = middle;
        }
        if (first > 0 && freeOffsets.getInt(first - 1) + freeLengths.getInt(first - 1) == offset) {
            first--;
            offset = freeOffsets.removeInt(first);
            bytes += freeLengths.removeInt(first);
        }
        if (first < freeOffsets.size() && offset + bytes == freeOffsets.getInt(first)) {
            freeOffsets.removeInt(first);
            bytes += freeLengths.removeInt(first);
        }
        freeOffsets.add(first, offset);
        freeLengths.add(first, bytes);
    }

    private ByteBuffer grow(ByteBuffer buffer, int bytes) {
        final int required = Math.max(Integer.BYTES, bytes);
        if (buffer != null && buffer.capacity() >= required) return buffer;
        final int capacity = Math.min(maxBytes, Math.max(required, buffer == null ? 4096 : buffer.capacity() * 2));
        return buffer == null ? memAlloc(capacity) : memRealloc(buffer, capacity);
    }

    private static ByteBuffer bytes(ByteBuffer buffer, int length) {
        buffer.position(0).limit(Math.max(Integer.BYTES, length));
        return buffer;
    }

    private static long capacity(ByteBuffer buffer) { return buffer == null ? 0 : buffer.capacity(); }

    private static void copy(int[] packed, int firstVertex, int vertices, long pointer) {
        final int first = firstVertex * 8;
        final int end = first + vertices * 8;
        for (int i = first; i < end; i++, pointer += Integer.BYTES) memPutInt(pointer, packed[i]);
    }

    private static void checkSourceRange(int[] source, int firstVertex, int vertices) {
        if (firstVertex < 0 || vertices <= 0 || ((long) firstVertex + vertices) * 8 > source.length) {
            throw new IllegalArgumentException("Invalid software transform source range");
        }
    }
}

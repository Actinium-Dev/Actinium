package dhj.embeddedt.embeddium.impl.render.chunk.vertex.builder;

import dhj.embeddedt.embeddium.impl.common.util.NativeBuffer;
import dhj.embeddedt.embeddium.impl.common.util.ScratchRetentionWindow;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.Material;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexEncoder;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.QuadColorCorrection;
import dhj.embeddedt.embeddium.impl.render.chunk.sorting.SortState;
import dhj.embeddedt.embeddium.impl.render.chunk.sorting.TranslucentQuadRecorder;
import org.jetbrains.annotations.Nullable;
import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import java.nio.ByteBuffer;
import java.util.Objects;

public class ChunkMeshBufferBuilder {
    private final ChunkVertexEncoder encoder;
    private final int bytesPerPrimitive;
    private final int verticesPerPrimitive;

    private final int initialCapacity;
    private final TranslucentQuadRecorder analyzer;
    private final ScratchRetentionWindow scratchRetention = new ScratchRetentionWindow();

    // Off-heap scratch storage retained across build tasks; only destroy() hands the block back
    // to the OS, while start() just resets the write position so the next task reuses the capacity.
    @Nullable
    private NativeBuffer buffer;
    // Cached view over the native block, refreshed whenever the block is allocated or enlarged.
    // Its position stays at zero so absolute address computation remains valid.
    @Nullable
    private ByteBuffer directBuffer;
    private int primitiveCount;
    private int sectionIndex;

    public ChunkMeshBufferBuilder(ChunkVertexEncoder encoder, int bytesPerPrimitive, int verticesPerPrimitive,
                                  int initialCapacity, boolean collectSortState) {
        this.encoder = encoder;
        this.bytesPerPrimitive = bytesPerPrimitive;
        this.verticesPerPrimitive = verticesPerPrimitive;

        this.buffer = null;
        this.directBuffer = null;

        this.initialCapacity = initialCapacity;

        this.analyzer = collectSortState ? new TranslucentQuadRecorder() : null;
    }

    public void push(ChunkVertexEncoder.Vertex[] vertices, Material material) {
        if (vertices.length != this.verticesPerPrimitive) {
            throw new IllegalArgumentException("Expected " + this.verticesPerPrimitive + " vertices, got " + vertices.length);
        }

        if (this.encoder.supportsBilinearCorrection()) {
            postprocessVertices(vertices);
        }

        int vertexStart = this.primitiveCount * this.bytesPerPrimitive;

        if (this.directBuffer == null || vertexStart + this.bytesPerPrimitive > this.directBuffer.capacity()) {
            this.grow(this.bytesPerPrimitive);
        }

        long ptr = MemoryUtilities.memAddress(this.directBuffer, vertexStart);

        if (this.analyzer != null) {
            for (ChunkVertexEncoder.Vertex vertex : vertices) {
                this.analyzer.capture(vertex);
            }
        }

        this.encoder.writePrimitive(ptr, material, vertices, this.sectionIndex);
        this.primitiveCount++;
    }

    static void postprocessVertices(ChunkVertexEncoder.Vertex[] vertices) {
        int factor = QuadColorCorrection.encode(vertices, 8);
        for (var vertex : vertices) {
            vertex.rdhFactor = factor;
        }
    }

    private void grow(int bytesNeeded) {
        int currentCapacity = this.directBuffer != null ? this.directBuffer.capacity() : 0;
        int newCapacity = Math.max(currentCapacity * 2, currentCapacity + bytesNeeded);
        newCapacity = Math.max(newCapacity, this.initialCapacity);

        if (this.buffer == null) {
            this.buffer = new NativeBuffer(newCapacity);
        } else {
            this.buffer.ensureCapacity(newCapacity);
        }

        this.directBuffer = this.buffer.getDirectBuffer();
    }

    public void start(int sectionIndex) {
        this.primitiveCount = 0;
        this.sectionIndex = sectionIndex;
        if(this.analyzer != null) {
            this.analyzer.clear();
        }
    }

    @Nullable
    public SortState getSortState() {
        return this.analyzer != null ? this.analyzer.getSortState() : null;
    }

    public void resetSortState() {
        if (this.analyzer != null) {
            this.analyzer.clear();
        }
    }

    /** Reclaims oversized native and translucent-sort scratch after sustained low-use build work. */
    public void finishTask(final boolean used) {
        if (this.analyzer != null) {
            this.analyzer.finishTask(used);
        }
        if (!ScratchRetentionWindow.isEnabled() || this.buffer == null) {
            return;
        }

        final long capacity = this.buffer.getLength();
        final long usedBytes = used ? (long) this.primitiveCount * this.bytesPerPrimitive : 0;
        if (this.scratchRetention.endTask(usedBytes, capacity, this.initialCapacity)) {
            this.buffer.free();
            this.buffer = null;
            this.directBuffer = null;
            this.primitiveCount = 0;
        }
    }

    /**
     * Frees the retained off-heap block. This is only invoked when the owning build context is
     * discarded (executor shutdown); per-task cleanup keeps the block allocated so the next build
     * reuses its capacity.
     */
    public void destroy() {
        if (this.buffer != null) {
            this.buffer.free();
            this.buffer = null;
            this.directBuffer = null;
        }

        this.resetSortState();
    }

    public boolean isEmpty() {
        return this.primitiveCount == 0;
    }

    public ByteBuffer slice() {
        return this.writtenBytes().slice();
    }

    /** Copies directly from the worker's scratch view without publishing or retaining it in the mesh. */
    public void copyTo(ByteBuffer destination) {
        var source = this.writtenBytes();
        try {
            destination.put(source);
        } finally {
            source.rewind();
        }
    }

    private ByteBuffer writtenBytes() {
        if (this.isEmpty()) {
            throw new IllegalStateException("No vertex data in buffer");
        }

        var direct = Objects.requireNonNull(this.directBuffer, "Buffer has not been allocated");
        return direct.limit(this.bytesPerPrimitive * this.primitiveCount);
    }

    public int count() {
        return this.primitiveCount * this.verticesPerPrimitive;
    }
}

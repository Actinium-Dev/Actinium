package com.gtnewhorizons.angelica.glsm.streaming;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebug.FenceSource;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL43;

import java.nio.ByteBuffer;

import static com.mitchej123.lwjgl.LWJGLServiceProvider.LWJGL;

/** Uses streaming input buffers and fenced GPU-written output on OpenGL 4.3 devices. */
public final class GlSoftwareVertexTransformsImpl extends AbstractSoftwareVertexTransforms {
    private static final int INPUT_RING_BYTES = 1024 * 1024;
    private final InputUpload dynamic;
    private final InputUpload commands;
    private final InputUpload tiles;
    private final int alignment;
    private final GlStreamingRing output;
    private final IntArrayList retiredOutputs = new IntArrayList();
    private int staticCapacity;
    private int fallbackOutput;
    private int fallbackCapacity;
    private int fallbackPosition;
    private long retiredOutputBytes;
    private boolean orphanFallback = true;

    /** Checks the compute resources used by this implementation before allocating them. */
    public static boolean isSupported(RenderBackend backend) {
        return !backend.isSDLGPU() && !RenderSystem.isGLES() && LWJGL.isOpenGLVersionSupported(4, 3)
            && backend.getInteger(GL43.GL_MAX_COMPUTE_SHADER_STORAGE_BLOCKS) >= STORAGE_BINDINGS
            && backend.getInteger(GL43.GL_MAX_SHADER_STORAGE_BUFFER_BINDINGS) >= STORAGE_BINDINGS
            && backend.getInteger(GL43.GL_MAX_COMPUTE_WORK_GROUP_INVOCATIONS) >= SoftwareVertexBatch.TILE_VERTICES
            && backend.getIntegerIndexed(GL43.GL_MAX_COMPUTE_WORK_GROUP_SIZE, 0) >= SoftwareVertexBatch.TILE_VERTICES;
    }

    /** Keeps small and poorly occupied batches on the ordinary vertex writer. */
    @Override
    public boolean prefersCompute(int vertices, int commands, int dynamicVertices, int tiles) {
        return vertices <= maxVertices() && commands <= maxCommands()
            && isWorkloadPreferred(vertices, commands, dynamicVertices, tiles);
    }

    /** Applies the OpenGL workload policy without querying or allocating driver resources. */
    public static boolean isWorkloadPreferred(int vertices, int commands, int dynamicVertices, int tiles) {
        if (vertices < 8192 || commands <= 0 || dynamicVertices < 0 || dynamicVertices > vertices || tiles < commands) return false;
        if (dynamicVertices == 0) return 3L * vertices >= (long) tiles * SoftwareVertexBatch.TILE_VERTICES;
        return commands <= 16 && 4L * vertices >= 3L * tiles * SoftwareVertexBatch.TILE_VERTICES;
    }

    public GlSoftwareVertexTransformsImpl(RenderBackend backend) {
        this(backend, Math.min(InstanceUploadBuffer.DEFAULT_CAPACITY,
            backend.getInteger(GL43.GL_MAX_SHADER_STORAGE_BLOCK_SIZE)));
    }

    /** Applies one explicit budget to immutable source storage and the GPU output ring. */
    public GlSoftwareVertexTransformsImpl(RenderBackend backend, int storageBytes) {
        super(backend, checkedBudget(backend, storageBytes),
            backend.getIntegerIndexed(GL43.GL_MAX_COMPUTE_WORK_GROUP_COUNT, 0));
        alignment = backend.getInteger(GL43.GL_SHADER_STORAGE_BUFFER_OFFSET_ALIGNMENT);
        buffers[0] = backend.genBuffers();
        output = GlStreamingRing.createGpuOnly(GL43.GL_SHADER_STORAGE_BUFFER, maxBytes, FenceSource.ENTITY_INSTANCES);
        buffers[4] = output.bufferId();
        final int previousArray = backend.getInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        dynamic = new InputUpload();
        commands = new InputUpload();
        tiles = new InputUpload();
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, previousArray);
    }

    private static int checkedBudget(RenderBackend backend, int storageBytes) {
        if (storageBytes < SoftwareVertexBatch.COMMAND_STRIDE
            || storageBytes > backend.getInteger(GL43.GL_MAX_SHADER_STORAGE_BLOCK_SIZE)) {
            throw new IllegalArgumentException("Software vertex storage budget is outside the device limits");
        }
        return storageBytes;
    }

    @Override
    protected void uploadStatic(ByteBuffer data, int[] dirtyOffsets, int[] dirtyLengths, int dirtyCount) {
        GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, buffers[0]);
        if (data.remaining() > staticCapacity) {
            staticCapacity = grownCapacity(staticCapacity, data.remaining());
            backend.bufferData(GL43.GL_SHADER_STORAGE_BUFFER, staticCapacity, GL15.GL_STATIC_DRAW);
            backend.bufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0, data);
        } else {
            for (int range = 0; range < dirtyCount; range++) {
                final int offset = dirtyOffsets[range];
                data.limit(offset + dirtyLengths[range]).position(offset);
                backend.bufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, offset, data);
            }
        }
    }

    @Override
    protected void uploadInputs(ByteBuffer dynamicData, ByteBuffer commandData, ByteBuffer tileData, int outputBytes) {
        offsets[1] = dynamic.upload(dynamicData);
        offsets[2] = commands.upload(commandData);
        offsets[3] = tiles.upload(tileData);
        buffers[1] = dynamic.bufferId();
        buffers[2] = commands.bufferId();
        buffers[3] = tiles.bufferId();
        final long offset = output.reserveUnfenced(outputBytes, Integer.BYTES);
        if (offset >= 0) {
            buffers[4] = output.bufferId();
            offsets[4] = offset;
            return;
        }
        if (fallbackOutput == 0 || outputBytes > fallbackCapacity - fallbackPosition) {
            if (fallbackOutput != 0) {
                retiredOutputs.add(fallbackOutput);
                retiredOutputBytes += fallbackCapacity;
            }
            fallbackOutput = backend.genBuffers();
            fallbackCapacity = maxBytes;
            fallbackPosition = 0;
            orphanFallback = true;
        }
        GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, fallbackOutput);
        if (orphanFallback) {
            backend.bufferData(GL43.GL_SHADER_STORAGE_BUFFER, fallbackCapacity, GL15.GL_DYNAMIC_COPY);
            orphanFallback = false;
        }
        buffers[4] = fallbackOutput;
        offsets[4] = fallbackPosition;
        fallbackPosition += outputBytes;
    }

    @Override
    protected void outputPrepared() {
        // The shared dispatch barrier makes this buffer available to vertex fetch and buffer copies.
    }

    @Override
    protected long gpuAllocatedBytes() {
        return (long) staticCapacity + output.capacity() + fallbackCapacity + retiredOutputBytes
            + dynamic.allocatedBytes() + commands.allocatedBytes() + tiles.allocatedBytes();
    }

    @Override
    protected void endStorageFrame() {
        dynamic.endFrame();
        commands.endFrame();
        tiles.endFrame();
        output.endFrame();
        releaseRetiredOutputs();
        fallbackPosition = 0;
        orphanFallback = true;
        advanceOutputEpoch();
    }

    @Override
    protected void destroyStorage() {
        dynamic.destroy();
        commands.destroy();
        tiles.destroy();
        output.destroy();
        releaseRetiredOutputs();
        GLSMBuffers.glDeleteBuffers(buffers[0]);
        if (fallbackOutput != 0) GLSMBuffers.glDeleteBuffers(fallbackOutput);
    }

    private void releaseRetiredOutputs() {
        final int[] ids = retiredOutputs.elements();
        for (int index = 0; index < retiredOutputs.size(); index++) GLSMBuffers.glDeleteBuffers(ids[index]);
        retiredOutputs.clear();
        retiredOutputBytes = 0;
    }

    private final class InputUpload {
        private final PersistentStreamingBuffer ring = PersistentStreamingBuffer.createOrNull(INPUT_RING_BYTES, FenceSource.ENTITY_INSTANCES);
        private int orphan;
        private int capacity;
        private boolean usingRing;

        long upload(ByteBuffer bytes) {
            if (ring != null) {
                final int offset = ring.upload(bytes, 1, alignment);
                if (offset >= 0) {
                    usingRing = true;
                    return offset;
                }
            }
            usingRing = false;
            if (orphan == 0) orphan = backend.genBuffers();
            capacity = grownCapacity(capacity, bytes.remaining());
            GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, orphan);
            backend.bufferData(GL43.GL_SHADER_STORAGE_BUFFER, capacity, GL15.GL_STREAM_DRAW);
            backend.bufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0, bytes);
            return 0;
        }

        int bufferId() { return usingRing ? ring.getBufferId() : orphan; }
        long allocatedBytes() { return (ring == null ? 0 : ring.getCapacity()) + (long) capacity; }
        void endFrame() { if (ring != null) ring.endFrame(); }

        void destroy() {
            if (ring != null) ring.destroy();
            if (orphan != 0) GLSMBuffers.glDeleteBuffers(orphan);
        }
    }
}

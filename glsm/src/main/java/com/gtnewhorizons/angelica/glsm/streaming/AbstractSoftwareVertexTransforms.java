package com.gtnewhorizons.angelica.glsm.streaming;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import org.joml.Matrix4fc;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

import java.nio.ByteBuffer;

/** Shares packed input and kernel dispatch while each backend owns its upload and output resources. */
public abstract class AbstractSoftwareVertexTransforms implements SoftwareVertexTransforms {
    protected static final int STORAGE_BINDINGS = 5;
    protected final RenderBackend backend;
    protected final int maxBytes;
    protected final int[] buffers = new int[STORAGE_BINDINGS];
    protected final long[] offsets = new long[STORAGE_BINDINGS];
    private final int[] savedBuffers = new int[STORAGE_BINDINGS];
    private final long[] savedOffsets = new long[STORAGE_BINDINGS];
    private final long[] savedSizes = new long[STORAGE_BINDINGS];
    private final SoftwareVertexBatch batch;
    private final int program;
    private final int sourceBaseLocation;
    private final int commandBaseLocation;
    private final int tileBaseLocation;
    private final int outputBaseLocation;
    private final int firstTileLocation;
    private final int maxDispatchTiles;
    private int outputEpoch;
    private boolean collecting;
    private long staticRevision = -1;
    private long transformedVertices;
    private long preparedBatches;

    protected AbstractSoftwareVertexTransforms(RenderBackend backend, int maxBytes, int maxDispatchTiles) {
        this.backend = backend;
        this.maxBytes = maxBytes;
        this.maxDispatchTiles = maxDispatchTiles;
        batch = new SoftwareVertexBatch(maxBytes);
        try {
            program = SoftwareVertexTransformProgram.compile(backend);
        } catch (RuntimeException | Error failure) {
            batch.destroy();
            throw failure;
        }
        sourceBaseLocation = backend.getUniformLocation(program, "dynamicSourceBase");
        commandBaseLocation = backend.getUniformLocation(program, "commandBase");
        tileBaseLocation = backend.getUniformLocation(program, "tileBase");
        outputBaseLocation = backend.getUniformLocation(program, "outputBase");
        firstTileLocation = backend.getUniformLocation(program, "firstTile");
    }

    @Override
    public final int maxVertices() { return batch.maxVertices(); }

    @Override
    public final int maxCommands() { return maxBytes / SoftwareVertexBatch.COMMAND_STRIDE; }

    @Override
    public final int register(Object key, int[] packed, int vertexCount) {
        return batch.register(key, packed, vertexCount);
    }

    @Override
    public final long sourceAllocationGeneration() { return batch.sourceAllocationGeneration(); }

    @Override
    public final void invalidate(Object key) { batch.invalidate(key); }

    @Override
    public final void begin(int vertices, int commands) {
        if (collecting) throw new IllegalStateException("Previous software vertex batch was not prepared");
        batch.begin(vertices, commands);
        collecting = true;
    }

    @Override
    public final int addStatic(int handle, Matrix4fc pose, int color, int light, Matrix4fc textureMatrix, boolean instance) {
        requireCollecting();
        return batch.addStatic(handle, pose, color, light, textureMatrix, instance);
    }

    @Override
    public final int addDynamic(int[] packed, int firstVertex, int vertices, Matrix4fc pose, int color, int light,
                                Matrix4fc textureMatrix, boolean instance) {
        requireCollecting();
        return batch.addDynamic(packed, firstVertex, vertices, pose, color, light, textureMatrix, instance);
    }

    @Override
    public final int addEncoded(ByteBuffer records, int commandCount, int[] dynamicPacked, int firstVertex, int dynamicVertexCount) {
        requireCollecting();
        return batch.addEncoded(records, commandCount, dynamicPacked, firstVertex, dynamicVertexCount);
    }

    @Override
    public final int addEncoded(ByteBuffer records, int commandCount, int[] sourceHandles, int[] dynamicPacked,
                                int firstVertex, int dynamicVertexCount) {
        requireCollecting();
        return batch.addEncoded(records, commandCount, sourceHandles, dynamicPacked, firstVertex, dynamicVertexCount);
    }

    @Override
    public final void prepare() {
        requireCollecting();
        batch.finish();
        final boolean bypass = GLStateManager.shouldBypassCache();
        final GLContextState state = GLStateManager.ctx();
        final int savedGeneric = bypass ? backend.getInteger(GL43.GL_SHADER_STORAGE_BUFFER_BINDING)
            : state.boundStorageBuffer;
        final int savedProgram = bypass ? backend.getInteger(GL20.GL_CURRENT_PROGRAM)
            : ShaderManager.getInstance().getBoundProgramId();
        saveBindings(state, bypass);
        try {
            if (staticRevision != batch.sourceRevision()) {
                uploadStatic(batch.staticData(), batch.sourceDirtyOffsets(), batch.sourceDirtyLengths(), batch.sourceDirtyCount());
                batch.sourcesUploaded();
                staticRevision = batch.sourceRevision();
            }
            uploadInputs(batch.dynamicData(), batch.commands(), batch.tiles(), batch.vertexCount() * SoftwareVertexBatch.OUTPUT_STRIDE);
            for (int binding = 0; binding < STORAGE_BINDINGS; binding++) {
                GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, binding, buffers[binding]);
            }
            backend.useProgram(program);
            backend.uniform1ui(sourceBaseLocation, (int) (offsets[1] / Integer.BYTES));
            backend.uniform1ui(commandBaseLocation, (int) (offsets[2] / Integer.BYTES));
            backend.uniform1ui(tileBaseLocation, (int) (offsets[3] / SoftwareVertexBatch.TILE_STRIDE));
            backend.uniform1ui(outputBaseLocation, (int) (offsets[4] / Integer.BYTES));
            backend.beginComputeDispatchBatch();
            try {
                for (int first = 0; first < batch.tileCount();) {
                    final int count = Math.min(batch.tileCount() - first, maxDispatchTiles);
                    backend.uniform1ui(firstTileLocation, first);
                    backend.dispatchCompute(count, 1, 1);
                    first += count;
                }
            } finally {
                backend.endComputeDispatchBatch();
            }
            backend.memoryBarrier(GL42.GL_VERTEX_ATTRIB_ARRAY_BARRIER_BIT | GL42.GL_BUFFER_UPDATE_BARRIER_BIT);
            outputPrepared();
            transformedVertices += batch.vertexCount();
            preparedBatches++;
        } finally {
            restoreBindings();
            GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, savedGeneric);
            backend.useProgram(savedProgram);
            collecting = false;
        }
    }

    @Override
    public final int bufferId() { return buffers[4]; }

    @Override
    public final long outputOffset() { return offsets[4]; }

    @Override
    public final int epoch() { return outputEpoch; }

    @Override
    public final long allocatedBytes() { return batch.allocatedBytes() + gpuAllocatedBytes(); }

    @Override
    public final long transformedVertices() { return transformedVertices; }

    @Override
    public final long preparedBatches() { return preparedBatches; }

    @Override
    public final void endFrame() {
        collecting = false;
        batch.endFrame();
        endStorageFrame();
    }

    @Override
    public final void destroy() {
        batch.destroy();
        destroyStorage();
        backend.deleteProgram(program);
    }

    /** Uploads changed source ranges; a larger allocation must preserve every existing source. */
    protected abstract void uploadStatic(ByteBuffer data, int[] dirtyOffsets, int[] dirtyLengths, int dirtyCount);

    /** Publishes the three transient inputs and reserves output; records buffer names and byte offsets. */
    protected abstract void uploadInputs(ByteBuffer dynamic, ByteBuffer commands, ByteBuffer tiles, int outputBytes);

    /** Marks compute-written output visible to the backend's resource tracking. */
    protected abstract void outputPrepared();

    /** Reports backend storage excluding the CPU collector. */
    protected abstract long gpuAllocatedBytes();

    /** Ends backend transient allocation lifetime. */
    protected abstract void endStorageFrame();

    /** Releases backend-owned resources. */
    protected abstract void destroyStorage();

    /** Invalidates replay metadata after output storage changes or cycles. */
    protected final void advanceOutputEpoch() { outputEpoch = (outputEpoch + 1) & Integer.MAX_VALUE; }

    protected final int grownCapacity(int previous, int required) {
        if (previous >= required) return previous;
        return Math.min(maxBytes, Math.max(required, previous == 0 ? 4096 : previous * 2));
    }

    private void requireCollecting() {
        if (!collecting) throw new IllegalStateException("No software vertex batch is open");
    }

    private void saveBindings(GLContextState state, boolean bypass) {
        for (int slot = 0; slot < STORAGE_BINDINGS; slot++) {
            final int buffer = GLSMBuffers.getIndexedBufferBinding(GL43.GL_SHADER_STORAGE_BUFFER, slot);
            savedBuffers[slot] = buffer;
            savedOffsets[slot] = bypass && buffer != 0
                ? backend.getInteger64Indexed(GL43.GL_SHADER_STORAGE_BUFFER_START, slot) : state.storageBufferOffsets[slot];
            savedSizes[slot] = bypass && buffer != 0
                ? backend.getInteger64Indexed(GL43.GL_SHADER_STORAGE_BUFFER_SIZE, slot) : state.storageBufferSizes[slot];
        }
    }

    private void restoreBindings() {
        for (int slot = 0; slot < STORAGE_BINDINGS; slot++) {
            if (savedBuffers[slot] != 0 && savedSizes[slot] != 0) {
                GLSMBuffers.glBindBufferRange(GL43.GL_SHADER_STORAGE_BUFFER, slot, savedBuffers[slot], savedOffsets[slot], savedSizes[slot]);
            } else {
                GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, slot, savedBuffers[slot]);
            }
        }
    }
}

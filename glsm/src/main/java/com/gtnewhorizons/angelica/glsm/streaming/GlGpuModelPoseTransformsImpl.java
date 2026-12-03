package com.gtnewhorizons.angelica.glsm.streaming;

import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

import java.nio.ByteBuffer;

/** Computes each model node once per source version, then writes the submitted affine rows. */
public final class GlGpuModelPoseTransformsImpl implements GpuModelPoseTransforms {
    private static final int STORAGE_BINDINGS = 5;
    private final RenderBackend backend;
    private final int[] buffers = new int[4];
    private final int[] capacities = new int[4];
    private final int[] savedBuffers = new int[STORAGE_BINDINGS];
    private final long[] savedOffsets = new long[STORAGE_BINDINGS];
    private final long[] savedSizes = new long[STORAGE_BINDINGS];
    private final int poseProgram;
    private final int scatterProgram;
    private final int poseFirst;
    private final int poseCount;
    private final int scatterOffset;
    private final int scatterCount;
    private final int maxStorageBytes;
    private final int maxDispatch;
    private final ModelPoseDispatches dispatches;
    private ModelPoseSource cachedSource;
    private long cachedVersion;
    private long cachedGeneration;
    private int cachedRoots;
    private int cachedNodes;
    private long evaluatedNodes;
    private long uploadedBytes;
    private long copiedBytes;

    /** Checks only the additional compute-stage resources needed by local poses. */
    public static boolean isSupported(RenderBackend backend) {
        return backend.getInteger(GL43.GL_MAX_COMPUTE_SHADER_STORAGE_BLOCKS) >= 4
            && backend.getInteger(GL43.GL_MAX_COMPUTE_WORK_GROUP_INVOCATIONS) >= GpuModelPoseShaders.LOCAL_SIZE
            && backend.getIntegerIndexed(GL43.GL_MAX_COMPUTE_WORK_GROUP_SIZE, 0) >= GpuModelPoseShaders.LOCAL_SIZE;
    }

    /** Allocates programs when a shared-cube submission first requests deferred poses. */
    public GlGpuModelPoseTransformsImpl(RenderBackend backend) {
        this.backend = backend;
        maxStorageBytes = backend.getInteger(GL43.GL_MAX_SHADER_STORAGE_BLOCK_SIZE);
        dispatches = new ModelPoseDispatches(maxStorageBytes / GpuModelPoseLayout.MATRIX_STRIDE);
        maxDispatch = (int) Math.min(Integer.MAX_VALUE,
            (long) backend.getIntegerIndexed(GL43.GL_MAX_COMPUTE_WORK_GROUP_COUNT, 0) * GpuModelPoseShaders.LOCAL_SIZE);
        poseProgram = compileProgram(GpuModelPoseShaders.poseSource(false));
        int scatter = 0;
        try {
            scatter = compileProgram(GpuModelPoseShaders.scatterSource(false));
        } catch (RuntimeException | Error failure) {
            for (int buffer : buffers) if (buffer != 0) GLSMBuffers.glDeleteBuffers(buffer);
            if (scatter != 0) backend.deleteProgram(scatter);
            backend.deleteProgram(poseProgram);
            throw failure;
        }
        scatterProgram = scatter;
        poseFirst = backend.getUniformLocation(poseProgram, "actinium_First");
        poseCount = backend.getUniformLocation(poseProgram, "actinium_Count");
        scatterOffset = backend.getUniformLocation(scatterProgram, "actinium_PartWordOffset");
        scatterCount = backend.getUniformLocation(scatterProgram, "actinium_Count");
    }

    @Override
    public void apply(ModelPoseSource source, int targetPartBuffer, long targetPartOffset, int partCount) {
        if (partCount <= 0 || targetPartOffset < 0 || targetPartOffset % Integer.BYTES != 0) {
            throw new IllegalArgumentException("Pose scatter requires a nonempty aligned part range");
        }
        final long last = Math.addExact(targetPartOffset, Math.multiplyExact((long) partCount, GpuCubeLayout.PART_STRIDE));
        if (last > maxStorageBytes) throw new IllegalArgumentException("Pose part range exceeds the storage block limit");
        final boolean bypass = GLStateManager.shouldBypassCache();
        final int savedGeneric = bypass ? backend.getInteger(GL43.GL_SHADER_STORAGE_BUFFER_BINDING)
            : GLStateManager.ctx().boundStorageBuffer;
        final int savedProgram = bypass ? backend.getInteger(GL20.GL_CURRENT_PROGRAM)
            : ShaderManager.getInstance().getBoundProgramId();
        final boolean changed = cachedSource != source || cachedVersion != source.version()
            || cachedGeneration != source.generation();
        final int firstBinding = changed ? 0 : 3;
        saveStorageBindings(bypass, firstBinding);
        try {
            if (changed) evaluate(source, cachedSource == source && cachedGeneration == source.generation());
            else GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 3, buffers[3]);
            GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 4, targetPartBuffer);
            backend.useProgram(scatterProgram);
            for (int first = 0; first < partCount;) {
                final int count = Math.min(partCount - first, maxDispatch);
                backend.uniform1ui(scatterOffset, Math.toIntExact(targetPartOffset / Integer.BYTES
                    + (long) first * (GpuCubeLayout.PART_STRIDE / Integer.BYTES)));
                backend.uniform1ui(scatterCount, count);
                backend.dispatchCompute((count + GpuModelPoseShaders.LOCAL_SIZE - 1) / GpuModelPoseShaders.LOCAL_SIZE, 1, 1);
                first += count;
            }
            backend.memoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT | GL42.GL_VERTEX_ATTRIB_ARRAY_BARRIER_BIT);
            if (changed) remember(source);
        } catch (RuntimeException | Error failure) {
            cachedSource = null;
            throw failure;
        } finally {
            restoreStorageBindings(firstBinding);
            GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, savedGeneric);
            backend.useProgram(savedProgram);
        }
    }

    private void evaluate(ModelPoseSource source, boolean append) {
        if (source.rootCount() <= 0 || source.nodeCount() <= 0 || source.depthCount() <= 0) {
            throw new IllegalArgumentException("Deferred poses require a nonempty model forest");
        }
        upload(0, source.roots(), Math.multiplyExact(source.rootCount(), GpuModelPoseLayout.ROOT_STRIDE),
            append ? cachedRoots * GpuModelPoseLayout.ROOT_STRIDE : 0);
        final ByteBuffer nodes = source.nodes();
        dispatches.prepare(source, append ? cachedNodes : 0);
        upload(1, nodes, Math.multiplyExact(source.nodeCount(), GpuModelPoseLayout.NODE_STRIDE),
            append ? cachedNodes * GpuModelPoseLayout.NODE_STRIDE : 0);
        if (dispatches.nodeCount() > 0) {
            upload(2, dispatches.order(), Math.multiplyExact(dispatches.nodeCount(), Integer.BYTES), 0);
        }
        final int matrixBytes = Math.multiplyExact(source.nodeCount(), GpuModelPoseLayout.MATRIX_STRIDE);
        if (matrixBytes > maxStorageBytes) throw new IllegalArgumentException("Model matrices exceed the storage block limit");
        final boolean allocatedMatrices = ensureStorage(3, matrixBytes,
            append ? cachedNodes * GpuModelPoseLayout.MATRIX_STRIDE : 0, GL15.GL_DYNAMIC_COPY);
        if (!append && !allocatedMatrices) {
            GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, buffers[3]);
            backend.bufferData(GL43.GL_SHADER_STORAGE_BUFFER, capacities[3], GL15.GL_DYNAMIC_COPY);
        }
        for (int binding = 0; binding < buffers.length; binding++) {
            GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, binding, buffers[binding]);
        }
        backend.useProgram(poseProgram);
        for (int depth = 0; depth < dispatches.depthCount(); depth++) {
            final int depthSize = dispatches.size(depth);
            final int depthFirst = dispatches.first(depth);
            for (int first = 0; first < depthSize;) {
                final int count = Math.min(depthSize - first, maxDispatch);
                backend.uniform1ui(poseFirst, depthFirst + first);
                backend.uniform1ui(poseCount, count);
                backend.dispatchCompute((count + GpuModelPoseShaders.LOCAL_SIZE - 1) / GpuModelPoseShaders.LOCAL_SIZE, 1, 1);
                evaluatedNodes += count;
                first += count;
            }
            if (depthSize > 0) backend.memoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT);
        }
    }

    private void upload(int index, ByteBuffer data, int bytes, int firstByte) {
        if (bytes > maxStorageBytes || data.remaining() != bytes || firstByte > bytes) {
            throw new IllegalArgumentException("Model pose input does not match its declared record count or storage limit");
        }
        final boolean allocated = ensureStorage(index, bytes, firstByte, GL15.GL_STREAM_DRAW);
        if (firstByte == bytes) return;
        GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, buffers[index]);
        if (firstByte == 0 && !allocated) {
            backend.bufferData(GL43.GL_SHADER_STORAGE_BUFFER, capacities[index], GL15.GL_STREAM_DRAW);
        }
        final int position = data.position();
        try {
            data.position(position + firstByte);
            backend.bufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, firstByte, data);
        } finally {
            data.position(position);
        }
        uploadedBytes += bytes - firstByte;
    }

    private boolean ensureStorage(int index, int bytes, int preserve, int usage) {
        if (bytes <= capacities[index]) return false;
        final int previous = buffers[index];
        final int next = backend.genBuffers();
        final int capacity = Math.min(maxStorageBytes,
            Math.max(bytes, capacities[index] == 0 ? 4096 : Math.multiplyExact(capacities[index], 2)));
        GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, next);
        backend.bufferData(GL43.GL_SHADER_STORAGE_BUFFER, capacity, usage);
        if (preserve > 0) {
            final boolean bypass = GLStateManager.shouldBypassCache();
            final int read = bypass ? backend.getInteger(GL31.GL_COPY_READ_BUFFER) : GLSMBuffers.getBoundCopyReadBuffer();
            final int write = bypass ? backend.getInteger(GL31.GL_COPY_WRITE_BUFFER) : GLSMBuffers.getBoundCopyWriteBuffer();
            try {
                backend.memoryBarrier(GL42.GL_BUFFER_UPDATE_BARRIER_BIT);
                GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, previous);
                GLSMBuffers.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, next);
                backend.copyBufferSubData(GL31.GL_COPY_READ_BUFFER, GL31.GL_COPY_WRITE_BUFFER, 0, 0, preserve);
                copiedBytes += preserve;
            } finally {
                GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, read);
                GLSMBuffers.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, write);
            }
        }
        buffers[index] = next;
        capacities[index] = capacity;
        GLSMBuffers.glDeleteBuffers(previous);
        return true;
    }

    private void remember(ModelPoseSource source) {
        cachedRoots = source.rootCount();
        cachedNodes = source.nodeCount();
        cachedSource = source;
        cachedVersion = source.version();
        cachedGeneration = source.generation();
    }

    /** Reports actual node evaluations, including successful dispatches before a later submission failure. */
    public long evaluatedNodes() { return evaluatedNodes; }

    /** Reports CPU input bytes transferred to GPU storage. */
    public long uploadedBytes() { return uploadedBytes; }

    /** Reports existing input and matrix bytes retained through GPU copies at allocation growth. */
    public long copiedBytes() { return copiedBytes; }

    private void saveStorageBindings(boolean bypass, int firstBinding) {
        final GLContextState state = GLStateManager.ctx();
        for (int binding = firstBinding; binding < STORAGE_BINDINGS; binding++) {
            final int buffer = GLSMBuffers.getIndexedBufferBinding(GL43.GL_SHADER_STORAGE_BUFFER, binding);
            savedBuffers[binding] = buffer;
            savedOffsets[binding] = bypass && buffer != 0
                ? backend.getInteger64Indexed(GL43.GL_SHADER_STORAGE_BUFFER_START, binding) : state.storageBufferOffsets[binding];
            savedSizes[binding] = bypass && buffer != 0
                ? backend.getInteger64Indexed(GL43.GL_SHADER_STORAGE_BUFFER_SIZE, binding) : state.storageBufferSizes[binding];
        }
    }

    private void restoreStorageBindings(int firstBinding) {
        for (int binding = firstBinding; binding < STORAGE_BINDINGS; binding++) {
            if (savedBuffers[binding] != 0 && savedSizes[binding] != 0) {
                GLSMBuffers.glBindBufferRange(GL43.GL_SHADER_STORAGE_BUFFER, binding,
                    savedBuffers[binding], savedOffsets[binding], savedSizes[binding]);
            } else {
                GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, binding, savedBuffers[binding]);
            }
        }
    }

    private int compileProgram(String source) {
        final int shader = backend.createShader(GL43.GL_COMPUTE_SHADER);
        final int program = backend.createProgram();
        try {
            backend.shaderSource(shader, source);
            backend.compileShader(shader);
            if (backend.getShaderi(shader, GL20.GL_COMPILE_STATUS) == GL11.GL_FALSE) {
                throw programFailure("Model pose shader compilation failed", backend.getShaderInfoLog(shader));
            }
            backend.attachShader(program, shader);
            backend.linkProgram(program);
            if (backend.getProgrami(program, GL20.GL_LINK_STATUS) == GL11.GL_FALSE) {
                throw programFailure("Model pose program link failed", backend.getProgramInfoLog(program));
            }
            return program;
        } catch (RuntimeException | Error failure) {
            backend.deleteProgram(program);
            throw failure;
        } finally {
            backend.deleteShader(shader);
        }
    }

    private static IllegalStateException programFailure(String message, String details) {
        GLStateManager.LOGGER.error("{}: {}", message, details);
        return new IllegalStateException(message + ": " + details);
    }

    @Override
    public long allocatedBytes() {
        long bytes = dispatches.allocatedBytes();
        for (int capacity : capacities) bytes += capacity;
        return bytes;
    }

    @Override
    public void destroy() {
        dispatches.destroy();
        for (int buffer : buffers) GLSMBuffers.glDeleteBuffers(buffer);
        backend.deleteProgram(poseProgram);
        backend.deleteProgram(scatterProgram);
        cachedSource = null;
    }
}

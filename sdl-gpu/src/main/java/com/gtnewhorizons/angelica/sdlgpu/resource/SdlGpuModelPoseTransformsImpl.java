package com.gtnewhorizons.angelica.sdlgpu.resource;

import com.gtnewhorizons.angelica.glsm.backend.BufferParams;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import com.gtnewhorizons.angelica.glsm.streaming.GpuModelPoseLayout;
import com.gtnewhorizons.angelica.glsm.streaming.GpuCubeLayout;
import com.gtnewhorizons.angelica.glsm.streaming.GpuModelPoseShaders;
import com.gtnewhorizons.angelica.glsm.streaming.GpuModelPoseTransforms;
import com.gtnewhorizons.angelica.glsm.streaming.ModelPoseSource;
import com.gtnewhorizons.angelica.glsm.streaming.ModelPoseDispatches;
import com.gtnewhorizons.angelica.sdlgpu.compute.ComputeBinder;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL43;

import java.nio.ByteBuffer;
import java.util.function.IntConsumer;
import java.util.function.Supplier;

import static org.lwjgl.sdl.SDLGPU.SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_READ;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_WRITE;

/** Evaluates each hierarchy depth in an SDL pass and preserves uploaded part material records. */
public final class SdlGpuModelPoseTransformsImpl implements GpuModelPoseTransforms {
    private static final int STORAGE_BINDINGS = 5;
    private static final int DISPATCH_VERTICES = 65535 * GpuModelPoseShaders.LOCAL_SIZE;
    private final RenderBackend backend;
    private final ComputeBinder compute;
    private final ResourceManager resources;
    private final Supplier<ContextState> context;
    private final IntConsumer contentsWritten;
    private final IntConsumer deleteBuffer;
    private final int[] buffers = new int[4];
    private final int[] capacities = new int[4];
    private final int[] savedBuffers = new int[STORAGE_BINDINGS];
    private final long[] savedOffsets = new long[STORAGE_BINDINGS];
    private final long[] savedSizes = new long[STORAGE_BINDINGS];
    private final int poseProgram;
    private final int poseFirst;
    private final int poseCount;
    private final int scatterProgram;
    private final int scatterOffset;
    private final int scatterCount;
    private final ModelPoseDispatches dispatches = new ModelPoseDispatches(Integer.MAX_VALUE / GpuModelPoseLayout.MATRIX_STRIDE);
    private ModelPoseSource preparedSource;
    private long preparedVersion;
    private long preparedGeneration;
    private int preparedRoots;
    private int preparedNodes;
    private long evaluatedNodes;
    private long uploadedBytes;
    private long copiedBytes;

    public SdlGpuModelPoseTransformsImpl(RenderBackend backend, ComputeBinder compute, ResourceManager resources,
                                        Supplier<ContextState> context, IntConsumer contentsWritten,
                                        IntConsumer deleteBuffer) {
        this.backend = backend;
        this.compute = compute;
        this.resources = resources;
        this.context = context;
        this.contentsWritten = contentsWritten;
        this.deleteBuffer = deleteBuffer;
        poseProgram = compile(GpuModelPoseShaders.poseSource(false));
        try {
            scatterProgram = compile(GpuModelPoseShaders.scatterSource(false));
        } catch (RuntimeException | Error failure) {
            backend.deleteProgram(poseProgram);
            throw failure;
        }
        poseFirst = backend.getUniformLocation(poseProgram, "actinium_First");
        poseCount = backend.getUniformLocation(poseProgram, "actinium_Count");
        scatterOffset = backend.getUniformLocation(scatterProgram, "actinium_PartWordOffset");
        scatterCount = backend.getUniformLocation(scatterProgram, "actinium_Count");
    }

    @Override
    public void apply(ModelPoseSource source, int targetPartBuffer, long targetPartOffset, int partCount) {
        if (source.nodeCount() <= 0 || source.rootCount() <= 0 || source.depthCount() <= 0 || partCount <= 0) {
            throw new IllegalArgumentException("Model pose inputs must contain roots, nodes and parts");
        }
        if ((targetPartOffset & 3) != 0) throw new IllegalArgumentException("Part offset must be word aligned");
        final ContextState state = context.get();
        final int previousProgram = state.boundProgram;
        final int previousStorage = state.boundSSBO;
        final boolean changed = preparedSource != source || preparedVersion != source.version()
            || preparedGeneration != source.generation();
        final int firstBinding = changed ? 0 : 3;
        saveBindings(state, firstBinding);
        try {
            if (changed) {
                final boolean append = preparedSource == source && preparedGeneration == source.generation();
                upload(0, source.roots(), Math.multiplyExact(source.rootCount(), GpuModelPoseLayout.ROOT_STRIDE),
                    append ? preparedRoots * GpuModelPoseLayout.ROOT_STRIDE : 0, !append);
                final ByteBuffer nodes = source.nodes();
                dispatches.prepare(source, append ? preparedNodes : 0);
                upload(1, nodes, Math.multiplyExact(source.nodeCount(), GpuModelPoseLayout.NODE_STRIDE),
                    append ? preparedNodes * GpuModelPoseLayout.NODE_STRIDE : 0, !append);
                if (dispatches.nodeCount() > 0) {
                    upload(2, dispatches.order(), Math.multiplyExact(dispatches.nodeCount(), Integer.BYTES), 0, true);
                }
                ensureBuffer(3, Math.multiplyExact(source.nodeCount(), GpuModelPoseLayout.MATRIX_STRIDE),
                    append ? preparedNodes * GpuModelPoseLayout.MATRIX_STRIDE : 0,
                    SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_READ | SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_WRITE);
                resources.flushUploadArena();
                for (int slot = 0; slot < buffers.length; slot++) {
                    backend.bindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, slot, buffers[slot]);
                }
                backend.useProgram(poseProgram);
                boolean cycle = !append;
                for (int depth = 0; depth < dispatches.depthCount(); depth++) {
                    final int depthCount = dispatches.size(depth);
                    for (int first = 0; first < depthCount;) {
                        final int count = Math.min(depthCount - first, DISPATCH_VERTICES);
                        backend.uniform1ui(poseFirst, dispatches.first(depth) + first);
                        backend.uniform1ui(poseCount, count);
                        dispatch(state, count, cycle);
                        evaluatedNodes += count;
                        cycle = false;
                        first += count;
                    }
                }
                if (dispatches.nodeCount() > 0) contentsWritten.accept(buffers[3]);
            } else {
                resources.flushUploadArena();
                backend.bindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 3, buffers[3]);
            }
            backend.bindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 4, targetPartBuffer);
            backend.useProgram(scatterProgram);
            for (int first = 0; first < partCount;) {
                final int count = Math.min(partCount - first, DISPATCH_VERTICES);
                final long wordOffset = targetPartOffset / Integer.BYTES
                    + (long) first * (GpuCubeLayout.PART_STRIDE / Integer.BYTES);
                backend.uniform1ui(scatterOffset, Math.toIntExact(wordOffset));
                backend.uniform1ui(scatterCount, count);
                // Cycling would discard the material fields committed before this call.
                dispatch(state, count, false);
                first += count;
            }
            contentsWritten.accept(targetPartBuffer);
            if (changed) remember(source);
        } catch (RuntimeException | Error failure) {
            preparedSource = null;
            throw failure;
        } finally {
            restoreBindings(firstBinding);
            backend.bindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, previousStorage);
            backend.useProgram(previousProgram);
        }
    }

    private void dispatch(ContextState state, int count, boolean cycle) {
        final long pass = compute.beginBatchedComputeDispatch(state, cycle);
        if (pass == 0) throw new IllegalStateException("Could not begin model pose compute pass");
        try {
            compute.dispatchInBatch(pass, (count + GpuModelPoseShaders.LOCAL_SIZE - 1) / GpuModelPoseShaders.LOCAL_SIZE, 1, 1);
        } finally {
            compute.endBatchedComputeDispatch(pass);
        }
    }

    private void upload(int slot, ByteBuffer data, int bytes, int firstByte, boolean cycle) {
        if (data.remaining() != bytes || firstByte > bytes) {
            throw new IllegalArgumentException("Model pose source size does not match its record count");
        }
        ensureBuffer(slot, bytes, firstByte, SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_READ);
        if (firstByte == bytes) return;
        final int position = data.position();
        try {
            data.position(position + firstByte);
            if (!resources.arenaUpload(data, resources.getBufferHandle(buffers[slot]), firstByte, cycle)) {
                throw new IllegalStateException("Could not upload model pose input");
            }
        } finally {
            data.position(position);
        }
        uploadedBytes += bytes - firstByte;
        contentsWritten.accept(buffers[slot]);
    }

    private void ensureBuffer(int slot, int bytes, int preserve, int usage) {
        if (capacities[slot] >= bytes) return;
        final int previous = buffers[slot];
        final int capacity = Math.max(bytes, capacities[slot] == 0 ? 4096 : Math.multiplyExact(capacities[slot], 2));
        final int buffer = resources.genBuffer();
        resources.recordBufferGlParams(buffer, GL15.GL_STREAM_DRAW, BufferParams.MUTABLE_STORE);
        if (resources.createBuffer(buffer, usage, capacity) == 0) {
            deleteBuffer.accept(buffer);
            throw new IllegalStateException("Could not create model pose storage");
        }
        if (preserve > 0) {
            final ContextState state = context.get();
            final int read = state.boundCopyReadBuffer;
            final int write = state.boundCopyWriteBuffer;
            try {
                backend.bindBuffer(GL31.GL_COPY_READ_BUFFER, previous);
                backend.bindBuffer(GL31.GL_COPY_WRITE_BUFFER, buffer);
                backend.copyBufferSubData(GL31.GL_COPY_READ_BUFFER, GL31.GL_COPY_WRITE_BUFFER, 0, 0, preserve);
                copiedBytes += preserve;
            } finally {
                backend.bindBuffer(GL31.GL_COPY_READ_BUFFER, read);
                backend.bindBuffer(GL31.GL_COPY_WRITE_BUFFER, write);
            }
        }
        buffers[slot] = buffer;
        capacities[slot] = capacity;
        if (previous != 0) deleteBuffer.accept(previous);
    }

    private void remember(ModelPoseSource source) {
        preparedRoots = source.rootCount();
        preparedNodes = source.nodeCount();
        preparedSource = source;
        preparedVersion = source.version();
        preparedGeneration = source.generation();
    }

    /** Reports actual node evaluations dispatched through SDL compute passes. */
    public long evaluatedNodes() { return evaluatedNodes; }

    /** Reports CPU input bytes transferred to GPU storage. */
    public long uploadedBytes() { return uploadedBytes; }

    /** Reports existing input and matrix bytes retained through GPU copies at allocation growth. */
    public long copiedBytes() { return copiedBytes; }

    private void saveBindings(ContextState state, int firstBinding) {
        for (int slot = firstBinding; slot < STORAGE_BINDINGS; slot++) {
            savedBuffers[slot] = state.boundSsboByIndex[slot];
            savedOffsets[slot] = state.ssboRangeOffset[slot];
            savedSizes[slot] = state.ssboRangeSize[slot];
        }
    }

    private void restoreBindings(int firstBinding) {
        for (int slot = firstBinding; slot < STORAGE_BINDINGS; slot++) {
            if (savedBuffers[slot] != 0 && savedSizes[slot] != 0) {
                backend.bindBufferRange(GL43.GL_SHADER_STORAGE_BUFFER, slot, savedBuffers[slot], savedOffsets[slot], savedSizes[slot]);
            } else {
                backend.bindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, slot, savedBuffers[slot]);
            }
        }
    }

    private int compile(String source) {
        final int shader = backend.createShader(GL43.GL_COMPUTE_SHADER);
        final int program = backend.createProgram();
        try {
            backend.shaderSource(shader, source);
            backend.compileShader(shader);
            if (backend.getShaderi(shader, GL20.GL_COMPILE_STATUS) == GL11.GL_FALSE) {
                throw failure("Model pose shader compilation failed", backend.getShaderInfoLog(shader));
            }
            backend.attachShader(program, shader);
            backend.linkProgram(program);
            if (backend.getProgrami(program, GL20.GL_LINK_STATUS) == GL11.GL_FALSE) {
                throw failure("Model pose program link failed", backend.getProgramInfoLog(program));
            }
            return program;
        } catch (RuntimeException | Error failure) {
            backend.deleteProgram(program);
            throw failure;
        } finally {
            backend.deleteShader(shader);
        }
    }

    private static IllegalStateException failure(String message, String details) {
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
        for (int buffer : buffers) if (buffer != 0) deleteBuffer.accept(buffer);
        backend.deleteProgram(poseProgram);
        backend.deleteProgram(scatterProgram);
        preparedSource = null;
    }
}

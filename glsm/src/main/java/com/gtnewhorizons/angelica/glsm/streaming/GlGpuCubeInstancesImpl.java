package com.gtnewhorizons.angelica.glsm.streaming;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import com.gtnewhorizons.angelica.glsm.ffp.CubeInstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.CubeParams;
import com.gtnewhorizons.angelica.glsm.ffp.Instancing;
import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

import static com.mitchej123.lwjgl.LWJGLServiceProvider.LWJGL;

/** Expands shared part inputs into the existing cube attribute layout with a compute shader. */
public final class GlGpuCubeInstancesImpl implements GpuCubeInstances {
    private static final int LOCAL_SIZE = 64;
    private static final int INITIAL_OUTPUT_BYTES = 1024 * 1024;
    private static final int INPUT_RING_BYTES = 1024 * 1024;
    private static final int STORAGE_BINDINGS = 4;

    private final RenderBackend backend;
    private final GpuCubeDescriptors descriptors = new GpuCubeDescriptors();
    private final int[] savedBuffers = new int[STORAGE_BINDINGS];
    private final long[] savedOffsets = new long[STORAGE_BINDINGS];
    private final long[] savedSizes = new long[STORAGE_BINDINGS];
    private final GlCubeInputBuffer input;
    private final GpuCubeInputCopy copy = new GpuCubeInputCopy();
    private final int output;
    private final int descriptorBuffer;
    private final int program;
    private final int countLocation;
    private final int firstLocation;
    private final int outputLocation;
    private final int maxDispatchReferences;
    private final int maxStorageBytes;
    private final int storageAlignment;
    private int outputCapacity;
    private int descriptorCapacity;
    private int outputPosition;
    private int epoch;
    private long descriptorRevision = -1;
    private boolean orphanOutput;
    private boolean reportedDispatch;

    /** Checks only the capabilities used by this implementation. */
    public static boolean isSupported(RenderBackend backend) {
        if (RenderSystem.isGLES()) return false;
        final boolean core = LWJGL.isOpenGLVersionSupported(4, 3);
        if (!core && (!LWJGL.isOpenGLVersionSupported(4, 2)
            || !hasExtension(backend, "GL_ARB_compute_shader")
            || !hasExtension(backend, "GL_ARB_shader_storage_buffer_object")
            || !hasExtension(backend, "GL_ARB_program_interface_query"))) return false;
        return backend.getInteger(GL43.GL_MAX_COMPUTE_SHADER_STORAGE_BLOCKS) >= STORAGE_BINDINGS
            && backend.getInteger(GL43.GL_MAX_SHADER_STORAGE_BUFFER_BINDINGS) >= STORAGE_BINDINGS
            && backend.getInteger(GL43.GL_MAX_COMPUTE_WORK_GROUP_INVOCATIONS) >= LOCAL_SIZE
            && backend.getIntegerIndexed(GL43.GL_MAX_COMPUTE_WORK_GROUP_SIZE, 0) >= LOCAL_SIZE
            && backend.getInteger(GL43.GL_MAX_SHADER_STORAGE_BLOCK_SIZE) >= INITIAL_OUTPUT_BYTES;
    }

    /** Creates the compute resources after the caller has accepted the context capabilities. */
    public GlGpuCubeInstancesImpl(RenderBackend backend) {
        this.backend = backend;
        maxStorageBytes = backend.getInteger(GL43.GL_MAX_SHADER_STORAGE_BLOCK_SIZE);
        maxDispatchReferences = Math.min(Integer.MAX_VALUE / LOCAL_SIZE,
            backend.getIntegerIndexed(GL43.GL_MAX_COMPUTE_WORK_GROUP_COUNT, 0)) * LOCAL_SIZE;
        storageAlignment = backend.getInteger(GL43.GL_SHADER_STORAGE_BUFFER_OFFSET_ALIGNMENT);
        program = compileProgram();
        countLocation = backend.getUniformLocation(program, "cubeCount");
        firstLocation = backend.getUniformLocation(program, "firstReference");
        outputLocation = backend.getUniformLocation(program, "outputWordOffset");
        output = backend.genBuffers();
        descriptorBuffer = backend.genBuffers();
        final int previousStorage = backend.getInteger(GL43.GL_SHADER_STORAGE_BUFFER_BINDING);
        input = new GlCubeInputBuffer(backend, INPUT_RING_BYTES, storageAlignment, storageAlignment);
        GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, previousStorage);
    }

    @Override
    public Instancing instancing() {
        return Instancing.CUBE;
    }

    @Override public int inputCapacityBytes() { return input.capacityBytes(); }
    @Override public int availableInputBytes() { return input.availableBytes(); }
    @Override public int inputBytes(int parts, int cubes) { return input.inputBytes(parts, cubes); }
    @Override public int maxCubes() { return maxStorageBytes / CubeInstancedAttribs.STRIDE; }
    @Override public int availableCubes() {
        return orphanOutput || outputCapacity == 0 ? maxCubes()
            : (outputCapacity - outputPosition) / CubeInstancedAttribs.STRIDE;
    }
    @Override public void finishDraws() { input.finishDraws(); }
    @Override public long copiedBytes() { return input.copiedBytes(); }

    @Override
    public int register(CubeParams[] cubes, Object regionKey, float u, float v, float w, float h) {
        return descriptors.register(cubes, regionKey, u, v, w, h);
    }

    @Override
    public void retire(CubeParams[] cubes, Object regionKey) {
        descriptors.retire(cubes, regionKey);
    }

    @Override
    public long prepare(ByteBuffer parts, int partCount, ByteBuffer references, int cubeCount) {
        copy.set(parts, partCount, references, cubeCount);
        try {
            return prepare(partCount, cubeCount, copy);
        } finally {
            copy.clear();
        }
    }

    @Override
    public long prepare(int partCount, int cubeCount, GpuCubeInputWriter writer) {
        if (partCount <= 0 || cubeCount <= 0) throw new IllegalArgumentException("Cube input counts must be positive");
        final int partBytes = Math.multiplyExact(partCount, GpuCubeLayout.PART_STRIDE);
        final int referenceBytes = Math.multiplyExact(cubeCount, GpuCubeLayout.REFERENCE_STRIDE);
        final int outputBytes = Math.multiplyExact(cubeCount, CubeInstancedAttribs.STRIDE);
        checkStorageSize(outputBytes);
        checkStorageSize(partBytes);
        checkStorageSize(referenceBytes);
        final boolean bypass = GLStateManager.shouldBypassCache();
        final int savedGeneric = bypass ? backend.getInteger(GL43.GL_SHADER_STORAGE_BUFFER_BINDING)
            : GLStateManager.ctx().boundStorageBuffer;
        final int savedProgram = bypass ? backend.getInteger(GL20.GL_CURRENT_PROGRAM)
            : ShaderManager.getInstance().getBoundProgramId();
        saveStorageBindings(bypass);
        try {
            input.prepare(partBytes, referenceBytes, writer);
            syncDescriptors();
            final int destination = reserveOutput(outputBytes);
            GLSMBuffers.glBindBufferRange(GL43.GL_SHADER_STORAGE_BUFFER, 0,
                input.bufferId(), input.partOffset(), partBytes);
            GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 1, descriptorBuffer);
            GLSMBuffers.glBindBufferRange(GL43.GL_SHADER_STORAGE_BUFFER, 2,
                input.bufferId(), input.referenceOffset(), referenceBytes);
            GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 3, output);
            backend.useProgram(program);
            backend.uniform1ui(countLocation, cubeCount);
            backend.uniform1ui(outputLocation, destination / Integer.BYTES);
            for (int first = 0; first < cubeCount;) {
                final int count = Math.min(cubeCount - first, maxDispatchReferences);
                backend.uniform1ui(firstLocation, first);
                backend.dispatchCompute((count + LOCAL_SIZE - 1) / LOCAL_SIZE, 1, 1);
                first += count;
            }
            backend.memoryBarrier(GL42.GL_VERTEX_ATTRIB_ARRAY_BARRIER_BIT);
            if (!reportedDispatch) {
                reportedDispatch = true;
                GLStateManager.LOGGER.info("GPU cube expansion active: backend={}, mode=compute, parts={}, cubes={}",
                    backend.getName(), partCount, cubeCount);
            }
            return destination;
        } finally {
            restoreStorageBindings();
            GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, savedGeneric);
            backend.useProgram(savedProgram);
        }
    }

    @Override
    public void bind(long token) {
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, output);
        CubeInstancedAttribs.pointInstanceAttribs(token);
    }

    @Override
    public void unbind() {
    }

    @Override
    public int epoch() {
        return epoch;
    }

    @Override
    public int bufferId() {
        return output;
    }

    @Override
    public long allocatedBytes() {
        return (long) descriptors.allocatedBytes() + descriptorCapacity + outputCapacity
            + input.allocatedBytes();
    }

    @Override
    public void endFrame() {
        input.endFrame();
        descriptors.collectRetired();
        orphanOutput = true;
        epoch++;
    }

    @Override
    public void invalidateDescriptors() {
        descriptors.invalidate();
        epoch++;
    }

    @Override
    public void destroy() {
        descriptors.destroy();
        input.destroy();
        GLSMBuffers.glDeleteBuffers(descriptorBuffer);
        GLSMBuffers.glDeleteBuffers(output);
        backend.deleteProgram(program);
    }

    private void syncDescriptors() {
        if (descriptorRevision == descriptors.revision()) return;
        final ByteBuffer bytes = descriptors.buffer();
        checkStorageSize(bytes.remaining());
        GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, descriptorBuffer);
        descriptorCapacity = growCapacity(descriptorCapacity, bytes.remaining());
        backend.bufferData(GL43.GL_SHADER_STORAGE_BUFFER, descriptorCapacity, GL15.GL_STATIC_DRAW);
        backend.bufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0, bytes);
        descriptorRevision = descriptors.revision();
    }

    private int reserveOutput(int bytes) {
        if (orphanOutput || bytes > outputCapacity - outputPosition) {
            final int capacity = growCapacity(Math.max(INITIAL_OUTPUT_BYTES, outputCapacity), bytes);
            GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, output);
            backend.bufferData(GL43.GL_SHADER_STORAGE_BUFFER, capacity, GL15.GL_DYNAMIC_COPY);
            outputCapacity = capacity;
            outputPosition = 0;
            orphanOutput = false;
            epoch++;
        }
        final int offset = outputPosition;
        outputPosition += bytes;
        return offset;
    }

    private int growCapacity(int capacity, int bytes) {
        return Math.min(maxStorageBytes, Math.max(bytes, Math.max(capacity, 4096)));
    }

    private void checkStorageSize(int bytes) {
        if (bytes > maxStorageBytes) throw new IllegalArgumentException("Cube batch exceeds the shader storage block limit");
    }

    private void saveStorageBindings(boolean bypass) {
        final GLContextState state = GLStateManager.ctx();
        for (int binding = 0; binding < STORAGE_BINDINGS; binding++) {
            final int buffer = GLSMBuffers.getIndexedBufferBinding(GL43.GL_SHADER_STORAGE_BUFFER, binding);
            savedBuffers[binding] = buffer;
            if (!bypass) {
                savedOffsets[binding] = state.storageBufferOffsets[binding];
                savedSizes[binding] = state.storageBufferSizes[binding];
            } else if (buffer != 0) {
                savedOffsets[binding] = backend.getInteger64Indexed(GL43.GL_SHADER_STORAGE_BUFFER_START, binding);
                savedSizes[binding] = backend.getInteger64Indexed(GL43.GL_SHADER_STORAGE_BUFFER_SIZE, binding);
            }
        }
    }

    private void restoreStorageBindings() {
        for (int binding = 0; binding < STORAGE_BINDINGS; binding++) {
            if (savedBuffers[binding] != 0 && savedSizes[binding] > 0) {
                GLSMBuffers.glBindBufferRange(GL43.GL_SHADER_STORAGE_BUFFER, binding,
                    savedBuffers[binding], savedOffsets[binding], savedSizes[binding]);
            } else {
                GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, binding, savedBuffers[binding]);
            }
        }
    }

    private int compileProgram() {
        final int shader = backend.createShader(GL43.GL_COMPUTE_SHADER);
        final int linked = backend.createProgram();
        try {
            backend.shaderSource(shader, shaderSource(LWJGL.isOpenGLVersionSupported(4, 3)));
            backend.compileShader(shader);
            if (backend.getShaderi(shader, GL20.GL_COMPILE_STATUS) == GL11.GL_FALSE) {
                throw programFailure("Cube expansion shader compilation failed", backend.getShaderInfoLog(shader));
            }
            backend.attachShader(linked, shader);
            backend.linkProgram(linked);
            if (backend.getProgrami(linked, GL20.GL_LINK_STATUS) == GL11.GL_FALSE) {
                throw programFailure("Cube expansion program link failed", backend.getProgramInfoLog(linked));
            }
            return linked;
        } catch (RuntimeException | Error failure) {
            backend.deleteProgram(linked);
            throw failure;
        } finally {
            backend.deleteShader(shader);
        }
    }

    static String shaderSource(boolean core43) {
        final String header = core43 ? "#version 430\n" : """
            #version 420
            #extension GL_ARB_compute_shader : require
            #extension GL_ARB_shader_storage_buffer_object : require
            """;
        return header + shaderBody();
    }

    private static IllegalStateException programFailure(String message, String details) {
        GLStateManager.LOGGER.error("{}: {}", message, details);
        return new IllegalStateException(message + ": " + details);
    }

    private static String shaderBody() {
        final String path = "/assets/actinium/shaders/instances/cube_expand.comp";
        try (InputStream stream = GlGpuCubeInstancesImpl.class.getResourceAsStream(path)) {
            if (stream == null) throw new IllegalStateException("Missing cube expansion shader: " + path);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException failure) {
            GLStateManager.LOGGER.error("Could not read cube expansion shader", failure);
            throw new UncheckedIOException(failure);
        }
    }

    private static boolean hasExtension(RenderBackend backend, String extension) {
        final int count = backend.getInteger(GL30.GL_NUM_EXTENSIONS);
        for (int index = 0; index < count; index++) {
            if (extension.equals(backend.getStringi(GL11.GL_EXTENSIONS, index))) return true;
        }
        return false;
    }

}

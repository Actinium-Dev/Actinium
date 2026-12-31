package com.gtnewhorizons.angelica.glsm.streaming;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import com.gtnewhorizons.angelica.glsm.ffp.CubeParams;
import com.gtnewhorizons.angelica.glsm.ffp.InstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.Instancing;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL43;

import java.nio.ByteBuffer;
import java.util.Arrays;

import static com.mitchej123.lwjgl.LWJGLServiceProvider.LWJGL;

/** Draws shared part poses and immutable cube descriptions directly in the vertex stage. */
public final class GlSharedCubeInstancesImpl implements GpuCubeInstances {
    private static final int INPUT_BYTES = InstanceUploadBuffer.DEFAULT_CAPACITY;
    private static final int PART_BINDING = InstancedAttribs.CUBE_PART_BINDING;
    private static final int DESCRIPTION_BINDING = InstancedAttribs.CUBE_DESCRIPTION_BINDING;
    private final RenderBackend backend;
    private final GpuCubeDescriptors descriptors = new GpuCubeDescriptors();
    private final GpuCubeInputCopy copy = new GpuCubeInputCopy();
    private final GlCubeInputBuffer input;
    private final int descriptionBuffer;
    private final int maxStorageBytes;
    private final boolean localPoses;
    private GpuModelPoseTransforms poseTransforms;
    private final int[] savedBuffers = new int[2];
    private final long[] savedOffsets = new long[2];
    private final long[] savedSizes = new long[2];
    private int descriptionCapacity;
    private long descriptionRevision = -1;
    private int savedGeneric;
    private int savedPartBase;
    private long[] drawRanges = new long[64];
    private int[] drawBuffers = new int[64];
    private int draws;
    private int descriptorEpoch;

    /** Checks the resources read by the GLSL 430 shared-cube vertex program. */
    public static boolean isSupported(RenderBackend backend) {
        return !RenderSystem.isGLES() && LWJGL.isOpenGLVersionSupported(4, 3)
            && backend.getInteger(GL43.GL_MAX_VERTEX_SHADER_STORAGE_BLOCKS) >= 2
            && backend.getInteger(GL43.GL_MAX_SHADER_STORAGE_BUFFER_BINDINGS) > DESCRIPTION_BINDING
            && backend.getInteger(GL43.GL_MAX_SHADER_STORAGE_BLOCK_SIZE) >= INPUT_BYTES;
    }

    /** Allocates input resources after the caller selected this context's shared-storage path. */
    public GlSharedCubeInstancesImpl(RenderBackend backend) {
        this(backend, INPUT_BYTES);
    }

    /** Uses a caller-selected transient budget while retaining the device's storage block limit. */
    public GlSharedCubeInstancesImpl(RenderBackend backend, int inputBytes) {
        this.backend = backend;
        maxStorageBytes = backend.getInteger(GL43.GL_MAX_SHADER_STORAGE_BLOCK_SIZE);
        if (inputBytes < GpuCubeLayout.PART_STRIDE + GpuCubeLayout.REFERENCE_STRIDE || inputBytes > maxStorageBytes) {
            throw new IllegalArgumentException("Shared cube transient storage is outside the device limits");
        }
        localPoses = GlGpuModelPoseTransformsImpl.isSupported(backend);
        final int previous = backend.getInteger(GL43.GL_SHADER_STORAGE_BUFFER_BINDING);
        input = new GlCubeInputBuffer(backend, inputBytes, GpuCubeLayout.PART_STRIDE, GpuCubeLayout.REFERENCE_STRIDE, true);
        descriptionBuffer = backend.genBuffers();
        GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, previous);
    }

    @Override
    public Instancing instancing() { return Instancing.SHARED_CUBE; }

    @Override
    public boolean supportsLocalPoses() { return localPoses; }

    @Override public int inputCapacityBytes() { return input.capacityBytes(); }
    @Override public int availableInputBytes() { return input.availableBytes(); }
    @Override public int inputBytes(int parts, int cubes) { return input.inputBytes(parts, cubes); }
    @Override public void finishDraws() { input.finishDraws(); }
    @Override public long copiedBytes() { return input.copiedBytes(); }
    @Override public boolean canReplay(long token, int preparedEpoch, int preparedBuffer) {
        return preparedEpoch == epoch() && token >= 0 && token < draws;
    }

    @Override
    public int register(CubeParams[] cubes, Object regionKey, float u, float v, float w, float h) {
        return descriptors.register(cubes, regionKey, u, v, w, h);
    }

    @Override
    public void retire(CubeParams[] cubes, Object regionKey) { descriptors.retire(cubes, regionKey); }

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
        if (Math.addExact(partBytes, referenceBytes) > maxStorageBytes) {
            throw new IllegalArgumentException("Shared cube input exceeds the shader storage block limit");
        }
        final int previous = GLStateManager.shouldBypassCache()
            ? backend.getInteger(GL43.GL_SHADER_STORAGE_BUFFER_BINDING) : GLStateManager.ctx().boundStorageBuffer;
        try {
            input.prepare(partBytes, referenceBytes, writer);
            final ModelPoseSource source = writer.poseSource();
            if (source != null) {
                if (!localPoses) throw new IllegalStateException("Local model poses are unavailable on this context");
                if (poseTransforms == null) poseTransforms = new GlGpuModelPoseTransformsImpl(backend);
                poseTransforms.apply(source, input.bufferId(), input.partOffset(), partCount);
            }
            uploadDescriptions();
            if (draws == drawRanges.length) {
                drawRanges = Arrays.copyOf(drawRanges, draws * 2);
                drawBuffers = Arrays.copyOf(drawBuffers, draws * 2);
            }
            drawRanges[draws] = GpuCubeLayout.token(input.referenceOffset(),
                (int) (input.partOffset() / GpuCubeLayout.PART_STRIDE));
            drawBuffers[draws] = input.bufferId();
            return draws++;
        } finally {
            GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, previous);
        }
    }

    private void uploadDescriptions() {
        if (descriptionRevision == descriptors.revision()) return;
        final ByteBuffer data = descriptors.buffer();
        if (data.remaining() > maxStorageBytes) {
            throw new IllegalArgumentException("Shared cube descriptions exceed the shader storage block limit");
        }
        descriptionCapacity = Math.max(descriptionCapacity, data.remaining());
        GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, descriptionBuffer);
        backend.bufferData(GL43.GL_SHADER_STORAGE_BUFFER, descriptionCapacity, GL15.GL_STATIC_DRAW);
        backend.bufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0, data);
        descriptionRevision = descriptors.revision();
    }

    @Override
    public void bind(long token) {
        final int draw = Math.toIntExact(token);
        final long range = drawRanges[draw];
        final GLContextState state = GLStateManager.ctx();
        final boolean bypass = GLStateManager.shouldBypassCache();
        savedGeneric = bypass ? backend.getInteger(GL43.GL_SHADER_STORAGE_BUFFER_BINDING) : state.boundStorageBuffer;
        savedPartBase = GpuModelDrawState.partBase();
        for (int i = 0; i < savedBuffers.length; i++) {
            final int binding = PART_BINDING + i;
            final int buffer = GLSMBuffers.getIndexedBufferBinding(GL43.GL_SHADER_STORAGE_BUFFER, binding);
            savedBuffers[i] = buffer;
            savedOffsets[i] = bypass && buffer != 0
                ? backend.getInteger64Indexed(GL43.GL_SHADER_STORAGE_BUFFER_START, binding) : state.storageBufferOffsets[binding];
            savedSizes[i] = bypass && buffer != 0
                ? backend.getInteger64Indexed(GL43.GL_SHADER_STORAGE_BUFFER_SIZE, binding) : state.storageBufferSizes[binding];
        }
        GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, PART_BINDING, drawBuffers[draw]);
        GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, DESCRIPTION_BINDING, descriptionBuffer);
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, drawBuffers[draw]);
        GLSMVertexInput.glEnableVertexAttribArray(InstancedAttribs.LOC_ROW0);
        GLSMVertexInput.glVertexAttribIPointer(InstancedAttribs.LOC_ROW0, 2, GL11.GL_UNSIGNED_INT,
            GpuCubeLayout.REFERENCE_STRIDE, GpuCubeLayout.referenceOffset(range));
        GLSMVertexInput.glVertexAttribDivisor(InstancedAttribs.LOC_ROW0, 1);
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        GpuModelDrawState.setPartBase(GpuCubeLayout.partBase(range));
    }

    @Override
    public void unbind() {
        GpuModelDrawState.setPartBase(savedPartBase);
        for (int i = 0; i < savedBuffers.length; i++) {
            final int binding = PART_BINDING + i;
            if (savedBuffers[i] != 0 && savedSizes[i] != 0) {
                GLSMBuffers.glBindBufferRange(GL43.GL_SHADER_STORAGE_BUFFER, binding,
                    savedBuffers[i], savedOffsets[i], savedSizes[i]);
            } else {
                GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, binding, savedBuffers[i]);
            }
        }
        GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, savedGeneric);
    }

    @Override
    public int epoch() { return input.epoch() + descriptorEpoch; }

    @Override
    public int bufferId() { return input.bufferId(); }

    @Override
    public long allocatedBytes() {
        return input.allocatedBytes() + descriptionCapacity + descriptors.allocatedBytes()
            + (long) drawRanges.length * Long.BYTES + (long) drawBuffers.length * Integer.BYTES
            + (poseTransforms == null ? 0L : poseTransforms.allocatedBytes());
    }

    @Override
    public void invalidateDescriptors() {
        descriptors.invalidate();
        descriptorEpoch++;
    }

    @Override
    public void endFrame() {
        descriptors.collectRetired();
        input.endFrame();
        draws = 0;
    }

    @Override
    public void destroy() {
        input.destroy();
        descriptors.destroy();
        if (poseTransforms != null) poseTransforms.destroy();
        GLSMBuffers.glDeleteBuffers(descriptionBuffer);
    }
}

package com.gtnewhorizons.angelica.sdlgpu.resource;

import com.gtnewhorizons.angelica.glsm.backend.BufferParams;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureEvidence;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureStackSite;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderCaptures;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import com.gtnewhorizons.angelica.glsm.ffp.CubeParams;
import com.gtnewhorizons.angelica.glsm.ffp.InstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.Instancing;
import com.gtnewhorizons.angelica.glsm.streaming.GpuCubeDescriptors;
import com.gtnewhorizons.angelica.glsm.streaming.GpuCubeInstances;
import com.gtnewhorizons.angelica.glsm.streaming.GpuCubeInputCopy;
import com.gtnewhorizons.angelica.glsm.streaming.GpuCubeInputWriter;
import com.gtnewhorizons.angelica.glsm.streaming.GpuModelDrawState;
import com.gtnewhorizons.angelica.glsm.streaming.GpuCubeLayout;
import com.gtnewhorizons.angelica.glsm.streaming.GpuModelPoseTransforms;
import com.gtnewhorizons.angelica.glsm.streaming.ModelPoseSource;
import com.gtnewhorizons.angelica.sdlgpu.compute.ComputeBinder;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL43;

import java.nio.ByteBuffer;
import java.util.Map;
import java.util.function.IntConsumer;
import java.util.function.Supplier;

import static org.lwjgl.sdl.SDLGPU.SDL_GPU_BUFFERUSAGE_GRAPHICS_STORAGE_READ;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_WRITE;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_READ;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_BUFFERUSAGE_VERTEX;

/** Uploads one part pose and eight-byte cube references for vertex-stage storage reads. */
public final class SdlGpuCubeInstancesImpl implements GpuCubeInstances {
    private final String driver;
    private final RenderBackend backend;
    private final ComputeBinder compute;
    private final ResourceManager resources;
    private final Supplier<ContextState> context;
    private final IntConsumer contentsWritten;
    private final IntConsumer deleteBuffer;
    private final GpuCubeDescriptors descriptors = new GpuCubeDescriptors();
    private final SdlInstanceUploadBufferImpl input;
    private long copiedBytes;
    private final GpuCubeInputCopy copy = new GpuCubeInputCopy();
    private final int transientCapacity;
    private int descriptorBuffer;
    private int descriptorCapacity;
    private long uploadedRevision = -1;
    private int previousInputEpoch;
    private int epoch;
    private int savedParts;
    private int savedDescriptors;
    private long savedPartsOffset;
    private long savedPartsSize;
    private long savedDescriptorsOffset;
    private long savedDescriptorsSize;
    private int savedStorage;
    private int savedPartBase;
    private GpuModelPoseTransforms poses;

    public SdlGpuCubeInstancesImpl(RenderBackend backend, ComputeBinder compute, ResourceManager resources,
                                   FrameManager frames, Supplier<ContextState> context,
                                   IntConsumer contentsWritten, IntConsumer deleteBuffer, int capacity, String driver) {
        this.backend = backend;
        this.compute = compute;
        this.resources = resources;
        this.context = context;
        this.contentsWritten = contentsWritten;
        this.deleteBuffer = deleteBuffer;
        this.driver = driver;
        transientCapacity = capacity;
        input = new SdlInstanceUploadBufferImpl(resources, frames, capacity,
            SDL_GPU_BUFFERUSAGE_GRAPHICS_STORAGE_READ | SDL_GPU_BUFFERUSAGE_VERTEX
                | SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_READ | SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_WRITE, contentsWritten, deleteBuffer);
    }

    @Override
    public boolean supportsLocalPoses() { return true; }

    @Override
    public Instancing instancing() {
        return Instancing.SHARED_CUBE;
    }

    @Override public int inputCapacityBytes() { return transientCapacity; }
    @Override public int availableInputBytes() { return input.availableBytes(GpuCubeLayout.PART_STRIDE); }
    @Override public long copiedBytes() { return copiedBytes; }

    @Override
    public int register(CubeParams[] cubes, Object regionKey, float u, float v, float w, float h) {
        return descriptors.register(cubes, regionKey, u, v, w, h);
    }

    @Override
    public void retire(CubeParams[] cubes, Object regionKey) {
        descriptors.retire(cubes, regionKey);
    }

    @Override
    public long prepare(ByteBuffer partData, int partCount, ByteBuffer referenceData, int cubeCount) {
        copy.set(partData, partCount, referenceData, cubeCount);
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
        final int bytes = Math.addExact(partBytes, referenceBytes);
        final long partOffset = input.reserve(bytes, GpuCubeLayout.PART_STRIDE);
        if (partOffset < 0) throw new IllegalArgumentException("Shared cube input exceeds instance capacity");
        final long destination = input.address(partOffset);
        try {
            writer.write(destination, destination + partBytes);
        } catch (RuntimeException | Error failure) {
            input.endFrame();
            synchronizeEpoch();
            throw failure;
        }
        input.commit(partOffset, bytes);
        copiedBytes += bytes;
        uploadDescriptors();
        final ModelPoseSource source = writer.poseSource();
        if (source != null) {
            if (poses == null) {
                poses = new SdlGpuModelPoseTransformsImpl(backend, compute, resources, context, contentsWritten, deleteBuffer);
            }
            poses.apply(source, input.getBufferId(), partOffset, partCount);
        }
        synchronizeEpoch();
        RenderCaptures.event(CaptureEvidence.STATE, "sdl_cube_input", () -> Map.of(
            "driver", driver, "mode", "shared_vertex", "parts", partCount, "cubes", cubeCount,
            "partBytes", partBytes, "referenceBytes", referenceBytes), CaptureStackSite.DETECTION);
        return GpuCubeLayout.token(partOffset + partBytes, (int) (partOffset / GpuCubeLayout.PART_STRIDE));
    }

    private void uploadDescriptors() {
        if (uploadedRevision == descriptors.revision()) return;
        final ByteBuffer data = descriptors.buffer();
        if (descriptorBuffer == 0 || data.remaining() > descriptorCapacity) {
            if (descriptorBuffer != 0) deleteBuffer.accept(descriptorBuffer);
            descriptorCapacity = Math.max(4096, data.remaining());
            descriptorBuffer = resources.genBuffer();
            resources.recordBufferGlParams(descriptorBuffer, GL15.GL_STATIC_DRAW, BufferParams.MUTABLE_STORE);
            if (resources.createBuffer(descriptorBuffer, SDL_GPU_BUFFERUSAGE_GRAPHICS_STORAGE_READ, descriptorCapacity) == 0) {
                throw new IllegalStateException("Could not create shared cube descriptor storage");
            }
        }
        if (!resources.arenaUpload(data, resources.getBufferHandle(descriptorBuffer), 0, true)) {
            throw new IllegalStateException("Could not upload shared cube descriptions");
        }
        contentsWritten.accept(descriptorBuffer);
        uploadedRevision = descriptors.revision();
    }

    @Override
    public void bind(long token) {
        final ContextState state = context.get();
        savedParts = state.boundSsboByIndex[6];
        savedDescriptors = state.boundSsboByIndex[7];
        savedPartsOffset = state.ssboRangeOffset[6];
        savedPartsSize = state.ssboRangeSize[6];
        savedDescriptorsOffset = state.ssboRangeOffset[7];
        savedDescriptorsSize = state.ssboRangeSize[7];
        savedStorage = state.boundSSBO;
        savedPartBase = GpuModelDrawState.partBase();
        GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 6, input.getBufferId());
        GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 7, descriptorBuffer);
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, input.getBufferId());
        GLSMVertexInput.glEnableVertexAttribArray(InstancedAttribs.LOC_ROW0);
        GLSMVertexInput.glVertexAttribIPointer(InstancedAttribs.LOC_ROW0, 2, GL11.GL_UNSIGNED_INT,
            GpuCubeLayout.REFERENCE_STRIDE, GpuCubeLayout.referenceOffset(token));
        GLSMVertexInput.glVertexAttribDivisor(InstancedAttribs.LOC_ROW0, 1);
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        GpuModelDrawState.setPartBase(GpuCubeLayout.partBase(token));
    }

    @Override
    public void unbind() {
        GpuModelDrawState.setPartBase(savedPartBase);
        restoreStorage(6, savedParts, savedPartsOffset, savedPartsSize);
        restoreStorage(7, savedDescriptors, savedDescriptorsOffset, savedDescriptorsSize);
        GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, savedStorage);
    }

    private static void restoreStorage(int slot, int buffer, long offset, long size) {
        if (size != 0) GLSMBuffers.glBindBufferRange(GL43.GL_SHADER_STORAGE_BUFFER, slot, buffer, offset, size);
        else GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, slot, buffer);
    }

    private void synchronizeEpoch() {
        final int current = input.getEpoch();
        if (current != previousInputEpoch) {
            previousInputEpoch = current;
            epoch = (epoch + 1) & Integer.MAX_VALUE;
        }
    }

    @Override
    public int epoch() {
        return epoch;
    }

    @Override
    public int bufferId() {
        return input.getBufferId();
    }

    @Override
    public long allocatedBytes() {
        return (long) transientCapacity + descriptorCapacity + descriptors.allocatedBytes()
            + (poses == null ? 0 : poses.allocatedBytes());
    }

    @Override
    public void invalidateDescriptors() {
        descriptors.invalidate();
        epoch = (epoch + 1) & Integer.MAX_VALUE;
    }

    @Override
    public void endFrame() {
        input.endFrame();
        descriptors.collectRetired();
        synchronizeEpoch();
    }

    @Override
    public void destroy() {
        input.destroy();
        if (poses != null) poses.destroy();
        if (descriptorBuffer != 0) deleteBuffer.accept(descriptorBuffer);
        descriptors.destroy();
    }
}

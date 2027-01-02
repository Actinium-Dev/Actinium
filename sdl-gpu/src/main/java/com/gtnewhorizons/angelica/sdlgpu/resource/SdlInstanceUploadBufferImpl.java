package com.gtnewhorizons.angelica.sdlgpu.resource;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.streaming.InstanceUploadBuffer;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager.FrameState;
import org.lwjgl.opengl.GL15;

import java.nio.ByteBuffer;
import java.util.function.IntConsumer;

import static org.lwjgl.sdl.SDLGPU.SDL_GPU_BUFFERUSAGE_VERTEX;

/** Writes instances into the shared transfer arena and cycles GPU storage at range reuse. */
public final class SdlInstanceUploadBufferImpl implements InstanceUploadBuffer {
    /** Keeps cached bindings and buffer contents in sync with stream uploads. */
    @FunctionalInterface
    public interface UploadListener {
        /** Reports each committed write. Cycling can replace the allocation behind a bound vertex buffer. */
        void onUpload(int buffer, boolean cycle);
    }

    private final ResourceManager resources;
    private final FrameManager frames;
    private final int capacity;
    private final int bufferId;
    private final long gpuBuffer;
    private final UploadListener contentsWritten;
    private final IntConsumer deleteBuffer;
    private int writeOffset;
    private int epoch;
    private boolean cycleNextWrite = true;
    private FrameState reservedFrame;
    private long reservedFrameNumber;
    private ByteBuffer reservedMapping;
    private int reservedSourceOffset;
    private int reservedOffset;
    private int reservedBytes = -1;

    public SdlInstanceUploadBufferImpl(ResourceManager resources, FrameManager frames, int capacity,
                                       UploadListener contentsWritten, IntConsumer deleteBuffer) {
        this(resources, frames, capacity, SDL_GPU_BUFFERUSAGE_VERTEX, contentsWritten, deleteBuffer);
    }

    /** Uses the same arena lifetime for vertex input and graphics-storage input. */
    public SdlInstanceUploadBufferImpl(ResourceManager resources, FrameManager frames, int capacity, int usage,
                                       IntConsumer contentsWritten, IntConsumer deleteBuffer) {
        this(resources, frames, capacity, usage, (buffer, cycle) -> contentsWritten.accept(buffer), deleteBuffer);
    }

    private SdlInstanceUploadBufferImpl(ResourceManager resources, FrameManager frames, int capacity, int usage,
                                        UploadListener contentsWritten, IntConsumer deleteBuffer) {
        this.resources = resources;
        this.frames = frames;
        this.capacity = capacity;
        this.contentsWritten = contentsWritten;
        this.deleteBuffer = deleteBuffer;
        bufferId = resources.genBuffer();
        resources.recordBufferGlParams(bufferId, GL15.GL_STREAM_DRAW, BufferParams.MUTABLE_STORE);
        gpuBuffer = resources.createBuffer(bufferId, usage, capacity);
        if (gpuBuffer == 0) throw new IllegalStateException("Could not create instance upload buffer");
    }

    @Override
    public long reserve(int bytes, int alignment) {
        if (reservedBytes >= 0) throw new IllegalStateException("An instance range is already reserved");
        if (bytes > capacity) return -1;
        int offset = (writeOffset + alignment - 1) / alignment * alignment;
        if ((long) offset + bytes > capacity) {
            offset = 0;
            epoch = (epoch + 1) & Integer.MAX_VALUE;
            cycleNextWrite = true;
        }
        final int sourceOffset = resources.reserveArenaUpload(bytes);
        if (sourceOffset < 0) throw new IllegalStateException("Could not map instance transfer storage");
        reservedFrame = frames.frame();
        reservedFrameNumber = reservedFrame.frameNumber;
        reservedMapping = reservedFrame.arenaMapped;
        reservedSourceOffset = sourceOffset;
        reservedOffset = offset;
        reservedBytes = bytes;
        writeOffset = offset + bytes;
        return offset;
    }

    @Override
    public long address(long offset) {
        if (reservedBytes < 0 || offset != reservedOffset) {
            throw new IllegalStateException("No matching instance range reserved");
        }
        return MemoryUtilities.memAddress0(reservedMapping) + reservedSourceOffset;
    }

    @Override
    public void commit(long offset, int bytes) {
        if (reservedBytes != bytes || offset != reservedOffset || reservedFrame != frames.frame()
            || reservedFrame.frameNumber != reservedFrameNumber || reservedFrame.arenaMapped != reservedMapping) {
            throw new IllegalStateException("Instance transfer reservation changed before commit");
        }
        ResourceManager.commitStreamUpload(reservedFrame, reservedSourceOffset, bytes, gpuBuffer, reservedOffset, cycleNextWrite);
        contentsWritten.onUpload(bufferId, cycleNextWrite);
        cycleNextWrite = false;
        clearReservation();
    }

    @Override
    public int getBufferId() { return bufferId; }

    @Override
    public int getEpoch() { return epoch; }

    /** Returns the tail of the current GPU storage generation without cycling it. */
    int availableBytes(int alignment) {
        final int aligned = (writeOffset + alignment - 1) / alignment * alignment;
        return Math.max(0, capacity - aligned);
    }

    @Override
    public void endFrame() {
        clearReservation();
        writeOffset = 0;
        epoch = (epoch + 1) & Integer.MAX_VALUE;
        cycleNextWrite = true;
    }

    @Override
    public void destroy() {
        clearReservation();
        final FrameState frame = frames.frame();
        if (frame.arena.pendingBuffer == gpuBuffer) ResourceManager.flushStreamUpload(frame);
        deleteBuffer.accept(bufferId);
    }

    private void clearReservation() {
        reservedBytes = -1;
        reservedFrame = null;
        reservedMapping = null;
    }
}

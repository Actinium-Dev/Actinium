package com.gtnewhorizons.angelica.sdlgpu.resource;

import com.gtnewhorizons.angelica.glsm.backend.BufferParams;
import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import com.gtnewhorizons.angelica.glsm.streaming.AbstractSoftwareVertexTransforms;
import com.gtnewhorizons.angelica.glsm.streaming.InstanceUploadBuffer;
import com.gtnewhorizons.angelica.glsm.streaming.SoftwareVertexBatch;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager;
import org.lwjgl.opengl.GL15;

import java.nio.ByteBuffer;
import java.util.function.IntConsumer;

import static org.lwjgl.sdl.SDLGPU.SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_READ;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_WRITE;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_BUFFERUSAGE_VERTEX;

/** Uses SDL's shared transfer arena and compute-to-vertex resource transitions. */
public final class SdlSoftwareVertexTransformsImpl extends AbstractSoftwareVertexTransforms {
    private final ResourceManager resources;
    private final FrameManager frames;
    private final IntConsumer contentsWritten;
    private final IntConsumer deleteBuffer;
    private final UploadRange dynamic = new UploadRange();
    private final UploadRange commands = new UploadRange();
    private final UploadRange tiles = new UploadRange();
    private int staticCapacity;
    private int outputCapacity;

    /** Selects SDL compute only when resident geometry amortizes the batch preparation. */
    @Override
    public boolean prefersCompute(int vertices, int commands, int dynamicVertices, int tiles) {
        return vertices <= maxVertices() && commands <= maxCommands()
            && isWorkloadPreferred(vertices, commands, dynamicVertices, tiles);
    }

    /** Applies the SDL workload policy independently of OpenGL storage and synchronization. */
    public static boolean isWorkloadPreferred(int vertices, int commands, int dynamicVertices, int tiles) {
        return vertices >= 8192 && commands > 0 && dynamicVertices == 0 && tiles >= commands
            && 4L * vertices >= 3L * tiles * SoftwareVertexBatch.TILE_VERTICES;
    }

    public SdlSoftwareVertexTransformsImpl(RenderBackend backend, ResourceManager resources, FrameManager frames,
                                           IntConsumer contentsWritten, IntConsumer deleteBuffer) {
        super(backend, InstanceUploadBuffer.DEFAULT_CAPACITY, 65535);
        this.resources = resources;
        this.frames = frames;
        this.contentsWritten = contentsWritten;
        this.deleteBuffer = deleteBuffer;
    }

    @Override
    protected void uploadStatic(ByteBuffer data, int[] dirtyOffsets, int[] dirtyLengths, int dirtyCount) {
        if (buffers[0] == 0 || data.remaining() > staticCapacity) {
            if (buffers[0] != 0) deleteBuffer.accept(buffers[0]);
            staticCapacity = grownCapacity(staticCapacity, data.remaining());
            buffers[0] = create(staticCapacity, SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_READ);
            uploadStaticRange(data, 0);
        } else {
            for (int range = 0; range < dirtyCount; range++) {
                final int offset = dirtyOffsets[range];
                data.limit(offset + dirtyLengths[range]).position(offset);
                uploadStaticRange(data, offset);
            }
        }
        contentsWritten.accept(buffers[0]);
    }

    private void uploadStaticRange(ByteBuffer data, int offset) {
        // Retired ranges are reused only after endFrame, so current-frame reads never overlap these writes.
        if (!resources.arenaUpload(data, resources.getBufferHandle(buffers[0]), offset, false)) {
            throw new IllegalStateException("Could not upload software transform static sources");
        }
    }

    @Override
    protected void uploadInputs(ByteBuffer dynamicData, ByteBuffer commandData, ByteBuffer tileData, int outputBytes) {
        offsets[1] = dynamic.upload(dynamicData, Integer.BYTES);
        offsets[2] = commands.upload(commandData, Integer.BYTES);
        offsets[3] = tiles.upload(tileData, Long.BYTES);
        buffers[1] = dynamic.bufferId();
        buffers[2] = commands.bufferId();
        buffers[3] = tiles.bufferId();
        if (buffers[4] == 0 || outputBytes > outputCapacity) {
            if (buffers[4] != 0) deleteBuffer.accept(buffers[4]);
            outputCapacity = grownCapacity(outputCapacity, outputBytes);
            buffers[4] = create(outputCapacity, SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_WRITE | SDL_GPU_BUFFERUSAGE_VERTEX);
        }
        offsets[4] = 0;
        advanceOutputEpoch();
        resources.flushUploadArena();
    }

    private int create(int bytes, int usage) {
        final int id = resources.genBuffer();
        resources.recordBufferGlParams(id, GL15.GL_STREAM_DRAW, BufferParams.MUTABLE_STORE);
        if (resources.createBuffer(id, usage, bytes) == 0) {
            deleteBuffer.accept(id);
            throw new IllegalStateException("Could not create software transform buffer");
        }
        return id;
    }

    @Override
    protected void outputPrepared() { contentsWritten.accept(buffers[4]); }

    @Override
    protected long gpuAllocatedBytes() {
        return (long) staticCapacity + outputCapacity + dynamic.capacity + commands.capacity + tiles.capacity;
    }

    @Override
    protected void endStorageFrame() {
        dynamic.endFrame();
        commands.endFrame();
        tiles.endFrame();
    }

    @Override
    protected void destroyStorage() {
        dynamic.destroy();
        commands.destroy();
        tiles.destroy();
        if (buffers[0] != 0) deleteBuffer.accept(buffers[0]);
        if (buffers[4] != 0) deleteBuffer.accept(buffers[4]);
    }

    private final class UploadRange {
        private InstanceUploadBuffer buffer;
        private int capacity;

        long upload(ByteBuffer bytes, int alignment) {
            if (buffer == null || bytes.remaining() > capacity) {
                if (buffer != null) buffer.destroy();
                capacity = grownCapacity(capacity, bytes.remaining());
                buffer = new SdlInstanceUploadBufferImpl(resources, frames, capacity,
                    SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_READ, contentsWritten, deleteBuffer);
            }
            final long offset = buffer.reserve(bytes.remaining(), alignment);
            if (offset < 0) throw new IllegalStateException("Software transform input exceeds the upload capacity");
            MemoryUtilities.memCopy(MemoryUtilities.memAddress(bytes), buffer.address(offset), bytes.remaining());
            buffer.commit(offset, bytes.remaining());
            return offset;
        }

        int bufferId() { return buffer.getBufferId(); }
        void endFrame() { if (buffer != null) buffer.endFrame(); }
        void destroy() { if (buffer != null) buffer.destroy(); }
    }
}

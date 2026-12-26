package com.gtnewhorizons.angelica.sdlgpu.compute;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.PipelineApplier;
import com.gtnewhorizons.angelica.sdlgpu.resource.FBOClearTracker;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager;
import com.gtnewhorizons.angelica.sdlgpu.sampler.SamplerLookup;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager.ProgramObject;
import com.gtnewhorizons.angelica.sdlgpu.shader.geometry.GeometryPrimitives.Batch;
import com.gtnewhorizons.angelica.sdlgpu.shader.geometry.GeometryProgram;
import com.gtnewhorizons.angelica.sdlgpu.shader.geometry.GeometryShaderCompiler.Plan;
import com.gtnewhorizons.angelica.sdlgpu.shader.geometry.GeometryVertexCompiler;
import com.gtnewhorizons.angelica.sdlgpu.shader.geometry.GeometryVertexCompiler.Metadata;
import com.gtnewhorizons.angelica.spirv.transform.SamplerOverflow;
import org.lwjgl.opengl.GL11;
import org.lwjgl.util.spvc.Spv;

import java.nio.ByteBuffer;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.IntConsumer;

import static org.lwjgl.sdl.SDLGPU.SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_READ;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_WRITE;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_BUFFERUSAGE_GRAPHICS_STORAGE_READ;

/** Executes the original vertex and geometry stages before the host draws their expanded list. */
public final class GeometryDispatcher implements AutoCloseable {
    /** Issues the raster draw while its vertex-stage SSBO is bound. */
    @FunctionalInterface
    public interface RasterDraw {
        /** Draws a non-indexed list starting at zero, with one instance. */
        void draw(int vertexCount);
    }

    /** Reads GPU bytes after submitting preceding commands in the draw's context. */
    @FunctionalInterface
    public interface BufferReadback {
        /** Writes size bytes at the destination position and advances that position. */
        void read(long handle, int offset, int size, ByteBuffer destination);
    }

    private final FrameManager frames;
    private final ResourceManager resources;
    private final ShaderManager shaders;
    private final PipelineApplier uniforms;
    private final ComputeBinder compute;
    private final FBOClearTracker clears;
    private final Map<ContextState, Scratch> workspaces = new IdentityHashMap<>();
    private final Map<ProgramObject, Boolean> lengthQueries = new WeakHashMap<>();
    private IntConsumer bufferWritten;
    private BufferReadback bufferReadback;

    public GeometryDispatcher(FrameManager frames, ResourceManager resources, ShaderManager shaders,
                              PipelineApplier uniforms, ComputeBinder compute) {
        this.frames = frames;
        this.resources = resources;
        this.shaders = shaders;
        this.uniforms = uniforms;
        this.compute = compute;
        this.clears = new FBOClearTracker(frames, resources);
        this.bufferWritten = resources::markBufferContentsDefined;
    }

    /** Invalidates host readback snapshots when a user SSBO is written by an emulated stage. */
    public void setBufferWrittenListener(IntConsumer listener) { bufferWritten = listener; }

    public void setBufferReadback(BufferReadback reader) { bufferReadback = reader; }

    private void read(long handle, int offset, int size, ByteBuffer destination) {
        if (bufferReadback == null) throw new IllegalStateException("Geometry buffer readback is unavailable");
        int end = Math.addExact(destination.position(), size);
        bufferReadback.read(handle, offset, size, destination);
        if (destination.position() != end) throw new IllegalStateException("Incomplete geometry buffer readback");
    }

    private synchronized Scratch workspace(ContextState state) {
        return workspaces.computeIfAbsent(state, ignored -> new Scratch());
    }

    public void dispatch(ContextState st, GeometryProgram geometry, Batch batch, int instances, int baseInstance,
                         int baseVertex, int drawId, RasterDraw raster) {
        int unique = batch.vertexIds().length;
        if (unique == 0 || instances == 0) return;
        Plan plan = geometry.plan();
        int arity = plan.inputTopology().vertices();
        int[] corners = batch.corners();
        if (instances < 0 || corners.length % arity != 0) throw new IllegalArgumentException("Invalid geometry batch");
        for (int corner : corners)
            if (corner < 0 || corner >= unique) throw new IllegalArgumentException("Invalid GS corner " + corner);
        int primitives = corners.length / arity;
        int invocations = Math.multiplyExact(Math.multiplyExact(primitives, instances), plan.invocations());
        int slots = Math.multiplyExact(invocations, plan.slotsPerPrimitive());
        int recordCount = Math.multiplyExact(unique, instances);
        int recordBytes = Math.multiplyExact(recordCount, plan.inputRecord().stride());
        int vertexGroups = Math.ceilDiv(recordCount, GeometryVertexCompiler.LOCAL_SIZE);
        int groupsX = Math.min(vertexGroups, InvocationDispatch.MAX_GROUPS_PER_DISPATCH);
        int outputBytes = Math.multiplyExact(slots, plan.outputRecord().stride());
        int indexBytes = Math.multiplyExact(Math.multiplyExact(corners.length, instances), Integer.BYTES);
        ProgramObject graphics = st.boundProgramObj;
        int graphicsId = st.boundProgram;
        ProgramObject vs = internalProgram(geometry.vertexComputeProgram());
        ProgramObject gs = internalProgram(geometry.computeProgram());
        if (graphics == null) throw new IllegalStateException("Geometry draw requires a linked graphics program");

        frames.endRenderPassIfActive(FrameManager.PASS_END_COMPUTE);
        resources.flushUploadArena();
        uniforms.flushUniformBlocks(st);
        Scratch scratch = workspace(st);
        int metadataBytes = Metadata.byteSize(unique);
        ByteBuffer staging = scratch.staging(Math.max(metadataBytes, indexBytes)).clear();
        Metadata metadata = new Metadata(staging, unique, instances, 0, baseVertex, baseInstance, drawId, groupsX, batch.vertexIds());
        GeometryVertexInputs inputs = new GeometryVertexInputs(st, graphics, resources, metadata, batch.vertexIds(), instances, baseInstance);
        int metadataBuffer = scratch.metadata.reserve(metadataBytes);
        int fetch = scratch.fetch.reserve(inputs.bytes);
        int records = scratch.records.reserve(recordBytes);
        int indices = scratch.indices.reserve(Math.max(Integer.BYTES, indexBytes));
        int output = scratch.output.reserve(Math.max(Integer.BYTES, outputBytes));
        long copyPass = frames.ensureCopyPass();
        if (copyPass == 0) throw new IllegalStateException("No copy pass for geometry inputs");
        resources.uploadToBuffer(copyPass, metadata.bytes(), resources.getBufferHandle(metadataBuffer), 0, true);
        inputs.copy(st, copyPass, resources.getBufferHandle(fetch));
        if (indexBytes != 0) {
            staging.clear().limit(indexBytes);
            staging.asIntBuffer().put(corners);
            staging.position(corners.length * Integer.BYTES);
            for (int instance = 1; instance < instances; instance++) {
                int first = instance * unique;
                for (int corner : corners) staging.putInt(first + corner);
            }
            resources.uploadToBuffer(copyPass, staging.flip(), resources.getBufferHandle(indices), 0, true);
        }
        frames.endCopyPassIfActive();
        try {
            try (var bindings = new GeometryStorageBindings(st, frames, resources, this::read)) {
                bindings.bind(geometry.vertexBindings().metadataBinding(), metadataBuffer);
                bindings.bind(geometry.vertexBindings().vertexBinding(), fetch);
                bindings.bind(geometry.vertexBindings().outputBinding(), records);
                beginStage(st, geometry, geometry.vertexComputeProgram(), vs, bindings);
                long pass = beginPass(st, bindings);
                try {
                    compute.dispatchInBatch(pass, groupsX, Math.ceilDiv(vertexGroups, groupsX), 1);
                } finally {
                    compute.endBatchedComputeDispatch(pass);
                }
                bindings.writeBack(bufferWritten);
            }
            if (primitives == 0) return;
            try (var bindings = new GeometryStorageBindings(st, frames, resources, this::read)) {
                bindings.bind(geometry.bindings().inputBinding(), records);
                bindings.bind(geometry.bindings().indexBinding(), indices);
                bindings.bind(geometry.bindings().outputBinding(), output);
                beginStage(st, geometry, geometry.computeProgram(), gs, bindings);
                runGeometry(st, gs, plan, primitives, instances, bindings);
                bindings.writeBack(bufferWritten);
            }
        } finally {
            st.boundProgram = graphicsId;
            st.boundProgramObj = graphics;
        }
        if (slots != 0 && !st.rasterizerDiscard) {
            try (var bindings = new GeometryStorageBindings(st, frames, resources, this::read)) {
                bindings.bind(geometry.bindings().vertexBinding(), output);
                ProgramObject rasterProgram = shaders.getProgram(geometry.rasterProgram());
                bindings.prepareRaster(rasterProgram.fragmentGraphicsBindingMap.roSsboGlSlots(),
                    queriesLength(rasterProgram, rasterProgram.fragmentSpirv));
                raster.draw(slots);
            }
        }
    }

    private ProgramObject internalProgram(int id) {
        ProgramObject stage = shaders.getProgram(id);
        if (stage == null || !stage.linked || stage.sdlComputePipeline == 0)
            throw new IllegalStateException("Geometry compute program " + id + " is unavailable");
        return stage;
    }

    private void beginStage(ContextState st, GeometryProgram geometry, int id, ProgramObject stage,
                            GeometryStorageBindings bindings) {
        st.boundProgram = id;
        st.boundProgramObj = stage;
        geometry.syncUniforms(st, uniforms, id);
        if (!st.pendingColorTextures.isEmpty() || !st.pendingDepthTextures.isEmpty() || !st.pendingStencilTextures.isEmpty()) {
            var map = stage.computeBindingMap;
            for (int i = 0; i < map.samplerNames().length; i++) {
                int unit = SamplerLookup.computeUnit(stage, map, i);
                int texture = st.boundTextureAt(unit, stage.computeSamplerTargets[i]);
                clears.materializePendingClearForTexture(st, resources.getTextureHandle(texture));
            }
            flushImageClears(st, stage, map.roStorageTextureNames(), map.roStorageTextureGlSlots());
            flushImageClears(st, stage, map.rwStorageTextureNames(), map.rwStorageTextureGlSlots());
        }
        bindings.prepare(stage.computeBindingMap, queriesLength(stage, stage.computeSpirv));
    }

    private synchronized boolean queriesLength(ProgramObject stage, ByteBuffer module) {
        return lengthQueries.computeIfAbsent(stage, ignored -> {
            var words = module.asIntBuffer();
            for (int i = 5; i < words.limit(); i += words.get(i) >>> 16)
                if ((words.get(i) & 0xffff) == Spv.SpvOpArrayLength) return true;
            return false;
        });
    }

    private void flushImageClears(ContextState st, ProgramObject stage, String[] names, int[] slots) {
        for (int i = 0; i < slots.length; i++) {
            final int texture;
            if (SamplerOverflow.isMoved(names[i])) {
                texture = st.boundTexture(ComputeImageBindings.movedSamplerUnit(stage, i), GL11.GL_TEXTURE_2D);
            } else {
                int unit = ComputeImageBindings.unit(stage.imageTextureUnits, names, slots, i, ContextState.MAX_IMAGE_UNITS);
                texture = st.boundStorageTextureByUnit[unit];
            }
            clears.materializePendingClearForTexture(st, resources.getTextureHandle(texture));
        }
    }

    private long beginPass(ContextState st, GeometryStorageBindings bindings) {
        long pass = compute.beginComputePassWithUniformBlocks(st, bindings.uniformBlocks, bindings.aliases);
        if (pass == 0) throw new IllegalStateException("Failed to bind geometry compute program " + st.boundProgram);
        return pass;
    }

    private void runGeometry(ContextState st, ProgramObject gs, Plan plan, int count, int instances, GeometryStorageBindings bindings) {
        if (plan.firstProvokingUniform() != null)
            integer(st, gs.nameToLocation.getInt(plan.firstProvokingUniform()), st.firstProvoking ? 1 : 0);
        integer(st, gs.nameToLocation.getInt(plan.primitiveCountUniform()), count);
        int primitiveBase = gs.nameToLocation.getInt(plan.primitiveBaseUniform());
        int instanceBase = gs.nameToLocation.getInt(plan.instanceBaseUniform());
        final int limit = InvocationDispatch.MAX_GROUPS_PER_DISPATCH;
        long pass = beginPass(st, bindings);
        try {
            for (int y = 0; y < instances;) {
                int height = Math.min(instances - y, limit);
                integer(st, instanceBase, y);
                for (int x = 0; x < count;) {
                    int width = Math.min(count - x, limit);
                    integer(st, primitiveBase, x);
                    compute.pushPendingComputeUniforms(st, bindings.uniformBlocks);
                    compute.dispatchInBatch(pass, width, height, plan.invocations());
                    x += width;
                }
                y += height;
            }
        } finally {
            compute.endBatchedComputeDispatch(pass);
        }
    }

    private void integer(ContextState st, int location, int bits) {
        if (location < 0) return;
        float[] value = uniforms.reuseOrAlloc(st, location, 1);
        value[0] = Float.intBitsToFloat(bits);
        uniforms.putUniform(st, location, value);
    }

    private final class Buffer {
        final int usage;
        int id;
        int capacity;
        Buffer(int usage) { this.usage = usage; }

        int reserve(int bytes) {
            if (id != 0 && capacity >= bytes) return id;
            int next = resources.genBuffer();
            int nextCapacity = grow(capacity, bytes);
            if (resources.createBuffer(next, usage, nextCapacity) == 0)
                throw new IllegalStateException("Could not allocate " + nextCapacity + " geometry buffer bytes");
            if (id != 0) resources.deleteBuffer(id);
            id = next;
            capacity = nextCapacity;
            return next;
        }

        void release() { if (id != 0) resources.deleteBuffer(id); }
    }

    private static int grow(int capacity, int bytes) {
        return (int) Math.max(bytes, Math.min(Integer.MAX_VALUE, capacity + capacity / 2L));
    }

    private final class Scratch {
        final Buffer metadata = new Buffer(SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_READ);
        final Buffer fetch = new Buffer(SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_READ);
        final Buffer indices = new Buffer(SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_READ);
        final Buffer records = new Buffer(SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_READ | SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_WRITE);
        final Buffer output = new Buffer(SDL_GPU_BUFFERUSAGE_GRAPHICS_STORAGE_READ | SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_WRITE);
        ByteBuffer staging;
        ByteBuffer staging(int bytes) {
            if (staging == null || staging.capacity() < bytes) {
                ByteBuffer next = MemoryUtilities.memAlloc(grow(staging == null ? 0 : staging.capacity(), bytes));
                if (staging != null) MemoryUtilities.memFree(staging);
                staging = next;
            }
            return staging;
        }
        void close() {
            metadata.release();
            fetch.release();
            indices.release();
            records.release();
            output.release();
            if (staging != null) MemoryUtilities.memFree(staging);
        }
    }

    @Override
    public synchronized void close() {
        for (Scratch scratch : workspaces.values()) scratch.close();
        workspaces.clear();
        lengthQueries.clear();
    }
}

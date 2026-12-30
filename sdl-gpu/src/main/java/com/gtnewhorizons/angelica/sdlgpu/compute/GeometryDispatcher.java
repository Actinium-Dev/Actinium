package com.gtnewhorizons.angelica.sdlgpu.compute;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.debug.GLSMDebug;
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
import com.gtnewhorizons.angelica.sdlgpu.shader.geometry.TessellationShaderCompiler;
import com.gtnewhorizons.angelica.spirv.transform.SamplerOverflow;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.GL11;
import org.lwjgl.sdl.SDL_GPUBufferLocation;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.spvc.Spv;

import java.nio.ByteBuffer;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.IntConsumer;

import static org.lwjgl.sdl.SDLGPU.SDL_CopyGPUBufferToBuffer;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_READ;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_WRITE;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_BUFFERUSAGE_GRAPHICS_STORAGE_READ;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_BUFFERUSAGE_INDEX;

/** Runs vertex, tessellation and geometry shaders on the compute queue before rasterization. */
public final class GeometryDispatcher implements AutoCloseable {
    // SDL uses VK_WHOLE_SIZE for storage descriptors. Vulkan guarantees a 128 MiB range.
    private static final int STORAGE_RANGE = 128 << 20;
    private static final int PATCH_HEADER_BYTES = 4 * Integer.BYTES;
    private static final int RECORD_USAGE = SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_READ | SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_WRITE;
    private static final Logger LOG = LogManager.getLogger("Actinium-SDLGPU");

    /** Issues the raster draw while its vertex-stage SSBO is bound. */
    @FunctionalInterface
    public interface RasterDraw {
        /** Draws a list from zero with one instance. A nonzero buffer contains 32-bit indices. */
        void draw(int count, long indexBuffer);
    }

    private final int storageRange;
    private final FrameManager frames;
    private final ResourceManager resources;
    private final ShaderManager shaders;
    private final PipelineApplier uniforms;
    private final ComputeBinder compute;
    private final FBOClearTracker clears;
    private final Map<ContextState, Scratch> workspaces = new IdentityHashMap<>();
    private final Map<ProgramObject, Boolean> lengthQueries = new WeakHashMap<>();
    private IntConsumer bufferWritten;

    public GeometryDispatcher(FrameManager frames, ResourceManager resources, ShaderManager shaders,
                              PipelineApplier uniforms, ComputeBinder compute) {
        this(frames, resources, shaders, uniforms, compute, STORAGE_RANGE);
    }

    GeometryDispatcher(FrameManager frames, ResourceManager resources, ShaderManager shaders,
                       PipelineApplier uniforms, ComputeBinder compute, int storageRange) {
        if (storageRange < Metadata.byteSize(1) || storageRange > STORAGE_RANGE)
            throw new IllegalArgumentException("Invalid geometry storage range " + storageRange);
        this.storageRange = storageRange;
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

    private synchronized Scratch workspace(ContextState state) {
        return workspaces.computeIfAbsent(state, ignored -> new Scratch());
    }

    public void dispatch(ContextState st, GeometryProgram geometry, Batch batch, int instances, int baseInstance,
                         int baseVertex, int drawId, RasterDraw raster) {
        dispatch(st, geometry, batch, instances, baseInstance, baseVertex, drawId, 0, raster);
    }

    public void dispatch(ContextState st, GeometryProgram geometry, Batch batch, int instances, int baseInstance,
                         int baseVertex, int drawId, int directArity, RasterDraw raster) {
        int unique = batch.vertexIds().length;
        if (unique == 0 || instances == 0) return;
        Plan plan = geometry.plan();
        boolean patches = geometry.tessellation() != null;
        int arity = patches ? st.patchVertices : geometry.vertexOnly() ? directArity : plan.inputTopology().vertices();
        int[] corners = batch.corners();
        if (instances < 0 || corners.length % arity != 0) throw new IllegalArgumentException("Invalid geometry batch");
        for (int corner : corners)
            if (corner < 0 || corner >= unique) throw new IllegalArgumentException("Invalid GS corner " + corner);
        int primitives = corners.length / arity;
        int stride = geometry.vertexRecord().stride();
        int pageSize = Math.min(storageRange / stride, (storageRange - Metadata.byteSize(0)) / Integer.BYTES);
        int primitiveLimit = (storageRange - (patches ? PATCH_HEADER_BYTES : 0)) / (arity * Integer.BYTES);
        if (geometry.controlProgram() != 0) {
            int controlBytes = Math.max(geometry.tessellation().controlRecord().stride(), TessellationBatch.LEVEL_BYTES);
            primitiveLimit = Math.min(primitiveLimit, storageRange / controlBytes);
        } else if (!patches && !geometry.vertexOnly()) {
            primitiveLimit = Math.min(primitiveLimit, geometryLimit(plan));
        }
        if (unique > pageSize) primitiveLimit = Math.min(primitiveLimit, pageSize / arity);
        if (pageSize == 0 || primitiveLimit == 0)
            throw new IllegalArgumentException("A geometry primitive exceeds the storage buffer range");
        int instanceLimit = pageSize / unique;
        if (primitives != 0) instanceLimit = Math.min(instanceLimit, primitiveLimit / primitives);
        instanceLimit = Math.max(1, instanceLimit);
        ProgramObject graphics = st.boundProgramObj;
        int graphicsId = st.boundProgram;
        ProgramObject vs = internalProgram(geometry.vertexComputeProgram());
        if (graphics == null) throw new IllegalStateException("Geometry draw requires a linked graphics program");
        var skipped = st.rasterizerDiscard ? shaders.getProgram(geometry.rasterProgram()).fragmentBlocks : null;
        if (!graphics.uniformBlocks.validRanges(st, frames, skipped)) return;

        frames.endRenderPassIfActive(FrameManager.PASS_END_COMPUTE);
        resources.flushUploadArena();
        uniforms.flushUniformBlocks(st);
        Scratch scratch = workspace(st);
        // Pages retain VS results across strips, repeated indices and patch boundaries. Replaying a shared
        // vertex for every primitive window would duplicate shader storage writes.
        Buffer[] pages = unique > pageSize && primitives != 0 ? new Buffer[Math.ceilDiv(unique, pageSize)] : null;
        try {
            for (int instance = 0; instance < instances;) {
                int height = Math.min(instanceLimit, instances - instance);
                if (pages == null && primitives != 0) {
                    uploadIndices(scratch, batch, null, pageSize, stride, arity, patches, 0,
                        Math.min(primitives, primitiveLimit), height);
                }
                for (int start = 0, page = 0; start < unique; page++) {
                    int count = Math.min(pageSize, unique - start);
                    if (pages != null && pages[page] == null) pages[page] = new Buffer(RECORD_USAGE);
                    int records = (pages == null ? scratch.records : pages[page]).reserve(count * height * stride);
                    replayVertices(st, graphics, vs, scratch, records, batch.vertexIds(), start, count,
                        instance, height, baseVertex, baseInstance, drawId);
                    start += count;
                }
                for (int first = 0; first < primitives;) {
                    int count = Math.min(primitiveLimit, primitives - first);
                    if (pages != null || first != 0) {
                        uploadIndices(scratch, batch, pages, pageSize, stride, arity, patches, first, count, height);
                        frames.endCopyPassIfActive();
                    }
                    if (patches) {
                        tessellate(st, graphics, graphicsId, scratch, primitives, first, count * height, raster);
                    } else if (geometry.vertexOnly()) {
                        if (plan.primitiveCountUniform() != null) {
                            st.boundProgram = geometry.rasterProgram();
                            var fragment = shaders.getProgram(st.boundProgram);
                            st.boundProgramObj = fragment;
                            integer(st, fragment.nameToLocation.getInt(plan.primitiveCountUniform()), primitives);
                            integer(st, fragment.nameToLocation.getInt(plan.primitiveOffsetUniform()), first);
                        }
                        st.boundProgram = graphicsId;
                        st.boundProgramObj = graphics;
                        draw(st, geometry, scratch.records.id, count * height * arity, resources.getBufferHandle(scratch.indices.id), raster);
                    } else {
                        int slots = geometryStage(st, geometry, scratch, scratch.records.id, scratch.indices.id,
                            first, count, height);
                        st.boundProgram = graphicsId;
                        st.boundProgramObj = graphics;
                        draw(st, geometry, scratch.output.id, slots, 0, raster);
                    }
                    first += count;
                }
                instance += height;
            }
        } finally {
            st.boundProgram = graphicsId;
            st.boundProgramObj = graphics;
            if (pages != null) {
                for (Buffer page : pages) if (page != null) page.release();
            }
        }
    }

    private int geometryLimit(Plan plan) {
        long bytes = geometryBytes(plan);
        if (bytes > storageRange) throw new IllegalArgumentException("A GS primitive exceeds the storage buffer range");
        return bytes == 0 ? Integer.MAX_VALUE : (int) (storageRange / bytes);
    }

    private static long geometryBytes(Plan plan) {
        return Math.multiplyExact((long) plan.slotsPerPrimitive() * plan.invocations(), plan.outputRecord().stride());
    }

    private void replayVertices(ContextState st, ProgramObject graphics, ProgramObject vs, Scratch scratch, int records,
                                int[] ids, int start, int vertices, int instance, int instances,
                                int baseVertex, int baseInstance, int drawId) {
        GeometryProgram geometry = graphics.geometry;
        int vertexLimit = vertices;
        for (int first = 0; first < vertices * instances;) {
            int offset = first % vertices;
            int count = Math.min(vertexLimit, vertices - offset);
            int firstInstance = instance + first / vertices;
            int height = count == vertices ? instances - first / vertices : 1;
            int groups;
            Metadata metadata;
            GeometryVertexInputs inputs;
            // Sparse indices or a wide interleaved VAO can exceed the binding limit before the VS result does.
            while (true) {
                groups = Math.ceilDiv(count * height, GeometryVertexCompiler.LOCAL_SIZE);
                int width = Math.min(groups, InvocationDispatch.MAX_GROUPS_PER_DISPATCH);
                metadata = new Metadata(scratch.staging(Metadata.byteSize(count)).clear(), count, height, 0,
                    baseVertex, baseInstance, drawId, width, ids, start + offset, firstInstance, first);
                inputs = new GeometryVertexInputs(st, graphics, resources, metadata, ids, start + offset,
                    count, firstInstance, height, baseInstance, storageRange);
                if (inputs.bytes <= storageRange) break;
                if (height > 1) height /= 2;
                else if (count > 1) count /= 2;
                else throw new IllegalArgumentException("A vertex exceeds the storage buffer range");
            }
            ByteBuffer descriptors = metadata.bytes();
            int metadataBuffer = scratch.metadata.reserve(descriptors.remaining());
            int fetch = scratch.fetch.reserve(Math.toIntExact(inputs.bytes));
            long pass = copyPass();
            resources.uploadToBuffer(pass, descriptors, resources.getBufferHandle(metadataBuffer), 0, true);
            inputs.copy(st, pass, resources.getBufferHandle(fetch));
            frames.endCopyPassIfActive();
            try (var bindings = new GeometryStorageBindings(st, frames, resources)) {
                bindings.bind(geometry.vertexBindings().metadataBinding(), metadataBuffer);
                bindings.bind(geometry.vertexBindings().vertexBinding(), fetch);
                bindings.bind(geometry.vertexBindings().outputBinding(), records);
                beginStage(st, geometry, geometry.vertexComputeProgram(), vs, bindings);
                dispatchGroups(st, bindings, groups);
            }
            vertexLimit = Math.min(vertices, count * 2);
            first += count * height;
        }
    }

    private long copyPass() {
        long pass = frames.ensureCopyPass();
        if (pass == 0) throw new IllegalStateException("No copy pass for geometry inputs");
        return pass;
    }

    private void uploadIndices(Scratch scratch, Batch batch, Buffer[] pages, int pageSize, int stride,
                               int arity, boolean patches, int first, int count, int instances) {
        int total = count * instances;
        int indexBytes = (patches ? PATCH_HEADER_BYTES : 0) + total * arity * Integer.BYTES;
        int indices = scratch.indices.reserve(indexBytes);
        ByteBuffer staging = scratch.staging(indexBytes).clear().limit(indexBytes);
        int[] corners = batch.corners();
        if (patches) staging.putInt(arity).putInt(total).putInt(corners.length / arity).putInt(first);
        long pass = copyPass();
        if (pages == null) {
            staging.asIntBuffer().put(corners, first * arity, count * arity);
            staging.position(staging.position() + count * arity * Integer.BYTES);
            for (int instance = 1; instance < instances; instance++) {
                int base = instance * batch.vertexIds().length;
                for (int corner : corners) staging.putInt(base + corner);
            }
        } else {
            int length = count * arity;
            int records = scratch.records.reserve(length * stride);
            int start = first * arity;
            int base = gather(pass, pages, pageSize, stride, corners, start, length, resources.getBufferHandle(records));
            for (int i = 0; i < length; i++) staging.putInt(base < 0 ? i : corners[start + i] - base);
        }
        resources.uploadToBuffer(pass, staging.flip(), resources.getBufferHandle(indices), 0, true);
    }

    /** Returns the first copied ordinal, or -1 when sparse corners were packed in draw order. */
    private int gather(long pass, Buffer[] pages, int pageSize, int stride, int[] corners,
                       int start, int count, long destination) {
        int min = corners[start], max = min;
        for (int i = 1; i < count; i++) {
            min = Math.min(min, corners[start + i]);
            max = Math.max(max, corners[start + i]);
        }
        // For strips and fans with a dense span, a page copy preserves shared vertices and their indices.
        boolean dense = max - min < count;
        int records = dense ? max - min + 1 : count;
        int copies = 0;
        try (var stack = MemoryStack.stackPush()) {
            var src = SDL_GPUBufferLocation.calloc(stack);
            var dst = SDL_GPUBufferLocation.calloc(stack).buffer(destination);
            for (int i = 0; i < records;) {
                int corner = dense ? min + i : corners[start + i];
                int local = corner % pageSize;
                int limit = Math.min(records - i, pageSize - local);
                int run = dense ? limit : 1;
                while (run < limit && corners[start + i + run] == corner + run) run++;
                src.buffer(resources.getBufferHandle(pages[corner / pageSize].id)).offset(local * stride);
                dst.offset(i * stride);
                SDL_CopyGPUBufferToBuffer(pass, src, dst, run * stride, false);
                copies++;
                i += run;
            }
        }
        if (GLSMDebug.isEnabled() && GLSMDebug.shouldLogDrawDiagnostics()) {
            LOG.info("[IrisGeometry] firstCorner={} corners={} copiedRecords={} copyBytes={} copyCommands={} rangeBytes={}",
                start, count, records, records * stride, copies, storageRange);
        }
        return dense ? min : -1;
    }

    private void tessellate(ContextState st, ProgramObject graphics, int graphicsId, Scratch scratch,
                            int perInstance, int firstPatch, int count, RasterDraw raster) {
        var geometry = graphics.geometry;
        var plan = geometry.tessellation();
        var slots = geometry.patchBindings();
        int records = scratch.records.id;
        int indices = scratch.indices.id;
        ByteBuffer levels = null;
        boolean debug = GLSMDebug.isEnabled() && GLSMDebug.shouldLogDrawDiagnostics();
        long readNs = 0;
        if (geometry.controlProgram() != 0) {
            int control = scratch.control.reserve(Math.multiplyExact(count, plan.controlRecord().stride()));
            int levelBytes = Math.multiplyExact(count, TessellationBatch.LEVEL_BYTES);
            int factors = scratch.factors.reserve(levelBytes);
            try (var bindings = new GeometryStorageBindings(st, frames, resources)) {
                bindings.bind(slots.a(), records);
                bindings.bind(slots.b(), indices);
                bindings.bind(slots.c(), control);
                bindings.bind(slots.d(), factors);
                int id = geometry.controlProgram();
                beginStage(st, geometry, id, internalProgram(id), bindings);
                dispatchGroups(st, bindings, count);
            }
            records = control;
            indices = factors;
            // The domain depends on the actual TCS results, including texture and SSBO reads.
            levels = scratch.staging(levelBytes).clear().limit(levelBytes);
            long start = debug ? System.nanoTime() : 0;
            frames.readBuffer(resources.getBufferHandle(factors), 0, levelBytes, levels);
            if (debug) readNs = System.nanoTime() - start;
            levels.flip();
        }

        Plan rasterPlan = geometry.plan();
        boolean hasGeometry = geometry.computeProgram() != 0;
        int stride = (hasGeometry ? rasterPlan.inputRecord() : rasterPlan.outputRecord()).stride();
        long geometryBytes = hasGeometry ? geometryBytes(rasterPlan) : 0;
        int geometryLimit = hasGeometry ? geometryLimit(rasterPlan) : 0;
        boolean rotate = !hasGeometry && !st.firstProvoking && graphics.fragment.reflection.hasFlatInputs();
        TessellationBatch batch = scratch.batch;
        for (int patch = 0; patch < count;) {
            int first = patch;
            long start = debug ? System.nanoTime() : 0;
            patch = batch.fill(st, plan.domain(), levels, first, count, perInstance, firstPatch, stride, geometryBytes, rotate);
            if (debug) {
                LOG.info("[IrisTessellation] program={} domain={} firstPatch={} patches={} generatedMeshes={} vertices={} indices={} "
                        + "levelReadBytes={} levelReadNs={} meshNs={}", graphicsId, plan.domain(), firstPatch + first, patch - first,
                    batch.generated(), batch.vertices(), batch.corners(), first == 0 && levels != null ? levels.remaining() : 0,
                    first == 0 ? readNs : 0, System.nanoTime() - start);
            }
            if (batch.corners() == 0) continue;
            int params = scratch.metadata.reserve(batch.coordinates().remaining());
            int elements = scratch.elements.reserve(batch.indices().remaining());
            int result = (hasGeometry ? scratch.evaluated : scratch.output).reserve(Math.multiplyExact(batch.vertices(), stride));
            frames.endRenderPassIfActive(FrameManager.PASS_END_COMPUTE);
            long copy = frames.ensureCopyPass();
            if (copy == 0) throw new IllegalStateException("No copy pass for tessellation coordinates");
            resources.uploadToBuffer(copy, batch.coordinates(), resources.getBufferHandle(params), 0, true);
            resources.uploadToBuffer(copy, batch.indices(), resources.getBufferHandle(elements), 0, true);
            frames.endCopyPassIfActive();
            try (var bindings = new GeometryStorageBindings(st, frames, resources)) {
                bindings.bind(slots.a(), records);
                bindings.bind(slots.b(), indices);
                bindings.bind(slots.c(), params);
                bindings.bind(slots.d(), result);
                int id = geometry.evaluationProgram();
                beginStage(st, geometry, id, internalProgram(id), bindings);
                dispatchGroups(st, bindings, Math.ceilDiv(batch.vertices(), TessellationShaderCompiler.LOCAL_SIZE));
            }
            int corners = batch.corners();
            if (hasGeometry) {
                int primitives = corners / plan.domain().primitiveVertices();
                for (int offset = 0; offset < primitives;) {
                    int size = Math.min(geometryLimit, primitives - offset);
                    frames.endRenderPassIfActive(FrameManager.PASS_END_COMPUTE);
                    int output = geometryStage(st, geometry, scratch, result, elements, offset, size, 1);
                    st.boundProgram = graphicsId;
                    st.boundProgramObj = graphics;
                    draw(st, geometry, scratch.output.id, output, 0, raster);
                    offset += size;
                }
            } else {
                st.boundProgram = graphicsId;
                st.boundProgramObj = graphics;
                draw(st, geometry, scratch.output.id, corners, resources.getBufferHandle(elements), raster);
            }
        }
    }

    private void dispatchGroups(ContextState st, GeometryStorageBindings bindings, int groups) {
        int width = Math.min(groups, InvocationDispatch.MAX_GROUPS_PER_DISPATCH);
        long pass = beginPass(st, bindings);
        try {
            compute.dispatchInBatch(pass, width, Math.ceilDiv(groups, width), 1);
        } finally {
            compute.endBatchedComputeDispatch(pass);
        }
        bindings.writeBack(bufferWritten);
    }

    private int geometryStage(ContextState st, GeometryProgram geometry, Scratch scratch, int records, int indices,
                              int first, int primitives, int instances) {
        Plan plan = geometry.plan();
        int invocations = Math.multiplyExact(Math.multiplyExact(primitives, instances), plan.invocations());
        int slots = Math.multiplyExact(invocations, plan.slotsPerPrimitive());
        int output = scratch.output.reserve(Math.max(Integer.BYTES, Math.multiplyExact(slots, plan.outputRecord().stride())));
        ProgramObject gs = internalProgram(geometry.computeProgram());
        try (var bindings = new GeometryStorageBindings(st, frames, resources)) {
            bindings.bind(geometry.bindings().inputBinding(), records);
            bindings.bind(geometry.bindings().indexBinding(), indices);
            bindings.bind(geometry.bindings().outputBinding(), output);
            beginStage(st, geometry, geometry.computeProgram(), gs, bindings);
            runGeometry(st, gs, plan, first, primitives, instances, bindings);
            bindings.writeBack(bufferWritten);
        }
        return slots;
    }

    private void draw(ContextState st, GeometryProgram geometry, int output, int slots, long indexBuffer, RasterDraw raster) {
        if (slots != 0 && !st.rasterizerDiscard) {
            try (var bindings = new GeometryStorageBindings(st, frames, resources)) {
                bindings.bind(geometry.bindings().vertexBinding(), output);
                ProgramObject rasterProgram = shaders.getProgram(geometry.rasterProgram());
                bindings.prepareRaster(rasterProgram.fragmentGraphicsBindingMap.roSsboGlSlots(),
                    queriesLength(rasterProgram, rasterProgram.fragmentSpirv));
                raster.draw(slots, indexBuffer);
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
        long pass = compute.beginGeometryPass(st, bindings.aliases);
        if (pass == 0) throw new IllegalStateException("Failed to bind geometry compute program " + st.boundProgram);
        return pass;
    }

    private void runGeometry(ContextState st, ProgramObject gs, Plan plan, int first, int count, int instances,
                             GeometryStorageBindings bindings) {
        if (plan.firstProvokingUniform() != null)
            integer(st, gs.nameToLocation.getInt(plan.firstProvokingUniform()), st.firstProvoking ? 1 : 0);
        integer(st, gs.nameToLocation.getInt(plan.primitiveCountUniform()), count);
        integer(st, gs.nameToLocation.getInt(plan.primitiveOffsetUniform()), first);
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
                    compute.pushPendingComputeUniforms(st);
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
            if (bytes <= 0 || bytes > storageRange)
                throw new IllegalArgumentException("Invalid geometry storage buffer size " + bytes);
            if (id != 0 && capacity >= bytes) return id;
            int next = resources.genBuffer();
            int desired = grow(capacity, bytes);
            int nextCapacity = Math.min(storageRange, desired);
            if (resources.createBuffer(next, usage, nextCapacity) == 0)
                throw new IllegalStateException("Could not allocate " + nextCapacity + " geometry buffer bytes");
            if (desired > storageRange && GLSMDebug.isEnabled() && GLSMDebug.shouldLogDrawDiagnostics()) {
                LOG.info("[IrisGeometry] requestedBytes={} previousBytes={} growthBytes={} capacityBytes={}",
                    bytes, capacity, desired, nextCapacity);
            }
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
        final Buffer indices = new Buffer(SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_READ | SDL_GPU_BUFFERUSAGE_INDEX);
        final Buffer records = new Buffer(RECORD_USAGE | SDL_GPU_BUFFERUSAGE_GRAPHICS_STORAGE_READ);
        final Buffer control = new Buffer(RECORD_USAGE);
        final Buffer factors = new Buffer(RECORD_USAGE);
        final Buffer evaluated = new Buffer(RECORD_USAGE);
        final Buffer elements = new Buffer(SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_READ | SDL_GPU_BUFFERUSAGE_INDEX);
        final TessellationBatch batch = new TessellationBatch(storageRange);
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
            control.release();
            factors.release();
            evaluated.release();
            elements.release();
            batch.close();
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

package com.gtnewhorizons.angelica.sdlgpu.compute;

import com.gtnewhorizons.angelica.glsm.backend.VertexFetchFormat;
import com.gtnewhorizons.angelica.glsm.backend.VertexWriteReplaySetup;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureEvidence;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureStackSite;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderCaptures;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess;
import com.gtnewhorizons.angelica.glsm.texture.TextureTargets;
import com.gtnewhorizons.angelica.sdlgpu.SDLGPURenderBackend;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.PipelineApplier;
import com.gtnewhorizons.angelica.sdlgpu.resource.FormatMap;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager;
import com.gtnewhorizons.angelica.sdlgpu.resource.TextureBuffer;
import com.gtnewhorizons.angelica.sdlgpu.sampler.SamplerLookup;
import com.gtnewhorizons.angelica.sdlgpu.shader.ComputeStorageAliases;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import com.gtnewhorizons.angelica.sdlgpu.shader.UniformStaging;
import com.gtnewhorizons.angelica.spirv.link.ProgramLinker;
import com.gtnewhorizons.angelica.spirv.reflect.UboMember;
import com.gtnewhorizons.angelica.spirv.transform.BufferSamplers;
import com.gtnewhorizons.angelica.spirv.transform.SamplerOverflow;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.objects.Object2IntLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL31;
import org.lwjgl.util.spvc.Spvc;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/** Replays vertex-stage image and buffer writes on the compute queue after the graphics pass. */
public final class VertexWriteReplayer {
    private static final Logger LOG = LogManager.getLogger("Actinium-SDLGPU");

    private static final int MAX_CAPTURES = 1 << 16;
    private static final int[] COMPONENT_SIZE = { 4, 2, 1, 1, 2, 2, 4, 4, 4, 4, 4, 4 };
    private static final int FIRST_PACKED_TYPE = 9;
    private static final int PACKED_10F_11F_11F = 11;

    private static final int BGRA = 0x4000;
    private static final int NO_ELEMENT = 0x8000;
    private static final int MAX_DIVISOR = 0xFFFF;
    private static final int UNCHANGED = -1;

    private final ObjectArrayList<Capture> captures = new ObjectArrayList<>();
    private final ShaderManager shaderManager;
    private final ResourceManager resourceManager;
    private final PipelineApplier pipelineApplier;
    private final ComputeBinder computeBinder;
    private final Supplier<ContextState> state;
    private final IntConsumer bufferWritten;
    private final long[] handlesByGlSlot = new long[BufferSamplers.FIRST_BINDING + ContextState.MAX_STORAGE_BUFFERS_PER_STAGE];
    private final long[] rwHandlesByGlSlot = new long[ContextState.MAX_INDEXED_BUFFERS];
    private final long[][] samplerOverrides = new long[TextureTargets.TARGET_COUNT][ContextState.MAX_TEXTURE_UNITS];
    private final int[] savedImages = new int[ContextState.MAX_IMAGE_UNITS];
    private final int[] savedLevels = new int[ContextState.MAX_IMAGE_UNITS];
    private final int[] savedLayers = new int[ContextState.MAX_IMAGE_UNITS];
    private final boolean[] savedLayered = new boolean[ContextState.MAX_IMAGE_UNITS];
    private final int[] savedAccess = new int[ContextState.MAX_IMAGE_UNITS];
    private final int[] savedTextures = new int[ContextState.MAX_SAMPLERS + ContextState.MAX_IMAGE_UNITS];
    private final InvocationDispatch.IntUniformWriter invocationBaseWriter = (st, location, value) -> putIntVector(st, location, 1, value, 0, 0, 0);
    private int pending;
    private boolean pendingStorageWrites;
    private float[] uniformValues = new float[4096];
    private int[] uniformLengths = new int[256];
    private int uniformValueCount;
    private int uniformCount;
    private boolean flushing;
    private int uniformCursor;
    private int valueCursor;

    public void flush() {
        if (pending == 0 || flushing) return;
        flushing = true;
        final ContextState st = state.get();
        final int savedProgram = st.boundProgram;
        final ShaderManager.ProgramObject savedProgramObj = st.boundProgramObj;
        final var size = pending;
        final Object[] array = captures.elements();
        try {
            uniformCursor = 0;
            valueCursor = 0;
            int start = 0;
            while (start < size) {
                final Capture first = ((Capture) array[start]);
                final Replay replay = first.replay;
                int end = start + 1;
                while (end < size && sharesImageBindings(first, (Capture) array[end])) end++;
                replayRun(st, replay, start, end);
                start = end;
            }
        } finally {
            st.boundProgram = savedProgram;
            st.boundProgramObj = savedProgramObj;
            for (int i = 0; i < size; i++) ((Capture) array[i]).replay = null;
            pending = 0;
            pendingStorageWrites = false;
            uniformCount = 0;
            uniformValueCount = 0;
            flushing = false;
        }
    }

    private static boolean sharesImageBindings(Capture first, Capture next) {
        if (next.replay != first.replay || next.rangedStorage != first.rangedStorage
            || next.emptyStorageSlots != first.emptyStorageSlots
            || !Arrays.equals(first.imageTextures, next.imageTextures)
            || !Arrays.equals(first.packRwStorage, next.packRwStorage)) return false;
        // A sampler entering or leaving a writable image changes both the pipeline and its storage view.
        for (int i = 0; i < first.samplerTextures.length; i++) {
            if (first.samplerTextures[i] == next.samplerTextures[i]) continue;
            // A sampler moved to read-only storage needs a new view when the compute pass begins.
            if (first.replay.samplers[i].moved) return false;
            for (int j = 0; j < first.replay.setup.writtenImageCount(); j++) {
                final int image = first.imageTextures[j];
                if (image != 0 && (image == first.samplerTextures[i] || image == next.samplerTextures[i])) return false;
            }
        }
        return true;
    }

    private void replayRun(ContextState st, Replay replay, int start, int end) {
        final ShaderManager.ProgramObject twin = shaderManager.getProgram(replay.replayProgram);
        if (twin == null || !twin.linked || twin.sdlComputePipeline == 0) {
            skipUniforms(replay, start, end);
            return;
        }

        final Capture first = captures.get(start);
        final int[] imageTextures = first.imageTextures;
        final int imageCount = imageTextures.length;
        final int written = replay.setup.writtenImageCount();
        System.arraycopy(st.boundStorageTextureByUnit, 0, savedImages, 0, imageCount);
        System.arraycopy(st.boundStorageTextureLevel, 0, savedLevels, 0, imageCount);
        System.arraycopy(st.boundStorageTextureLayer, 0, savedLayers, 0, imageCount);
        System.arraycopy(st.boundStorageTextureLayered, 0, savedLayered, 0, imageCount);
        System.arraycopy(st.boundStorageTextureAccess, 0, savedAccess, 0, imageCount);
        for (int i = 0; i < replay.samplers.length; i++) {
            final SamplerBinding sampler = replay.samplers[i];
            savedTextures[i] = st.boundTextureAt(i, sampler.target);
        }
        computeBinder.setSamplerOverrides(samplerOverrides);
        try (var ranges = first.rangedStorage ? computeBinder.beginStorageBindings(st) : null) {
            if (ranges != null) {
                try {
                    // Vertex and index slots use the draw's captured handles, independent of application bindings.
                    ranges.prepareComputeRanges(twin.computeBindingMap, replay.packStorageSlots);
                } catch (IllegalArgumentException failure) {
                    st.recordError(GL11.GL_INVALID_OPERATION);
                    LOG.error("Vertex replay program {}: {}", replay.replayProgram, failure.getMessage());
                    skipUniforms(replay, start, end);
                    return;
                }
            } else {
                Arrays.fill(rwHandlesByGlSlot, 0L);
                for (int i = 0; i < replay.packRwStorageSlots.length; i++)
                    rwHandlesByGlSlot[replay.packRwStorageSlots[i]] = first.packRwStorage[i];
                computeBinder.setReadWriteStorageBufferOverrides(rwHandlesByGlSlot);
            }
            for (int i = 0; i < imageCount; i++) {
                st.boundStorageTextureByUnit[i] = imageTextures[i];
                st.boundStorageTextureLevel[i] = 0;
                st.boundStorageTextureLayer[i] = 0;
                st.boundStorageTextureLayered[i] = true;
                st.boundStorageTextureAccess[i] = imageAccess(i, written);
            }
            for (int i = start; i < end; i++) {
                for (int id : captures.get(i).samplerTextures) computeBinder.prepareTexture(st, id);
            }
            applySamplerTextures(st, replay, captures.get(start));

            st.boundProgram = replay.replayProgram;
            st.boundProgramObj = twin;
            computeBinder.setUniformBlockOverrides(first.uniformBlocks);
            final ComputeStorageAliases aliases = ranges == null ? null : ranges.aliases;
            final long pass = computeBinder.beginComputePassWithoutStorageBuffers(st, aliases, first.emptyStorageSlots);
            if (pass == 0) {
                for (int i = start; i < end; i++) applyUniforms(st, replay);
                return;
            }
            try {
                final Object[] capturesArray2 = captures.elements();
                boolean samplersBound = true;
                for (int i = start; i < end; i++) {
                    final Capture c = (Capture) capturesArray2[i];
                    if (i > start && applySamplerTextures(st, replay, c)) {
                        samplersBound = computeBinder.rebindSamplers(pass, st);
                    }
                    if (samplersBound) dispatch(st, pass, replay, c, aliases);
                    else applyUniforms(st, replay);
                }
            } finally {
                computeBinder.endBatchedComputeDispatch(pass);
            }
            if (ranges != null) ranges.writeBack(bufferWritten);
        } finally {
            computeBinder.setReadWriteStorageBufferOverrides(null);
            computeBinder.setUniformBlockOverrides(null);
            System.arraycopy(savedImages, 0, st.boundStorageTextureByUnit, 0, imageCount);
            System.arraycopy(savedLevels, 0, st.boundStorageTextureLevel, 0, imageCount);
            System.arraycopy(savedLayers, 0, st.boundStorageTextureLayer, 0, imageCount);
            System.arraycopy(savedLayered, 0, st.boundStorageTextureLayered, 0, imageCount);
            System.arraycopy(savedAccess, 0, st.boundStorageTextureAccess, 0, imageCount);
            for (int i = 0; i < replay.samplers.length; i++) {
                final SamplerBinding sampler = replay.samplers[i];
                st.bindTextureAt(i, sampler.target, savedTextures[i]);
                samplerOverrides[sampler.target][i] = 0L;
            }
            computeBinder.setSamplerOverrides(null);
        }
    }

    public VertexWriteReplayer(ShaderManager shaderManager, ResourceManager resourceManager, PipelineApplier pipelineApplier,
                               ComputeBinder computeBinder, Supplier<ContextState> state, IntConsumer bufferWritten) {
        this.shaderManager = shaderManager;
        this.resourceManager = resourceManager;
        this.pipelineApplier = pipelineApplier;
        this.computeBinder = computeBinder;
        this.state = state;
        this.bufferWritten = bufferWritten;
    }

    public void setReplay(int graphicsProgram, VertexWriteReplaySetup setup) {
        final ShaderManager.ProgramObject prog = shaderManager.getProgram(graphicsProgram);
        if (prog == null) return;
        if (setup == null) {
            prog.vertexWriteReplay = null;
            return;
        }
        if (setup.images().length > ContextState.MAX_IMAGE_UNITS) {
            LOG.warn("Vertex write replay program " + setup.replayProgram() + " uses " + setup.images().length + " images, more than the " + ContextState.MAX_IMAGE_UNITS + " image units; its writes are dropped");
            prog.vertexWriteReplay = null;
            return;
        }
        prog.vertexWriteReplay = new Replay(setup);
    }

    public void ensureImageUsage(Replay replay) {
        final IntSupplier[] images = replay.images();
        final int written = replay.setup.writtenImageCount();
        for (int i = 0; i < images.length; i++) {
            final int texture = images[i].getAsInt();
            if (texture != 0) resourceManager.ensureTextureUsage(texture, SDLGPURenderBackend.imageUsageForAccess(imageAccess(i, written)));
        }
    }

    public void capture(ContextState st, int first, int count, int instances, int indexType, long indexOffset, int baseVertex) {
        capture(st, first, count, instances, indexType, indexOffset, baseVertex, 0, 0);
    }

    public void captureIndexedIndirect(ContextState st, int type, ByteBuffer commands, int drawCount, int spacing) {
        final int elementSize = FormatMap.indexElementSize(type);
        for (int i = 0; i < drawCount; i++) {
            int offset = i * spacing;
            long indices = Integer.toUnsignedLong(commands.getInt(offset + 8)) * elementSize;
            capture(st, 0, commands.getInt(offset), commands.getInt(offset + 4), type, indices, commands.getInt(offset + 12),
                commands.getInt(offset + 16), i);
        }
    }

    public void capture(ContextState st, int first, int count, int instances, int indexType, long indexOffset, int baseVertex,
                        int baseInstance, int drawId) {
        if (count <= 0 || instances <= 0) return;
        final ShaderManager.ProgramObject graphics = st.boundProgramObj;
        final Replay replay = graphics.vertexWriteReplay;
        final ShaderManager.ProgramObject twin = shaderManager.getProgram(replay.replayProgram);
        if (twin == null || !twin.linked || twin.sdlComputePipeline == 0) return;
        if (!replay.resolve(shaderManager, graphics, twin)) return;
        if (pending == MAX_CAPTURES) {
            LOG.warn("More than " + MAX_CAPTURES + " draws to replay vertex image writes for in one render pass; the rest are dropped");
            return;
        }

        final IntSupplier[] images = replay.images();
        final Capture c = acquire();
        c.replay = replay;
        c.rangedStorage = st.usesStorageRange(replay.packStorageSlots) || st.usesStorageRange(replay.packRwStorageSlots);
        c.emptyStorageSlots = st.emptyStorageSlots(resourceManager, replay.queriedStorageSlots);
        c.baseInstance = baseInstance;
        c.drawId = drawId;
        if (c.buffers.length != replay.setup.vertexBufferCount()) c.buffers = new long[replay.setup.vertexBufferCount()];
        c.bufferCount = 0;
        if (!captureInputs(st, replay, c)) return;

        if (indexType != 0) {
            c.indexBuffer = resourceManager.getBufferHandle(st.currentVao.elementBuffer);
            c.indexSize = indexType == GL11.GL_UNSIGNED_BYTE ? 1 : indexType == GL11.GL_UNSIGNED_SHORT ? 2 : 4;
            c.indexOffset = (int) indexOffset;
            if (c.indexBuffer == 0) return;
            final long indexBytes = resourceManager.getBufferSize(st.currentVao.elementBuffer);
            c.indexCount = indexBytes <= 0 ? -1 : (int) Math.min(Math.max(0L, indexBytes - indexOffset) / c.indexSize, Integer.MAX_VALUE);
            c.restart = st.primitiveRestartEnabled && indexType != GL11.GL_UNSIGNED_BYTE;
            c.restartIndex = indexType == GL11.GL_UNSIGNED_SHORT ? st.primitiveRestartSentinel & 0xFFFF : st.primitiveRestartSentinel;
        } else {
            c.indexBuffer = 0;
            c.indexSize = 0;
            c.indexOffset = 0;
            c.indexCount = 0;
            c.restart = false;
        }
        c.first = first;
        c.count = count;
        c.instances = instances;
        c.baseVertex = baseVertex;

        if (c.samplerTextures.length != replay.samplers.length) {
            c.samplerTextures = new int[replay.samplers.length];
            c.samplerHandles = new long[replay.samplers.length];
        }
        for (int i = 0; i < replay.samplers.length; i++) {
            final SamplerBinding sampler = replay.samplers[i];
            final int assigned = sampler.location >= 0 ? graphics.locationSamplerUnit[sampler.location] : -1;
            final int unit = assigned >= 0 ? assigned : sampler.unit;
            c.samplerTextures[i] = sampler.texture != null ? sampler.texture.getAsInt() : st.boundTextureAt(unit, sampler.target);
            final int samplerObject = sampler.object != null ? sampler.object.getAsInt() : st.boundSamplerObjects[unit];
            c.samplerHandles[i] = computeBinder.samplerHandle(samplerObject, c.samplerTextures[i]);
        }
        if (c.imageTextures.length != images.length) c.imageTextures = new int[images.length];
        for (int i = 0; i < images.length; i++) c.imageTextures[i] = images[i].getAsInt();
        if (c.packStorage.length != replay.packStorageSlots.length) c.packStorage = new long[replay.packStorageSlots.length];
        for (int i = 0; i < replay.packStorageSlots.length; i++) {
            int slot = replay.packStorageSlots[i];
            if (slot >= BufferSamplers.FIRST_BINDING) {
                if (c.views == null || c.views.length < replay.packStorageSlots.length) {
                    c.views = new TextureBuffer[replay.packStorageSlots.length];
                    c.viewBytes = new long[c.views.length];
                }
                var sampler = twin.bufferSamplers[0][slot - BufferSamplers.FIRST_BINDING];
                int location = graphics.nameToLocation.getInt(twin.locationName[sampler.unitLocation()]);
                int unit = location < 0 ? -1 : graphics.locationSamplerUnit[location];
                int texture = st.boundTexture(unit < 0 ? sampler.initialUnit() : unit, GL31.GL_TEXTURE_BUFFER);
                TextureBuffer view = resourceManager.textureBuffer(texture);
                c.views[i] = view;
                c.viewBytes[i] = view == null ? 0 : resourceManager.getBufferSize(view.buffer());
                c.packStorage[i] = view == null ? 0 : resourceManager.getBufferHandle(view.buffer());
            } else {
                c.packStorage[i] = resourceManager.getBufferHandle(st.boundSsboByIndex[slot]);
            }
            if (c.packStorage[i] != 0) st.frameUses.add(c.packStorage[i]);
        }
        if (c.packRwStorage.length != replay.packRwStorageSlots.length) c.packRwStorage = new long[replay.packRwStorageSlots.length];
        for (int i = 0; i < replay.packRwStorageSlots.length; i++) {
            c.packRwStorage[i] = resourceManager.getBufferHandle(st.boundSsboByIndex[replay.packRwStorageSlots[i]]);
            if (c.packRwStorage[i] != 0) st.frameUses.add(c.packRwStorage[i]);
        }
        if (!captureUniformBlocks(st, twin, replay, c)) return;

        captureUniforms(st, graphics, replay);
        pendingStorageWrites |= c.packRwStorage.length != 0;
        pending++;
        if (RenderCaptures.wants(CaptureEvidence.STATE)) {
            RenderCaptures.event(CaptureEvidence.STATE, "sdl_vertex_write_replay", Map.of(
                "program", st.boundProgram, "replayProgram", replay.replayProgram, "drawId", drawId,
                "first", first, "count", count, "instances", instances, "indexOffset", indexOffset,
                "baseVertex", baseVertex, "baseInstance", baseInstance), CaptureStackSite.DETECTION);
        }
    }

    private boolean captureInputs(ContextState st, Replay replay, Capture c) {
        final int n = replay.inputLocations.length;
        if (c.attr.length < n * 4) {
            c.attr = new float[n * 4];
            c.attrDefault = new float[n * 4];
        }
        final ContextState.VAOState vao = st.currentVao;
        final int[] inputTypes = st.boundProgramObj.vertexInputBaseType;
        for (int k = 0; k < n; k++) {
            final int loc = replay.inputLocations[k];
            int x = 0, y = 0, z = 0, w = 0;
            if (loc >= 0 && loc < ContextState.MAX_VERTEX_ATTRIBS) {
                final int inputType = loc < inputTypes.length ? inputTypes[loc] : Spvc.SPVC_BASETYPE_FP32;
                final boolean integer = inputType == Spvc.SPVC_BASETYPE_INT32 || inputType == Spvc.SPVC_BASETYPE_UINT32;
                final int base = loc * ContextState.ATTRIB_DEFAULT_WORDS + (integer ? ContextState.ATTRIB_DEFAULT_COMPONENTS : 0);
                for (int lane = 0; lane < ContextState.ATTRIB_DEFAULT_COMPONENTS; lane++) {
                    c.attrDefault[k * 4 + lane] = Float.intBitsToFloat(st.attribDefaults[base + lane]);
                }
                if (vao.attribEnabled[loc]) {
                    final int type = VertexFetchFormat.componentType(vao.attribType[loc]);
                    final int binding = vao.attribBinding[loc];
                    final int buffer = vao.bindingBuffer[binding];
                    final long handle = type >= 0 ? resourceManager.getBufferHandle(buffer) : 0;
                    if (type < 0) LOG.warn("Vertex write replay cannot read vertex attribute type 0x" + Integer.toHexString(vao.attribType[loc]) + "; that input reads its default value");
                    if (handle != 0) {
                        final int slot = bufferSlot(c, handle);
                        if (slot < 0) {
                            LOG.warn("A draw reads more than " + c.buffers.length + " vertex buffers; its vertex image writes are dropped");
                            return false;
                        }
                        final boolean bgra = vao.attribSize[loc] == GL12.GL_BGRA;
                        final int size = type == PACKED_10F_11F_11F ? 3 : bgra ? 4 : vao.attribSize[loc];
                        final int elementBytes = type >= FIRST_PACKED_TYPE ? 4 : size * COMPONENT_SIZE[type];
                        final int stride = vao.bindingStride[binding];
                        final int divisor = (int) Math.min(Integer.toUnsignedLong(vao.bindingDivisor[binding]), MAX_DIVISOR);
                        // GL adds baseInstance after dividing the local instance number by the attribute divisor.
                        final long offset = vao.bindingOffset[binding] + vao.attribRelativeOffset[loc]
                            + (divisor == 0 ? 0L : Integer.toUnsignedLong(c.baseInstance) * stride);
                        final long bufferSize = resourceManager.getBufferSize(buffer);
                        final boolean noElement = bufferSize > 0 && bufferSize < offset + elementBytes;
                        x = slot | VertexFetchFormat.enabled(type, size, vao.attribNormalized[loc], vao.attribIsInteger[loc])
                            | (bgra ? BGRA : 0) | (noElement ? NO_ELEMENT : 0) | divisor << 16;
                        y = (int) offset;
                        z = stride;
                        w = lastElement(bufferSize, offset, elementBytes, stride);
                    }
                }
            } else {
                c.attrDefault[k * 4] = 0f;
                c.attrDefault[k * 4 + 1] = 0f;
                c.attrDefault[k * 4 + 2] = 0f;
                c.attrDefault[k * 4 + 3] = 1f;
            }
            c.attr[k * 4] = Float.intBitsToFloat(x);
            c.attr[k * 4 + 1] = Float.intBitsToFloat(y);
            c.attr[k * 4 + 2] = Float.intBitsToFloat(z);
            c.attr[k * 4 + 3] = Float.intBitsToFloat(w);
        }
        return true;
    }

    static int lastElement(long bufferSize, long offset, int elementBytes, int stride) {
        if (bufferSize <= 0) return -1;
        final long room = bufferSize - offset - elementBytes;
        if (room < 0 || stride <= 0) return 0;
        return (int) Math.min(room / stride, 0xFFFFFFFFL);
    }

    private static int bufferSlot(Capture c, long handle) {
        for (int i = 0; i < c.bufferCount; i++) {
            if (c.buffers[i] == handle) return i;
        }
        if (c.bufferCount == c.buffers.length) return -1;
        c.buffers[c.bufferCount] = handle;
        return c.bufferCount++;
    }

    private boolean captureUniformBlocks(ContextState st, ShaderManager.ProgramObject twin, Replay replay, Capture c) {
        if (c.uniformBlocks.length != replay.uniformBlockCount) c.uniformBlocks = new ByteBuffer[replay.uniformBlockCount];
        for (int index : replay.uniformBlockIndices) {
            final ByteBuffer view = computeBinder.replayBlock(st, twin, index);
            var block = twin.computeBindingMap.ubos().blocks()[index];
            if (view == null || view.remaining() != block.size()) {
                LOG.warn("Vertex write replay for program {} requires {} bytes for block {}, skipping capture",
                    st.boundProgram, block.size(), block.name());
                return false;
            }
            ByteBuffer copy = c.uniformBlocks[index];
            if (copy == null || copy.capacity() < view.remaining()) copy = c.uniformBlocks[index] = ByteBuffer.allocateDirect(view.remaining()).order(ByteOrder.nativeOrder());
            copy.clear();
            copy.put(view);
            copy.flip();
        }
        return true;
    }

    private void captureUniforms(ContextState st, ShaderManager.ProgramObject graphics, Replay replay) {
        final UniformStaging us = st.uniformStaging(graphics);
        final long[] hashes = us.uniformValueHashBySlot;
        for (int u = 0; u < replay.uniformSources.length; u++) {
            final int source = replay.uniformSources[u];
            final float[] value = us.uniformDataBySlot != null && source < us.uniformDataBySlot.length ? us.uniformDataBySlot[source] : null;
            final long hash = hashes != null && source < hashes.length ? hashes[source] : 0L;
            if (uniformCount == uniformLengths.length) uniformLengths = Arrays.copyOf(uniformLengths, uniformLengths.length * 2);
            if (replay.lastHashesApplied && hash == replay.lastHashes[u]) {
                uniformLengths[uniformCount++] = UNCHANGED;
                continue;
            }
            replay.lastHashes[u] = hash;
            final int len = value == null ? 0 : value.length;
            uniformLengths[uniformCount++] = len;
            if (len == 0) continue;
            if (uniformValueCount + len > uniformValues.length) uniformValues = Arrays.copyOf(uniformValues, Math.max(uniformValues.length * 2, uniformValueCount + len));
            System.arraycopy(value, 0, uniformValues, uniformValueCount, len);
            uniformValueCount += len;
        }
        replay.lastHashesApplied = true;
    }

    public boolean hasPending() {
        return pending > 0;
    }

    /** A buffer barrier only needs to replay draws whose compute shader can write a pack SSBO. */
    public boolean hasPendingStorageWrites() {
        return pendingStorageWrites;
    }

    /** Ranges must be copied and written back before the next GL call can replace the bindings or storage. */
    public boolean needsStorageFlush() {
        return pending > 0 && captures.get(pending - 1).rangedStorage;
    }

    public boolean pendingCapturesUse(int glId) {
        if (glId == 0) return false;
        for (int i = 0; i < pending; i++) {
            final Capture capture = captures.get(i);
            for (int texture : capture.samplerTextures) if (texture == glId) return true;
            for (int texture : capture.imageTextures) if (texture == glId) return true;
        }
        return false;
    }

    private Capture acquire() {
        if (pending == captures.size()) captures.add(new Capture());
        return captures.get(pending);
    }

    private static final class Capture {
        Replay replay;
        boolean rangedStorage;
        int emptyStorageSlots;
        long[] buffers = new long[0];
        int bufferCount;
        long indexBuffer;
        float[] attr = new float[0];
        float[] attrDefault = new float[0];
        int[] samplerTextures = new int[0];
        long[] samplerHandles = new long[0];
        int[] imageTextures = new int[0];
        long[] packStorage = new long[0];
        TextureBuffer[] views;
        long[] viewBytes;
        long[] packRwStorage = new long[0];
        ByteBuffer[] uniformBlocks = new ByteBuffer[0];
        int first, count, instances, baseVertex, baseInstance, drawId, indexSize, indexOffset, indexCount;
        boolean restart;
        int restartIndex;
    }

    private record SamplerBinding(int target, int location, int unit, boolean moved, IntSupplier texture, IntSupplier object) {}

    public static final class Replay {
        private static final Set<String> DISPATCH_UNIFORMS = Set.of("_vg_attr", "_vg_attrDefault", "_vg_draw",
            "_vg_parameters", "_vg_index", "_vg_restart", "_vg_invocationBase");

        final int replayProgram;
        final VertexWriteReplaySetup setup;
        int[] inputLocations;
        int[] uniformSources;
        int[] uniformTargets;
        SamplerBinding[] samplers;
        int[] packStorageSlots;
        int[] packRwStorageSlots;
        int queriedStorageSlots;
        int[] uniformBlockIndices;
        int uniformBlockCount;
        int locAttr, locAttrDefault, locDraw, locParameters, locIndex, locRestart, locInvocationBase;
        long[] lastHashes;
        boolean lastHashesApplied;
        private boolean resolved;
        private boolean broken;

        public Replay(VertexWriteReplaySetup setup) {
            this.replayProgram = setup.replayProgram();
            this.setup = setup;
        }

        /** Location and value caches belong to the executable that resolved them. */
        public Replay forRelink() {
            return new Replay(setup);
        }

        private static boolean capturesUniform(ShaderManager.ProgramObject twin, int slot) {
            if (twin.bufferSamplers != null) {
                for (var sampler : twin.bufferSamplers[0]) {
                    if (sampler != null && sampler.parameters() == slot) return false;
                }
            }
            return twin.locationKind[slot] == ShaderManager.ProgramObject.LOCATION_KIND_PLAIN
                && twin.arrayIndexBySlot[slot] == 0 && twin.compute.infoBySlot[slot] != null
                && !DISPATCH_UNIFORMS.contains(twin.locationName[slot]);
        }

        /** Restore inputs read only by the vertex writes before GL reports the graphics program's active uniforms. */
        @Nullable
        public String linkUniforms(ShaderManager shaders, ShaderManager.ProgramObject graphics) {
            final var twin = shaders.getProgram(replayProgram);
            if (twin == null || !twin.linked || twin.sdlComputePipeline == 0)
                return "Vertex write replay requires a linked compute program: " + replayProgram;
            if (twin.bufferSamplers != null) {
                for (var sampler : twin.bufferSamplers[0]) {
                    if (sampler != null) graphics.allSamplerNames.add(twin.locationName[sampler.unitLocation()]);
                }
            }
            for (int slot = 0; slot < twin.uniformSlotCount; slot++) {
                if (!capturesUniform(twin, slot)) continue;
                final String name = twin.locationName[slot];
                final int existing = graphics.nameToLocation.getInt(name);
                if (graphics.allSamplerNames.contains(name) || graphics.allImageNames.contains(name))
                    return "Conflicting vertex replay uniform types for " + GlslVulkanPreprocess.sourceName(name);
                final var info = twin.compute.infoBySlot[slot];
                final var member = new UboMember(name, info.offset(), info.size(), info.arrayStride(),
                    info.vectorSize(), info.columns(), info.baseType(), info.arrayLen());
                final int location = ProgramLinker.ensureLocation(graphics, member);
                if (existing >= 0) continue;
                // The compute slot supplies the CPU value's type without allocating space in either raster UBO.
                graphics.compute.memberInfo.put(location, info);
                graphics.locationToMemberInfo.put(location, info);
            }
            return null;
        }

        IntSupplier[] images() {
            return setup.images();
        }

        boolean resolve(ShaderManager shaders, ShaderManager.ProgramObject graphics, ShaderManager.ProgramObject replay) {
            if (resolved) return !broken;
            resolved = true;

            final String[] inputNames = setup.inputNames();
            inputLocations = new int[inputNames.length];
            for (int i = 0; i < inputNames.length; i++) {
                int loc = graphics.resolvedAttribLocations.getInt(inputNames[i]);
                if (loc < 0) loc = graphics.attribLocationBindings.getInt(inputNames[i]);
                if (loc < 0) loc = setup.inputLocations()[i];
                inputLocations[i] = loc;
            }

            final IntArrayList sources = new IntArrayList();
            final IntArrayList targets = new IntArrayList();
            for (int target = 0; target < replay.uniformSlotCount; target++) {
                if (!capturesUniform(replay, target)) continue;
                final String name = replay.locationName[target];
                final int source = graphics.nameToLocation.getInt(name);
                if (source < 0) continue;
                sources.add(source);
                targets.add(target);
            }
            uniformSources = sources.toIntArray();
            uniformTargets = targets.toIntArray();
            lastHashes = new long[uniformSources.length];
            resolveSamplers(shaders, graphics, replay);

            final IntArrayList storage = new IntArrayList();
            for (int slot : replay.computeBindingMap.roSsboGlSlots()) {
                final boolean vertexBuffer = slot >= setup.vertexBufferBinding() && slot < setup.vertexBufferBinding() + setup.vertexBufferCount();
                if (!vertexBuffer && slot != setup.indexBufferBinding()) storage.add(slot);
            }
            packStorageSlots = storage.toIntArray();
            packRwStorageSlots = replay.computeBindingMap.rwSsboGlSlots().clone();
            for (int slot : packStorageSlots) if (slot < BufferSamplers.FIRST_BINDING) queriedStorageSlots |= 1 << slot;
            for (int slot : packRwStorageSlots) queriedStorageSlots |= 1 << slot;
            queriedStorageSlots &= replay.computeLengthSlots();
            final IntArrayList blocks = new IntArrayList();
            var ubos = replay.computeBindingMap.ubos();
            for (int i = 0; i < ubos.slots().length; i++) {
                if (i != ubos.defaultSlot()) blocks.add(i);
            }
            uniformBlockIndices = blocks.toIntArray();
            uniformBlockCount = ubos.slots().length;

            locAttr = replay.nameToLocation.getInt("_vg_attr");
            locAttrDefault = replay.nameToLocation.getInt("_vg_attrDefault");
            locDraw = replay.nameToLocation.getInt("_vg_draw");
            locParameters = replay.nameToLocation.getInt("_vg_parameters");
            locIndex = replay.nameToLocation.getInt("_vg_index");
            locRestart = replay.nameToLocation.getInt("_vg_restart");
            locInvocationBase = replay.nameToLocation.getInt("_vg_invocationBase");
            if (locDraw < 0 || locInvocationBase < 0) {
                broken = true;
                LOG.warn("Vertex write replay program {} is missing its dispatch uniforms; its writes are dropped", replayProgram);
            }
            return !broken;
        }

        private void resolveSamplers(ShaderManager shaders, ShaderManager.ProgramObject graphics, ShaderManager.ProgramObject replay) {
            final var map = replay.computeBindingMap;
            final String[] names = map.samplerNames();
            final String[] readImages = map.roStorageTextureNames();
            final List<SamplerBinding> bindings = new ObjectArrayList<>();
            // The GL name may contain [0] or a reserved identifier rewritten by the SPIR-V compiler.
            final var pipelineNames = new Object2IntLinkedOpenHashMap<String>(setup.samplerNames().length);
            pipelineNames.defaultReturnValue(-1);
            for (int i = 0; i < setup.samplerNames().length; i++) {
                int location = shaders.getUniformLocation(replayProgram, setup.samplerNames()[i]);
                if (location >= 0) pipelineNames.put(replay.locationName[location], i);
            }
            for (int slot = 0; slot < names.length + readImages.length; slot++) {
                final boolean moved = slot >= names.length;
                final int imageSlot = slot - names.length;
                if (moved && !SamplerOverflow.isMoved(readImages[imageSlot])) continue;
                final String name = moved ? SamplerOverflow.originalName(readImages[imageSlot]) : names[slot];
                final int target = moved ? TextureTargets.TEXTURE_2D : replay.computeSamplerTargets[slot];
                // Give each replay sampler its own unit. Two graphics uniforms may alias on one draw and diverge on the next.
                final int location = graphics.allSamplerNames.contains(name) ? graphics.nameToLocation.getInt(name) : -1;
                final int index = pipelineNames.getInt(name);
                int unit;
                IntSupplier texture = null;
                IntSupplier object = null;
                if (location >= 0) {
                    unit = graphics.samplerTextureUnits.getOrDefault(name, 0);
                } else if (index >= 0 && setup.samplerUnits()[index] >= 0) {
                    unit = setup.samplerUnits()[index];
                } else if (index >= 0 && setup.samplerTextures()[index] != null) {
                    unit = bindings.size();
                    texture = setup.samplerTextures()[index];
                    object = setup.samplerObjects()[index];
                } else {
                    unit = moved ? ComputeImageBindings.movedSamplerUnit(replay, imageSlot) : SamplerLookup.computeUnit(replay, map, slot);
                }
                replay.samplerTextureUnits.put(name, bindings.size());
                bindings.add(new SamplerBinding(target, location, unit, moved, texture, object));
            }
            samplers = bindings.toArray(new SamplerBinding[0]);
        }
    }

    private boolean applySamplerTextures(ContextState st, Replay replay, Capture c) {
        boolean changed = false;
        for (int i = 0; i < replay.samplers.length; i++) {
            final SamplerBinding sampler = replay.samplers[i];
            changed |= st.bindTextureAt(i, sampler.target, c.samplerTextures[i]);
            if (samplerOverrides[sampler.target][i] != c.samplerHandles[i]) {
                samplerOverrides[sampler.target][i] = c.samplerHandles[i];
                changed = true;
            }
        }
        return changed;
    }

    private void skipUniforms(Replay replay, int start, int end) {
        replay.lastHashesApplied = false;
        for (int i = start; i < end; i++) {
            for (int u = 0; u < replay.uniformSources.length; u++) valueCursor += Math.max(0, uniformLengths[uniformCursor++]);
        }
    }

    private void dispatch(ContextState st, long pass, Replay replay, Capture c, ComputeStorageAliases aliases) {
        Arrays.fill(handlesByGlSlot, 0L);
        for (int i = 0; i < replay.packStorageSlots.length; i++) {
            int slot = replay.packStorageSlots[i];
            if (slot >= BufferSamplers.FIRST_BINDING) {
                var twin = st.boundProgramObj;
                var sampler = twin.bufferSamplers[0][slot - BufferSamplers.FIRST_BINDING];
                st.uniformStaging(twin).setTextureBuffer(twin, sampler.parameters(), c.views[i], c.viewBytes[i]);
                handlesByGlSlot[slot] = c.packStorage[i];
            } else {
                handlesByGlSlot[slot] = c.rangedStorage ? resourceManager.getBufferHandle(st.boundSsboByIndex[slot]) : c.packStorage[i];
            }
        }
        System.arraycopy(c.buffers, 0, handlesByGlSlot, replay.setup.vertexBufferBinding(), c.bufferCount);
        handlesByGlSlot[replay.setup.indexBufferBinding()] = c.indexBuffer;
        final boolean bound = computeBinder.bindRoStorageBufferHandles(pass, st, handlesByGlSlot, aliases);

        applyUniforms(st, replay);
        if (!bound) return;

        final int inputs = replay.inputLocations.length;
        putFloats(st, replay.locAttr, c.attr, inputs * 4);
        putFloats(st, replay.locAttrDefault, c.attrDefault, inputs * 4);
        putIntVector(st, replay.locDraw, 4, c.first, c.count, c.instances, c.baseVertex);
        putIntVector(st, replay.locParameters, 2, c.baseInstance, c.drawId, 0, 0);
        putIntVector(st, replay.locIndex, 3, c.indexSize, c.indexOffset, c.indexCount, 0);
        putIntVector(st, replay.locRestart, 2, c.restart ? 1 : 0, c.restartIndex, 0, 0);
        computeBinder.setUniformBlockOverrides(c.uniformBlocks);

        InvocationDispatch.dispatch(computeBinder, st, pass, (long) c.count * c.instances, replay.locInvocationBase, invocationBaseWriter);
    }

    private void putFloats(ContextState st, int location, float[] source, int len) {
        if (location < 0 || len == 0) return;
        final float[] value = pipelineApplier.reuseOrAlloc(st, location, len);
        if (value == null) return;
        System.arraycopy(source, 0, value, 0, len);
        pipelineApplier.putUniform(st, location, value);
    }

    private void applyUniforms(ContextState st, Replay replay) {
        for (int u = 0; u < replay.uniformSources.length; u++) {
            final int len = uniformLengths[uniformCursor++];
            if (len == UNCHANGED) continue;
            final int target = replay.uniformTargets[u];
            if (len == 0) {
                // A retained twin can still hold a value from before the graphics program was relinked.
                final float[] previous = st.uniformStaging(st.boundProgramObj).uniformDataBySlot[target];
                if (previous != null) {
                    final float[] zeros = pipelineApplier.reuseOrAlloc(st, target, previous.length);
                    Arrays.fill(zeros, 0);
                    pipelineApplier.putUniform(st, target, zeros);
                }
                continue;
            }
            final float[] value = pipelineApplier.reuseOrAlloc(st, target, len);
            if (value != null) {
                System.arraycopy(uniformValues, valueCursor, value, 0, len);
                pipelineApplier.putUniform(st, target, value);
            }
            valueCursor += len;
        }
    }

    private static int imageAccess(int index, int writtenImageCount) {
        return index < writtenImageCount ? GL15.GL_READ_WRITE : GL15.GL_READ_ONLY;
    }

    private void putIntVector(ContextState st, int location, int count, int x, int y, int z, int w) {
        if (location < 0) return;
        final float[] value = pipelineApplier.reuseOrAlloc(st, location, count);
        if (value == null) return;
        value[0] = Float.intBitsToFloat(x);
        if (count > 1) value[1] = Float.intBitsToFloat(y);
        if (count > 2) value[2] = Float.intBitsToFloat(z);
        if (count > 3) value[3] = Float.intBitsToFloat(w);
        pipelineApplier.putUniform(st, location, value);
    }

}

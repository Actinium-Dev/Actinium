package com.gtnewhorizons.angelica.sdlgpu.compute;

import com.gtnewhorizons.angelica.glsm.profiling.RenderProfiling;
import com.gtnewhorizons.angelica.glsm.profiling.ProfilePoint;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.Hashing;
import com.gtnewhorizons.angelica.sdlgpu.resource.FBOClearTracker;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager;
import com.gtnewhorizons.angelica.sdlgpu.sampler.MovedSamplerCopies;
import com.gtnewhorizons.angelica.sdlgpu.sampler.SamplerBinder;
import com.gtnewhorizons.angelica.sdlgpu.sampler.SamplerLookup;
import com.gtnewhorizons.angelica.sdlgpu.shader.ComputeStorageAliases;
import com.gtnewhorizons.angelica.spirv.transform.SamplerOverflow;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import com.gtnewhorizons.angelica.sdlgpu.shader.BufferSampler;
import com.gtnewhorizons.angelica.spirv.transform.BufferSamplers;
import com.gtnewhorizons.angelica.sdlgpu.shader.UniformStaging;
import com.gtnewhorizons.angelica.spirv.util.MemoryAccess;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.PointerBuffer;
import org.lwjgl.sdl.SDL_GPUStorageBufferReadWriteBinding;
import org.lwjgl.sdl.SDL_GPUStorageTextureReadWriteBinding;
import org.lwjgl.sdl.SDL_GPUTextureSamplerBinding;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;
import java.util.List;

import static org.lwjgl.sdl.SDLGPU.SDL_BeginGPUComputePass;
import static org.lwjgl.sdl.SDLGPU.SDL_BindGPUComputePipeline;
import static org.lwjgl.sdl.SDLGPU.SDL_BindGPUComputeSamplers;
import static org.lwjgl.sdl.SDLGPU.SDL_BindGPUComputeStorageBuffers;
import static org.lwjgl.sdl.SDLGPU.SDL_BindGPUComputeStorageTextures;
import static org.lwjgl.sdl.SDLGPU.SDL_DispatchGPUCompute;
import static org.lwjgl.sdl.SDLGPU.SDL_DispatchGPUComputeIndirect;
import static org.lwjgl.sdl.SDLGPU.SDL_EndGPUComputePass;
import static org.lwjgl.sdl.SDLGPU.SDL_PushGPUComputeUniformData;

public final class ComputeBinder implements ComputeDispatchSink {
    private static final Logger LOG = LogManager.getLogger("Actinium-SDLGPU");
    private static final ProfilePoint Z_SDL_COMPUTE_PASS = new ProfilePoint("sdlComputePass");
    private final ThreadLocal<ComputeImageBindings> activeImages = new ThreadLocal<>();
    private final ThreadLocal<GeometryStorageBindings> activeRanges = new ThreadLocal<>();
    private ShaderManager.ProgramObject lastUniformProgram;
    private long lastUniformCb;
    private int commandSlot = -1;
    private int countSlot;
    private long[][] samplerOverrides;
    private long[] rwBufferOverrides;
    private ByteBuffer[] uniformBlockOverrides;

    private void warnMissingBinding(ContextState st, String kind, int slotOrUnit, boolean dropped) {
        LOG.warn("[ComputeBinder] program " + st.boundProgram + " has nothing bound at " + kind + " " + slotOrUnit + (dropped ? "; skipping the dispatch" : "; substituting a zeroed stand-in"), new Throwable("binding site"));
    }

    void setSamplerOverrides(long[][] byTargetAndUnit) {
        samplerOverrides = byTargetAndUnit;
    }

    private final FrameManager frameManager;
    private final ResourceManager resourceManager;
    private final ShaderManager shaderManager;
    private final SamplerBinder samplerBinder;
    private final MovedSamplerCopies movedSamplerCopies;
    private final FBOClearTracker imageClears;

    public void setReadWriteStorageBufferOverrides(long[] byGlSlot) {
        rwBufferOverrides = byGlSlot;
    }

    public void setUniformBlockOverrides(ByteBuffer[] byIndex) {
        uniformBlockOverrides = byIndex;
    }

    private int emptyStorageSlots(ContextState st) {
        return st.boundProgramObj == null ? 0 : st.emptyStorageSlots(resourceManager, st.boundProgramObj.computeLengthSlots());
    }

    private long beginComputePass(ContextState st, boolean cycleRwBuffers, boolean bindRoBuffers,
                                  boolean oneGroup, ComputeStorageAliases storage, int emptySlots) {
        final int programId = st.boundProgram;
        if (programId == 0) return 0;
        final ShaderManager.ProgramObject prog = st.boundProgramObj;
        if (prog == null || !prog.linked || prog.sdlComputePipeline == 0) return 0;

        frameManager.endRenderPassIfActive(FrameManager.PASS_END_COMPUTE);
        frameManager.endCopyPassIfActive();
        final ShaderManager.ComputeBindingMap map = prog.computeBindingMap;
        final int[] rwTexSlots = map.rwStorageTextureGlSlots();
        final int[] roBufSlots = storage == null ? map.roSsboGlSlots() : storage.readers;
        final int[] rwBufSlots = storage == null ? map.rwSsboGlSlots() : storage.writers;
        final int[] uboSlots = map.ubos().slots();

        final ComputeImageBindings images = rwTexSlots.length == 0 && map.roStorageTextureGlSlots().length == 0
            ? null : new ComputeImageBindings(frameManager, resourceManager, prog);
        boolean opened = false;
        long pass = 0;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            prepareSamplers(st, prog);
            if (images != null) {
                final int generation = st.samplerBindGen;
                images.prepare(st, prog, oneGroup, imageClears, samplerOverrides, movedSamplerCopies);
                if (generation != st.samplerBindGen) prepareSamplers(st, prog);
            }
            final boolean specializeStorage = storage != null || emptySlots != 0;
            final long pipeline = images == null || specializeStorage ? prog.sdlComputePipeline
                : images.selectPipeline(st, prog, shaderManager, samplerBinder.requiresSeparateSamplerLayout());
            if (pipeline == 0) return 0;
            final SDL_GPUStorageTextureReadWriteBinding.Buffer rwTex;
            if (rwTexSlots.length == 0) {
                rwTex = null;
            } else {
                rwTex = buildRwTextureBindings(st, prog, map, images, stack);
                if (rwTex == null) return 0;
            }
            final SDL_GPUStorageBufferReadWriteBinding.Buffer rwBuf;
            if (rwBufSlots.length == 0) {
                rwBuf = null;
            } else {
                rwBuf = buildRwBufferBindings(st, rwBufSlots, stack, cycleRwBuffers);
                if (rwBuf == null) return 0;
            }

            frameManager.endCopyPassIfActive();
            final long cb = frameManager.getCommandBuffer();
            if (cb == 0) {
                FrameManager.warnDroppedOutsideFrame("compute dispatch");
                return 0;
            }
            pass = SDL_BeginGPUComputePass(cb, rwTex, rwBuf);
            if (pass == 0) return 0;
            frameManager.noteComputePassBegun();
            if (rwTex != null) {
                for (int i = 0; i < rwTex.limit(); i++) {
                    final long handle = MemoryAccess.getAddress(rwTex.address(i) + SDL_GPUStorageTextureReadWriteBinding.TEXTURE);
                    resourceManager.markTextureWritten(handle);
                    resourceManager.markTextureContentDefined(handle);
                }
            }

            final boolean ok = bindComputeSamplers(st, prog, pass, images, stack)
                && bindRoStorageTextures(st, prog, pass, map, images, stack)
                && (!bindRoBuffers || bindRoStorageBuffers(st, pass, roBufSlots, stack));
            if (!ok) return 0;
            pushComputeUboData(st, cb, prog, uboSlots);

            if (specializeStorage) {
                shaderManager.bindStoragePipeline(pass, prog, storage, images == null ? List.of() : images.aliases, emptySlots);
            } else {
                SDL_BindGPUComputePipeline(pass, pipeline);
            }
            commandSlot = prog.emulateWorkgroupCount ? roBufSlots.length : -1;
            countSlot = uboSlots.length;
            if (images != null) activeImages.set(images);
            opened = true;
            return pass;
        } catch (IllegalArgumentException failure) {
            LOG.error("Compute program {}: {}", programId, failure.getMessage());
            return 0;
        } finally {
            if (!opened) {
                if (pass != 0) {
                    SDL_EndGPUComputePass(pass);
                    frameManager.noteComputePassEnded();
                }
                if (images != null) images.finish(false);
            }
        }
    }

    public long samplerHandle(int samplerObject, int glTexId) {
        return samplerBinder.getSampler(samplerObject, glTexId);
    }

    public ComputeBinder(FrameManager frameManager, ResourceManager resourceManager, ShaderManager shaderManager, SamplerBinder samplerBinder) {
        this(frameManager, resourceManager, shaderManager, samplerBinder, null);
    }

    public ComputeBinder(FrameManager frameManager, ResourceManager resourceManager, ShaderManager shaderManager,
                         SamplerBinder samplerBinder, MovedSamplerCopies movedSamplerCopies) {
        this.frameManager = frameManager;
        this.resourceManager = resourceManager;
        this.shaderManager = shaderManager;
        this.samplerBinder = samplerBinder;
        this.movedSamplerCopies = movedSamplerCopies;
        imageClears = new FBOClearTracker(frameManager, resourceManager);
    }

    public void executeComputeDispatch(ContextState st, int gx, int gy, int gz, long indirectHandle, boolean indirect) {
        executeComputeDispatch(st, gx, gy, gz, indirectHandle, indirect, 0);
    }

    public void executeComputeDispatch(ContextState st, int gx, int gy, int gz, long indirectHandle, boolean indirect, int indirectOffset) {
        long sdlComputePassToken1 = RenderProfiling.beginCpu(Z_SDL_COMPUTE_PASS);
        try {
            if (!frameManager.prepareUniformBlocks(st)) return;
            final boolean ranged = usesStorageRanges(st);
            if (st.computeBatchRequested && !ranged) {
                executeInBatchScope(st, gx, gy, gz, indirectHandle, indirect, indirectOffset);
                return;
            }
            final boolean singleGroup = !indirect && gx == 1 && gy == 1 && gz == 1;
            final long pass = ranged ? beginRangedComputePass(st, singleGroup)
                : beginComputePass(st, false, true, singleGroup, null, emptyStorageSlots(st));
            if (pass == 0) return;
            try {
                dispatch(pass, gx, gy, gz, indirectHandle, indirect, indirectOffset);
            } finally {
                endBatchedComputeDispatch(pass);
            }
        } finally {
            RenderProfiling.endCpu(sdlComputePassToken1);
        }
    }

    GeometryStorageBindings beginStorageBindings(ContextState st) {
        endBatchPassIfOpen(st);
        frameManager.endRenderPassIfActive(FrameManager.PASS_END_COMPUTE);
        frameManager.endCopyPassIfActive();
        return new GeometryStorageBindings(st, frameManager, resourceManager);
    }

    private static boolean usesStorageRanges(ContextState st) {
        if (st.rangedStorageSlots == 0 || st.boundProgramObj == null || st.boundProgramObj.sdlComputePipeline == 0) return false;
        final var map = st.boundProgramObj.computeBindingMap;
        return st.usesStorageRange(map.roSsboGlSlots()) || st.usesStorageRange(map.rwSsboGlSlots());
    }

    /** All regions in one terrain pass share the same writable views until the encoder closes. */
    private long beginRangedComputePass(ContextState st, boolean singleGroup) {
        final var bindings = beginStorageBindings(st);
        long pass = 0;
        try {
            try {
                final var map = st.boundProgramObj.computeBindingMap;
                bindings.prepareComputeRanges(map, map.roSsboGlSlots());
            } catch (IllegalArgumentException failure) {
                st.recordError(GL11.GL_INVALID_OPERATION);
                LOG.error("Compute program {}: {}", st.boundProgram, failure.getMessage());
                return 0;
            }
            pass = beginComputePass(st, false, true, singleGroup, bindings.aliases, emptyStorageSlots(st));
            if (pass != 0) {
                bindings.restoreBindings();
                activeRanges.set(bindings);
            }
            return pass;
        } finally {
            if (pass == 0) bindings.close();
        }
    }

    private void executeInBatchScope(ContextState st, int gx, int gy, int gz, long indirectHandle, boolean indirect, int indirectOffset) {
        final long cb = frameManager.getCommandBuffer();
        final ShaderManager.ProgramObject prog = st.boundProgramObj;
        final int emptySlots = emptyStorageSlots(st);
        if (st.computeBatchPass != 0 && canJoinBatch(st, prog, emptySlots)) prepareSamplers(st, prog);
        if (st.computeBatchPass != 0 && canJoinBatch(st, prog, emptySlots)) {
            frameManager.noteComputeBatchJoin();
            final long pass = st.computeBatchPass;
            final ShaderManager.ComputeBindingMap map = prog.computeBindingMap;
            try (MemoryStack stack = MemoryStack.stackPush()) {
                final boolean ok = bindComputeSamplers(st, prog, pass, null, stack)
                    && bindRoStorageBuffers(st, pass, map.roSsboGlSlots(), stack);
                if (!ok) return;
            }
            pushComputeUboData(st, cb, prog, map.ubos().slots());
            dispatch(pass, gx, gy, gz, indirectHandle, indirect, indirectOffset);
            return;
        }

        endBatchPassIfOpen(st);
        final long pass = beginComputePass(st, false, true, !indirect && gx == 1 && gy == 1 && gz == 1, null, emptySlots);
        if (pass == 0) return;
        st.computeBatchPass = pass;
        frameManager.onComputeBatchInterrupt(() -> endBatchPassIfOpen(st));
        st.computeBatchProgram = prog;
        st.computeBatchEmptyStorageSlots = emptySlots;
        snapshotRwBindings(st, prog);
        dispatch(pass, gx, gy, gz, indirectHandle, indirect, indirectOffset);
    }

    private void dispatch(long pass, int gx, int gy, int gz, long indirectHandle, boolean indirect, int indirectOffset) {
        if (commandSlot >= 0) {
            try (var stack = MemoryStack.stackPush()) {
                final long commands = indirect ? indirectHandle : resourceManager.getOrCreateFallbackStorageBuffer();
                if (commands == 0) throw new IllegalStateException("Cannot bind D3D12 workgroup counts");
                SDL_BindGPUComputeStorageBuffers(pass, commandSlot, stack.pointers(commands));
                // Indirect offsets are four-byte aligned. Bit zero distinguishes offset zero from direct dispatch.
                final var counts = stack.malloc(16).putInt(gx).putInt(gy).putInt(gz).putInt(indirect ? indirectOffset | 1 : 0);
                SDL_PushGPUComputeUniformData(frameManager.getCommandBuffer(), countSlot, counts.flip());
            }
        }
        if (indirect) SDL_DispatchGPUComputeIndirect(pass, indirectHandle, indirectOffset);
        else SDL_DispatchGPUCompute(pass, gx, gy, gz);
    }

    public void endBatchPassIfOpen(ContextState st) {
        if (st.computeBatchPass != 0) {
            final long pass = st.computeBatchPass;
            st.computeBatchPass = 0;
            st.computeBatchProgram = null;
            st.computeBatchRwBufCount = -1;
            st.computeBatchRwTexCount = -1;
            endBatchedComputeDispatch(pass);
        }
    }

    private void snapshotRwBindings(ContextState st, ShaderManager.ProgramObject prog) {
        final ShaderManager.ComputeBindingMap map = prog.computeBindingMap;
        final int[] bufSlots = map.rwSsboGlSlots();
        for (int i = 0; i < bufSlots.length; i++) {
            st.computeBatchRwBufs[i] = resolveStorageBufHandle(st, bufSlots[i]);
        }
        st.computeBatchRwBufCount = bufSlots.length;
    }

    private boolean canJoinBatch(ContextState st, ShaderManager.ProgramObject prog, int emptySlots) {
        if (prog == null || !prog.linked || prog.sdlComputePipeline == 0) return false;
        if (prog != st.computeBatchProgram || emptySlots != st.computeBatchEmptyStorageSlots) return false;
        final ShaderManager.ComputeBindingMap map = prog.computeBindingMap;
        if (map.rwStorageTextureGlSlots().length != 0 || map.roStorageTextureGlSlots().length != 0) return false;
        final int[] bufSlots = map.rwSsboGlSlots();
        if (st.computeBatchRwBufCount != bufSlots.length) return false;
        for (int i = 0; i < bufSlots.length; i++) {
            if (resolveStorageBufHandle(st, bufSlots[i]) != st.computeBatchRwBufs[i]) return false;
        }
        return true;
    }

    @Override
    public long beginBatchedComputeDispatch(ContextState st, boolean cycleRwBuffers) {
        if (!frameManager.prepareUniformBlocks(st)) return 0;
        if (usesStorageRanges(st)) return beginRangedComputePass(st, false);
        return beginComputePass(st, cycleRwBuffers, true, false, null, emptyStorageSlots(st));
    }

    long beginGeometryPass(ContextState st, ComputeStorageAliases storage) {
        if (!frameManager.prepareUniformBlocks(st)) return 0;
        return beginComputePass(st, false, true, false, storage, emptyStorageSlots(st));
    }

    long beginComputePassWithoutStorageBuffers(ContextState st, ComputeStorageAliases storage, int emptySlots) {
        return beginComputePass(st, false, false, false, storage, emptySlots);
    }

    boolean bindRoStorageBufferHandles(long pass, ContextState st, long[] handlesByGlSlot, ComputeStorageAliases storage) {
        if (pass == 0) return false;
        final ShaderManager.ProgramObject prog = st.boundProgramObj;
        if (prog == null || !prog.linked) return false;
        final int[] slots = storage == null ? prog.computeBindingMap.roSsboGlSlots() : storage.readers;
        if (slots.length == 0) return true;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final PointerBuffer ptrs = stack.mallocPointer(slots.length);
            for (int i = 0; i < slots.length; i++) {
                long handle = slots[i] < handlesByGlSlot.length ? handlesByGlSlot[slots[i]] : 0;
                if (handle == 0) handle = resourceManager.getOrCreateFallbackStorageBuffer();
                if (handle == 0) return false;
                ptrs.put(i, handle);
            }
            SDL_BindGPUComputeStorageBuffers(pass, 0, ptrs);
        }
        return true;
    }

    public boolean rebindSamplers(long pass, ContextState st) {
        if (pass == 0) return false;
        final ShaderManager.ProgramObject prog = st.boundProgramObj;
        if (prog == null || !prog.linked) return false;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            return bindComputeSamplers(st, prog, pass, activeImages.get(), stack);
        }
    }

    private SDL_GPUStorageBufferReadWriteBinding.Buffer buildRwBufferBindings(ContextState st, int[] slots, MemoryStack stack, boolean cycle) {
        final SDL_GPUStorageBufferReadWriteBinding.Buffer buf = SDL_GPUStorageBufferReadWriteBinding.calloc(slots.length, stack);
        for (int i = 0; i < slots.length; i++) {
            final long handle = rwBufferOverrides != null && slots[i] < rwBufferOverrides.length ? rwBufferOverrides[slots[i]] : resolveStorageBufHandle(st, slots[i]);

            if (handle == 0) {
                warnMissingBinding(st, "RW storage buffer slot", slots[i], true);
                return null;
            }
            buf.get(i).buffer(handle).cycle(cycle);
            st.frameUses.add(handle);
        }
        buf.position(0);
        return buf;
    }

    @Override
    public void dispatchInBatch(long pass, int gx, int gy, int gz) {
        if (pass == 0) return;
        dispatch(pass, gx, gy, gz, 0L, false, 0);
    }

    @Override
    public void rebindRoStorageBuffers(ContextState st, long pass) {
        if (pass == 0) return;
        final ShaderManager.ProgramObject prog = st.boundProgramObj;
        if (prog == null || !prog.linked) return;
        final var ranges = activeRanges.get();
        final int[] slots = ranges != null && ranges.aliases != null
            ? ranges.aliases.readers : prog.computeBindingMap.roSsboGlSlots();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            if (!bindRoStorageBuffers(st, pass, slots, stack, ranges)) {
                throw new IllegalStateException("Could not rebind storage buffers for compute program " + st.boundProgram);
            }
        }
    }

    @Override
    public void endBatchedComputeDispatch(long pass) {
        if (pass == 0) return;
        final var ranges = activeRanges.get();
        if (ranges != null) activeRanges.remove();
        try (ranges) {
            SDL_EndGPUComputePass(pass);
            frameManager.noteComputePassEnded();
            final var images = activeImages.get();
            if (images != null) {
                activeImages.remove();
                images.finish(true);
            }
            if (ranges != null) ranges.writeBack(resourceManager::markBufferContentsDefined);
        }
    }

    @Override
    public void pushPendingComputeUniforms(ContextState st) {
        final int programId = st.boundProgram;
        if (programId == 0) return;
        final ShaderManager.ProgramObject prog = st.boundProgramObj;
        if (prog == null || !prog.linked) return;
        final long cb = frameManager.getCommandBuffer();
        if (cb == 0) return;
        final int[] uboSlots = prog.computeBindingMap.ubos().slots();
        if (uboSlots.length == 0) return;
        pushComputeUboData(st, cb, prog, uboSlots);
    }

    private long standInStorageTex(ContextState st, ShaderManager.ComputeBindingMap map, int i, int unit, boolean readWrite) {
        final int[] formats = readWrite ? map.rwStorageTextureFormats() : map.roStorageTextureFormats();
        final int[] targets = readWrite ? map.rwStorageTextureTargets() : map.roStorageTextureTargets();
        if (i >= formats.length || i >= targets.length) return 0;

        final int glFormat = formats[i] != 0 ? formats[i] : st.boundStorageTextureFormat[unit];
        if (glFormat == 0) return 0;
        return resourceManager.getOrCreateComputeStandInTexture(glFormat, targets[i], readWrite);
    }

    private static int resolveUnit(Object2IntOpenHashMap<String> unitsByName, String[] names, int i, int fallback) {
        if (names != null && i < names.length) {
            final String name = names[i];
            if (name != null && unitsByName.containsKey(name)) return unitsByName.getInt(name);
        }
        return fallback;
    }

    private long resolveStorageBufHandle(ContextState st, int slot) {
        final int glId = slot >= BufferSamplers.FIRST_BINDING
            ? BufferSampler.resolve(st, resourceManager, false, slot) : st.boundSsboByIndex[slot];
        return glId != 0 ? resourceManager.getBufferHandle(glId) : 0;
    }

    private SDL_GPUStorageTextureReadWriteBinding.Buffer buildRwTextureBindings(ContextState st, ShaderManager.ProgramObject prog, ShaderManager.ComputeBindingMap map, ComputeImageBindings images, MemoryStack stack) {
        final int[] units = map.rwStorageTextureGlSlots();
        final SDL_GPUStorageTextureReadWriteBinding.Buffer buf = SDL_GPUStorageTextureReadWriteBinding.calloc(units.length, stack);
        for (int i = 0; i < units.length; i++) {
            final int unit = resolveUnit(prog.imageTextureUnits, map.rwStorageTextureNames(), i, units[i]);
            long handle = images.writeHandles[i];
            if (handle == 0) {
                handle = standInStorageTex(st, map, i, unit, true);
                if (handle == 0) {
                    warnMissingBinding(st, "RW storage image unit", unit, true);
                    return null;
                }
                warnMissingBinding(st, "RW storage image unit", unit, false);
            }
            final int slot = images.imageSlot(i, map.rwStorageTextureNames(), true);
            buf.get(slot).texture(handle).mip_level(images.writeMips[i]).layer(images.writeLayers[i]).cycle(false);
        }
        buf.position(0);
        return buf;
    }

    void prepareTexture(ContextState st, int texture) {
        if (texture != 0 && FBOClearTracker.hasPendingClears(st)) {
            imageClears.materializePendingClearForTexture(st, resourceManager.getTextureHandle(texture));
        }
        samplerBinder.prepareTexture(st, texture);
    }

    private void prepareSamplers(ContextState st, ShaderManager.ProgramObject prog) {
        final var map = prog.computeBindingMap;
        for (int i = 0; i < map.samplerNames().length; i++) {
            final int unit = SamplerLookup.computeUnit(prog, map, i);
            prepareTexture(st, st.boundTextureAt(unit, prog.computeSamplerTargets[i]));
        }
    }

    private boolean bindComputeSamplers(ContextState st, ShaderManager.ProgramObject prog, long pass, ComputeImageBindings images, MemoryStack stack) {
        final var variant = images == null ? null : images.variant;
        final var map = variant == null ? prog.computeBindingMap : variant.bindingMap;
        final String[] names = map.samplerNames();
        if (names.length == 0) return true;
        final int[] targets = variant == null ? prog.computeSamplerTargets : variant.computeSamplerTargets;
        final SDL_GPUTextureSamplerBinding.Buffer buf = SDL_GPUTextureSamplerBinding.calloc(names.length, stack);
        final int integerSamplers = variant == null ? prog.computeIntegerSamplers : variant.computeIntegerSamplers;
        final int signedIntegerSamplers = variant == null ? prog.computeSignedIntegerSamplers : variant.computeSignedIntegerSamplers;
        final PointerBuffer integerTextures = integerSamplers == 0 ? null : stack.mallocPointer(Integer.bitCount(integerSamplers));
        for (int i = 0; i < names.length; i++) {
            final int unit = SamplerLookup.computeUnit(prog, map, i);
            if (unit < 0 || unit >= ContextState.MAX_TEXTURE_UNITS) {
                LOG.error("Compute program {}: sampler {} selects invalid unit {}", st.boundProgram, names[i], unit);
                return false;
            }
            final int target = targets[i];
            final int texGlId = st.boundTextureAt(unit, target);
            long texHandle = texGlId != 0 ? samplerBinder.textureHandle(texGlId) : 0;
            if ((integerSamplers & 1 << i) != 0) {
                try {
                    integerTextures.put(samplerBinder.integerTexture(texGlId));
                } catch (IllegalArgumentException invalidView) {
                    final int format = (signedIntegerSamplers & 1 << i) != 0 ? GL30.GL_R8I : GL30.GL_R8UI;
                    final long fallback = resourceManager.getOrCreateComputeStandInTexture(format, GL11.GL_TEXTURE_2D, false);
                    if (fallback == 0) {
                        LOG.error("Compute program {}: integer sampler {} has no integer view for texture {}", st.boundProgram, names[i], texGlId);
                        return false;
                    }
                    LOG.warn("Compute program {}: integer sampler {} has no integer view for texture {}, using a {} fallback",
                        st.boundProgram, names[i], texGlId, (signedIntegerSamplers & 1 << i) != 0 ? "signed" : "unsigned");
                    integerTextures.put(fallback);
                }
                texHandle = resourceManager.getOrCreateFallbackTexture();
            }
            if (texHandle == 0) {
                texHandle = resourceManager.getOrCreateFallbackTexture();
                if (texHandle == 0) { warnMissingBinding(st, "sampler texture unit", unit, true); return false; }
                warnMissingBinding(st, "sampler texture unit", unit, false);
            }
            final long override = samplerOverrides != null ? samplerOverrides[target][unit] : 0;
            long sampHandle = override != 0 ? override : samplerBinder.getSamplerForUnit(st, unit, texGlId);
            if (sampHandle == 0) {
                sampHandle = resourceManager.getOrCreateDefaultSampler();
                if (sampHandle == 0) { warnMissingBinding(st, "sampler unit", unit, true); return false; }
                warnMissingBinding(st, "sampler unit", unit, false);
            }
            buf.get(i).texture(texHandle).sampler(sampHandle);
        }
        buf.position(0);
        SDL_BindGPUComputeSamplers(pass, 0, buf);
        if (integerTextures != null) SDL_BindGPUComputeStorageTextures(pass,
            map.roStorageTextureNames().length, integerTextures.flip());
        return true;
    }

    private void pushComputeUboData(ContextState st, long cb, ShaderManager.ProgramObject prog, int[] uboSlots) {
        final ByteBuffer[] blocks = uniformBlockOverrides;
        if (prog.lastComputeUboHash == null || prog.lastComputeUboHash.length != uboSlots.length) {
            prog.lastComputeUboHash = new long[uboSlots.length];
            prog.lastComputeCb = 0;
            prog.lastComputeFrame = 0;
        }
        final long curFrame = frameManager.getFrameNumber();
        final boolean cacheValid = cb == prog.lastComputeCb && curFrame == prog.lastComputeFrame
            && lastUniformProgram == prog && lastUniformCb == cb;
        final long[] cache = prog.lastComputeUboHash;
        if (!cacheValid) {
            for (int i = 0; i < cache.length; i++) cache[i] = 0L;
            prog.lastComputeCb = cb;
            prog.lastComputeFrame = curFrame;
        }
        lastUniformProgram = prog;
        lastUniformCb = cb;
        final ShaderManager.ComputeBindingMap map = prog.computeBindingMap;
        final int defaultSlot = map.ubos().defaultSlot();
        final UniformStaging us = st.uniformStaging(prog);
        for (int i = 0; i < uboSlots.length; i++) {
            final ByteBuffer view;
            if (i == defaultSlot) {
                if (us.fsUniformBuf == null || prog.fragmentUboSize <= 0) continue;
                view = us.fsUniformBuf;
                view.position(0).limit(prog.fragmentUboSize);
            } else if (blocks != null && i < blocks.length && blocks[i] != null) {
                view = blocks[i];
                view.position(0);
                if (!view.hasRemaining()) continue;
            } else {
                view = frameManager.uniformBlockView(st, uboSlots[i], map.ubos().blocks()[i].size());
                if (view == null) continue;
            }
            final int pos = view.position();
            final int len = view.remaining();
            view.position(0);
            final long hash = Hashing.hashBytes(view, pos, len);
            view.position(pos);
            if (cache[i] == hash && hash != 0L) {
                continue;
            }
            SDL_PushGPUComputeUniformData(cb, i, view);
            cache[i] = hash;
        }
    }

    private boolean bindRoStorageTextures(ContextState st, ShaderManager.ProgramObject prog, long pass, ShaderManager.ComputeBindingMap map, ComputeImageBindings images, MemoryStack stack) {
        final int[] units = map.roStorageTextureGlSlots();
        if (units.length == 0) return true;
        final PointerBuffer ptrs = stack.mallocPointer(units.length);
        for (int i = 0; i < units.length; i++) {
            long handle = images.readHandles[i];
            if (handle == 0) {
                final boolean moved = SamplerOverflow.isMoved(map.roStorageTextureNames()[i]);
                final int unit = moved ? ComputeImageBindings.movedSamplerUnit(prog, i)
                    : resolveUnit(prog.imageTextureUnits, map.roStorageTextureNames(), i, units[i]);
                final String kind = moved ? "sampler texture unit" : "RO storage image unit";
                handle = moved ? resourceManager.getOrCreateComputeStandInTexture(GL11.GL_RGBA8, GL11.GL_TEXTURE_2D, false)
                    : standInStorageTex(st, map, i, unit, false);
                warnMissingBinding(st, kind, unit, handle == 0);
                if (handle == 0) return false;
            }
            ptrs.put(images.imageSlot(i, map.roStorageTextureNames(), false), handle);
        }
        SDL_BindGPUComputeStorageTextures(pass, 0, ptrs);
        return true;
    }

    private boolean bindRoStorageBuffers(ContextState st, long pass, int[] slots, MemoryStack stack) {
        return bindRoStorageBuffers(st, pass, slots, stack, null);
    }

    private boolean bindRoStorageBuffers(ContextState st, long pass, int[] slots, MemoryStack stack,
                                         GeometryStorageBindings ranges) {
        if (slots.length == 0) return true;
        final PointerBuffer ptrs = stack.mallocPointer(slots.length);
        for (int i = 0; i < slots.length; i++) {
            long handle = ranges == null || slots[i] >= BufferSamplers.FIRST_BINDING
                ? resolveStorageBufHandle(st, slots[i])
                : resourceManager.getBufferHandle(ranges.readBuffer(slots[i]));
            if (handle == 0) {
                handle = resourceManager.getOrCreateFallbackStorageBuffer();
                if (handle == 0) { warnMissingBinding(st, "RO storage buffer slot", slots[i], true); return false; }
                warnMissingBinding(st, "RO storage buffer slot", slots[i], false);
            }
            ptrs.put(i, handle);
            st.frameUses.add(handle);
        }
        SDL_BindGPUComputeStorageBuffers(pass, 0, ptrs);
        return true;
    }

    ByteBuffer replayBlock(ContextState st, ShaderManager.ProgramObject twin, int i) {
        var stage = twin.computeBindingMap.ubos();
        var block = stage.blocks()[i];
        int binding = st.boundProgramObj.uniformBlocks.binding(block.name(), stage.slots()[i]);
        return frameManager.uniformBlockView(st, binding, block.size());
    }

}

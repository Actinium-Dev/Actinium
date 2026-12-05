package com.gtnewhorizons.angelica.sdlgpu.compute;

import com.gtnewhorizons.angelica.glsm.profiling.Tracy;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.Hashing;
import com.gtnewhorizons.angelica.sdlgpu.resource.FBOClearTracker;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager;
import com.gtnewhorizons.angelica.sdlgpu.sampler.MovedSamplerCopies;
import com.gtnewhorizons.angelica.sdlgpu.sampler.SamplerBinder;
import com.gtnewhorizons.angelica.sdlgpu.shader.ComputeStorageAliases;
import com.gtnewhorizons.angelica.sdlgpu.shader.IntegerSampledImages;
import com.gtnewhorizons.angelica.sdlgpu.shader.SamplerOverflow;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import com.gtnewhorizons.angelica.sdlgpu.shader.UniformStaging;
import com.gtnewhorizons.angelica.sdlgpu.util.MemoryAccess;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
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
import java.util.function.LongConsumer;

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
    private static final Tracy.ZoneId Z_SDL_COMPUTE_PASS = Tracy.zoneId("sdlComputePass", Tracy.COLOR_TERRAIN);
    private final ThreadLocal<ComputeImageBindings> activeImages = new ThreadLocal<>();
    private final LongOpenHashSet loggedMissingBindings = new LongOpenHashSet();
    private boolean droppedDispatchWarned;
    private ShaderManager.ProgramObject lastUniformProgram;
    private long lastUniformCb;
    private long[] samplerOverrides;
    private long[] rwBufferOverrides;
    private ByteBuffer[] uniformBlockOverrides;
    private LongConsumer bufferWritten;


    private void warnMissingBinding(ContextState st, int kindId, String kind, int slotOrUnit, boolean dropped) {
        final long key = ((long) st.boundProgram << 32) | ((long) kindId << 9) | ((long) (dropped ? 1 : 0) << 8) | (slotOrUnit & 0xFFL);
        if (!loggedMissingBindings.add(key)) return;
        LOG.warn("[ComputeBinder] program " + st.boundProgram + " has nothing bound at " + kind + " " + slotOrUnit + (dropped ? "; skipping the dispatch" : "; substituting a zeroed stand-in"), new Throwable("binding site"));
    }

    public void setSamplerOverrides(long[] byUnit) {
        samplerOverrides = byUnit;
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

    /** Reports native writable storage handles so captured binding overrides also invalidate CPU snapshots. */
    public void setBufferWrittenListener(LongConsumer listener) {
        bufferWritten = listener;
    }

    private long beginComputePass(ContextState st, boolean cycleRwBuffers, boolean bindRoBuffers, ByteBuffer[] blocks, boolean oneGroup) {
        return beginComputePass(st, cycleRwBuffers, bindRoBuffers, blocks, oneGroup, null);
    }

    private long beginComputePass(ContextState st, boolean cycleRwBuffers, boolean bindRoBuffers, ByteBuffer[] blocks,
                                  boolean oneGroup, ComputeStorageAliases storage) {
        final int programId = st.boundProgram;
        if (programId == 0) return 0;
        final ShaderManager.ProgramObject prog = shaderManager.getProgram(programId);
        if (prog == null || !prog.linked || prog.sdlComputePipeline == 0) return 0;

        frameManager.endRenderPassIfActive(FrameManager.PASS_END_COMPUTE);
        frameManager.endCopyPassIfActive();
        final ShaderManager.ComputeBindingMap map = prog.computeBindingMap;
        final int[] samplerSlots = map.samplerGlSlots();
        final int[] rwTexSlots = map.rwStorageTextureGlSlots();
        final int[] roBufSlots = storage == null ? map.roSsboGlSlots() : storage.readers;
        final int[] rwBufSlots = storage == null ? map.rwSsboGlSlots() : storage.writers;
        final int[] uboSlots = map.uboGlSlots();

        final ComputeImageBindings images = rwTexSlots.length == 0 && map.roStorageTextureGlSlots().length == 0
            ? null : new ComputeImageBindings(frameManager, resourceManager, prog);
        boolean opened = false;
        long pass = 0;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            if (images != null) images.prepare(st, prog, oneGroup, imageClears, samplerOverrides, movedSamplerCopies);
            prepareSamplers(st, prog);
            final long pipeline = images == null || storage != null ? prog.sdlComputePipeline : shaderManager.computePipeline(prog, images.aliases);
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
                FrameManager.warnDroppedOutsideFrame(droppedDispatchWarned, "compute dispatch");
                droppedDispatchWarned = true;
                return 0;
            }
            pass = SDL_BeginGPUComputePass(cb, rwTex, rwBuf);
            if (pass == 0) return 0;
            frameManager.noteComputePassBegun();
            if (rwBuf != null && bufferWritten != null) {
                for (int i = 0; i < rwBuf.limit(); i++) {
                    bufferWritten.accept(MemoryAccess.getAddress(rwBuf.address(i) + SDL_GPUStorageBufferReadWriteBinding.BUFFER));
                }
            }
            if (rwTex != null) {
                for (int i = 0; i < rwTex.limit(); i++) {
                    resourceManager.markTextureWritten(MemoryAccess.getAddress(rwTex.address(i) + SDL_GPUStorageTextureReadWriteBinding.TEXTURE));
                }
            }

            final boolean ok = bindComputeSamplers(st, prog, pass, samplerSlots, map.samplerNames(), stack)
                && bindRoStorageTextures(st, prog, pass, map, images, stack)
                && (!bindRoBuffers || bindRoStorageBuffers(st, pass, roBufSlots, stack));
            if (!ok) return 0;
            pushComputeUboData(st, cb, prog, uboSlots, blocks);

            if (storage == null) SDL_BindGPUComputePipeline(pass, pipeline);
            else shaderManager.bindStorageAliasPipeline(pass, prog, storage, images == null ? List.of() : images.aliases);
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
        imageClears = new FBOClearTracker(frameManager, resourceManager, shaderManager);
    }

    public void executeComputeDispatch(ContextState st, int gx, int gy, int gz, long indirectHandle, boolean indirect) {
        executeComputeDispatch(st, gx, gy, gz, indirectHandle, indirect, 0);
    }

    public void executeComputeDispatch(ContextState st, int gx, int gy, int gz, long indirectHandle, boolean indirect, int indirectOffset) {
        Tracy.beginZone(Z_SDL_COMPUTE_PASS);
        try {
            if (st.computeBatchRequested) {
                executeInBatchScope(st, gx, gy, gz, indirectHandle, indirect, indirectOffset);
                return;
            }
            final long pass = beginComputePass(st, false, true, uniformBlockOverrides, !indirect && gx == 1 && gy == 1 && gz == 1);
            if (pass == 0) return;
            if (indirect) SDL_DispatchGPUComputeIndirect(pass, indirectHandle, indirectOffset);
            else SDL_DispatchGPUCompute(pass, gx, gy, gz);
            endBatchedComputeDispatch(pass);
        } finally {
            Tracy.endZone();
        }
    }

    private void executeInBatchScope(ContextState st, int gx, int gy, int gz, long indirectHandle, boolean indirect, int indirectOffset) {
        final long cb = frameManager.getCommandBuffer();
        final ShaderManager.ProgramObject prog = shaderManager.getProgram(st.boundProgram);
        if (st.computeBatchPass != 0 && canJoinBatch(st, prog)) prepareSamplers(st, prog);
        if (st.computeBatchPass != 0 && canJoinBatch(st, prog)) {
            frameManager.noteComputeBatchJoin();
            final long pass = st.computeBatchPass;
            final ShaderManager.ComputeBindingMap map = prog.computeBindingMap;
            try (MemoryStack stack = MemoryStack.stackPush()) {
                final boolean ok = bindComputeSamplers(st, prog, pass, map.samplerGlSlots(), map.samplerNames(), stack)
                    && bindRoStorageBuffers(st, pass, map.roSsboGlSlots(), stack);
                if (!ok) return;
            }
            pushComputeUboData(st, cb, prog, map.uboGlSlots(), uniformBlockOverrides);
            if (indirect) SDL_DispatchGPUComputeIndirect(pass, indirectHandle, indirectOffset);
            else SDL_DispatchGPUCompute(pass, gx, gy, gz);
            return;
        }

        endBatchPassIfOpen(st);
        final long pass = beginComputePass(st, false, true, uniformBlockOverrides, !indirect && gx == 1 && gy == 1 && gz == 1);
        if (pass == 0) return;
        st.computeBatchPass = pass;
        frameManager.onComputeBatchInterrupt(() -> endBatchPassIfOpen(st));
        st.computeBatchProgram = st.boundProgram;
        snapshotRwBindings(st, prog);
        if (indirect) SDL_DispatchGPUComputeIndirect(pass, indirectHandle, indirectOffset);
        else SDL_DispatchGPUCompute(pass, gx, gy, gz);
    }

    public void endBatchPassIfOpen(ContextState st) {
        if (st.computeBatchPass != 0) {
            final long pass = st.computeBatchPass;
            st.computeBatchPass = 0;
            st.computeBatchProgram = 0;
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

    private boolean canJoinBatch(ContextState st, ShaderManager.ProgramObject prog) {
        if (prog == null || !prog.linked || prog.sdlComputePipeline == 0) return false;
        if (st.boundProgram != st.computeBatchProgram) return false;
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
        return beginComputePass(st, cycleRwBuffers, true, uniformBlockOverrides, false);
    }

    long beginComputePassWithUniformBlocks(ContextState st, ByteBuffer[] blocks, ComputeStorageAliases storage) {
        return beginComputePass(st, false, true, blocks, false, storage);
    }

    public long beginComputePassWithoutStorageBuffers(ContextState st) {
        return beginComputePass(st, false, false, uniformBlockOverrides, false);
    }

    public boolean bindRoStorageBufferHandles(long pass, ContextState st, long[] handlesByGlSlot) {
        if (pass == 0) return false;
        final ShaderManager.ProgramObject prog = shaderManager.getProgram(st.boundProgram);
        if (prog == null || !prog.linked) return false;
        final int[] slots = prog.computeBindingMap.roSsboGlSlots();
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
        final ShaderManager.ProgramObject prog = shaderManager.getProgram(st.boundProgram);
        if (prog == null || !prog.linked) return false;
        final ShaderManager.ComputeBindingMap map = prog.computeBindingMap;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            return bindComputeSamplers(st, prog, pass, map.samplerGlSlots(), map.samplerNames(), stack);
        }
    }

    private SDL_GPUStorageBufferReadWriteBinding.Buffer buildRwBufferBindings(ContextState st, int[] slots, MemoryStack stack, boolean cycle) {
        final SDL_GPUStorageBufferReadWriteBinding.Buffer buf = SDL_GPUStorageBufferReadWriteBinding.calloc(slots.length, stack);
        for (int i = 0; i < slots.length; i++) {
            final long handle = rwBufferOverrides != null && slots[i] < rwBufferOverrides.length ? rwBufferOverrides[slots[i]] : resolveStorageBufHandle(st, slots[i]);

            if (handle == 0) {
                warnMissingBinding(st, 1, "RW storage buffer slot", slots[i], true);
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
        SDL_DispatchGPUCompute(pass, gx, gy, gz);
    }

    @Override
    public void rebindRoStorageBuffers(ContextState st, long pass) {
        if (pass == 0) return;
        final ShaderManager.ProgramObject prog = shaderManager.getProgram(st.boundProgram);
        if (prog == null || !prog.linked) return;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            bindRoStorageBuffers(st, pass, prog.computeBindingMap.roSsboGlSlots(), stack);
        }
    }

    @Override
    public void endBatchedComputeDispatch(long pass) {
        if (pass == 0) return;
        SDL_EndGPUComputePass(pass);
        frameManager.noteComputePassEnded();
        final var images = activeImages.get();
        if (images != null) {
            activeImages.remove();
            images.finish(true);
        }
    }

    @Override
    public void pushPendingComputeUniforms(ContextState st) {
        pushPendingComputeUniforms(st, uniformBlockOverrides);
    }

    void pushPendingComputeUniforms(ContextState st, ByteBuffer[] blocks) {
        final int programId = st.boundProgram;
        if (programId == 0) return;
        final ShaderManager.ProgramObject prog = shaderManager.getProgram(programId);
        if (prog == null || !prog.linked) return;
        final long cb = frameManager.getCommandBuffer();
        if (cb == 0) return;
        final int[] uboSlots = prog.computeBindingMap.uboGlSlots();
        if (uboSlots.length == 0) return;
        pushComputeUboData(st, cb, prog, uboSlots, blocks);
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
        final int glId = st.boundSsboByIndex[slot];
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
                    warnMissingBinding(st, 0, "RW storage image unit", unit, true);
                    return null;
                }
                warnMissingBinding(st, 0, "RW storage image unit", unit, false);
            }
            buf.get(i).texture(handle).mip_level(images.writeMips[i]).layer(images.writeLayers[i]).cycle(false);
        }
        buf.position(0);
        return buf;
    }

    void prepareTexture(ContextState st, int texture) {
        samplerBinder.prepareTexture(st, texture);
    }

    private void prepareSamplers(ContextState st, ShaderManager.ProgramObject prog) {
        var map = prog.computeBindingMap;
        int[] slots = map.samplerGlSlots();
        for (int i = 0; i < slots.length; i++) {
            int unit = resolveUnit(prog.samplerTextureUnits, map.samplerNames(), i, slots[i]);
            prepareTexture(st, st.boundTexture(unit));
        }
    }

    private boolean bindComputeSamplers(ContextState st, ShaderManager.ProgramObject prog, long pass, int[] units, String[] names, MemoryStack stack) {
        if (units.length == 0) return true;
        final SDL_GPUTextureSamplerBinding.Buffer buf = SDL_GPUTextureSamplerBinding.calloc(units.length, stack);
        final int integerSamplers = prog.computeIntegerSamplers;
        final int signedIntegerSamplers = IntegerSampledImages.signedBindings(prog.computeSpirv);
        final PointerBuffer integerTextures = integerSamplers == 0 ? null : stack.mallocPointer(Integer.bitCount(integerSamplers));
        for (int i = 0; i < units.length; i++) {
            final int unit = resolveUnit(prog.samplerTextureUnits, names, i, units[i]);
            if (unit < 0 || unit >= st.boundTextures.length) {
                LOG.error("Compute program {}: sampler {} selects invalid unit {}", st.boundProgram, names[i], unit);
                return false;
            }
            final int texGlId = st.boundTextures[unit];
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
                if (texHandle == 0) { warnMissingBinding(st, 2, "sampler texture unit", unit, true); return false; }
                warnMissingBinding(st, 2, "sampler texture unit", unit, false);
            }
            final long override = samplerOverrides != null && unit >= 0 && unit < samplerOverrides.length ? samplerOverrides[unit] : 0;
            long sampHandle = override != 0 ? override : samplerBinder.getSamplerForUnit(st, unit, texGlId);
            if (sampHandle == 0) {
                sampHandle = resourceManager.getOrCreateDefaultSampler();
                if (sampHandle == 0) { warnMissingBinding(st, 3, "sampler unit", unit, true); return false; }
                warnMissingBinding(st, 3, "sampler unit", unit, false);
            }
            buf.get(i).texture(texHandle).sampler(sampHandle);
        }
        buf.position(0);
        SDL_BindGPUComputeSamplers(pass, 0, buf);
        if (integerTextures != null) SDL_BindGPUComputeStorageTextures(pass,
            prog.computeBindingMap.roStorageTextureNames().length, integerTextures.flip());
        return true;
    }

    private void pushComputeUboData(ContextState st, long cb, ShaderManager.ProgramObject prog, int[] uboSlots, ByteBuffer[] blocks) {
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
        final boolean[] isDefault = map.uboIsDefaultBlock();
        final UniformStaging us = st.uniformStaging(prog);
        for (int i = 0; i < uboSlots.length; i++) {
            final ByteBuffer view;
            if (i < isDefault.length && isDefault[i]) {
                if (us.fsUniformBuf == null || prog.fragmentUboSize <= 0) continue;
                view = us.fsUniformBuf;
                view.position(0).limit(prog.fragmentUboSize);
            } else if (blocks != null && i < blocks.length && blocks[i] != null) {
                view = blocks[i];
                view.position(0);
                if (!view.hasRemaining()) continue;
            } else {
                view = uniformBlockView(st, prog, i);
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
                final int unit = moved ? ComputeImageBindings.movedSamplerUnit(st, prog, i)
                    : resolveUnit(prog.imageTextureUnits, map.roStorageTextureNames(), i, units[i]);
                final String kind = moved ? "sampler texture unit" : "RO storage image unit";
                handle = moved ? resourceManager.getOrCreateComputeStandInTexture(GL11.GL_RGBA8, GL11.GL_TEXTURE_2D, false)
                    : standInStorageTex(st, map, i, unit, false);
                warnMissingBinding(st, moved ? 2 : 4, kind, unit, handle == 0);
                if (handle == 0) return false;
            }
            ptrs.put(i, handle);
        }
        SDL_BindGPUComputeStorageTextures(pass, 0, ptrs);
        return true;
    }

    private boolean bindRoStorageBuffers(ContextState st, long pass, int[] slots, MemoryStack stack) {
        if (slots.length == 0) return true;
        final PointerBuffer ptrs = stack.mallocPointer(slots.length);
        for (int i = 0; i < slots.length; i++) {
            long handle = resolveStorageBufHandle(st, slots[i]);
            if (handle == 0) {
                handle = resourceManager.getOrCreateFallbackStorageBuffer();
                if (handle == 0) { warnMissingBinding(st, 5, "RO storage buffer slot", slots[i], true); return false; }
                warnMissingBinding(st, 5, "RO storage buffer slot", slots[i], false);
            }
            ptrs.put(i, handle);
            st.frameUses.add(handle);
        }
        SDL_BindGPUComputeStorageBuffers(pass, 0, ptrs);
        return true;
    }

    public ByteBuffer uniformBlockView(ContextState st, ShaderManager.ProgramObject prog, int i) {
        final ShaderManager.ComputeBindingMap map = prog.computeBindingMap;
        final int[] uboSlots = map.uboGlSlots();
        final int[] declaredSizes = map.uboSizes();
        if (i >= uboSlots.length) return null;
        return frameManager.uniformBlockView(st, uboSlots[i], i < declaredSizes.length ? declaredSizes[i] : 0);
    }

}

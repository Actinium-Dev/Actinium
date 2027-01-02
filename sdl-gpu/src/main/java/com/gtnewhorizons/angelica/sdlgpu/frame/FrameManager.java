package com.gtnewhorizons.angelica.sdlgpu.frame;

import com.gtnewhorizons.angelica.config.SystemProperties;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.backend.VSyncMode;
import com.gtnewhorizons.angelica.glsm.debug.GLSMDebug;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMConfig;
import com.gtnewhorizons.angelica.glsm.profiling.DebugCounters;
import com.gtnewhorizons.angelica.glsm.profiling.RenderProfiling;
import com.gtnewhorizons.angelica.glsm.profiling.ProfilePoint;
import com.gtnewhorizons.angelica.glsm.profiling.ProfileGauge;
import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.sdlgpu.device.Submits;
import com.gtnewhorizons.angelica.sdlgpu.resource.BufferParams;
import com.gtnewhorizons.angelica.sdlgpu.resource.ByteRegionCopy;
import com.gtnewhorizons.angelica.sdlgpu.resource.FboState;
import com.gtnewhorizons.angelica.sdlgpu.resource.PersistentMapping;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager;
import com.gtnewhorizons.angelica.sdlgpu.resource.UploadArena;
import com.gtnewhorizons.angelica.spirv.util.MemoryAccess;
import com.gtnewhorizons.angelica.glsm.threading.ThreadRegistry;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import org.lwjgl.opengl.GL30;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.PointerBuffer;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDL_FColor;
import org.lwjgl.sdl.SDL_GPUBlitInfo;
import org.lwjgl.sdl.SDL_GPUBlitRegion;
import org.lwjgl.sdl.SDL_GPUColorTargetInfo;
import org.lwjgl.sdl.SDL_GPUDepthStencilTargetInfo;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.lwjgl.sdl.SDLGPU.SDL_AcquireGPUCommandBuffer;
import static org.lwjgl.sdl.SDLGPU.SDL_AcquireGPUSwapchainTexture;
import static org.lwjgl.sdl.SDLGPU.SDL_BeginGPUCopyPass;
import static org.lwjgl.sdl.SDLGPU.SDL_BeginGPURenderPass;
import static org.lwjgl.sdl.SDLGPU.SDL_CancelGPUCommandBuffer;
import static org.lwjgl.sdl.SDLGPU.SDL_EndGPUCopyPass;
import static org.lwjgl.sdl.SDLGPU.SDL_EndGPURenderPass;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_FILTER_LINEAR;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_LOADOP_CLEAR;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_LOADOP_LOAD;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_STOREOP_STORE;
import static org.lwjgl.sdl.SDLGPU.SDL_UnmapGPUTransferBuffer;
import static org.lwjgl.sdl.SDLGPU.SDL_WaitAndAcquireGPUSwapchainTexture;
import static org.lwjgl.sdl.SDLGPU.SDL_WaitForGPUSwapchain;
import static org.lwjgl.sdl.SDLGPU.nSDL_BlitGPUTexture;
import static org.lwjgl.sdl.SDLSurface.SDL_FLIP_NONE;
import static org.lwjgl.sdl.SDLSurface.SDL_FLIP_VERTICAL;
import static org.lwjgl.system.MemoryStack.stackPush;

/**
 * Per-frame command buffer lifecycle: acquire, render pass, submit. Emulates OpenGL's per-context client state.
 */
public final class FrameManager {
    private static final Logger LOG = LogManager.getLogger("Actinium-SDLGPU");

    private static final ProfilePoint Z_SDL_FENCE_WAIT = new ProfilePoint("sdlFenceWait");
    private static final ProfilePoint Z_SDL_SUBMIT = new ProfilePoint("sdlSubmit");
    private static final ProfilePoint Z_SDL_ACQUIRE_WAIT = new ProfilePoint("sdlAcquireWait");

    private static final ProfilePoint Z_SDL_GPU_WAIT = new ProfilePoint("sdlGpuWait");
    private final Device device;
    private ResourceManager resourceManager;
    private BufferReadback bufferReadback;

    /** Reads GPU bytes after submitting preceding commands in the active context. */
    @FunctionalInterface
    public interface BufferReadback {
        /** Writes size bytes at the destination position and advances that position. */
        void read(long handle, int offset, int size, ByteBuffer destination);
    }

    public void setBufferReadback(BufferReadback reader) {
        bufferReadback = reader;
    }

    public void readBuffer(long handle, int offset, int size, ByteBuffer destination) {
        if (bufferReadback == null) throw new IllegalStateException("GPU buffer readback is unavailable");
        int end = Math.addExact(destination.position(), size);
        bufferReadback.read(handle, offset, size, destination);
        if (destination.position() != end) throw new IllegalStateException("Incomplete GPU buffer readback");
    }

    public static final int PASS_END_CLEAR = 0;
    public static final int PASS_END_COMPUTE = 1;
    public static final int PASS_END_COPY = 2;
    public static final int PASS_END_TARGET = 3;
    public static final int PASS_END_UNIFORM_BLOCK = 4;
    public static final int PASS_END_FRAME_END = 5;
    public static final int PASS_END_LOGIC_OP = 6;
    public static final int PASS_END_READBACK = 7;
    public static final int PASS_END_CAUSE_COUNT = 8;

    private boolean submitTracked(FrameState f, long cb) {
        interruptComputeBatch(f);
        if (cb == f.commandBuffer) {
            if (f.requiredTextureUploadSeq != 0) resourceManager.awaitTextureUpload(f.requiredTextureUploadSeq);
            f.requiredTextureUploadSeq = 0;
            f.textureUses.clear();
        }
        if (!f.wantFenceOnNextSubmit) return Submits.submit(cb);
        f.wantFenceOnNextSubmit = false;
        if (f.lastAcquiredFence != 0) device.fenceReleaser().release(f.lastAcquiredFence);
        f.lastAcquiredFence = Submits.submitAndAcquireFence(cb);
        return f.lastAcquiredFence != 0;
    }

    public long uniformBlockBytes(ContextState st, int binding) {
        int buffer = st.boundUboByIndex[binding];
        long offset = st.uboRangeOffset[binding];
        if (buffer == 0 || offset < 0) return 0;
        long available = Math.max(0, resourceManager.getBufferSize(buffer) - offset);
        long length = st.uboRangeSize[binding];
        return length > 0 ? Math.min(length, available) : available;
    }

    /** A readback can submit the command buffer, so it must precede the render or compute pass. */
    public boolean prepareUniformBlocks(ContextState st) {
        st.gpuUniformSlots = 0;
        if (st.boundProgramObj == null || st.boundProgramObj.uniformBlocks.count() == 0) return true;
        var bindings = st.boundProgramObj.uniformBlocks;
        if (!bindings.validRanges(st, this, null)) return false;
        bindings.prepareGpuBlocks(st, this);
        return true;
    }

    public void prepareUniformBlock(ContextState st, int binding, int size) {
        int id = st.boundUboByIndex[binding];
        long handle = resourceManager.getBufferHandle(id);
        if (handle == 0) return;
        long offset = st.uboRangeOffset[binding];
        PersistentMapping writes = uniformWrites(id);
        if (writes != null && writes.covers(offset, size)) return;
        int bit = 1 << binding;
        ByteBuffer bytes = st.gpuUniformBlocks[binding];
        if ((st.gpuUniformSlots & bit) != 0 && bytes.limit() >= size) return;
        if (bytes == null || bytes.capacity() < size) st.gpuUniformBlocks[binding] = bytes = ByteBuffer.allocateDirect(size);
        boolean debug = GLSMDebug.isEnabled() && GLSMDebug.shouldLogDrawDiagnostics();
        long start = debug ? System.nanoTime() : 0;
        readBuffer(handle, BufferParams.sdlBytes(offset), size, bytes.clear().limit(size));
        if (debug) LOG.info("[IrisUniformBlocks] program={} binding={} buffer={} offset={} readBytes={} readNs={}",
            st.boundProgram, binding, id, offset, size, System.nanoTime() - start);
        bytes.flip();
        st.gpuUniformSlots |= bit;
        st.uboRangeGen++;
    }

    private PersistentMapping uniformWrites(int id) {
        PersistentMapping mapping = resourceManager.getPersistentMapping(id);
        if (mapping == null || mapping.sharesUniformStore) return null;
        int flags = mapping.accessFlags & (GL30.GL_MAP_WRITE_BIT | GL30.GL_MAP_FLUSH_EXPLICIT_BIT);
        return flags == GL30.GL_MAP_WRITE_BIT ? mapping : null;
    }

    public ByteBuffer uniformBlockView(ContextState st, int binding, int size) {
        if (uniformBlockBytes(st, binding) < size) return null;
        final int glId = st.boundUboByIndex[binding];
        final long startOffset = st.uboRangeOffset[binding];
        final PersistentMapping mapping = uniformWrites(glId);
        if (mapping != null && mapping.covers(startOffset, size)) {
            return getUboPushView(glId, mapping.staging, (int) mapping.stagingIndex(startOffset), size);
        }
        final boolean downloaded = (st.gpuUniformSlots & (1 << binding)) != 0;
        final ByteBuffer shadow = downloaded ? st.gpuUniformBlocks[binding] : resourceManager.getUboShadow(glId);
        final int offset = downloaded ? 0 : Math.toIntExact(startOffset);
        if (shadow == null || size > shadow.capacity() - offset) return null;
        final ByteBuffer source = downloaded ? shadow.clear().limit(size) : getUboPushView(glId, shadow, offset, size);
        if (mapping == null) return source;
        final long start = Math.max(startOffset, mapping.offset);
        final long end = Math.min(startOffset + size, mapping.offset + mapping.length);
        if (end <= start) return source;

        // A block crossing the mapping boundary needs both sources in a contiguous SDL push.
        final FrameState f = frame();
        if (f.uboScratch == null || f.uboScratch.capacity() < size) f.uboScratch = ByteBuffer.allocateDirect(size);
        final ByteBuffer scratch = f.uboScratch.clear().limit(size);
        ByteRegionCopy.copyByteRegion(shadow, offset, scratch, 0, size);
        final int overlap = (int) (end - start);
        ByteRegionCopy.copyByteRegion(mapping.staging, (int) mapping.stagingIndex(start), scratch, (int) (start - startOffset), overlap);
        return scratch;
    }

    private ByteBuffer getUboPushView(int bufferGlId, ByteBuffer source, int offset, int size) {
        final FrameState f = frame();
        ByteBuffer view = f.uboPushViews.get(bufferGlId);
        if (view == null || f.uboPushViewSource.get(bufferGlId) != source) {
            view = source.duplicate().order(source.order());
            f.uboPushViews.put(bufferGlId, view);
            f.uboPushViewSource.put(bufferGlId, source);
        }
        return view.limit(offset + size).position(offset);
    }

    private volatile boolean globalSyncAtNextBeginFrame;

    private final ThreadRegistry<FrameState> registeredFrames = new ThreadRegistry<>(new FrameState[0]);

    public FrameState frame() {
        final FrameState f = registeredFrames.current();
        return f != null ? f : registeredFrames.register(new FrameState());
    }

    public int registeredFrameCount() {
        return registeredFrames.size();
    }

    public FrameState busiestFrame() {
        final FrameState[] frames = registeredFrames.snapshot();
        FrameState best = null;
        for (final FrameState f : frames) {
            if (best == null || f.frameNumber > best.frameNumber) best = f;
        }
        return best != null ? best : frame();
    }

    public static final long FBO0_LAYOUT_HASH = 0x5CA1AB1E5CA1AB1EL;

    private final OffscreenTarget finalTarget = new OffscreenTarget();

    public OffscreenTarget finalTarget() { return finalTarget; }

    public void destroyFinalTarget() {
        if (resourceManager != null) finalTarget.destroy(resourceManager);
    }

    public static final long MAX_PENDING_UPLOAD_BYTES = 16L * 1024L * 1024L;
    public static final int MAX_PENDING_UPLOAD_COMMANDS = 256;

    private Runnable beforeEndCopyPass;


    private final PresentFences presentFences;

    public FrameManager(Device device) {
        this.device = device;
        this.presentFences = new PresentFences(device::flushCompletedCommands, device::releaseFence);
    }


    public void setResourceManager(ResourceManager resourceManager) {
        this.resourceManager = resourceManager;
    }

    public void beginFrame() {
        final FrameState f = frame();
        if (f.frameActive) {
            LOG.warn("beginFrame() called while frame already active on thread {}", Thread.currentThread().getName());
            return;
        }

        flushPendingUploadCommandBuffer(f);
        if (globalSyncAtNextBeginFrame) {
            globalSyncAtNextBeginFrame = false;
            long sdlFenceWaitToken1 = RenderProfiling.beginCpu(Z_SDL_FENCE_WAIT);
            try { device.waitIdle(); }
            finally { RenderProfiling.endCpu(sdlFenceWaitToken1); }
        }

        f.commandBuffer = SDL_AcquireGPUCommandBuffer(device.getDevice());
        if (f.commandBuffer == 0) {
            throw new RuntimeException("Failed to acquire GPU command buffer: " + SDLError.SDL_GetError());
        }

        f.textureUploadSeqs.clear();
        f.swapchainUnavailable = false;
        f.presentedThisFrame = false;

        maintainFinalTarget();

        f.frameActive = true;
        f.renderPass = 0;
        f.currentColorTarget = 0;
        f.currentDepthTarget = 0;
        f.frameNumber++;
        // FBO 0 keeps the same color and depth attachments across submissions within this frame.
        f.clearedThisFrame = false;
        f.depthClearedThisFrame = false;
        f.fbo0UsedThisFrame = false;
    }

    private static final long FINAL_TARGET_SIZE_POLL_NANOS = 1_000_000_000L;

    private long finalTargetPollNanos;
    private volatile Thread mainThread;

    public void setMainThread(Thread thread) {
        this.mainThread = thread;
    }

    // Resizing releases a texture an in-flight present may still reference, so drain before ensureSize.
    private void maintainFinalTarget() {
        if (resourceManager == null) return;
        final Thread owner = mainThread;
        if (owner != null && Thread.currentThread() != owner) return;

        final long now = System.nanoTime();
        final boolean poll = finalTargetPollNanos == 0L || now - finalTargetPollNanos >= FINAL_TARGET_SIZE_POLL_NANOS;
        if (!poll && !device.wasWindowResized() && finalTarget.isReady()) return;
        if (poll) finalTargetPollNanos = now;

        final long size = device.getWindowSizeInPixels();
        if (size == 0L) return;
        final int width = (int) (size >> 32);
        final int height = (int) size;
        if (finalTarget.isReady() && width == finalTarget.width() && height == finalTarget.height()) return;

        if (presenter != null) presenter.drain();
        finalTarget.ensureSize(device, resourceManager, width, height);
    }

    public void markFrameEmpty(FrameState f) {
        f.emptyFramesThisFrame++;
    }

    private static boolean isFbo0PassOpen(FrameState f) {
        return f.renderPass != 0 && f.activeLayoutHash == FBO0_LAYOUT_HASH;
    }

    public static boolean fbo0PassStaysOpen(ContextState st, FrameState f) {
        return isFbo0PassOpen(f)
            && !st.pendingSwapchainClear && !st.pendingSwapchainDepthClear && !st.pendingSwapchainStencilClear;
    }

    public boolean ensureFbo0RenderPass(FrameState f, ContextState st) {
        if (fbo0PassStaysOpen(st, f)) return false;
        final boolean clearColor = st.pendingSwapchainClear;
        if (isFbo0PassOpen(f)) {
            endRenderPassIfActive(f, PASS_END_CLEAR);
        }
        final boolean applied = ensureFbo0RenderPass(f,
            clearColor ? st.pendingSwapchainR : st.clearR,
            clearColor ? st.pendingSwapchainG : st.clearG,
            clearColor ? st.pendingSwapchainB : st.clearB,
            clearColor ? st.pendingSwapchainA : st.clearA,
            clearColor,
            st.pendingSwapchainDepthClear, st.pendingSwapchainDepthClear ? st.pendingSwapchainDepth : st.depthClearValue,
            st.pendingSwapchainStencilClear, st.pendingSwapchainStencilClear ? st.pendingSwapchainStencil : st.stencilClearValue);
        if (!applied) return false;
        st.pendingSwapchainClear = false;
        st.pendingSwapchainDepthClear = false;
        st.pendingSwapchainStencilClear = false;
        return true;
    }

    private boolean ensureFbo0RenderPass(FrameState f, float clearR, float clearG, float clearB, float clearA, boolean clear, boolean clearDepth, float depthValue, boolean clearStencil, int stencilValue) {
        if (!finalTarget.isReady() || f.commandBuffer == 0) return false;

        endActiveEncoders(f, PASS_END_TARGET);

        if (!f.clearedThisFrame) {
            clear = true;
        }

        final long depthTexture = resourceManager != null ? resourceManager.getOrCreateSwapchainDepthStencil(finalTarget.width(), finalTarget.height()) : 0L;
        if (depthTexture != 0 && !f.depthClearedThisFrame) {
            clearDepth = true;
            clearStencil = true;
        }

        try (var stack = stackPush()) {
            final SDL_GPUColorTargetInfo.Buffer colorTargets = SDL_GPUColorTargetInfo.calloc(1, stack);
            final long ctAddr = colorTargets.get(0).address();
            MemoryAccess.putAddress(ctAddr + SDL_GPUColorTargetInfo.TEXTURE, finalTarget.colorTexture());
            MemoryAccess.putInt(ctAddr + SDL_GPUColorTargetInfo.LOAD_OP, clear ? SDL_GPU_LOADOP_CLEAR : SDL_GPU_LOADOP_LOAD);
            MemoryAccess.putInt(ctAddr + SDL_GPUColorTargetInfo.STORE_OP, SDL_GPU_STOREOP_STORE);

            if (clear) {
                final long ccAddr = ctAddr + SDL_GPUColorTargetInfo.CLEAR_COLOR;
                MemoryAccess.putFloat(ccAddr + SDL_FColor.R, clearR);
                MemoryAccess.putFloat(ccAddr + SDL_FColor.G, clearG);
                MemoryAccess.putFloat(ccAddr + SDL_FColor.B, clearB);
                MemoryAccess.putFloat(ccAddr + SDL_FColor.A, clearA);
                f.clearedThisFrame = true;
            }

            SDL_GPUDepthStencilTargetInfo depthTarget = null;
            if (depthTexture != 0) {
                depthTarget = SDL_GPUDepthStencilTargetInfo.calloc(stack);
                final long dtAddr = depthTarget.address();
                MemoryAccess.putAddress(dtAddr + SDL_GPUDepthStencilTargetInfo.TEXTURE, depthTexture);
                MemoryAccess.putInt(dtAddr + SDL_GPUDepthStencilTargetInfo.LOAD_OP, clearDepth ? SDL_GPU_LOADOP_CLEAR : SDL_GPU_LOADOP_LOAD);
                MemoryAccess.putInt(dtAddr + SDL_GPUDepthStencilTargetInfo.STORE_OP, SDL_GPU_STOREOP_STORE);
                MemoryAccess.putFloat(dtAddr + SDL_GPUDepthStencilTargetInfo.CLEAR_DEPTH, depthValue);
                MemoryAccess.putInt(dtAddr + SDL_GPUDepthStencilTargetInfo.STENCIL_LOAD_OP, clearStencil ? SDL_GPU_LOADOP_CLEAR : SDL_GPU_LOADOP_LOAD);
                MemoryAccess.putInt(dtAddr + SDL_GPUDepthStencilTargetInfo.STENCIL_STORE_OP, SDL_GPU_STOREOP_STORE);
                MemoryAccess.putByte(dtAddr + SDL_GPUDepthStencilTargetInfo.CLEAR_STENCIL, (byte) stencilValue);
                if (clearDepth && clearStencil) f.depthClearedThisFrame = true;
            }

            if (preRenderPassHook != null) preRenderPassHook.run();
            assertNoEncoderActive(f, "SDL_BeginGPURenderPass(swapchain)");
            f.renderPass = SDL_BeginGPURenderPass(f.commandBuffer, colorTargets, depthTarget);
            if (f.renderPass == 0) {
                throw new RuntimeException("Failed to begin render pass: " + SDLError.SDL_GetError());
            }
            f.renderPassGeneration++;
            f.swapchainPassesThisFrame++;
            f.currentColorTarget = finalTarget.colorTexture();
            f.currentDepthTarget = depthTexture;
            f.activeLayoutHash = FBO0_LAYOUT_HASH;
            f.fbo0UsedThisFrame = true;
            finalTarget.markContent();
        }
        return true;
    }


    private volatile Runnable preRenderPassHook;
    private volatile Runnable renderPassEndHook;
    private volatile Runnable beforeSubmit;
    private volatile Runnable autoSubmit = this::submitMidFrame;
    private volatile Runnable afterPresent;

    public void setPreRenderPassHook(Runnable hook) { this.preRenderPassHook = hook; }

    public void setRenderPassEndHook(Runnable hook) { this.renderPassEndHook = hook; }

    public void noteComputePassBegun() {
        final FrameState f = frame();
        f.computePassesThisFrame++;
        f.computePassOpen = true;
    }

    public void noteComputePassEnded() {
        final FrameState f = frame();
        f.computePassOpen = false;
        f.interruptComputeBatch = null;
    }

    public void onComputeBatchInterrupt(Runnable endPass) {
        frame().interruptComputeBatch = endPass;
    }

    private static void interruptComputeBatch(FrameState f) {
        if (f.interruptComputeBatch != null) f.interruptComputeBatch.run();
    }

    public void noteComputeBatchJoin() { frame().computeBatchJoinsThisFrame++; }

    public void noteUniformPushBytes(long bytes) {
        final FrameState f = frame();
        f.uniformPushBytesThisFrame += bytes;
        f.uniformPushesThisFrame++;
    }

    public void noteUniformPushSkipped() { frame().uniformPushSkipsThisFrame++; }

    public void noteExternalUboPush() { frame().externalUboPushesThisFrame++; }

    public void noteExternalUboPushSkipped() { frame().externalUboPushSkipsThisFrame++; }

    public void notePerFrameBlockPassBreak() { frame().perFrameBlockPassBreaksThisFrame++; }

    public void noteBatchBreakPipeline() { frame().batchBreakPipelineThisFrame++; }

    public void noteBatchBreakSampler() { frame().batchBreakSamplerThisFrame++; }

    public void noteStateApply() { frame().stateAppliesThisFrame++; }

    public void notePersistentDrain() { frame().persistentDrainsThisFrame++; }

    public void noteUniformBlockFlush(int block, long bytes) {
        final FrameState f = frame();
        f.uniformBlockFlushesThisFrame[block]++;
        f.uniformBlockBytesThisFrame[block] += bytes;
    }

    public void noteMipGen() { frame().mipGensThisFrame++; }

    public void noteMipGenSubmit() { frame().mipGenSubmitsThisFrame++; }

    public void noteBlit() { frame().blitsThisFrame++; }

    public void noteClearPass() { frame().clearPassesThisFrame++; }

    public void noteMaterializedClearPass() { frame().materializedClearPassesThisFrame++; }

    public void noteInPassClear() { frame().inPassClearsThisFrame++; }

    public long beginRenderPass(SDL_GPUColorTargetInfo.Buffer colorTargets, SDL_GPUDepthStencilTargetInfo depthTarget) {
        final FrameState f = frame();
        endActiveEncoders(f, PASS_END_TARGET);
        if (preRenderPassHook != null) preRenderPassHook.run();
        assertNoEncoderActive(f, "SDL_BeginGPURenderPass");
        f.renderPass = SDL_BeginGPURenderPass(f.commandBuffer, colorTargets, depthTarget);
        if (f.renderPass == 0) {
            throw new RuntimeException("Failed to begin render pass: " + SDLError.SDL_GetError());
        }
        f.renderPassGeneration++;
        f.fboPassesThisFrame++;
        f.currentColorTarget = colorTargets != null && colorTargets.remaining() > 0 ? colorTargets.texture() : 0;
        f.currentDepthTarget = depthTarget != null ? MemoryAccess.getAddress(depthTarget.address() + SDL_GPUDepthStencilTargetInfo.TEXTURE) : 0;
        if (resourceManager != null) {
            if (colorTargets != null) {
                for (int i = colorTargets.position(); i < colorTargets.limit(); i++) {
                    resourceManager.markTextureWritten(MemoryAccess.getAddress(colorTargets.address(i) + SDL_GPUColorTargetInfo.TEXTURE));
                }
            }
            resourceManager.markTextureWritten(f.currentDepthTarget);
        }
        return f.renderPass;
    }

    public void endRenderPassIfActive() {
        endRenderPassIfActive(frame(), PASS_END_TARGET);
    }

    public void endRenderPassIfActive(FrameState f) {
        endRenderPassIfActive(f, PASS_END_TARGET);
    }

    public void endRenderPassIfActive(int cause) {
        endRenderPassIfActive(frame(), cause);
    }

    public void endRenderPassIfActive(FrameState f, int cause) {
        interruptComputeBatch(f);
        if (f.renderPass != 0) {
            f.passEndCauseCountsThisFrame[cause]++;
            SDL_EndGPURenderPass(f.renderPass);
            f.renderPass = 0;
            f.currentColorTarget = 0;
            f.currentDepthTarget = 0;
            f.activeLayoutHash = 0;
            final Runnable hook = renderPassEndHook;
            if (hook != null) hook.run();
        }
    }

    private void endActiveEncoders(FrameState f, int cause) {
        endCopyPassIfActive(f);
        endRenderPassIfActive(f, cause);
    }

    private void assertNoEncoderActive(FrameState f, String about) {
        if (!GLSMDebug.isEnabled()) return;
        if (f.renderPass != 0 || f.copyPass != 0 || f.computePassOpen) {
            LOG.error("Encoder invariant violated before {}: renderPass={} copyPass={} computePassOpen={} on CB={}", about, f.renderPass, f.copyPass, f.computePassOpen, f.commandBuffer);
            endActiveEncoders(f, PASS_END_TARGET);
            throw new IllegalStateException("Encoder invariant violated before " + about);
        }
    }

    private volatile boolean acquireThreadReported;

    static boolean acquireAffinityViolated(Thread self, Thread window) {
        return window != null && window != self;
    }

    private void checkAcquireOnWindowThread() {
        if (acquireThreadReported) return;
        final Thread self = Thread.currentThread();
        final Thread window = device.getWindowThread();
        if (!acquireAffinityViolated(self, window)) return;
        acquireThreadReported = true;

        final String message = "Swapchain acquired on '" + self.getName() + "', window created on '" + window.getName() + "'";
        if (SystemProperties.isDeobf() && GLSMConfig.sdlGpuPresenterThread) throw new IllegalStateException(message);
        LOG.warn(message);
    }

    public long ensureCopyPass() {
        return ensureCopyPass(PASS_END_COPY);
    }

    public long ensureCopyPass(int cause) {
        final FrameState f = frame();
        if (f.copyPass != 0) {
            if (shouldAutoSubmitPendingUpload(f)) {
                endCopyPassIfActive(f);
                if (f.pendingUploadCommandBuffer != 0) flushPendingUploadCommandBuffer(f);
                else if (f.commandBuffer != 0) autoSubmit.run();
            } else {
                return f.copyPass;
            }
        }
        endActiveEncoders(f, cause);
        final long cb = getCommandBuffer(f);
        if (cb == 0) return 0;
        assertNoEncoderActive(f, "SDL_BeginGPUCopyPass");
        f.copyPass = SDL_BeginGPUCopyPass(cb);
        if (RenderProfiling.isEnabled()) f.copyPassesThisFrame++;
        return f.copyPass;
    }

    public long getCopyPass() {
        return frame().copyPass;
    }

    public void setBeforeEndCopyPassCallback(Runnable callback) {
        this.beforeEndCopyPass = callback;
    }

    public void setBeforeSubmitCallback(Runnable callback) {
        this.beforeSubmit = callback;
    }

    /** Automatic submissions must publish the same streamed data as explicit mid-frame submissions. */
    public void setAutoSubmitCallback(Runnable callback) {
        this.autoSubmit = callback;
    }


    public void setAfterPresentCallback(Runnable callback) {
        this.afterPresent = callback;
    }

    public void requestFlushOnAllRegisteredFrames() {
        for (final FrameState f : registeredFrames.snapshot()) {
            f.flushRequested = true;
        }
    }

    public void requestSyncFlushOnAllRegisteredFrames() {
        globalSyncAtNextBeginFrame = true;
        for (final FrameState f : registeredFrames.snapshot()) {
            f.flushRequested = true;
            f.syncOnNextFlush = true;
        }
    }

    public void endCopyPassIfActive() {
        endCopyPassIfActive(frame());
    }

    private void endCopyPassIfActive(FrameState f) {
        if (f.copyPass != 0) {
            if (beforeEndCopyPass != null) beforeEndCopyPass.run();
            SDL_EndGPUCopyPass(f.copyPass);
            f.copyPass = 0;
        }
    }

    public void endFrame() {
        final FrameState f = frame();
        if (!f.frameActive) return;

        if (beforeSubmit != null) beforeSubmit.run();

        endCopyPassIfActive(f);
        endRenderPassIfActive(f, PASS_END_FRAME_END);

        if (f.commandBuffer != 0) {
            long sdlSubmitToken2 = RenderProfiling.beginCpu(Z_SDL_SUBMIT);
            try {
                if (!submitTracked(f, f.commandBuffer)) {
                    device.reportGpuFailure("submit GPU command buffer");
                }
            } finally {
                RenderProfiling.endCpu(sdlSubmitToken2);
            }
            f.submitsThisFrame++;
            f.commandBuffer = 0;
            f.pendingUploadBytes = 0;
            f.pendingUploadCommands = 0;
        }

        drainWindowPresentCounters(f);

        if (RenderProfiling.isEnabled() && resourceManager != null) {
            SdlFramePlots.emit(f, resourceManager);
        } else {
            f.lastEndFrameNanos = 0;
        }

        f.midFrameSubmitsThisFrame = 0;

        f.lastPlottedRenderPassGen = f.renderPassGeneration;
        f.computePassesThisFrame = 0;
        f.submitsThisFrame = 0;
        f.uniformPushBytesThisFrame = 0;
        f.uniformPushesThisFrame = 0;
        f.uniformPushSkipsThisFrame = 0;
        f.externalUboPushesThisFrame = 0;
        f.externalUboPushSkipsThisFrame = 0;
        f.persistentDrainsThisFrame = 0;
        Arrays.fill(f.uniformBlockFlushesThisFrame, 0);
        Arrays.fill(f.uniformBlockBytesThisFrame, 0L);
        f.perFrameBlockPassBreaksThisFrame = 0;
        f.batchBreakPipelineThisFrame = 0;
        f.batchBreakSamplerThisFrame = 0;
        f.stateAppliesThisFrame = 0;
        f.acquireWaitNanosThisFrame = 0;
        f.mipGensThisFrame = 0;
        f.gpuWaitNanosThisFrame = 0;
        f.mipGenSubmitsThisFrame = 0;
        f.uploadFlushSubmitsThisFrame = 0;
        f.blitsThisFrame = 0;
        f.clearPassesThisFrame = 0;
        f.swapchainPassesThisFrame = 0;
        f.fboPassesThisFrame = 0;
        f.arenaSubmitsThisFrame = 0;
        f.arenaOverflowFlushesThisFrame = 0;
        f.copyPassesThisFrame = 0;
        f.materializedClearPassesThisFrame = 0;
        f.inPassClearsThisFrame = 0;
        Arrays.fill(f.passEndCauseCountsThisFrame, 0);
        f.presentSkipsThisFrame = 0;
        f.emptyFramesThisFrame = 0;
        f.droppedDrawsThisFrame = 0;
        f.computeBatchJoinsThisFrame = 0;

        f.frameActive = false;
    }


    public void submitMidFrame() {
        final FrameState f = frame();
        if (f.commandBuffer == 0) {
            if (f.wantFenceOnNextSubmit) getOrCreatePendingUploadCommandBuffer(f);
            flushPendingUploadCommandBuffer(f);
            return;
        }
        endCopyPassIfActive(f);
        endRenderPassIfActive(f, PASS_END_FRAME_END);
        long sdlSubmitToken3 = RenderProfiling.beginCpu(Z_SDL_SUBMIT);
        try {
            if (!submitTracked(f, f.commandBuffer)) {
                device.reportGpuFailure("mid-frame submit");
            }
        } finally {
            RenderProfiling.endCpu(sdlSubmitToken3);
        }
        f.submitsThisFrame++;
        f.midFrameSubmitsThisFrame++;
        f.commandBuffer = 0;
        f.pendingUploadBytes = 0;
        f.pendingUploadCommands = 0;
        if (f.frameActive) {
            reacquireCommandBuffer();
        }
    }

    public void presentFrame() {
        final FrameState f = frame();
        if (f.frameActive) {
            endFrame();
        }
        presentFinalTarget();
        beginFrame();
    }

    public long getCommandBuffer() {
        return getCommandBuffer(frame());
    }

    public static void warnDroppedOutsideFrame(String operation) {
        LOG.warn("{} was issued with no live command buffer and has been dropped; the caller runs after the frame was " + "submitted (thread={})", operation, Thread.currentThread().getName(), new Throwable("call site"));
    }

    public long getCommandBuffer(FrameState f) {
        if (f.flushRequested) {
            if (f.commandBuffer == 0 && f.pendingUploadCommandBuffer != 0) {
                endCopyPassIfActive(f);
                flushPendingUploadCommandBuffer(f);
            }
            f.flushRequested = false;
        }
        if (f.commandBuffer != 0) return f.commandBuffer;
        return getOrCreatePendingUploadCommandBuffer(f);
    }

    public void recordUploadCommands(long bytes, int commands) {
        final FrameState f = frame();
        f.pendingUploadBytes += bytes;
        f.pendingUploadCommands += commands;
    }

    public boolean shouldAutoSubmitPendingUpload() {
        return shouldAutoSubmitPendingUpload(frame());
    }

    private boolean shouldAutoSubmitPendingUpload(FrameState f) {
        return f.pendingUploadBytes >= MAX_PENDING_UPLOAD_BYTES || f.pendingUploadCommands >= MAX_PENDING_UPLOAD_COMMANDS;
    }

    private long getOrCreatePendingUploadCommandBuffer(FrameState f) {
        if (f.pendingUploadCommandBuffer == 0) {
            f.pendingUploadCommandBuffer = SDL_AcquireGPUCommandBuffer(device.getDevice());
            if (f.pendingUploadCommandBuffer == 0) {
                LOG.error("Failed to acquire pending upload command buffer: {}", SDLError.SDL_GetError());
            }
        }
        return f.pendingUploadCommandBuffer;
    }

    public void flushPendingUploadCommandBuffer() {
        flushPendingUploadCommandBuffer(frame());
    }


    public void releaseThreadState() {
        final FrameState f = registeredFrames.current();
        if (f == null) return;
        if (resourceManager != null) resourceManager.flushUploadArena(f);
        flushPendingUploadCommandBuffer(f);
        releaseFrameStateResources(f);
        registeredFrames.release();
    }

    public void reacquireCommandBuffer() {
        final FrameState f = frame();
        flushPendingUploadCommandBuffer(f);
        f.copyPass = 0;
        f.commandBuffer = SDL_AcquireGPUCommandBuffer(device.getDevice());
        f.renderPass = 0;
        f.currentColorTarget = 0;
        f.currentDepthTarget = 0;
    }

    private void flushPendingUploadCommandBuffer(FrameState f) {
        final boolean sync = f.syncOnNextFlush;
        if (f.pendingUploadCommandBuffer == 0) {
            if (sync) {
                f.syncOnNextFlush = false;
                long sdlFenceWaitToken4 = RenderProfiling.beginCpu(Z_SDL_FENCE_WAIT);
                try { device.waitIdle(); }
                finally { RenderProfiling.endCpu(sdlFenceWaitToken4); }
            }
            return;
        }
        endCopyPassIfActive(f);
        if (f.pendingUploadCommandBuffer != 0) {
            long sdlSubmitToken5 = RenderProfiling.beginCpu(Z_SDL_SUBMIT);
            final boolean submitted;
            try {
                submitted = submitTracked(f, f.pendingUploadCommandBuffer);
            } finally {
                RenderProfiling.endCpu(sdlSubmitToken5);
            }
            if (!submitted) {
                device.reportGpuFailure("submit pending upload command buffer");
            }
            f.submitsThisFrame++;
            f.uploadFlushSubmitsThisFrame++;
            f.pendingUploadCommandBuffer = 0;
            f.pendingUploadBytes = 0;
            f.pendingUploadCommands = 0;
        }
        if (sync) {
            f.syncOnNextFlush = false;
            long sdlFenceWaitToken6 = RenderProfiling.beginCpu(Z_SDL_FENCE_WAIT);
            try { device.waitIdle(); }
            finally { RenderProfiling.endCpu(sdlFenceWaitToken6); }
        }
    }

    public long getRenderPass() {
        return frame().renderPass;
    }

    public long getRenderPassGeneration() {
        return frame().renderPassGeneration;
    }

    public long getRenderPass(FrameState f) { return f.renderPass; }

    public long getRenderPassGeneration(FrameState f) { return f.renderPassGeneration; }

    public boolean isFrameActive(FrameState f) { return f.frameActive; }

    public boolean isRenderPassActive(FrameState f) { return f.renderPass != 0; }

    public long getCurrentColorTarget(FrameState f) { return f.currentColorTarget; }

    public long getCurrentDepthTarget(FrameState f) { return f.currentDepthTarget; }

    public long getActiveLayoutHash(FrameState f) { return f.activeLayoutHash; }

    public long getFbo0Texture() {
        return finalTarget.colorTexture();
    }

    public int getFbo0Width() {
        return finalTarget.width();
    }

    public int getFbo0Height() {
        return finalTarget.height();
    }

    public int getSwapchainFormat() {
        if (device.getClaimedWindow() != 0L) return device.getSwapchainTextureFormat();
        if (resourceManager == null || !finalTarget.isReady()) return 0;
        final FboState fbo = resourceManager.getFbo(finalTarget.fboId());
        return fbo != null ? fbo.getColorFormat() : 0;
    }

    public boolean isFrameActive() {
        return frame().frameActive;
    }

    public boolean isRenderPassActive() {
        return frame().renderPass != 0;
    }

    public long getCurrentColorTarget() {
        return frame().currentColorTarget;
    }

    public long getCurrentDepthTarget() {
        return frame().currentDepthTarget;
    }

    public long getActiveLayoutHash() {
        return frame().activeLayoutHash;
    }

    public void setActiveLayoutHash(long h) {
        frame().activeLayoutHash = h;
    }

    public long getFrameNumber() {
        return frame().frameNumber;
    }

    public boolean isFbo0UsedThisFrame() {
        return frame().fbo0UsedThisFrame;
    }

    public void releaseAllRegisteredFrames() {
        for (final FrameState f : registeredFrames.snapshot()) {
            releaseFrameStateResources(f);
        }
        registeredFrames.clear();
        RenderProfiling.removeGaugeOwner(ProfileGauge.SDL_FRAMES_IN_FLIGHT);
    }

    public boolean presentBlit(FrameState f, long srcTexture, int srcW, int srcH, int flipMode) {
        if (srcTexture == 0 || srcW <= 0 || srcH <= 0) return false;
        if (f.presentedThisFrame || f.swapchainUnavailable) return false;

        checkAcquireOnWindowThread();

        final long window = device.getClaimedWindow();
        if (window == 0) return false;

        final long t0 = System.nanoTime();
        final long tex;
        final int w;
        final int h;
        final boolean callOk;
        final boolean swapchainReady;
        long sdlGpuWaitToken7 = RenderProfiling.beginCpu(Z_SDL_GPU_WAIT);
        try {
            swapchainReady = SDL_WaitForGPUSwapchain(device.getDevice(), window);
        } finally {
            RenderProfiling.endCpu(sdlGpuWaitToken7);
        }
        final long t1 = System.nanoTime();
        BackendManager.RENDER_BACKEND.recordGpuWait(t1 - t0);
        noteGpuWait(f, t1 - t0);

        if (!swapchainReady) {
            f.swapchainUnavailable = true;
            notePresentSkip(f);
            return false;
        }

        final boolean keepFence = device.needsPresentFenceWorkaround();
        final int framesInFlight = device.swapchainFramesInFlight();
        if (keepFence && !presentFences.prepareAcquire(framesInFlight)) {
            f.swapchainUnavailable = true;
            notePresentSkip(f);
            device.reportGpuFailure("flush completed presents");
            return false;
        }

        final long cb = SDL_AcquireGPUCommandBuffer(device.getDevice());
        if (cb == 0) return false;

        try (var stack = stackPush()) {
            final PointerBuffer pTexture = stack.pointers(0);
            final IntBuffer pWidth = stack.ints(0);
            final IntBuffer pHeight = stack.ints(0);
            long sdlAcquireWaitToken8 = RenderProfiling.beginCpu(Z_SDL_ACQUIRE_WAIT);
            try {
                callOk = device.isFenceQueryInverted() ? SDL_WaitAndAcquireGPUSwapchainTexture(cb, window, pTexture, pWidth, pHeight) : SDL_AcquireGPUSwapchainTexture(cb, window, pTexture, pWidth, pHeight);
            } finally {
                RenderProfiling.endCpu(sdlAcquireWaitToken8);
            }
            tex = pTexture.get(0);
            w = pWidth.get(0);
            h = pHeight.get(0);
        } catch (RuntimeException re) {
            SDL_CancelGPUCommandBuffer(cb);
            f.swapchainUnavailable = true;
            throw re;
        }
        final long tEnd = System.nanoTime();

        if (!callOk || tex == 0) {
            if (callOk) DebugCounters.EMPTY_ACQUIRES.increment();
            SDL_CancelGPUCommandBuffer(cb);
            f.swapchainUnavailable = true;
            notePresentSkip(f);
            return false;
        }
        if (keepFence) presentFences.acquired(framesInFlight);

        BackendManager.RENDER_BACKEND.recordGate(tEnd - t0, tEnd);
        noteAcquireWait(f, tEnd - t1);

        try (MemoryStack stack = stackPush()) {
            final long info = stack.ncalloc(SDL_GPUBlitInfo.ALIGNOF, 1, SDL_GPUBlitInfo.SIZEOF);
            writeBlitRegion(info + SDL_GPUBlitInfo.SOURCE, srcTexture, srcW, srcH);
            writeBlitRegion(info + SDL_GPUBlitInfo.DESTINATION, tex, w, h);
            MemoryAccess.putInt(info + SDL_GPUBlitInfo.FILTER, SDL_GPU_FILTER_LINEAR);
            MemoryAccess.putInt(info + SDL_GPUBlitInfo.FLIP_MODE, flipMode);
            nSDL_BlitGPUTexture(cb, info);
        }

        final boolean submitted;
        if (keepFence) {
            final long fence = Submits.submitAndAcquireFence(cb);
            submitted = fence != 0;
            if (submitted) presentFences.submitted(fence);
        } else {
            submitted = Submits.submit(cb);
        }
        if (!submitted) {
            device.reportGpuFailure("submit present blit");
            return false;
        }
        DebugCounters.PRESENTS.increment();
        f.presentedThisFrame = true;
        if (afterPresent != null) afterPresent.run();
        return true;
    }

    public void releasePresentFences() {
        presentFences.releaseAll();
    }

    private void releaseFrameStateResources(FrameState f) {
        RenderProfiling.removeGaugeOwner(f);
        if (f.batchXfer != 0) {
            if (f.batchMapped != null) {
                SDL_UnmapGPUTransferBuffer(device.getDevice(), f.batchXfer);
                f.batchMapped = null;
            }
            resourceManager.releaseTransferBufferHandle(f.batchXfer);
            f.batchXfer = 0;
            f.batchOffset = 0;
        }
        if (f.arenaXfer != 0) {
            if (f.arenaMapped != null) {
                SDL_UnmapGPUTransferBuffer(device.getDevice(), f.arenaXfer);
                f.arenaMapped = null;
            }
            resourceManager.releaseTransferBufferHandle(f.arenaXfer);
            f.arenaXfer = 0;
        }
        f.arena.reset();
        f.pendingTexHandles.clear();
        f.pendingTexX.clear();
        f.pendingTexY.clear();
        f.pendingTexW.clear();
        f.pendingTexH.clear();
        f.pendingTexLevels.clear();
        f.pendingTexOffsets.clear();
        f.uboPushViews.clear();
        f.uboPushViewSource.clear();

        if (f.lastAcquiredFence != 0) {
            device.fenceReleaser().release(f.lastAcquiredFence);
            f.lastAcquiredFence = 0;
        }
    }

    public static final class FrameState extends ThreadRegistry.Owned {
        public final int[] uniformBlockFlushesThisFrame = new int[2];
        public final long[] uniformBlockBytesThisFrame = new long[2];
        public final int[] passEndCauseCountsThisFrame = new int[PASS_END_CAUSE_COUNT];
        public final UploadArena arena = new UploadArena();
        public final LongOpenHashSet textureUses = new LongOpenHashSet();
        public final Long2LongOpenHashMap textureUploadSeqs = new Long2LongOpenHashMap();
        public long requiredTextureUploadSeq;
        public final LongArrayList pendingTexHandles = new LongArrayList();
        public final IntArrayList pendingTexX = new IntArrayList();
        public final IntArrayList pendingTexY = new IntArrayList();
        public final IntArrayList pendingTexW = new IntArrayList();
        public final IntArrayList pendingTexH = new IntArrayList();
        public final IntArrayList pendingTexLevels = new IntArrayList();
        public final IntArrayList pendingTexOffsets = new IntArrayList();
        public final IntOpenHashSet pendingMipGen = new IntOpenHashSet();
        public final Int2ObjectOpenHashMap<ByteBuffer> uboPushViews = new Int2ObjectOpenHashMap<>();
        public final Int2ObjectOpenHashMap<ByteBuffer> uboPushViewSource = new Int2ObjectOpenHashMap<>();
        public long commandBuffer;
        public long renderPass;
        public long copyPass;
        public boolean computePassOpen;
        private Runnable interruptComputeBatch;
        private ByteBuffer uboScratch;
        public boolean frameActive;
        public long currentColorTarget;
        public long currentDepthTarget;
        public long activeLayoutHash;
        public long frameNumber;
        public boolean clearedThisFrame;
        public boolean depthClearedThisFrame;
        public boolean fbo0UsedThisFrame;
        public boolean presentedThisFrame;
        public boolean swapchainUnavailable;
        public long renderPassGeneration;
        public boolean wantFenceOnNextSubmit;
        public long lastAcquiredFence;
        public long lastPlottedRenderPassGen;
        public int computePassesThisFrame;
        public int submitsThisFrame;
        public long uniformPushBytesThisFrame;
        public int uniformPushesThisFrame;
        public int uniformPushSkipsThisFrame;
        public int externalUboPushesThisFrame;
        public int externalUboPushSkipsThisFrame;
        public int persistentDrainsThisFrame;
        public int perFrameBlockPassBreaksThisFrame;
        public int batchBreakPipelineThisFrame;
        public int batchBreakSamplerThisFrame;
        public int stateAppliesThisFrame;
        public long acquireWaitNanosThisFrame;
        public long gpuWaitNanosThisFrame;
        public int midFrameSubmitsThisFrame;
        public int mipGensThisFrame;
        public int mipGenSubmitsThisFrame;
        public int uploadFlushSubmitsThisFrame;
        public int blitsThisFrame;
        public int presentSkipsThisFrame;
        public int emptyFramesThisFrame;
        public int droppedDrawsThisFrame;
        public int computeBatchJoinsThisFrame;
        public int clearPassesThisFrame;
        public int swapchainPassesThisFrame;
        public int fboPassesThisFrame;
        public int arenaSubmitsThisFrame;
        public int arenaOverflowFlushesThisFrame;
        public int copyPassesThisFrame;
        public int materializedClearPassesThisFrame;
        public int inPassClearsThisFrame;
        public long lastEndFrameNanos;
        public long pendingUploadCommandBuffer;
        public long pendingUploadBytes;
        public int pendingUploadCommands;
        public long batchXfer;
        public ByteBuffer batchMapped;
        public int batchOffset;
        public long arenaXfer;
        public ByteBuffer arenaMapped;
        public long arenaCommandBuffer;
        public long arenaCopyPass;
        public final LongOpenHashSet arenaWrites = new LongOpenHashSet();
        public volatile boolean flushRequested;
        public volatile boolean syncOnNextFlush;
    }

    private volatile Presenter presenter;

    public void setPresenter(Presenter presenter) {
        this.presenter = presenter;
    }

    private final FrameState windowFrame = new FrameState();

    public FrameState windowFrame() {
        return windowFrame;
    }

    public void presentFinalTarget() {
        if (BackendManager.RENDER_BACKEND.isPresentSuppressed()) return;
        if (!finalTarget.hasContent()) return;
        present(finalTarget.colorTexture(), finalTarget.width(), finalTarget.height(), SDL_FLIP_NONE, false);
    }

    public void presentSplash(long srcTexture, int srcW, int srcH) {
        present(srcTexture, srcW, srcH, SDL_FLIP_VERTICAL, true);
    }

    private void present(long srcTexture, int srcW, int srcH, int flipMode, boolean splash) {
        final FrameState f = frame();
        if (f.presentedThisFrame) return;
        final Presenter p = presenter;
        if (p != null) {
            f.presentedThisFrame = true;
            if (!splash && BackendManager.RENDER_BACKEND.getEffectiveVSyncMode() == VSyncMode.OFF) {
                if (!p.tryRequestPresent(srcTexture, srcW, srcH, flipMode)) notePresentSkip(f);
            } else {
                p.requestPresent(srcTexture, srcW, srcH, flipMode);
            }
        } else {
            presentBlit(f, srcTexture, srcW, srcH, flipMode);
        }
        if (splash) f.presentedThisFrame = false;
    }

    private final AtomicLong windowAcquireWaitNanos = new AtomicLong();
    private final AtomicLong windowGpuWaitNanos = new AtomicLong();
    private final AtomicInteger windowPresentSkips = new AtomicInteger();

    private void drainWindowPresentCounters(FrameState f) {
        if (f == windowFrame) return;
        f.acquireWaitNanosThisFrame += windowAcquireWaitNanos.getAndSet(0L);
        f.gpuWaitNanosThisFrame += windowGpuWaitNanos.getAndSet(0L);
        f.presentSkipsThisFrame += windowPresentSkips.getAndSet(0);
    }

    private void noteAcquireWait(FrameState f, long waitNanos) {
        if (f == windowFrame) windowAcquireWaitNanos.addAndGet(waitNanos);
        else f.acquireWaitNanosThisFrame += waitNanos;
    }

    private void noteGpuWait(FrameState f, long waitNanos) {
        if (f == windowFrame) windowGpuWaitNanos.addAndGet(waitNanos);
        else f.gpuWaitNanosThisFrame += waitNanos;
    }

    private void notePresentSkip(FrameState f) {
        if (f == windowFrame) windowPresentSkips.incrementAndGet();
        else f.presentSkipsThisFrame++;
    }

    public void presentOnWindowThread(long srcTexture, int srcW, int srcH, int flipMode) {
        presentBlit(windowFrame, srcTexture, srcW, srcH, flipMode);
        windowFrame.presentedThisFrame = false;
        windowFrame.swapchainUnavailable = false;
    }


    private static void writeBlitRegion(long region, long texture, int w, int h) {
        MemoryAccess.putAddress(region + SDL_GPUBlitRegion.TEXTURE, texture);
        MemoryAccess.putInt(region + SDL_GPUBlitRegion.W, w);
        MemoryAccess.putInt(region + SDL_GPUBlitRegion.H, h);
    }
}

package com.gtnewhorizons.angelica.sdlgpu.resource;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.profiling.DebugCounters;
import com.gtnewhorizons.angelica.glsm.profiling.RenderProfiling;
import com.gtnewhorizons.angelica.glsm.profiling.ProfileGauge;
import com.gtnewhorizons.angelica.glsm.profiling.ProfilePoint;
import com.gtnewhorizons.angelica.glsm.profiling.RenderFrames;
import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.sdlgpu.device.GpuDeviceLostException;
import com.gtnewhorizons.angelica.sdlgpu.device.Submits;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.objects.ObjectArrayFIFOQueue;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDL_GPUBufferLocation;
import org.lwjgl.sdl.SDL_GPUBufferRegion;
import org.lwjgl.sdl.SDL_GPUTextureRegion;
import org.lwjgl.sdl.SDL_GPUTextureTransferInfo;
import org.lwjgl.sdl.SDL_GPUTransferBufferLocation;

import java.nio.ByteBuffer;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import java.util.function.LongSupplier;

import static org.lwjgl.sdl.SDLGPU.SDL_AcquireGPUCommandBuffer;
import static org.lwjgl.sdl.SDLGPU.SDL_BeginGPUCopyPass;
import static org.lwjgl.sdl.SDLGPU.SDL_CopyGPUBufferToBuffer;
import static org.lwjgl.sdl.SDLGPU.SDL_EndGPUCopyPass;
import static org.lwjgl.sdl.SDLGPU.SDL_MapGPUTransferBuffer;
import static org.lwjgl.sdl.SDLGPU.SDL_UnmapGPUTransferBuffer;
import static org.lwjgl.sdl.SDLGPU.SDL_UploadToGPUBuffer;
import static org.lwjgl.sdl.SDLGPU.SDL_UploadToGPUTexture;

public final class TransferThread {
    private static final ProfileGauge P_TRANSFER_BUSY_PCT = ProfileGauge.SDL_TRANSFER_BUSY_PCT;
    private static final ProfileGauge P_TRANSFER_BYTES = ProfileGauge.SDL_TRANSFER_BYTES;
    private static final ProfileGauge P_TRANSFER_SUBMITS = ProfileGauge.SDL_TRANSFER_SUBMITS;
    private static final ProfileGauge P_TRANSFER_WAIT_US = ProfileGauge.SDL_TRANSFER_WAIT_US;
    private static final ProfileGauge P_TRANSFER_UNPARKS_SENT = ProfileGauge.SDL_TRANSFER_UNPARKS_SENT;
    private static final ProfileGauge P_TRANSFER_UNPARKS_ELIDED = ProfileGauge.SDL_TRANSFER_UNPARKS_ELIDED;
    private static final ProfilePoint Z_SDL_UPLOAD = new ProfilePoint("sdlUpload");

    private static final Logger LOG = LogManager.getLogger("Actinium-SDLGPU-Transfer");

    private static final AtomicLong SEQ = new AtomicLong();

    public static long nextSeq() { return SEQ.incrementAndGet(); }
    public static long currentSeq() { return SEQ.get(); }

    private final Device device;
    private final ResourceManager resourceManager;
    private final Thread thread;
    private final ObjectArrayFIFOQueue<DeferredUpload> queue = new ObjectArrayFIFOQueue<>();
    private volatile long submittedSeq;
    private volatile long flushRequestedSeq;
    private volatile boolean shutdown;
    private volatile boolean parked;
    private final AtomicLong unparksSent = new AtomicLong();
    private final AtomicLong unparksElided = new AtomicLong();
    private long lastUnparksSent;
    private long lastUnparksElided;

    // Debug stats
    private long frameUploads;
    private long frameBytes;
    private long frameCBSubmits;
    private long frameMaxWaitNs;
    private final AtomicLong maxWaitNs = new AtomicLong();
    private volatile long totalCBSubmits;
    private volatile long totalBytes;
    private final AtomicLong pendingFrameUploads = new AtomicLong();
    private final AtomicLong pendingFrameBytes = new AtomicLong();
    private final AtomicLong pendingFrameCBSubmits = new AtomicLong();
    private final AtomicLong pendingActiveNanos = new AtomicLong();
    private long lastStatsResetNanos = System.nanoTime();
    private final AtomicLong pendingFrameWaitNanos = new AtomicLong();

    private static final long FLUSH_COALESCE_BYTES = 8L * 1024 * 1024;
    private static final int FLUSH_COALESCE_COMMANDS = 128;
    private static final long WAKE_COALESCE_ENQUEUES = 16;
    private static final long AWAIT_SPIN_NS = 30_000L;

    private long openCB;
    private long openCopyPass;
    private long openHighestSeq;
    private long openBytes;
    private int openCount;
    private final LongArrayList pendingReturnHandles = new LongArrayList();
    private final LongArrayList pendingReturnSizes = new LongArrayList();

    private final SDL_GPUTransferBufferLocation srcLoc = SDL_GPUTransferBufferLocation.calloc();
    private final SDL_GPUBufferRegion dstRegion = SDL_GPUBufferRegion.calloc();
    private final SDL_GPUBufferLocation srcBufLoc = SDL_GPUBufferLocation.calloc();
    private final SDL_GPUBufferLocation dstBufLoc = SDL_GPUBufferLocation.calloc();
    private final SDL_GPUTextureTransferInfo texXferInfo = SDL_GPUTextureTransferInfo.calloc();
    private final SDL_GPUTextureRegion texRegion = SDL_GPUTextureRegion.calloc();

    private final ObjectArrayList<PendingFree> freePool = new ObjectArrayList<>();
    private final ObjectArrayFIFOQueue<PendingFree> pendingFrees = new ObjectArrayFIFOQueue<>();

    public TransferThread(Device device, ResourceManager resourceManager) {
        this.device = device;
        this.resourceManager = resourceManager;
        this.thread = new Thread(this::run, "SDL-GPU-Transfer");
        this.thread.setDaemon(true);
        this.thread.start();
    }

    public Thread getThread() { return thread; }

    public long getSubmittedSeq() { return submittedSeq; }

    public void enqueue(DeferredUpload upload) {
        Objects.requireNonNull(upload).captureSubmission();
        synchronized (queue) {
            queue.enqueue(upload);
        }
        if (shouldWakeOnEnqueue(upload.seq())) wake();
    }

    private DeferredUpload pollUpload() {
        synchronized (queue) {
            return queue.isEmpty() ? null : queue.dequeue();
        }
    }

    private boolean queueEmpty() {
        synchronized (queue) { return queue.isEmpty(); }
    }

    static boolean shouldWakeOnEnqueue(long seq) {
        return (seq & (WAKE_COALESCE_ENQUEUES - 1)) == 0;
    }

    public void wake() {
        if (parked) {
            unparksSent.incrementAndGet();
            LockSupport.unpark(thread);
        } else {
            unparksElided.incrementAndGet();
        }
    }

    public void freeAfterSeq(ByteBuffer buf, long seq) {
        if (buf == null) return;
        if (seq <= submittedSeq) { MemoryUtilities.memFree(buf); return; }
        synchronized (pendingFrees) {
            PendingFree pf = freePool.isEmpty() ? null : freePool.remove(freePool.size() - 1);
            if (pf == null) pf = new PendingFree();
            pf.seq = seq;
            pf.buf = buf;
            pendingFrees.enqueue(pf);
        }
        wake();
    }

    private void drainDuePendingFrees() {
        final long sub = submittedSeq;
        synchronized (pendingFrees) {
            PendingFree head = pendingFrees.isEmpty() ? null : pendingFrees.first();
            while (head != null && head.seq <= sub) {
                MemoryUtilities.memFree(head.buf);
                pendingFrees.dequeue();
                head.buf = null;
                freePool.add(head);
                head = pendingFrees.isEmpty() ? null : pendingFrees.first();
            }
        }
    }

    private void drainAllPendingFreesOnShutdown() {
        synchronized (pendingFrees) {
            while (!pendingFrees.isEmpty()) {
                PendingFree pf = pendingFrees.first();
                MemoryUtilities.memFree(pf.buf);
                pendingFrees.dequeue();
                pf.buf = null;
                freePool.add(pf);
            }
        }
    }

    private final Object submittedLock = new Object();

    public void requestFlushUpTo(long seq) {
        if (seq <= submittedSeq || seq <= flushRequestedSeq) return;
        flushRequestedSeq = seq;
        LockSupport.unpark(thread);
    }

    public void awaitSubmittedUpTo(long seq) {
        if (submittedSeq >= seq) return;
        if (seq > flushRequestedSeq) flushRequestedSeq = seq;
        LockSupport.unpark(thread);
        final long startNs = System.nanoTime();
        if (!spinUntilSubmitted(seq)) {
            awaitSubmission(submittedLock, () -> submittedSeq, seq);
        }
        final long waitNs = System.nanoTime() - startNs;
        maxWaitNs.accumulateAndGet(waitNs, Math::max);
        pendingFrameWaitNanos.addAndGet(waitNs);
        DebugCounters.TRANSFER_WAIT_NANOS.add(waitNs);
    }

    static void awaitSubmission(Object monitor, LongSupplier submitted, long required) {
        boolean interrupted = false;
        try {
            synchronized (monitor) {
                while (submitted.getAsLong() < required) {
                    try {
                        monitor.wait();
                    } catch (InterruptedException failure) {
                        LOG.warn("Interrupted while waiting for SDL GPU upload sequence {}", required, failure);
                        interrupted = true;
                    }
                }
            }
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    private boolean spinUntilSubmitted(long seq) {
        final long start = System.nanoTime();
        while (submittedSeq < seq) {
            if (System.nanoTime() - start >= AWAIT_SPIN_NS) return false;
            Thread.onSpinWait();
        }
        return true;
    }

    public void shutdown() {
        shutdown = true;
        LockSupport.unpark(thread);
    }

    public synchronized void resetFrameStats() {
        frameUploads = pendingFrameUploads.getAndSet(0);
        frameBytes = pendingFrameBytes.getAndSet(0);
        frameCBSubmits = pendingFrameCBSubmits.getAndSet(0);
        frameMaxWaitNs = maxWaitNs.getAndSet(0);
        final long activeNanos = pendingActiveNanos.getAndSet(0);
        final long waitNanos = pendingFrameWaitNanos.getAndSet(0);
        final long now = System.nanoTime();
        final long wall = now - lastStatsResetNanos;
        lastStatsResetNanos = now;
        final long sent = unparksSent.get();
        final long elided = unparksElided.get();
        if (RenderProfiling.isEnabled() && !shutdown) {
            RenderProfiling.set(P_TRANSFER_BUSY_PCT, this, wall > 0 ? Math.min(100, activeNanos * 100 / wall) : 0);
            RenderProfiling.set(P_TRANSFER_BYTES, this, frameBytes);
            RenderProfiling.set(P_TRANSFER_SUBMITS, this, frameCBSubmits);
            RenderProfiling.set(P_TRANSFER_WAIT_US, this, waitNanos / 1000);
            RenderProfiling.set(P_TRANSFER_UNPARKS_SENT, this, sent - lastUnparksSent);
            RenderProfiling.set(P_TRANSFER_UNPARKS_ELIDED, this, elided - lastUnparksElided);
        }
        lastUnparksSent = sent;
        lastUnparksElided = elided;
    }

    static boolean shouldFlush(boolean hasOpenCB, long flushRequestedSeq, long submittedSeq, long openBytes, int openCount) {
        if (!hasOpenCB) return false;
        return flushRequestedSeq > submittedSeq || openBytes >= FLUSH_COALESCE_BYTES || openCount >= FLUSH_COALESCE_COMMANDS;
    }

    static boolean shouldPublishRetired(boolean hasOpenCB, long openHighestSeq, long submittedSeq) {
        return !hasOpenCB && openHighestSeq > submittedSeq;
    }

    private void publishSubmittedSeq() {
        if (openHighestSeq <= submittedSeq) return;
        synchronized (submittedLock) {
            submittedSeq = openHighestSeq;
            submittedLock.notifyAll();
        }
        drainDuePendingFrees();
    }

    private void run() {
        LOG.info("Transfer thread started");
        try {
            while (!shutdown) {
                final boolean timed = RenderProfiling.isEnabled();
                final long workStart = timed ? System.nanoTime() : 0L;
                DeferredUpload upload = pollUpload();
                if (upload != null) {
                    do {
                        processOne(upload);
                        upload = pollUpload();
                    } while (upload != null);
                }

                if (shouldFlush(openCB != 0, flushRequestedSeq, submittedSeq, openBytes, openCount)) {
                    flushOpenCB();
                } else if (shouldPublishRetired(openCB != 0, openHighestSeq, submittedSeq)) {
                    publishSubmittedSeq();
                    openHighestSeq = 0;
                }

                if (timed) pendingActiveNanos.addAndGet(System.nanoTime() - workStart);

                if (queueEmpty() && !shutdown) {
                    parked = true;
                    if (queueEmpty() && !shutdown && flushRequestedSeq <= submittedSeq) {
                        LockSupport.parkNanos(1_000_000L); // 1ms
                    }
                    parked = false;
                }
            }
            if (openCB != 0) flushOpenCB();
        } catch (GpuDeviceLostException e) {
            LOG.error("Transfer thread stopping: {}", e.getMessage());
        } finally {
            synchronized (this) {
                shutdown = true;
                RenderProfiling.removeGaugeOwner(this);
            }
            synchronized (submittedLock) {
                submittedSeq = Long.MAX_VALUE;
                submittedLock.notifyAll();
            }
        }
        drainAllPendingFreesOnShutdown();
        srcLoc.free();
        dstRegion.free();
        srcBufLoc.free();
        dstBufLoc.free();
        texXferInfo.free();
        texRegion.free();
        LOG.info("Transfer thread stopped");
    }

    private void processOne(DeferredUpload upload) {
        long sdlUploadToken1 = RenderProfiling.beginCpu(Z_SDL_UPLOAD, upload.frameId(), upload.queueWaitNanos());
        try {
            processOneInner(upload);
        } finally {
            RenderProfiling.endCpu(sdlUploadToken1);
        }
    }

    private void processOneInner(DeferredUpload upload) {
        if (upload instanceof StagingReadUpload sr) {
            final long size = sr.size;
            final long xfer = resourceManager.acquireTransferBufferThreadSafe(size);
            if (xfer == 0) {
                LOG.error("Failed to acquire transfer buffer for StagingRead (size {})", size);
                StagingReadUpload.release(sr);
                return;
            }
            final long mapSize = resourceManager.getTransferBufferMapSize(size);
            final ByteBuffer mapped = SDL_MapGPUTransferBuffer(device.getDevice(), xfer, true, mapSize);
            if (mapped != null) {
                final ByteBuffer src = sr.stagingBuffer;
                if (sr.srcOffset < 0 || sr.srcOffset + size > src.capacity() || size > mapped.capacity()) {
                    LOG.error("StagingReadUpload out of bounds: srcOffset={} size={} src.capacity={} mapped.capacity={}; upload dropped", sr.srcOffset, size, src.capacity(), mapped.capacity());
                    SDL_UnmapGPUTransferBuffer(device.getDevice(), xfer);
                    resourceManager.returnTransferBufferThreadSafe(xfer, size);
                    retireSeq(sr.seq);
                    StagingReadUpload.release(sr);
                    return;
                }
                MemoryUtilities.memCopy(MemoryUtilities.memAddress0(src) + sr.srcOffset, MemoryUtilities.memAddress0(mapped), size);
            }
            SDL_UnmapGPUTransferBuffer(device.getDevice(), xfer);
            recordBufferUpload(xfer, size, sr.dstGpuBuffer, sr.dstOffset, sr.seq);
            StagingReadUpload.release(sr);
        } else if (upload instanceof PreCopiedUpload pc) {
            recordBufferUpload(pc.transferBuffer, pc.size, pc.dstGpuBuffer, pc.dstOffset, pc.seq);
            PreCopiedUpload.release(pc);
        } else if (upload instanceof GpuCopyUpload gc) {
            recordGpuCopy(gc.srcHandle, gc.dstHandle, gc.readOffset, gc.writeOffset, gc.size, gc.seq);
            GpuCopyUpload.release(gc);
        } else if (upload instanceof TextureRegionUpload tr) {
            recordTextureUpload(tr.transferBuffer, tr.texHandle, tr.x, tr.y, tr.w, tr.h, tr.level, tr.size, tr.seq);
            TextureRegionUpload.release(tr);
        }
    }

    private boolean ensureOpenCB() {
        if (openCB != 0) return true;
        openCB = SDL_AcquireGPUCommandBuffer(device.getDevice());
        if (openCB == 0) {
            LOG.error("Failed to acquire GPU command buffer: {}", SDLError.SDL_GetError());
            return false;
        }
        openCopyPass = SDL_BeginGPUCopyPass(openCB);
        return true;
    }

    private void retireSeq(long seq) {
        openHighestSeq = Math.max(openHighestSeq, seq);
    }

    private void recordBufferUpload(long transferBuffer, long size, long dstGpuBuffer, long dstOffset, long seq) {
        if (transferBuffer == 0) {
            retireSeq(seq);
            return;
        }
        if (!ensureOpenCB()) {
            resourceManager.returnTransferBufferThreadSafe(transferBuffer, size);
            retireSeq(seq);
            return;
        }
        srcLoc.transfer_buffer(transferBuffer).offset(0);
        dstRegion.buffer(dstGpuBuffer).offset((int) dstOffset).size((int) size);
        SDL_UploadToGPUBuffer(openCopyPass, srcLoc, dstRegion, false);

        openHighestSeq = Math.max(openHighestSeq, seq);
        openBytes += size;
        openCount++;
        pendingReturnHandles.add(transferBuffer);
        pendingReturnSizes.add(size);
    }

    private void recordGpuCopy(long srcHandle, long dstHandle, long readOffset, long writeOffset, long size, long seq) {
        if (!ensureOpenCB()) {
            retireSeq(seq);
            return;
        }
        srcBufLoc.buffer(srcHandle).offset((int) readOffset);
        dstBufLoc.buffer(dstHandle).offset((int) writeOffset);
        SDL_CopyGPUBufferToBuffer(openCopyPass, srcBufLoc, dstBufLoc, (int) size, false);

        openHighestSeq = Math.max(openHighestSeq, seq);
        openBytes += size;
        openCount++;
    }

    private void recordTextureUpload(long transferBuffer, long texHandle, int x, int y, int w, int h, int level, long size, long seq) {
        if (transferBuffer == 0) {
            retireSeq(seq);
            return;
        }
        if (texHandle == 0) {
            LOG.warn("Deferred texture upload with no destination texture; dropped (level={} {}x{} at {},{})", level, w, h, x, y);
            resourceManager.returnTransferBufferThreadSafe(transferBuffer, size);
            retireSeq(seq);
            return;
        }
        if (!ensureOpenCB()) {
            resourceManager.returnTransferBufferThreadSafe(transferBuffer, size);
            retireSeq(seq);
            return;
        }
        texXferInfo.transfer_buffer(transferBuffer).offset(0);
        texRegion.texture(texHandle).mip_level(level).x(x).y(y).z(0).w(w).h(h).d(1);
        SDL_UploadToGPUTexture(openCopyPass, texXferInfo, texRegion, false);

        openHighestSeq = Math.max(openHighestSeq, seq);
        openBytes += size;
        openCount++;
        pendingReturnHandles.add(transferBuffer);
        pendingReturnSizes.add(size);
    }

    private void flushOpenCB() {
        if (openCB == 0) return;

        SDL_EndGPUCopyPass(openCopyPass);
        if (!Submits.submit(openCB)) {
            device.reportGpuFailure("submit transfer command buffer");
        }

        publishSubmittedSeq();

        final var pendingReturnHandlesSize = pendingReturnHandles.size();
        final var pendingReturnHandlesArray = pendingReturnHandles.elements();
        final var pendingReturnSizesArray = pendingReturnSizes.elements();
        for (int i = 0, n = pendingReturnHandlesSize; i < n; i++) {
            resourceManager.returnTransferBufferThreadSafe(pendingReturnHandlesArray[i], pendingReturnSizesArray[i]);
        }
        pendingReturnHandles.clear();
        pendingReturnSizes.clear();

        pendingFrameUploads.addAndGet(openCount);
        pendingFrameBytes.addAndGet(openBytes);
        pendingFrameCBSubmits.incrementAndGet();
        totalCBSubmits++;
        totalBytes += openBytes;

        openCB = 0;
        openCopyPass = 0;
        openHighestSeq = 0;
        openBytes = 0;
        openCount = 0;
    }

    public String getDebugInfo() {
        if (totalCBSubmits == 0) return "Transfer: idle";
        return String.format("Transfer: %d uploads, %s, %d CBs, wait %.2fms (total: %d CBs, %s), unparks %d sent/%d elided",
            frameUploads,
            formatBytes(frameBytes),
            frameCBSubmits,
            frameMaxWaitNs / 1_000_000.0,
            totalCBSubmits,
            formatBytes(totalBytes),
            unparksSent.get(),
            unparksElided.get());
    }

    private static String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + "B";
        if (bytes < 1024 * 1024) return String.format("%.1fKB", bytes / 1024.0);
        return String.format("%.1fMB", bytes / (1024.0 * 1024.0));
    }

    private static final class PendingFree {
        long seq;
        ByteBuffer buf;
    }

    /** Identifies ordered GPU transfers whose completion controls staging-memory lifetime. */
    public sealed interface DeferredUpload permits StagingReadUpload, PreCopiedUpload, GpuCopyUpload, TextureRegionUpload {
        /** Returns the sequence retired after the transfer command buffer completes. */
        long seq();
        /** Captures enqueue-time frame identity and the optional queue timer before publication. */
        void captureSubmission();
        /** Returns the captured render frame, including -1 for work outside a frame. */
        long frameId();
        /** Returns queue duration or -1 when timing was disabled at enqueue. */
        long queueWaitNanos();
    }

    public static final class StagingReadUpload implements DeferredUpload {
        private static final ObjectArrayList<StagingReadUpload> POOL = new ObjectArrayList<>();

        public ByteBuffer stagingBuffer;
        public long srcOffset;
        public long size;
        public long dstGpuBuffer;
        public long dstOffset;
        public long seq;
        private long submittedFrame;
        private long submittedNanos;
        private boolean submissionTimed;

        private StagingReadUpload() {}

        public static synchronized StagingReadUpload acquire(ByteBuffer stagingBuffer, long srcOffset, long size, long dstGpuBuffer, long dstOffset, long seq) {
            StagingReadUpload obj = POOL.isEmpty() ? null : POOL.remove(POOL.size() - 1);
            if (obj == null) obj = new StagingReadUpload();
            obj.stagingBuffer = stagingBuffer;
            obj.srcOffset = srcOffset;
            obj.size = size;
            obj.dstGpuBuffer = dstGpuBuffer;
            obj.dstOffset = dstOffset;
            obj.seq = seq;
            return obj;
        }

        public static synchronized void release(StagingReadUpload obj) {
            obj.stagingBuffer = null;
            POOL.add(obj);
        }

        @Override public long seq() { return seq; }
        @Override public void captureSubmission() {
            submittedFrame = RenderFrames.current();
            submissionTimed = RenderProfiling.isEnabled();
            submittedNanos = submissionTimed ? System.nanoTime() : 0;
        }
        @Override public long frameId() { return submittedFrame; }
        @Override public long queueWaitNanos() { return submissionTimed ? System.nanoTime() - submittedNanos : -1; }
    }

    public static final class PreCopiedUpload implements DeferredUpload {
        private static final ObjectArrayList<PreCopiedUpload> POOL = new ObjectArrayList<>();

        public long transferBuffer;
        public long size;
        public long dstGpuBuffer;
        public long dstOffset;
        public long seq;
        private long submittedFrame;
        private long submittedNanos;
        private boolean submissionTimed;

        private PreCopiedUpload() {}

        public static synchronized PreCopiedUpload acquire(long transferBuffer, long size, long dstGpuBuffer, long dstOffset, long seq) {
            PreCopiedUpload obj = POOL.isEmpty() ? null : POOL.remove(POOL.size() - 1);
            if (obj == null) obj = new PreCopiedUpload();
            obj.transferBuffer = transferBuffer;
            obj.size = size;
            obj.dstGpuBuffer = dstGpuBuffer;
            obj.dstOffset = dstOffset;
            obj.seq = seq;
            return obj;
        }

        public static synchronized void release(PreCopiedUpload obj) {
            POOL.add(Objects.requireNonNull(obj));
        }

        @Override public long seq() { return seq; }
        @Override public void captureSubmission() {
            submittedFrame = RenderFrames.current();
            submissionTimed = RenderProfiling.isEnabled();
            submittedNanos = submissionTimed ? System.nanoTime() : 0;
        }
        @Override public long frameId() { return submittedFrame; }
        @Override public long queueWaitNanos() { return submissionTimed ? System.nanoTime() - submittedNanos : -1; }
    }

    public static final class GpuCopyUpload implements DeferredUpload {
        private static final ObjectArrayList<GpuCopyUpload> POOL = new ObjectArrayList<>();

        public long srcHandle;
        public long dstHandle;
        public long readOffset;
        public long writeOffset;
        public long size;
        public long seq;
        private long submittedFrame;
        private long submittedNanos;
        private boolean submissionTimed;

        private GpuCopyUpload() {}

        public static synchronized GpuCopyUpload acquire(long srcHandle, long dstHandle, long readOffset,
                                     long writeOffset, long size, long seq) {
            GpuCopyUpload obj = POOL.isEmpty() ? null : POOL.remove(POOL.size() - 1);
            if (obj == null) obj = new GpuCopyUpload();
            obj.srcHandle = srcHandle;
            obj.dstHandle = dstHandle;
            obj.readOffset = readOffset;
            obj.writeOffset = writeOffset;
            obj.size = size;
            obj.seq = seq;
            return obj;
        }

        public static synchronized void release(GpuCopyUpload obj) {
            POOL.add(Objects.requireNonNull(obj));
        }

        @Override public long seq() { return seq; }
        @Override public void captureSubmission() {
            submittedFrame = RenderFrames.current();
            submissionTimed = RenderProfiling.isEnabled();
            submittedNanos = submissionTimed ? System.nanoTime() : 0;
        }
        @Override public long frameId() { return submittedFrame; }
        @Override public long queueWaitNanos() { return submissionTimed ? System.nanoTime() - submittedNanos : -1; }
    }

    public static final class TextureRegionUpload implements DeferredUpload {
        private static final ObjectArrayList<TextureRegionUpload> POOL = new ObjectArrayList<>();

        public long transferBuffer;
        public long texHandle;
        public int x;
        public int y;
        public int w;
        public int h;
        public int level;
        public long size;
        public long seq;
        private long submittedFrame;
        private long submittedNanos;
        private boolean submissionTimed;

        private TextureRegionUpload() {}

        public static synchronized TextureRegionUpload acquire(long transferBuffer, long texHandle, int x, int y, int w, int h, int level, long size, long seq) {
            TextureRegionUpload obj = POOL.isEmpty() ? null : POOL.remove(POOL.size() - 1);
            if (obj == null) obj = new TextureRegionUpload();
            obj.transferBuffer = transferBuffer;
            obj.texHandle = texHandle;
            obj.x = x;
            obj.y = y;
            obj.w = w;
            obj.h = h;
            obj.level = level;
            obj.size = size;
            obj.seq = seq;
            return obj;
        }

        public static synchronized void release(TextureRegionUpload obj) {
            POOL.add(Objects.requireNonNull(obj));
        }

        @Override public long seq() { return seq; }
        @Override public void captureSubmission() {
            submittedFrame = RenderFrames.current();
            submissionTimed = RenderProfiling.isEnabled();
            submittedNanos = submissionTimed ? System.nanoTime() : 0;
        }
        @Override public long frameId() { return submittedFrame; }
        @Override public long queueWaitNanos() { return submissionTimed ? System.nanoTime() - submittedNanos : -1; }
    }
}

package com.gtnewhorizons.angelica.sdlgpu.resource;

import com.gtnewhorizons.angelica.glsm.profiling.RenderFrames;
import java.nio.ByteBuffer;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class TransferSubmissionFrameTest {
    @Test
    void stagingReadRetainsSubmissionFrameAcrossPoolReuse() {
        verifySubmission(() -> TransferThread.StagingReadUpload.acquire(ByteBuffer.allocate(16), 0, 16, 1, 0, 1),
            TransferThread.StagingReadUpload::release);
    }

    @Test
    void preCopiedRetainsSubmissionFrameAcrossPoolReuse() {
        verifySubmission(() -> TransferThread.PreCopiedUpload.acquire(1, 16, 2, 0, 1),
            TransferThread.PreCopiedUpload::release);
    }

    @Test
    void gpuCopyRetainsSubmissionFrameAcrossPoolReuse() {
        verifySubmission(() -> TransferThread.GpuCopyUpload.acquire(1, 2, 0, 0, 16, 1),
            TransferThread.GpuCopyUpload::release);
    }

    @Test
    void textureRegionRetainsSubmissionFrameAcrossPoolReuse() {
        verifySubmission(() -> TransferThread.TextureRegionUpload.acquire(1, 2, 0, 0, 2, 2, 0, 16, 1),
            TransferThread.TextureRegionUpload::release);
    }

    private static <T extends TransferThread.DeferredUpload> void verifySubmission(Supplier<T> acquire, Consumer<T> release) {
        T first = acquire.get();
        try {
            long submittedFrame = RenderFrames.begin();
            first.captureSubmission();
            RenderFrames.begin();
            assertEquals(submittedFrame, first.frameId());
            assertEquals(-1, first.queueWaitNanos());
        } finally {
            RenderFrames.end();
            release.accept(first);
        }

        T reused = acquire.get();
        try {
            assertSame(first, reused);
            reused.captureSubmission();
            RenderFrames.begin();
            assertEquals(-1, reused.frameId());
            assertEquals(-1, reused.queueWaitNanos());
        } finally {
            RenderFrames.end();
            release.accept(reused);
        }
    }
}

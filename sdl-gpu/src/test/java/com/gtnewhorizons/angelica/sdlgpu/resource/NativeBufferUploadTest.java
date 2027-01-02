package com.gtnewhorizons.angelica.sdlgpu.resource;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.ffp.CubeInstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.CubeParams;
import com.gtnewhorizons.angelica.glsm.ffp.InstancedAttribs;
import com.gtnewhorizons.angelica.glsm.streaming.GpuCubeLayout;
import com.gtnewhorizons.angelica.sdlgpu.SDLGPURenderBackend;
import com.gtnewhorizons.angelica.sdlgpu.compute.ComputeBinder;
import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.frame.FenceTracker;
import com.gtnewhorizons.angelica.sdlgpu.sampler.SamplerBinder;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.joml.Matrix4f;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDL_GPUBufferRegion;
import org.lwjgl.sdl.SDL_GPUBufferLocation;
import org.lwjgl.sdl.SDL_GPUTransferBufferCreateInfo;
import org.lwjgl.sdl.SDL_GPUTransferBufferLocation;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.sdl.SDLGPU.*;
import static org.lwjgl.sdl.SDLInit.SDL_INIT_VIDEO;
import static org.lwjgl.sdl.SDLInit.SDL_InitSubSystem;
import static org.lwjgl.sdl.SDLInit.SDL_QuitSubSystem;

/** Exercises buffer transfers on a real SDL GPU device without a game window. */
@Tag("sdl-gpu-device")
class NativeBufferUploadTest {
    private static Device device;
    private static FrameManager frames;
    private static ResourceManager resources;
    private static boolean videoInitialized;
    private static int nextBufferId = 1;

    @ParameterizedTest
    @MethodSource("instanceStrides")
    void directInstanceWritesKeepEarlierRangesAndExpireAtFrameReuse(int stride) {
        final List<Boolean> cycles = new ArrayList<>();
        final SdlInstanceUploadBufferImpl stream = new SdlInstanceUploadBufferImpl(resources, frames, stride * 8,
            (buffer, cycle) -> {
                resources.markBufferContentsDefined(buffer);
                cycles.add(cycle);
            }, resources::deleteBuffer);
        try {
            frames.beginFrame();
            frames.frame().swapchainUnavailable = true;
            final int firstOffset = (int) stream.reserve(stride * 2, stride);
            writePattern(stream.address(firstOffset), stride * 2, 17);
            stream.commit(firstOffset, stride * 2);
            final int epoch = stream.getEpoch();
            final int secondOffset = (int) stream.reserve(stride * 3, stride);
            writePattern(stream.address(secondOffset), stride * 3, 93);
            stream.commit(secondOffset, stride * 3);
            assertEquals(epoch, stream.getEpoch());
            resources.flushUploadArena();
            frames.endFrame();
            final long gpuBuffer = resources.getBufferHandle(stream.getBufferId());
            final ByteBuffer actual = download(gpuBuffer, secondOffset + stride * 3);
            try {
                assertPattern(actual, firstOffset, stride * 2, 17);
                assertPattern(actual, secondOffset, stride * 3, 93);
            } finally {
                MemoryUtilities.memFree(actual);
            }

            frames.beginFrame();
            frames.frame().swapchainUnavailable = true;
            final long thirdOffset = stream.reserve(stride, stride);
            writePattern(stream.address(thirdOffset), stride, 51);
            stream.commit(thirdOffset, stride);
            assertEquals(epoch, stream.getEpoch());
            resources.flushUploadArena();
            frames.endFrame();
            final ByteBuffer continued = download(gpuBuffer, (int) thirdOffset + stride);
            try {
                assertPattern(continued, firstOffset, stride * 2, 17);
                assertPattern(continued, secondOffset, stride * 3, 93);
                assertPattern(continued, (int) thirdOffset, stride, 51);
            } finally {
                MemoryUtilities.memFree(continued);
            }

            stream.endFrame();
            assertNotEquals(epoch, stream.getEpoch());
            frames.beginFrame();
            frames.frame().swapchainUnavailable = true;
            final long freshOffset = stream.reserve(stride, stride);
            writePattern(stream.address(freshOffset), stride, 201);
            stream.commit(freshOffset, stride);
            assertEquals(Arrays.asList(true, false, false, true), cycles);
            resources.flushUploadArena();
            frames.endFrame();
            final ByteBuffer fresh = download(gpuBuffer, stride);
            try {
                assertPattern(fresh, 0, stride, 201);
            } finally {
                MemoryUtilities.memFree(fresh);
            }
        } finally {
            if (frames.isFrameActive()) frames.endFrame();
            stream.destroy();
        }
    }

    @Test
    void instanceWrapKeepsTheStorageReferencedByEarlierGpuCommands() {
        final int stride = CubeInstancedAttribs.STRIDE;
        final int bytes = stride * 6;
        final SdlInstanceUploadBufferImpl stream = instanceStream(bytes);
        final int capturedId = resources.genBuffer();
        final long captured = resources.createBuffer(capturedId, SDL_GPU_BUFFERUSAGE_VERTEX, bytes);
        try {
            frames.beginFrame();
            frames.frame().swapchainUnavailable = true;
            final int[] offsets = new int[5];
            for (int i = 0; i < offsets.length; i++) {
                offsets[i] = (int) stream.reserve(stride, i == 3 ? 4 * stride : stride);
                writePattern(stream.address(offsets[i]), stride, 31 + i);
                stream.commit(offsets[i], stride);
            }
            final int copiesBeforeWrap = frames.frame().arena.copyCount();
            final int oldEpoch = stream.getEpoch();
            final long gpuBuffer = resources.getBufferHandle(stream.getBufferId());
            try (MemoryStack stack = MemoryStack.stackPush()) {
                SDL_CopyGPUBufferToBuffer(frames.ensureCopyPass(),
                    SDL_GPUBufferLocation.calloc(stack).buffer(gpuBuffer).offset(0),
                    SDL_GPUBufferLocation.calloc(stack).buffer(captured).offset(0), bytes, false);
            }
            final long wrapped = stream.reserve(bytes, stride);
            assertNotEquals(oldEpoch, stream.getEpoch());
            writePattern(stream.address(wrapped), bytes, 127);
            stream.commit(wrapped, bytes);
            resources.flushUploadArena();
            frames.endFrame();
            assertEquals(3, copiesBeforeWrap, "One cycle and two runs separated by an alignment gap");
            final ByteBuffer beforeWrap = download(captured, bytes);
            final ByteBuffer afterWrap = download(gpuBuffer, bytes);
            try {
                for (int i = 0; i < offsets.length; i++) assertPattern(beforeWrap, offsets[i], stride, 31 + i);
                assertPattern(afterWrap, 0, bytes, 127);
            } finally {
                MemoryUtilities.memFree(beforeWrap);
                MemoryUtilities.memFree(afterWrap);
            }
        } finally {
            if (frames.isFrameActive()) frames.endFrame();
            stream.destroy();
            resources.deleteBuffer(capturedId);
        }
    }

    @Test
    void unfinishedInstanceWritesCannotCommitAfterArenaSubmissionOrFrameEnd() {
        final int stride = InstancedAttribs.STRIDE;
        final SdlInstanceUploadBufferImpl stream = instanceStream(stride * 3);
        try {
            frames.beginFrame();
            frames.frame().swapchainUnavailable = true;
            final long offset = stream.reserve(stride, stride);
            writePattern(stream.address(offset), stride, 23);
            resources.flushUploadArena();
            assertThrows(IllegalStateException.class, () -> stream.commit(offset, stride));
            stream.endFrame();
            assertThrows(IllegalStateException.class, () -> stream.commit(offset, stride));
            frames.endFrame();
        } finally {
            if (frames.isFrameActive()) frames.endFrame();
            stream.destroy();
        }
    }

    private static void writePattern(long address, int size, int seed) {
        for (int i = 0; i < size; i++) MemoryUtilities.memPutByte(address + i, (byte) (seed + i * 37));
    }

    @Test
    void sharedCubeRelativeReferencesUseTheDrawPartBaseAcrossUploads() {
        final ShaderManager shaders = new ShaderManager(device);
        final ComputeBinder compute = new ComputeBinder(frames, resources, shaders, new SamplerBinder(device, resources));
        final SdlGpuCubeInstancesImpl stream = new SdlGpuCubeInstancesImpl(new SDLGPURenderBackend(), compute,
            resources, frames, ContextState::new,
            ignored -> {}, resources::deleteBuffer, 1024, device.getDriverName());
        final ByteBuffer part = MemoryUtilities.memCalloc(GpuCubeLayout.PART_STRIDE);
        final ByteBuffer references = MemoryUtilities.memAlloc(2 * GpuCubeLayout.REFERENCE_STRIDE);
        try {
            final CubeParams[] cubes = {
                new CubeParams(0, 0, 0, 1, 2, 3, 0, 0, 0.125f, 0.25f, 0.125f, 0.125f),
                new CubeParams(1, 0, 0, 1, 2, 3, 0, 0, 0.125f, 0.25f, 0.125f, 0.125f)
            };
            final int first = stream.register(cubes, null, 0, 0, 1, 1);
            GpuCubeLayout.writePart(MemoryUtilities.memAddress(part), new Matrix4f().get(new float[16]), 0,
                0x00F000D0, -1, 0, 0, 1);
            references.putInt(0).putInt(first).putInt(0).putInt(first + 1).flip();
            frames.beginFrame();
            frames.frame().swapchainUnavailable = true;
            final long firstToken = stream.prepare(part, 1, references, 2);
            final int epoch = stream.epoch();
            final long secondToken = stream.prepare(part, 1, references, 2);
            assertEquals(epoch, stream.epoch());
            resources.flushUploadArena();
            frames.endFrame();
            final int firstReference = Math.toIntExact(GpuCubeLayout.referenceOffset(firstToken));
            final int secondReference = Math.toIntExact(GpuCubeLayout.referenceOffset(secondToken));
            assertNotEquals(GpuCubeLayout.partBase(firstToken), GpuCubeLayout.partBase(secondToken));
            final ByteBuffer actual = download(resources.getBufferHandle(stream.bufferId()), secondReference + references.remaining());
            try {
                for (int i = 0; i < 2; i++) {
                    assertEquals(0, actual.getInt(firstReference + i * 8));
                    assertEquals(0, actual.getInt(secondReference + i * 8));
                    assertEquals(first + i, actual.getInt(firstReference + i * 8 + 4));
                    assertEquals(first + i, actual.getInt(secondReference + i * 8 + 4));
                }
                for (long token : new long[] {firstToken, secondToken}) {
                    final int partStart = GpuCubeLayout.partBase(token) * GpuCubeLayout.PART_STRIDE;
                    for (int offset = 0; offset < part.remaining(); offset++) {
                        assertEquals(part.get(offset), actual.get(partStart + offset));
                    }
                }
            } finally {
                MemoryUtilities.memFree(actual);
            }
            stream.endFrame();
            assertNotEquals(epoch, stream.epoch());
            final int endedEpoch = stream.epoch();
            stream.invalidateDescriptors();
            assertNotEquals(endedEpoch, stream.epoch());
            final int replacement = stream.register(new CubeParams[] {cubes[1]}, null, 0.25f, 0.125f, 0.5f, 0.75f);
            references.clear().putInt(0).putInt(replacement).flip();
            frames.beginFrame();
            frames.frame().swapchainUnavailable = true;
            final long renewed = stream.prepare(part, 1, references, 1);
            resources.flushUploadArena();
            frames.endFrame();
            final int renewedReference = Math.toIntExact(GpuCubeLayout.referenceOffset(renewed));
            final ByteBuffer refreshed = download(resources.getBufferHandle(stream.bufferId()), renewedReference + references.remaining());
            try {
                assertEquals(0, refreshed.getInt(renewedReference));
                assertEquals(replacement, refreshed.getInt(renewedReference + 4));
            } finally {
                MemoryUtilities.memFree(refreshed);
            }
        } finally {
            if (frames.isFrameActive()) frames.endFrame();
            stream.destroy();
            shaders.shutdown();
            MemoryUtilities.memFree(part);
            MemoryUtilities.memFree(references);
        }
    }

    static IntStream instanceStrides() {
        return IntStream.of(InstancedAttribs.STRIDE, CubeInstancedAttribs.STRIDE);
    }

    private static SdlInstanceUploadBufferImpl instanceStream(int capacity) {
        return new SdlInstanceUploadBufferImpl(resources, frames, capacity, SDL_GPU_BUFFERUSAGE_VERTEX,
            resources::markBufferContentsDefined, resources::deleteBuffer);
    }

    private static void assertPattern(ByteBuffer actual, int offset, int size, int seed) {
        for (int i = 0; i < size; i++) assertEquals((byte) (seed + i * 37), actual.get(offset + i), "GPU byte " + i);
    }

    @BeforeAll
    static void createDevice() {
        videoInitialized = SDL_InitSubSystem(SDL_INIT_VIDEO);
        assertTrue(videoInitialized, SDLError::SDL_GetError);
        device = new Device();
        assertTrue(device.createDevice(), SDLError::SDL_GetError);
        frames = new FrameManager(device);
        resources = new ResourceManager(device, frames);
        frames.setResourceManager(resources);
        frames.setBeforeEndCopyPassCallback(() -> resources.flushBatchedUploads(frames.getCopyPass()));
    }

    @AfterAll
    static void releaseDevice() {
        try {
            if (device != null && device.getDevice() != 0L) {
                SDL_WaitForGPUIdle(device.getDevice());
                if (frames != null && frames.isFrameActive()) frames.endFrame();
                if (frames != null) frames.releaseAllRegisteredFrames();
                if (resources != null) resources.shutdown();
                device.shutdown();
            }
        } finally {
            if (videoInitialized) SDL_QuitSubSystem(SDL_INIT_VIDEO);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {257, 65536, 167936})
    void uploadsAndPatchesSurviveLaterArenaSubmissions(int size) {
        final int id = nextBufferId++;
        final ByteBuffer initial = MemoryUtilities.memAlloc(size);
        final ByteBuffer patch = MemoryUtilities.memAlloc(size / 3);
        final int patchOffset = size / 4;
        try {
            for (int i = 0; i < size; i++) initial.put(i, (byte) (i * 37 + 11));
            for (int i = 0; i < patch.capacity(); i++) patch.put(i, (byte) (i * 13 + 91));
            final long buffer = resources.createBuffer(id, SDL_GPU_BUFFERUSAGE_VERTEX, size);
            assertTrue(buffer != 0L, SDLError::SDL_GetError);

            upload(initial, buffer, 0L);
            upload(patch, buffer, patchOffset);
            for (int i = 0; i < 4; i++) {
                final int churnId = nextBufferId++;
                final long churn = resources.createBuffer(churnId, SDL_GPU_BUFFERUSAGE_VERTEX, size);
                assertTrue(churn != 0L, SDLError::SDL_GetError);
                upload(initial, churn, 0L);
                resources.deleteBuffer(churnId);
            }

            final ByteBuffer actual = download(buffer, size);
            try {
                for (int i = 0; i < size; i++) {
                    final byte expected = i >= patchOffset && i < patchOffset + patch.capacity()
                        ? patch.get(i - patchOffset) : initial.get(i);
                    assertEquals(expected, actual.get(i), "GPU buffer byte " + i);
                }
            } finally {
                MemoryUtilities.memFree(actual);
            }
        } finally {
            resources.deleteBuffer(id);
            MemoryUtilities.memFree(initial);
            MemoryUtilities.memFree(patch);
        }
    }

    @Test
    void readbackWaitsForSubmissionAndRejectsBytesOutsideTheLatestDownload() {
        final int source = nextBufferId++;
        final int destination = nextBufferId++;
        final ByteBuffer bytes = ByteBuffer.allocate(32);
        for (int i = 0; i < bytes.capacity(); i++) bytes.put(i, (byte) (7 + i * 3));
        final long handle = resources.createBuffer(source, SDL_GPU_BUFFERUSAGE_VERTEX, bytes.capacity());
        assertTrue(handle != 0, SDLError::SDL_GetError);
        final FenceTracker fences = new FenceTracker(device, frames);
        fences.setUnresolvedFenceFlush(() -> {
            frames.submitMidFrame();
            fences.resolvePendingFences();
        });
        final ReadbackShadows shadows = new ReadbackShadows(device, resources, fences);
        frames.beginFrame();
        frames.frame().swapchainUnavailable = true;
        try {
            resources.uploadToBuffer(frames.ensureCopyPass(), bytes, handle, 0, false);
            shadows.scheduleDownload(frames.ensureCopyPass(), handle, 0, destination, 0, 32);
            final ByteBuffer output = ByteBuffer.allocate(32);
            assertTrue(shadows.serve(destination, 0, output, 32));
            assertEquals(bytes, output.flip());
            assertEquals(1, fences.getUnresolvedFlushes());

            shadows.scheduleDownload(frames.ensureCopyPass(), handle, 8, destination, 0, 8);
            output.clear();
            assertFalse(shadows.serve(destination, 0, output, 32));
            assertEquals(0, output.position());
            frames.submitMidFrame();
            fences.resolvePendingFences();
            assertTrue(shadows.serve(destination, 0, output, 8));
            assertEquals(bytes.slice(8, 8), output.flip());
            assertEquals(1, fences.getUnresolvedFlushes());

            shadows.scheduleDownload(frames.ensureCopyPass(), handle, 0, destination, 8, 8);
            shadows.invalidateAll(destination);
            output.clear();
            assertFalse(shadows.serve(destination, 0, output, 8));
            assertFalse(shadows.serve(destination, 8, output, 8));
            shadows.scheduleDownload(frames.ensureCopyPass(), handle, 0, destination, 0, 8);
            shadows.release(destination);
            frames.submitMidFrame();
            fences.resolvePendingFences();
            assertFalse(shadows.serve(destination, 0, output, 8));
        } finally {
            frames.endFrame();
            fences.resolvePendingFences();
            shadows.dispose();
            fences.dispose();
            resources.deleteBuffer(source);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void readbackReplacesAnUnsubmittedTransferAndReusesACompletedOne(boolean invalidate) {
        final int source = nextBufferId++;
        final int destination = nextBufferId++;
        final ByteBuffer bytes = ByteBuffer.allocate(16);
        for (int i = 0; i < bytes.capacity(); i++) bytes.put(i, (byte) i);
        final long handle = resources.createBuffer(source, SDL_GPU_BUFFERUSAGE_VERTEX, bytes.capacity());
        assertTrue(handle != 0, SDLError::SDL_GetError);
        final FenceTracker fences = new FenceTracker(device, frames);
        final ReadbackShadows shadows = new ReadbackShadows(device, resources, fences);
        final ByteBuffer output = ByteBuffer.allocate(4);
        frames.beginFrame();
        frames.frame().swapchainUnavailable = true;
        try {
            resources.uploadToBuffer(frames.ensureCopyPass(), bytes, handle, 0, false);
            final long copyPass = frames.ensureCopyPass();
            shadows.scheduleDownload(copyPass, handle, 0, destination, 0, 8);
            final long pendingTransfer = shadows.transferBuffer(destination, 0);
            if (invalidate) {
                shadows.invalidateAll(destination);
                assertFalse(shadows.serve(destination, 0, output, output.remaining()));
            }

            shadows.scheduleDownload(copyPass, handle, 4, destination, 0, 8);
            final long replacement = shadows.transferBuffer(destination, 0);
            assertNotEquals(pendingTransfer, replacement, "downloads queued in the same pass need separate transfer buffers");
            frames.submitMidFrame();
            fences.resolvePendingFences();
            assertTrue(SDL_WaitForGPUIdle(device.getDevice()), SDLError::SDL_GetError);

            shadows.scheduleDownload(frames.ensureCopyPass(), handle, 12, destination, 0, output.remaining());
            assertEquals(replacement, shadows.transferBuffer(destination, 0), "the completed transfer buffer can be reused");
            frames.submitMidFrame();
            fences.resolvePendingFences();
            assertTrue(shadows.serve(destination, 0, output, output.remaining()));
            assertEquals(bytes.slice(12, 4), output.flip());
        } finally {
            frames.endFrame();
            fences.resolvePendingFences();
            shadows.dispose();
            fences.dispose();
            resources.deleteBuffer(source);
        }
    }

    private static void upload(ByteBuffer bytes, long buffer, long offset) {
        frames.beginFrame();
        frames.frame().swapchainUnavailable = true;
        assertTrue(resources.arenaUpload(bytes, buffer, offset, false));
        resources.flushUploadArena();
        frames.endFrame();
    }

    private static ByteBuffer download(long buffer, int size) {
        final long handle = device.getDevice();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final long transfer = SDL_CreateGPUTransferBuffer(handle, SDL_GPUTransferBufferCreateInfo.calloc(stack)
                .usage(SDL_GPU_TRANSFERBUFFERUSAGE_DOWNLOAD).size(size));
            assertTrue(transfer != 0L, SDLError::SDL_GetError);
            try {
                final long command = SDL_AcquireGPUCommandBuffer(handle);
                assertTrue(command != 0L, SDLError::SDL_GetError);
                final long copyPass = SDL_BeginGPUCopyPass(command);
                assertTrue(copyPass != 0L, SDLError::SDL_GetError);
                SDL_DownloadFromGPUBuffer(copyPass,
                    SDL_GPUBufferRegion.calloc(stack).buffer(buffer).offset(0).size(size),
                    SDL_GPUTransferBufferLocation.calloc(stack).transfer_buffer(transfer).offset(0));
                SDL_EndGPUCopyPass(copyPass);
                final long fence = SDL_SubmitGPUCommandBufferAndAcquireFence(command);
                assertTrue(fence != 0L, SDLError::SDL_GetError);
                try {
                    assertTrue(SDL_WaitForGPUFences(handle, true, stack.pointers(fence)), SDLError::SDL_GetError);
                } finally {
                    SDL_ReleaseGPUFence(handle, fence);
                }
                final ByteBuffer mapped = SDL_MapGPUTransferBuffer(handle, transfer, false, size);
                assertNotNull(mapped, SDLError::SDL_GetError);
                try {
                    final ByteBuffer result = MemoryUtilities.memAlloc(size);
                    MemoryUtilities.memCopy(mapped, result);
                    return result;
                } finally {
                    SDL_UnmapGPUTransferBuffer(handle, transfer);
                }
            } finally {
                SDL_ReleaseGPUTransferBuffer(handle, transfer);
            }
        }
    }
}

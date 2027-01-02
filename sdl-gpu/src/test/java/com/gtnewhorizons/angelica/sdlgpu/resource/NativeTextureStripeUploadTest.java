package com.gtnewhorizons.angelica.sdlgpu.resource;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;
import org.lwjgl.sdl.SDLError;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_TEXTUREUSAGE_SAMPLER;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM;
import static org.lwjgl.sdl.SDLGPU.SDL_WaitForGPUIdle;
import static org.lwjgl.sdl.SDLInit.SDL_INIT_VIDEO;
import static org.lwjgl.sdl.SDLInit.SDL_InitSubSystem;
import static org.lwjgl.sdl.SDLInit.SDL_QuitSubSystem;

@Tag("sdl-gpu-device")
class NativeTextureStripeUploadTest {
    private static Device device;
    private static FrameManager frames;
    private static ResourceManager resources;
    private static boolean videoInitialized;

    private static void releaseState(ContextState state) {
        state.pixelUploads.close();
        MemoryUtilities.nmemFree(state.vboBindingsAddr);
        state.eboBinding.free();
        state.cachedViewport.free();
        state.cachedScissor.free();
        state.cachedBlendColor.free();
        state.fragSamplerBindings.free();
        state.vertSamplerBindings.free();
    }

    @Test
    void midFrameCopySeesTheLatestTransferWithoutFlushingUnrelatedUploads() throws InterruptedException {
        int source = resources.genTexture();
        int destination = resources.genTexture();
        ContextState state = new ContextState();
        state.deferUploads = true;
        TransferThread transfers = new TransferThread(device, resources);
        resources.setTransferThread(transfers);
        try {
            long src = resources.createTexture(source, GL11.GL_TEXTURE_2D, GL11.GL_RGBA8, 1, 1, 1, 1);
            long dst = resources.createTexture(destination, GL11.GL_TEXTURE_2D, GL11.GL_RGBA8, 1, 1, 1, 1);
            assertTrue(src != 0 && dst != 0, SDLError::SDL_GetError);
            frames.beginFrame();
            frames.frame().swapchainUnavailable = true;
            ByteBuffer pixel = ByteBuffer.allocateDirect(Integer.BYTES);
            assertTrue(resources.enqueueDeferredTextureUpload(state, pixel, src, 0, 0, 1, 1, 0));
            assertTrue(resources.shouldDeferTextureUpload(state, source, src));
            pixel.putInt(0, 0x12345678);
            assertTrue(resources.enqueueDeferredTextureUpload(state, pixel, src, 0, 0, 1, 1, 0));
            frames.submitMidFrame();
            assertTrue(transfers.getSubmittedSeq() < state.frameHighestEnqueuedSeq);

            TextureOps.copyTexture(resources, frames.ensureCopyPass(), src, 0, 0, 0, dst, 0, 0, 0, 1, 1);
            frames.submitMidFrame();
            ByteBuffer actual = ByteBuffer.allocateDirect(pixel.capacity());
            TextureTransfers.download(device, resources, destination, 0, 0, 1, 1, 1, actual);
            assertEquals(pixel, actual);
        } finally {
            if (frames.isFrameActive()) frames.endFrame();
            transfers.awaitSubmittedUpTo(state.frameHighestEnqueuedSeq);
            transfers.shutdown();
            transfers.getThread().join();
            resources.setTransferThread(null);
            releaseState(state);
            resources.deleteTexture(source);
            resources.deleteTexture(destination);
        }
    }

    @Test
    void separateCopyPassesShareTransferSpaceAndPreservePixelsAcrossSegmentRollover() {
        final int width = 1024;
        final int rows = 16;
        final int stripeBytes = width * rows * Integer.BYTES;
        final int stripes = ResourceManager.BATCH_SEGMENT_CAPACITY / stripeBytes + 1;
        final int height = stripes * rows;
        final int texture = resources.genTexture();
        final ByteBuffer expected = MemoryUtilities.memAlloc(stripes * stripeBytes);
        final ByteBuffer actual = MemoryUtilities.memAlloc(expected.capacity());
        try {
            long handle = resources.createTexture(texture, GL11.GL_TEXTURE_2D, GL11.GL_RGBA8, width, height, 1, 1);
            assertTrue(handle != 0, SDLError::SDL_GetError);
            for (int i = 0; i < expected.capacity(); i += Integer.BYTES) expected.putInt(i, i);
            final var segments = new LongOpenHashSet();
            frames.beginFrame();
            frames.frame().swapchainUnavailable = true;
            for (int i = 0; i < stripes; i++) {
                final var stripe = expected.slice(i * stripeBytes, stripeBytes);
                resources.uploadToTexture(frames.ensureCopyPass(), stripe, handle, 0, i * rows, width, rows, 0);
                assertTrue(frames.frame().batchXfer != 0, SDLError::SDL_GetError);
                segments.add(frames.frame().batchXfer);
                assertTrue(segments.size() <= 2, "Copy passes exhausted transfer segments before filling them");
                frames.endCopyPassIfActive();
            }
            frames.endFrame();
            TextureTransfers.download(device, resources, texture, 0, 0, width, height, 1, actual);
            assertEquals(-1, expected.mismatch(actual), "First mismatching texture byte");
        } finally {
            if (frames.isFrameActive()) frames.endFrame();
            resources.deleteTexture(texture);
            MemoryUtilities.memFree(expected);
            MemoryUtilities.memFree(actual);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {GL11.GL_RGBA, GL12.GL_BGRA})
    void packedRevIntBufferPixelsReachTheTextureThroughTheBatchedUploadPath(int format) {
        assumeTrue(ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN);
        final int width = 17;
        final int height = 3;
        final int texture = 9100 + format;
        final ContextState state = new ContextState();
        final TextureOps operations = new TextureOps(device, frames, resources,
            new FBOClearTracker(frames, resources));
        final IntBuffer integers = MemoryUtilities.memAllocInt(width * height + 3);
        final ByteBuffer actual = MemoryUtilities.memAlloc(width * height * 4);
        try {
            assertTrue(resources.createTexture(texture, GL11.GL_TEXTURE_2D, GL11.GL_RGBA8,
                width, height, 1, 1) != 0, SDLError::SDL_GetError);
            integers.position(1).limit(width * height + 2);
            for (int row = 0; row < height; row++) {
                for (int column = 0; column < width; column++) {
                    final int red = 31 + column;
                    final int green = 67 + row;
                    final int blue = 113 + row + column;
                    integers.put(2 + row * width + column, (211 << 24) | green << 8
                        | (format == GL12.GL_BGRA ? red << 16 | blue : blue << 16 | red));
                }
            }
            final ByteBuffer input = MemoryUtilities.memByteBuffer(integers);
            input.position(4).order(ByteOrder.BIG_ENDIAN);
            frames.beginFrame();
            frames.frame().swapchainUnavailable = true;
            assertTrue(operations.uploadTextureRegion(state, texture, resources.getTextureMeta(texture),
                resources.getTextureHandle(texture), input, 0, 0, width, height, 0,
                format, GL12.GL_UNSIGNED_INT_8_8_8_8_REV));
            frames.endFrame();
            assertEquals(4, input.position());
            assertSame(ByteOrder.BIG_ENDIAN, input.order());
            assertEquals(1, integers.position());
            TextureTransfers.download(device, resources, texture, 0, 0, width, height, 1, actual);
            for (int row = 0; row < height; row++) {
                for (int column = 0; column < width; column++) {
                    final int offset = (row * width + column) * 4;
                    assertEquals(31 + column, Byte.toUnsignedInt(actual.get(offset)));
                    assertEquals(67 + row, Byte.toUnsignedInt(actual.get(offset + 1)));
                    assertEquals(113 + row + column, Byte.toUnsignedInt(actual.get(offset + 2)));
                    assertEquals(211, Byte.toUnsignedInt(actual.get(offset + 3)));
                }
            }
        } finally {
            if (frames.isFrameActive()) frames.endFrame();
            releaseState(state);
            operations.shutdown();
            resources.deleteTexture(texture);
            MemoryUtilities.memFree(integers);
            MemoryUtilities.memFree(actual);
        }
    }

    @Test
    void conversionStorageCanBeReusedAfterEachUploadCopiesIntoTransferMemory() {
        final int width = 17;
        final int height = 3;
        final int firstTexture = 9001;
        final int secondTexture = 9002;
        final ByteBuffer source = MemoryUtilities.memAlloc(width * height * 4);
        final ByteBuffer actual = MemoryUtilities.memAlloc(source.capacity());
        try (PixelUploadWorkspace workspace = new PixelUploadWorkspace()) {
            assertTrue(resources.createTexture(firstTexture, GL11.GL_TEXTURE_2D, GL11.GL_RGBA8,
                width, height, 1, 1) != 0, SDLError::SDL_GetError);
            assertTrue(resources.createTexture(secondTexture, GL11.GL_TEXTURE_2D, GL11.GL_RGBA8,
                width, height, 1, 1) != 0, SDLError::SDL_GetError);
            frames.beginFrame();
            frames.frame().swapchainUnavailable = true;
            ByteBuffer previous = null;
            for (int texture : new int[] {firstTexture, secondTexture}) {
                final int red = texture == firstTexture ? 41 : 177;
                for (int offset = 0; offset < source.capacity(); offset += 4) {
                    source.put(offset, (byte) 19).put(offset + 1, (byte) 83)
                        .put(offset + 2, (byte) red).put(offset + 3, (byte) 255);
                }
                final ByteBuffer converted = workspace.prepare(GL12.GL_BGRA, GL11.GL_UNSIGNED_BYTE,
                    SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM, source, width, height, null);
                try {
                    if (previous != null) assertSame(previous, converted);
                    TextureTransfers.upload(device, frames, resources, texture, 0, 0, 0, 0,
                        width, height, 1, converted);
                } finally {
                    workspace.release(converted, source);
                }
                previous = converted;
            }
            frames.endFrame();
            for (int texture : new int[] {firstTexture, secondTexture}) {
                actual.clear();
                TextureTransfers.download(device, resources, texture, 0, 0, width, height, 1, actual);
                final int red = texture == firstTexture ? 41 : 177;
                for (int offset = 0; offset < actual.capacity(); offset += 4) {
                    assertEquals(red, Byte.toUnsignedInt(actual.get(offset)));
                    assertEquals(83, Byte.toUnsignedInt(actual.get(offset + 1)));
                    assertEquals(19, Byte.toUnsignedInt(actual.get(offset + 2)));
                    assertEquals(255, Byte.toUnsignedInt(actual.get(offset + 3)));
                }
            }
        } finally {
            if (frames.isFrameActive()) frames.endFrame();
            resources.deleteTexture(firstTexture);
            resources.deleteTexture(secondTexture);
            MemoryUtilities.memFree(source);
            MemoryUtilities.memFree(actual);
        }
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
    @ValueSource(ints = {GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_3D, GL13.GL_TEXTURE_CUBE_MAP,
        GL30.GL_TEXTURE_2D_ARRAY, GL30.GL_TEXTURE_1D_ARRAY})
    void repeatedStripePreservesOutsidePixelsLayersAndTheShortFinalStripe(int target) {
        final boolean array1D = target == GL30.GL_TEXTURE_1D_ARRAY;
        final int width = 133;
        final int height = array1D ? 1 : 133;
        final int depth = target == GL11.GL_TEXTURE_2D ? 1 : target == GL13.GL_TEXTURE_CUBE_MAP ? 6 : 4;
        final int firstSlice = depth == 1 ? 0 : 1;
        final int sliceCount = depth == 1 ? 1 : depth - 2;
        final int regionY = array1D ? 0 : 2;
        final int regionWidth = width - 4;
        final int regionHeight = array1D ? 1 : height - 4;
        final int stripeRows = Math.min(regionHeight, 65536 / (regionWidth * 4));
        final int id = target;
        final ByteBuffer initial = MemoryUtilities.memCalloc(width * height * depth * 4);
        final ByteBuffer stripe = MemoryUtilities.memAlloc(regionWidth * stripeRows * 4);
        final ByteBuffer actual = MemoryUtilities.memAlloc(initial.capacity());
        try {
            for (int i = 0; i < stripe.capacity(); i++) stripe.put(i, (byte) (17 + (i % 4) * 41));
            assertTrue(resources.createTexture(id, target, GL11.GL_RGBA8, width, array1D ? depth : height,
                array1D ? 1 : depth, 1, SDL_GPU_TEXTUREUSAGE_SAMPLER) != 0L,
                SDLError::SDL_GetError);
            frames.beginFrame();
            frames.frame().swapchainUnavailable = true;
            try {
                TextureTransfers.upload(device, frames, resources, id, 0, 0, 0, 0, width, height, depth, initial);
                TextureTransfers.uploadRepeatedStripe(device, frames, resources, id, 0, 2, regionY, firstSlice,
                    regionWidth, regionHeight, sliceCount, stripeRows, stripe);
            } finally {
                frames.endFrame();
            }
            TextureTransfers.download(device, resources, id, 0, 0, width, height, depth, actual);
            for (int slice = 0; slice < depth; slice++) {
                for (int y = 0; y < height; y++) {
                    for (int x = 0; x < width; x++) {
                        final boolean cleared = slice >= firstSlice && slice < firstSlice + sliceCount
                            && x >= 2 && x < width - 2 && y >= regionY && y < regionY + regionHeight;
                        for (int channel = 0; channel < 4; channel++) {
                            final int offset = ((slice * height + y) * width + x) * 4 + channel;
                            assertEquals(cleared ? 17 + channel * 41 : 0, Byte.toUnsignedInt(actual.get(offset)),
                                "slice=" + slice + ", x=" + x + ", y=" + y + ", channel=" + channel);
                        }
                    }
                }
            }
        } finally {
            resources.deleteTexture(id);
            MemoryUtilities.memFree(initial);
            MemoryUtilities.memFree(stripe);
            MemoryUtilities.memFree(actual);
        }
    }
}

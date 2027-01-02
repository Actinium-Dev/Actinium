package com.dhj.actinium.gpu.benchmark;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.backend.BackendOptions;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import com.gtnewhorizons.angelica.glsm.numeric.NumericKernels;
import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.sdlgpu.frame.FenceTracker;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager;
import com.gtnewhorizons.angelica.sdlgpu.resource.PixelUploadWorkspace;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager;
import com.gtnewhorizons.angelica.sdlgpu.resource.TextureTransfers;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL32;
import org.lwjgl.sdl.SDLError;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OperationsPerInvocation;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.TearDown;
import org.openjdk.jmh.annotations.Threads;
import org.openjdk.jmh.annotations.Warmup;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.util.concurrent.TimeUnit;

import static org.lwjgl.sdl.SDLGPU.SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_TEXTUREUSAGE_SAMPLER;
import static org.lwjgl.sdl.SDLGPU.SDL_WaitForGPUIdle;
import static org.lwjgl.sdl.SDLInit.SDL_INIT_VIDEO;
import static org.lwjgl.sdl.SDLInit.SDL_InitSubSystem;
import static org.lwjgl.sdl.SDLInit.SDL_QuitSubSystem;

/** Measures conversion, native texture upload, submission and completion with bounded GPU work. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(value = 3, jvmArgsAppend = "--enable-native-access=ALL-UNNAMED")
@Threads(1)
public class PixelUploadBenchmark {
    private static final int BATCH_FRAMES = RenderBackend.MAX_FRAMES_IN_FLIGHT;

    @Param({"257", "1024"})
    public int width;

    @Param({"16", "256"})
    public int height;

    @Param({"direct", "swap"})
    public String format;

    @Param({"reused", "fresh"})
    public String sourceLifetime;

    @Param({"transfer", "batched"})
    public String uploadPath;

    @Param({"byte", "packedRev"})
    public String sourceType;

    private final int[] textures = new int[BATCH_FRAMES];
    private final long[] syncs = new long[BATCH_FRAMES];
    private boolean videoInitialized;
    private Device device;
    private FrameManager frames;
    private ResourceManager resources;
    private FenceTracker fences;
    private PixelUploadWorkspace workspace;
    private ByteBuffer source;
    private IntBuffer sourceIntegers;
    private int sourceFormat;
    private int sourceGlType;
    private boolean freshSource;
    private boolean batchedUpload;

    @Setup(Level.Trial)
    public void prepare() {
        sourceFormat = switch (format) {
            case "direct" -> GL11.GL_RGBA;
            case "swap" -> GL12.GL_BGRA;
            default -> throw new IllegalArgumentException("Unknown upload format: " + format);
        };
        freshSource = switch (sourceLifetime) {
            case "reused" -> false;
            case "fresh" -> true;
            default -> throw new IllegalArgumentException("Unknown source lifetime: " + sourceLifetime);
        };
        batchedUpload = switch (uploadPath) {
            case "transfer" -> false;
            case "batched" -> true;
            default -> throw new IllegalArgumentException("Unknown upload path: " + uploadPath);
        };
        sourceGlType = switch (sourceType) {
            case "byte" -> GL11.GL_UNSIGNED_BYTE;
            case "packedRev" -> GL12.GL_UNSIGNED_INT_8_8_8_8_REV;
            default -> throw new IllegalArgumentException("Unknown source type: " + sourceType);
        };
        BackendOptions.latch(BackendOptions.Choice.SDL_GPU, "vulkan", null, 0, true, false);
        videoInitialized = SDL_InitSubSystem(SDL_INIT_VIDEO);
        if (!videoInitialized) throw failure("initialize SDL video");
        try {
            device = new Device();
            if (!device.createDevice()) throw failure("create Vulkan GPU device");
            if (!device.isVulkan()) throw new IllegalStateException("Pixel upload benchmark requires Vulkan, got " + device.getDriverName());
            frames = new FrameManager(device);
            resources = new ResourceManager(device, frames);
            fences = new FenceTracker(device, frames);
            workspace = new PixelUploadWorkspace();
            frames.setResourceManager(resources);
            frames.setBeforeEndCopyPassCallback(() -> resources.flushBatchedUploads(frames.getCopyPass()));
            for (int frame = 0; frame < textures.length; frame++) {
                int id = resources.genTexture();
                if (resources.createTextureWithSdlFormat(id, GL11.GL_TEXTURE_2D, SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM,
                    GL11.GL_RGBA8, width, height, 1, 1, SDL_GPU_TEXTUREUSAGE_SAMPLER) == 0L) {
                    throw failure("create upload texture");
                }
                textures[frame] = id;
            }
            source = MemoryUtilities.memAlloc(width * height * 4).order(ByteOrder.nativeOrder());
            sourceIntegers = source.asIntBuffer();
            int red = sourceFormat == GL12.GL_BGRA ? 2 : 0;
            int blue = 2 - red;
            for (int pixel = 0; pixel < width * height; pixel++) {
                int offset = pixel * 4;
                int r = (pixel * 37 + 11) & 255;
                int g = (pixel * 17 + 31) & 255;
                int b = (pixel * 13 + 71) & 255;
                if (sourceGlType == GL12.GL_UNSIGNED_INT_8_8_8_8_REV) {
                    sourceIntegers.put(pixel, sourceFormat == GL12.GL_BGRA
                        ? b | g << 8 | r << 16 | 0xFF000000 : r | g << 8 | b << 16 | 0xFF000000);
                } else {
                    source.put(offset + red, (byte) r);
                    source.put(offset + 1, (byte) g);
                    source.put(offset + blue, (byte) b);
                    source.put(offset + 3, (byte) 255);
                }
            }
            System.out.println("pixel-upload-benchmark driver=" + device.getDriverName()
                + " vector=" + NumericKernels.isVectorized() + " bits=" + NumericKernels.vectorBits()
                + " width=" + width + " height=" + height + " format=" + format
                + " sourceLifetime=" + sourceLifetime + " sourceType=" + sourceType
                + " uploadPath=" + uploadPath + " batchFrames=" + BATCH_FRAMES);
        } catch (RuntimeException | Error exception) {
            try {
                release();
            } catch (RuntimeException | Error cleanup) {
                exception.addSuppressed(cleanup);
            }
            throw exception;
        }
    }

    @Benchmark
    @OperationsPerInvocation(BATCH_FRAMES)
    public long convertUploadAndComplete() {
        for (int frame = 0; frame < BATCH_FRAMES; frame++) {
            frames.beginFrame();
            frames.frame().swapchainUnavailable = true;
            try {
                ByteBuffer input = freshSource
                    ? sourceGlType == GL12.GL_UNSIGNED_INT_8_8_8_8_REV ? MemoryUtilities.memByteBuffer(sourceIntegers) : source.duplicate()
                    : source;
                long copyPass = batchedUpload ? frames.ensureCopyPass() : 0L;
                if (batchedUpload && copyPass == 0L) throw failure("begin batched texture copy pass");
                ByteBuffer prepared = workspace.prepare(sourceFormat, sourceGlType,
                    SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM, input, width, height, null);
                try {
                    if (batchedUpload) {
                        resources.uploadToTexture(copyPass, prepared, resources.getTextureHandle(textures[frame]),
                            0, 0, width, height, 0);
                    } else {
                        TextureTransfers.upload(device, frames, resources, textures[frame], 0,
                            0, 0, 0, width, height, 1, prepared);
                    }
                } finally {
                    workspace.release(prepared, input);
                }
            } finally {
                syncs[frame] = fences.fenceSync();
                frames.endFrame();
                fences.resolvePendingFences();
            }
        }
        for (int frame = 0; frame < BATCH_FRAMES; frame++) {
            int status = fences.clientWaitSync(syncs[frame], 0, Long.MAX_VALUE);
            if (status != GL32.GL_ALREADY_SIGNALED && status != GL32.GL_CONDITION_SATISFIED) {
                throw new IllegalStateException("Pixel upload completion failed with sync status " + status);
            }
            fences.deleteSync(syncs[frame]);
            syncs[frame] = 0L;
        }
        device.fenceReleaser().drain();
        resources.flushDeferredReleases();
        resources.recycleGpuBufferPool(frames.getFrameNumber());
        return frames.getFrameNumber();
    }

    @TearDown(Level.Trial)
    public void release() {
        try {
            if (device != null) {
                try {
                    if (device.getDevice() != 0L) {
                        try {
                            if (frames != null && frames.isFrameActive()) frames.endFrame();
                            if (!SDL_WaitForGPUIdle(device.getDevice())) throw failure("wait for upload completion during teardown");
                        } finally {
                            if (fences != null) fences.dispose();
                            if (frames != null) frames.releaseAllRegisteredFrames();
                            if (resources != null) {
                                for (int id : textures) {
                                    if (id != 0) resources.deleteTexture(id);
                                }
                                resources.shutdown();
                            }
                        }
                    }
                } finally {
                    device.shutdown();
                    device = null;
                }
            }
        } finally {
            try {
                if (workspace != null) {
                    workspace.close();
                    workspace = null;
                }
            } finally {
                MemoryUtilities.memFree(source);
                source = null;
                sourceIntegers = null;
                if (videoInitialized) {
                    SDL_QuitSubSystem(SDL_INIT_VIDEO);
                    videoInitialized = false;
                }
            }
        }
    }

    private static IllegalStateException failure(String operation) {
        return new IllegalStateException("Failed to " + operation + ": " + SDLError.SDL_GetError());
    }
}

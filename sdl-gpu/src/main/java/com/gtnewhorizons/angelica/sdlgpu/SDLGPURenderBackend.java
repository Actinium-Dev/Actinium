package com.gtnewhorizons.angelica.sdlgpu;

import com.gtnewhorizons.angelica.glsm.texture.TextureTargets;
import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizon.gtnhlib.util.FastutilIterators;
import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.backend.BackendOptions;
import com.gtnewhorizons.angelica.glsm.backend.DebugMessageHandler;
import com.gtnewhorizons.angelica.glsm.backend.GLDebugMessageListener;
import com.gtnewhorizons.angelica.glsm.backend.MainThreadPump;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import com.gtnewhorizons.angelica.glsm.backend.SdlFileDropWatcher;
import com.gtnewhorizons.angelica.glsm.backend.VSyncMode;
import com.gtnewhorizons.angelica.glsm.backend.VertexWriteReplaySetup;
import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebug.FenceSource;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMConfig;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.hooks.ShaderTransformPostProcessor;
import com.gtnewhorizons.angelica.glsm.profiling.RenderProfiling;
import com.gtnewhorizons.angelica.glsm.profiling.ProfilePoint;
import com.gtnewhorizons.angelica.glsm.shader.ConstantInts;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess;
import com.gtnewhorizons.angelica.glsm.shader.OpaqueUniformTypes;
import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.glsm.texture.ProxyTexture;
import com.gtnewhorizons.angelica.glsm.texture.TextureInfoCache;
import com.gtnewhorizons.angelica.glsm.texture.TextureStaging;
import com.gtnewhorizons.angelica.sdlgpu.compute.ComputeBinder;
import com.gtnewhorizons.angelica.sdlgpu.compute.GeometryDispatcher;
import com.gtnewhorizons.angelica.sdlgpu.shader.geometry.GeometryPrimitives;
import com.gtnewhorizons.angelica.glsm.backend.convert.PrimitiveSupport;
import com.gtnewhorizons.angelica.sdlgpu.shader.geometry.GeometryProgram;
import com.gtnewhorizons.angelica.sdlgpu.compute.VertexWriteReplayer;
import com.gtnewhorizons.angelica.sdlgpu.compute.VoxelizationDispatcher;
import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.sdlgpu.device.SDLDrawable;
import com.gtnewhorizons.angelica.sdlgpu.device.Submits;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.frame.FenceTracker;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager.FrameState;
import com.gtnewhorizons.angelica.sdlgpu.frame.OffscreenTarget;
import com.gtnewhorizons.angelica.sdlgpu.frame.Presenter;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.AttachmentClear;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.DepthMipmapPass;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.DepthStencilReadback;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.DrawDispatch;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.SdlDrawCapture;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.FullscreenPass;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.MovedSamplerConversion;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.PackedIntegerCopy;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.PipelineApplier;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.PipelineCache;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.PipelineStore;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.TextureSampleReadback;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.VertexAttribs;
import com.gtnewhorizons.angelica.sdlgpu.resource.BufferParams;
import com.gtnewhorizons.angelica.sdlgpu.resource.ByteRegionCopy;
import com.gtnewhorizons.angelica.sdlgpu.resource.CompressedTextureFormats;
import com.gtnewhorizons.angelica.sdlgpu.resource.CopyRectClip;
import com.gtnewhorizons.angelica.sdlgpu.resource.FBOClearTracker;
import com.gtnewhorizons.angelica.sdlgpu.resource.FboState;
import com.gtnewhorizons.angelica.sdlgpu.resource.FormatMap;
import com.gtnewhorizons.angelica.sdlgpu.resource.TextureBuffer;
import com.gtnewhorizons.angelica.sdlgpu.resource.Image3DClear;
import com.gtnewhorizons.angelica.sdlgpu.resource.MappedRange;
import com.gtnewhorizons.angelica.sdlgpu.resource.PackState;
import com.gtnewhorizons.angelica.sdlgpu.resource.PersistentBufferSync;
import com.gtnewhorizons.angelica.sdlgpu.resource.PersistentMapping;
import com.gtnewhorizons.angelica.sdlgpu.resource.PixelOps;
import com.gtnewhorizons.angelica.sdlgpu.resource.PixelPack;
import com.gtnewhorizons.angelica.sdlgpu.resource.ReadbackShadows;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager;
import com.gtnewhorizons.angelica.sdlgpu.resource.SdlInstanceUploadBufferImpl;
import com.gtnewhorizons.angelica.sdlgpu.resource.SdlGpuCubeInstancesImpl;
import com.gtnewhorizons.angelica.glsm.streaming.SoftwareVertexTransforms;
import com.gtnewhorizons.angelica.sdlgpu.resource.SdlSoftwareVertexTransformsImpl;
import com.gtnewhorizons.angelica.glsm.streaming.GpuCubeInstances;
import com.gtnewhorizons.angelica.glsm.streaming.InstanceUploadBuffer;
import com.gtnewhorizons.angelica.config.SystemProperties;
import com.gtnewhorizons.angelica.sdlgpu.resource.TextureOps;
import com.gtnewhorizons.angelica.sdlgpu.resource.TextureSamplerState;
import com.gtnewhorizons.angelica.sdlgpu.resource.TextureTransfers;
import com.gtnewhorizons.angelica.sdlgpu.resource.TransferThread;
import com.gtnewhorizons.angelica.sdlgpu.sampler.MovedSamplerCopies;
import com.gtnewhorizons.angelica.sdlgpu.sampler.SamplerBinder;
import com.gtnewhorizons.angelica.sdlgpu.sampler.SampledTextureViews;
import com.gtnewhorizons.angelica.sdlgpu.sampler.StorageBufferBinder;
import com.gtnewhorizons.angelica.sdlgpu.sampler.StorageTextureBinder;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager.UniformEntry;
import com.gtnewhorizons.angelica.sdlgpu.shader.UniformBlockBindings;
import com.gtnewhorizons.angelica.sdlgpu.splash.SplashDispatcher;
import com.gtnewhorizons.angelica.sdlgpu.util.DebugLabels;
import com.gtnewhorizons.angelica.sdlgpu.util.DebugMessageRelay;
import com.gtnewhorizons.angelica.glsm.threading.ThreadRegistry;
import com.gtnewhorizons.angelica.spirv.link.UniformMemberInfo;
import com.gtnewhorizons.angelica.spirv.patch.SpirvPatcher;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.ARBGeometryShader4;
import org.lwjgl.opengl.DrawableGL;
import org.lwjgl.opengl.EXTTextureFilterAnisotropic;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL41;
import org.lwjgl.opengl.GL45;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDLGPU;
import org.lwjgl.sdl.SDLTimer;
import org.lwjgl.sdl.SDL_GPUBufferLocation;
import org.lwjgl.sdl.SDL_GPUTextureLocation;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.Pointer;
import org.lwjgl.util.spvc.Spvc;

import java.io.DataInputStream;
import java.io.IOException;
import java.nio.Buffer;
import java.nio.ByteBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.lwjgl.sdl.SDLGPU.SDL_GPU_BUFFERUSAGE_GRAPHICS_STORAGE_READ;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_WRITE;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_BUFFERUSAGE_INDIRECT;
import static org.lwjgl.sdl.SDLGPU.SDL_AcquireGPUCommandBuffer;
import static org.lwjgl.sdl.SDLGPU.SDL_BeginGPUCopyPass;
import static org.lwjgl.sdl.SDLGPU.SDL_CancelGPUCommandBuffer;
import static org.lwjgl.sdl.SDLGPU.SDL_EndGPUCopyPass;
import static org.lwjgl.sdl.SDLGPU.SDL_CopyGPUBufferToBuffer;
import static org.lwjgl.sdl.SDLGPU.SDL_CopyGPUTextureToTexture;
import static org.lwjgl.sdl.SDLGPU.SDL_DrawGPUIndexedPrimitives;
import static org.lwjgl.sdl.SDLGPU.SDL_DrawGPUIndexedPrimitivesIndirect;
import static org.lwjgl.sdl.SDLGPU.SDL_DrawGPUPrimitives;
import static org.lwjgl.sdl.SDLGPU.SDL_DrawGPUPrimitivesIndirect;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_COLORCOMPONENT_A;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_COLORCOMPONENT_B;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_COLORCOMPONENT_G;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_COLORCOMPONENT_R;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_CULLMODE_BACK;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_CULLMODE_FRONT;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_FILLMODE_FILL;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_FILLMODE_LINE;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_FRONTFACE_CLOCKWISE;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_FRONTFACE_COUNTER_CLOCKWISE;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_INDEXELEMENTSIZE_32BIT;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_SHADERSTAGE_FRAGMENT;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_SHADERSTAGE_VERTEX;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_TEXTUREFORMAT_INVALID;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_TEXTUREFORMAT_R32G32B32A32_FLOAT;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_TEXTUREUSAGE_COLOR_TARGET;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_TEXTUREUSAGE_COMPUTE_STORAGE_READ;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_TEXTUREUSAGE_COMPUTE_STORAGE_WRITE;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_TEXTUREUSAGE_DEPTH_STENCIL_TARGET;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_TEXTUREUSAGE_SAMPLER;
import static org.lwjgl.sdl.SDLGPU.SDL_MapGPUTransferBuffer;
import static org.lwjgl.sdl.SDLGPU.SDL_UnmapGPUTransferBuffer;
import static org.lwjgl.sdl.SDLSurface.SDL_FLIP_HORIZONTAL;
import static org.lwjgl.sdl.SDLSurface.SDL_FLIP_HORIZONTAL_AND_VERTICAL;
import static org.lwjgl.sdl.SDLSurface.SDL_FLIP_NONE;
import static org.lwjgl.sdl.SDLSurface.SDL_FLIP_VERTICAL;

/** SDL GPU implementation of {@link RenderBackend}. */
public class SDLGPURenderBackend extends RenderBackend {
    private static final Logger LOG = LogManager.getLogger("Actinium-SDLGPU");

    private static final ProfilePoint Z_SDL_INDIRECT_DRAW = new ProfilePoint("sdlIndirectDraw", 256);
    private static final ProfilePoint Z_SDL_REPLAY_COMMANDS = new ProfilePoint("sdlReplayCommandRead", 256);

    private final Device device = SDLGPUGate.device();
    private final FrameManager frameManager = new FrameManager(device);


    public static Set<String> advertisedCapabilities() {
        final Set<String> caps = new ObjectOpenHashSet<>(ADVERTISED_VERSIONS.length + ADVERTISED_EXTENSIONS.length);
        Collections.addAll(caps, ADVERTISED_VERSIONS);
        Collections.addAll(caps, ADVERTISED_EXTENSIONS);
        return caps;
    }

    private volatile Presenter presenter;
    private final ResourceManager resourceManager = new ResourceManager(device, frameManager);
    private final Image3DClear image3DClear = new Image3DClear();
    private final ShaderManager shaderManager = new ShaderManager(device);
    private final PipelineStore pipelineStore = new PipelineStore(device);
    private final FullscreenPass fullscreenPass = new FullscreenPass(shaderManager, device);
    private final TextureSampleReadback textureSampleReadback = new TextureSampleReadback(device, frameManager, resourceManager, pipelineStore, fullscreenPass);

    private String cachedRenderer;
    private String cachedVendor;
    private String cachedVersion;
    private String cachedExtensions = "";
    private int[] cachedSwapchainFormatArray;

    private DebugLabels debugLabels;


    private final FenceTracker fenceTracker = new FenceTracker(device, frameManager);
    private final LongArrayFIFOQueue frameSyncs = new LongArrayFIFOQueue();
    private final FBOClearTracker fboClearTracker = new FBOClearTracker(frameManager, resourceManager);
    private final DepthStencilReadback depthStencilReadback = new DepthStencilReadback(frameManager, resourceManager, pipelineStore, fullscreenPass, fboClearTracker);
    private final SampledTextureViews sampledViews = new SampledTextureViews(resourceManager, frameManager, fboClearTracker, depthStencilReadback);
    private final SamplerBinder samplerBinder = new SamplerBinder(device, resourceManager);
    private final MovedSamplerConversion movedSamplerConversion = new MovedSamplerConversion(frameManager, pipelineStore, fullscreenPass);
    private final MovedSamplerCopies movedSamplerCopies = new MovedSamplerCopies(device, frameManager, resourceManager, movedSamplerConversion, sampledViews);
    private final StorageTextureBinder storageTextureBinder = new StorageTextureBinder(resourceManager, movedSamplerCopies);
    private final StorageBufferBinder storageBufferBinder = new StorageBufferBinder(resourceManager);
    private final ComputeBinder computeBinder = new ComputeBinder(frameManager, resourceManager, shaderManager, samplerBinder, movedSamplerCopies);
    private final VoxelizationDispatcher voxelizationDispatcher =
        new VoxelizationDispatcher(computeBinder);
    private final VertexAttribs vertexAttribs = new VertexAttribs();
    private final TextureOps textureOps = new TextureOps(device, frameManager, resourceManager, fboClearTracker);
    private final PackedIntegerCopy packedCopy = new PackedIntegerCopy(frameManager, resourceManager, fboClearTracker, pipelineStore, fullscreenPass);
    private final ReadbackShadows readbackShadows = new ReadbackShadows(device, resourceManager, fenceTracker);
    private final PersistentBufferSync persistentSync = new PersistentBufferSync(frameManager, resourceManager, this::writeMappedSnapshot);
    private final PipelineApplier pipelineApplier = new PipelineApplier(frameManager, resourceManager, shaderManager, pipelineStore, fboClearTracker, persistentSync, samplerBinder, storageTextureBinder, storageBufferBinder, movedSamplerCopies);
    private final VertexWriteReplayer vertexWriteReplayer = new VertexWriteReplayer(shaderManager, resourceManager,
        pipelineApplier, computeBinder, SDLGPURenderBackend::s, this::onBufferContentsWritten);
    private final AttachmentClear attachmentClear = new AttachmentClear(frameManager, pipelineStore, fullscreenPass);
    private final DepthMipmapPass depthMipmaps = new DepthMipmapPass(resourceManager, pipelineStore, fullscreenPass, depthStencilReadback);
    private final DrawDispatch drawDispatch = new DrawDispatch(device, frameManager, resourceManager, pipelineApplier, this::enqueuePreCopied);
    private final GeometryDispatcher geometryDispatcher = new GeometryDispatcher(frameManager, resourceManager, shaderManager, pipelineApplier, computeBinder);
    private final SdlDrawCapture drawCapture = new SdlDrawCapture(resourceManager);

    private TransferThread transferThread;

    private volatile boolean shutdown;

    private final ShaderTransformPostProcessor shaderPrewarmer = new ShaderTransformPostProcessor() {
        @Override
        public void onTransformed(String source, ShaderType stage) {
            if (!shutdown) ShaderManager.prewarmSpirv(source, stage.id);
        }

        @Override
        public void clearCache() {
            ShaderManager.clearPrewarmCache();
        }
    };

    private volatile OffscreenTarget splashTarget;
    private volatile boolean splashTeardownPending;

    private static final ThreadRegistry<ContextState> registeredStates = new ThreadRegistry<>(new ContextState[0]);

    private static ContextState s() {
        final ContextState st = registeredStates.current();
        return st != null ? st : registerState();
    }

    private static ContextState registerState() {
        final ContextState st = new ContextState();
        return registeredStates.register(st);
    }

    private void markAllPipelineInputDirty() {
        pipelineStore.bumpLivenessGen();
        for (ContextState st : registeredStates.snapshot()) st.pipeline.markInputDirty();
    }

    @Override
    public void invalidateStateMirror() {
        s().invalidateMirror();
    }

    public static final int CTR_SLOT_WRITES = 0;
    public static final int CTR_SLOT_WRITES_ELIDED = 1;
    public static final int CTR_SSBO_BINDS = 2;
    public static final int CTR_KEY_RECOMPUTES = 3;
    public static final int CTR_FAST_PATH_HITS = 4;
    public static final int CTR_INPUT_HASH_LOOPS = 5;
    public static final int CTR_INPUT_HASH_HITS = 6;
    public static final int CTR_COUNT = 7;

    public static void takeContextCounters(int[] out) {
        Arrays.fill(out, 0);
        for (ContextState st : registeredStates.snapshot()) {
            out[CTR_SLOT_WRITES] += st.slotWrites;
            out[CTR_SLOT_WRITES_ELIDED] += st.slotWritesElided;
            out[CTR_SSBO_BINDS] += st.ssboBinds;
            out[CTR_KEY_RECOMPUTES] += st.pipeline.keyRecomputes;
            out[CTR_FAST_PATH_HITS] += st.pipeline.fastPathHits;
            out[CTR_INPUT_HASH_LOOPS] += st.pipeline.inputHashLoopRuns;
            out[CTR_INPUT_HASH_HITS] += st.pipeline.inputHashHits;
            st.slotWrites = 0;
            st.slotWritesElided = 0;
            st.ssboBinds = 0;
            st.pipeline.keyRecomputes = 0;
            st.pipeline.fastPathHits = 0;
            st.pipeline.inputHashLoopRuns = 0;
            st.pipeline.inputHashHits = 0;
        }
    }

    private void releaseUniformStagingAllThreads(ShaderManager.ProgramObject prog) {
        for (ContextState st : registeredStates.snapshot()) {
            st.releaseUniformStaging(prog);
        }
    }


    @Override
    public void onPersistentBufferWrite(int glId, long offset, long size) {
        if (!persistentSync.onPersistentBufferWrite(glId, offset, size)) {
            warnInvalidBufferOp("persistent write out of range", glId);
        }
    }

    @Override
    public Object contextIdentity(Object token) {
        return token instanceof DrawableGL drawable ? drawable.getContext() : token;
    }

    @Override
    public long getContextHandle() {
        return 0L;
    }

    @Override
    public void onPostWindowCreate(long window) {
        buildCachedStrings();
        if (window != 0L) populateGLCapabilities();
    }

    private boolean hasWindow() {
        return device.getClaimedWindow() != 0L;
    }

    @Override
    public void init() {
        final boolean lwjglDebugFlag = GLStateManager.getInitConfig() != null && GLStateManager.getInitConfig().isLwjglDebug();
        final boolean enableMarkers = lwjglDebugFlag;
        debugLabels = new DebugLabels(frameManager, enableMarkers);
        if (enableMarkers) {
            LOG.info("SDL-GPU debug markers enabled");
        }
        frameManager.setResourceManager(resourceManager);
        samplerBinder.setSampledViews(sampledViews);
        textureOps.setSampledRangeChanged(sampledViews::parametersChanged);
        geometryDispatcher.setBufferWrittenListener(this::onBufferContentsWritten);
        frameManager.setBufferReadback(this::downloadBufferBlocking);
        textureOps.setMipmapGenerator(this::generateTextureMipmap);
        device.setLossDiagnostics(resourceManager::describeGpuState);
        frameManager.setBeforeEndCopyPassCallback(() -> resourceManager.flushBatchedUploads(frameManager.getCopyPass()));
        frameManager.setAutoSubmitCallback(this::flushAndSubmitMidFrame);
        frameManager.setBeforeSubmitCallback(() -> {
            endComputeDispatchBatch();
            textureOps.drainPendingMipGen();
            drainDeferredPersistentRegions(s());
            debugLabels.popAutoDebugGroup(s());
        });
        frameManager.setAfterPresentCallback(() -> {
            frameManager.requestFlushOnAllRegisteredFrames();
            resourceManager.drainPendingFreeShadows();
        });
        GLSMHooks.LOADING_CHECKPOINT
            .addListener(event -> {
                if (!GLStateManager.isSplashComplete()) {
                    if (Thread.currentThread() == GLStateManager.getMainThread()) {
                        SplashDispatcher.tryDispatch(this, splashTarget, false);
                    }
                } else if (splashTarget != null) {
                    splashTeardownPending = true;
                }
                if (event.requiresSync) {
                    frameManager.requestSyncFlushOnAllRegisteredFrames();
                } else {
                    frameManager.requestFlushOnAllRegisteredFrames();
                }
            });
        pipelineApplier.setDeferredUploadSink(this::enqueuePreCopied);
        frameManager.setRenderPassEndHook(vertexWriteReplayer::flush);
        resourceManager.setTextureReplaceHook(this::flushVertexWritesBeforeTextureChange);
        resourceManager.setPendingTextureUses(vertexWriteReplayer::pendingCapturesUse);
        resourceManager.setTextureHandleMovedListener((oldHandle, newHandle) -> FBOClearTracker.movePendingClears(s(), oldHandle, newHandle));
        resourceManager.setTextureReleaseListener(source -> {
            sampledViews.release(source);
            movedSamplerCopies.releaseCopyOf(source);
        });
        frameManager.setPreRenderPassHook(() -> {
            final ContextState st = s();
            pipelineApplier.flushUniformBlocks(st);
            if (st.deferUploads) {
                drainDeferredPersistentRegions(st);
                return;
            }
            int mask = st.attribDefaultsDirtyMask;
            if (st.attribDefaultsRingBase != 0) mask = (1 << ContextState.MAX_VERTEX_ATTRIBS) - 1;
            if (mask == 0) return;
            final long dummyVBO = resourceManager.getOrCreateDummyVertexBuffer();
            if (dummyVBO == 0) return;
            st.attribDefaultsDirtyMask = 0;
            final long copyPass = frameManager.ensureCopyPass();
            resourceManager.uploadAttribDefaults(copyPass, st.attribDefaults, mask);
            frameManager.endCopyPassIfActive();
            if (st.attribDefaultsRingBase != 0) {
                st.attribDefaultsRingBase = 0;
                st.bumpAttribStateGen();
            }
        });
        if (hasWindow()) SDLHostHooks.beforeSwapchainChange(() -> onPreSwapchainInvalidatingChange(null));
        resourceManager.cachePreferredDepthFormats();
        cachedSwapchainFormatArray = new int[]{
            hasWindow() ? device.getSwapchainTextureFormat() : resourceManager.mapTextureFormat(GL11.GL_RGBA8)
        };
        PipelineCache.setSwapchainFormats(cachedSwapchainFormatArray);
        if (hasWindow()) {
            LOG.warn("Swapchain texture format: 0x{} (12=B8G8R8A8_UNORM, 53=B8G8R8A8_SRGB, 4=R8G8B8A8_UNORM)", Integer.toHexString(cachedSwapchainFormatArray[0]));
        }
        pipelineStore.setBufferHandleResolver(resourceManager::getBufferHandle);
        pipelineStore.setVertexVariantResolver(shaderManager::getOrBuildVertexVariant);
        pipelineStore.setPackedOutputResolver(shaderManager::packedOutputShader);
        pipelineStore.setStorageLengthResolver(shaderManager::storageLengthShader);
        resourceManager.setBufferLivenessListener(this::markAllPipelineInputDirty);
        shaderManager.setUniformReleaseListener(this::releaseUniformStagingAllThreads);
        fenceTracker.setUnresolvedFenceFlush(this::midFrameFenceFlush);
        frameManager.setMainThread(GLStateManager.getMainThread());
        if (device.isVulkan() && !hasWindow()) {
            // Without a swapchain, SDL may defragment on any submit. Seeding a binding during
            // a draw can move an attachment referenced by the still-recording render pass.
            resourceManager.getOrCreateDummyVertexBuffer();
            resourceManager.getOrCreateFallbackTexture();
            resourceManager.getOrCreateFallbackStorageBuffer();
            resourceManager.getOrCreateFallbackStorageTexture2D();
            resourceManager.getOrCreateFallbackStorageTexture3D();
        }
        if (GLSMConfig.sdlGpuPresenterThread) {
            presenter = new Presenter(frameManager, SDLHostHooks.windowExecutor(), Pump.INSTANCE, SDLHostHooks::isWindowThread);
            frameManager.setPresenter(presenter);
            LOG.info("SDL presenter thread enabled: presents run on '{}'", device.getWindowThread() != null ? device.getWindowThread().getName() : "window thread");
        }

        if (hasWindow()) {
            final int splashW = Math.max(1, SDLHostHooks.width());
            final int splashH = Math.max(1, SDLHostHooks.height());
            final int[] maxDesktop = device.getMaxDesktopSizePixels();
            final int splashTexW = Math.max(splashW, maxDesktop[0]);
            final int splashTexH = Math.max(splashH, maxDesktop[1]);
            splashTarget = new OffscreenTarget();
            splashTarget.create(device, resourceManager, splashTexW, splashTexH, device.getSwapchainTextureFormat());
            SplashDispatcher.seedDrawnSize(splashW, splashH);
            LOG.info("Splash offscreen target {}x{} (window {}x{}, max desktop {}x{})", splashTexW, splashTexH, splashW, splashH, maxDesktop[0], maxDesktop[1]);
        }

        SDLHostHooks.installCapabilities(advertisedCapabilities());
        if (GLSMHooks.postTransformProcessor == null) GLSMHooks.postTransformProcessor = shaderPrewarmer;

        LOG.info("SDLGPURenderBackend initialized: renderer={}, version={}", cachedRenderer, cachedVersion);
    }

    private void buildCachedStrings() {
        String gpuName = device.getDeviceName();
        String driver = device.getDriverName();
        String version = device.getDriverVersion();

        StringBuilder renderer = new StringBuilder(gpuName);
        renderer.append(" (SDL GPU/").append(driver);
        if (!version.isEmpty()) {
            renderer.append(", ").append(version);
        }
        renderer.append(')');
        cachedRenderer = renderer.toString();

        cachedVersion = "4.6 (Core Profile Equivalent) [SDL GPU/" + driver + "]";

        String nameLower = gpuName.toLowerCase(Locale.ROOT);
        if (nameLower.startsWith("amd") || nameLower.contains("radeon")) {
            cachedVendor = "AMD";
        } else if (nameLower.startsWith("nvidia") || nameLower.contains("geforce") || nameLower.contains("quadro")) {
            cachedVendor = "NVIDIA Corporation";
        } else if (nameLower.startsWith("intel") || nameLower.contains("intel")) {
            cachedVendor = "Intel";
        } else if (nameLower.contains("mesa") || nameLower.contains("llvmpipe")) {
            cachedVendor = "Mesa";
        } else {
            cachedVendor = "SDL GPU";
        }
    }

    private static final String[] ADVERTISED_EXTENSIONS = {
        "GL_ARB_framebuffer_object", "GL_ARB_vertex_array_object", "GL_ARB_vertex_buffer_object",
        "GL_ARB_vertex_shader", "GL_ARB_fragment_shader", "GL_ARB_shader_objects",
        "GL_ARB_shading_language_100", "GL_ARB_texture_non_power_of_two", "GL_ARB_multitexture",
        "GL_ARB_sampler_objects", "GL_ARB_uniform_buffer_object", "GL_ARB_map_buffer_range",
        "GL_ARB_copy_buffer", "GL_ARB_copy_image", "GL_ARB_blend_func_extended", "GL_ARB_explicit_attrib_location",
        "GL_ARB_texture_storage", "GL_ARB_texture_swizzle", "GL_ARB_depth_clamp",
        "GL_ARB_seamless_cube_map", "GL_ARB_sync",
        "GL_ARB_draw_elements_base_vertex", "GL_ARB_instanced_arrays", "GL_ARB_draw_instanced",
        "GL_ARB_provoking_vertex", "GL_ARB_compute_shader", "GL_ARB_shader_storage_buffer_object",
        "GL_ARB_shader_image_load_store", "GL_ARB_buffer_storage", "GL_ARB_clear_texture",
        "GL_ARB_clear_buffer_object",
        "GL_EXT_framebuffer_object", "GL_EXT_framebuffer_blit", "GL_EXT_framebuffer_multisample",
        "GL_EXT_framebuffer_sRGB", "GL_EXT_texture_filter_anisotropic",
        "GL_EXT_texture_compression_s3tc", "GL_EXT_blend_func_separate",
        "GL_EXT_blend_equation_separate", "GL_EXT_texture_sRGB", "GL_EXT_shader_image_load_store",
        "GL_EXT_gpu_shader4", "GL_KHR_debug",
    };

    private static final String[] ADVERTISED_VERSIONS = {
        "OpenGL11", "OpenGL12", "OpenGL13", "OpenGL14", "OpenGL15",
        "OpenGL20", "OpenGL21",
        "OpenGL30", "OpenGL31", "OpenGL32", "OpenGL33",
        "OpenGL40", "OpenGL41", "OpenGL42", "OpenGL43", "OpenGL44", "OpenGL45", "OpenGL46",
    };


    private void populateGLCapabilities() {
        final Set<String> caps = advertisedCapabilities();
        SDLHostHooks.installCapabilities(caps);
        cachedExtensions = String.join(" ", ADVERTISED_EXTENSIONS);

        LOG.info("Populated GL capabilities for SDL GPU backend");
    }

    private final AtomicReference<VSyncMode> pendingVSync = new AtomicReference<>();

    @Override
    protected VSyncMode applyVSyncMode(VSyncMode preferred) {
        pendingVSync.set(preferred);
        return device.chooseVSyncMode(preferred);
    }

    @Override
    public boolean supportsVSyncMode(VSyncMode mode) {
        return device.supportsVSyncMode(mode);
    }

    private void applyPendingVSync() {
        final VSyncMode preferred = pendingVSync.getAndSet(null);
        if (preferred != null) {
            if (presenter != null) presenter.drain();
            publishVSyncMode(device.applyVSync(preferred));
        }
    }

    @Override
    protected long queryRefreshPeriodNanos() {
        return device.getDisplayRefreshPeriodNanos();
    }

    @Override
    public boolean wantsDisplayUpdateGateTiming() {
        return false;
    }

    @Override
    public boolean hasSwapchainBackpressure() {
        return true;
    }

    @Override
    public void awaitPresent() {
        if (presenter != null) presenter.drain();
    }

    @Override
    public void parkNanos(long nanos) {
        SDLTimer.SDL_DelayNS(nanos);
    }

    private static final class Pump {
        static final MainThreadPump INSTANCE = new MainThreadPump(SDLHostHooks.windowExecutor(), SDLHostHooks::isWindowThread, SDLHostHooks::pumpEvents, SDLHostHooks::pollInput);
    }

    @Override
    public void pumpDisplayMessages() {
        Pump.INSTANCE.pumpMessages();
    }

    @Override
    public boolean supportsFileDrop() {
        return true;
    }

    @Override
    public void startFileDrop() {
        SdlFileDropWatcher.start(device.getClaimedWindow());
    }

    @Override
    public void stopFileDrop() {
        SdlFileDropWatcher.stop();
    }

    @Override
    public List<String> pollDroppedFiles() {
        return SdlFileDropWatcher.pollDroppedFiles();
    }

    private void releaseContextStaging(ContextState st) {
        shaderManager.changeCurrentProgram(st, 0);
        st.releaseAllUniformStaging();
        if (st.ringChunkStaging != null) {
            MemoryUtilities.memFree(st.ringChunkStaging);
            st.ringChunkStaging = null;
            st.ringChunkWords = null;
        }
        st.pixelUploads.close();
    }

    @Override
    public void shutdown() {
        if (shutdown) return;
        shutdown = true;
        if (GLSMHooks.postTransformProcessor == shaderPrewarmer) GLSMHooks.postTransformProcessor = null;
        shaderPrewarmer.clearCache();
        stopFileDrop();
        if (presenter != null) presenter.drain();
        frameManager.destroyFinalTarget();
        if (splashTarget != null) {
            splashTarget.destroy(resourceManager);
            splashTarget = null;
        }
        SplashDispatcher.reset();
        final long dev = device.getDevice();
        if (transferThread != null) {
            transferThread.shutdown();
            boolean interrupted = false;
            while (transferThread.getThread().isAlive()) {
                try {
                    transferThread.getThread().join();
                } catch (InterruptedException e) {
                    interrupted = true;
                    LOG.warn("Interrupted while waiting for the SDL GPU transfer thread to stop", e);
                }
            }
            if (interrupted) Thread.currentThread().interrupt();
            transferThread = null;
            resourceManager.setTransferThread(null);
        }
        if (device.waitIdle()) frameManager.releasePresentFences();
        else device.reportGpuFailure("wait for GPU idle during shutdown");
        frameManager.endFrame();
        geometryDispatcher.close();
        readbackShadows.dispose();
        frameSyncs.clear();
        fenceTracker.dispose();
        frameManager.releaseAllRegisteredFrames();
        resourceManager.shutdownTexSamplerStates();
        for (ContextState st : registeredStates.snapshot()) {
            releaseContextStaging(st);
            if (st.fanIndexBuffer != 0) {
                resourceManager.releaseBufferHandle(st.fanIndexBuffer);
                st.fanIndexBuffer = 0;
            }
            if (st.vboBindingsAddr != 0) {
                MemoryUtilities.nmemFree(st.vboBindingsAddr);
                st.vboBindingsAddr = 0;
            }
            if (st.eboBinding != null) {
                st.eboBinding.free();
                st.eboBinding = null;
            }
            if (st.cachedViewport != null) {
                st.cachedViewport.free();
                st.cachedViewport = null;
            }
            if (st.cachedScissor != null) {
                st.cachedScissor.free();
                st.cachedScissor = null;
            }
            if (st.cachedBlendColor != null) {
                st.cachedBlendColor.free();
                st.cachedBlendColor = null;
            }
            for (int i = 0; i < st.logicOpScratch.length; i++) {
                if (st.logicOpScratch[i] != 0L) resourceManager.releaseTextureHandle(st.logicOpScratch[i]);
                st.logicOpScratch[i] = 0L;
            }
            depthStencilReadback.release(st);
            st.activeLogicOpVariant = null;
            st.lastFragSamplerVariant = null;
            st.appliedLogicOpKey = 0;
            st.fragSamplerBindings.free();
            st.vertSamplerBindings.free();
        }
        registeredStates.clear();

        attachmentClear.shutdown();
        depthStencilReadback.shutdown();
        depthMipmaps.shutdown();
        fullscreenPass.shutdown();
        textureOps.shutdown();
        pipelineStore.shutdown();
        sampledViews.shutdown();
        movedSamplerCopies.releaseAll();
        shaderManager.shutdown();
        resourceManager.shutdown();
        device.shutdown();
    }

    @Override
    public boolean isAvailable() {
        return BackendOptions.sdlGpuRequested() && SDLGPUGate.isSDLGPUAvailable() && SDLGPUGate.isEngaged();
    }

    @Override
    public String getName() {
        return "SDL GPU (" + (device.getDriverName() != null ? device.getDriverName() : "not initialized") + ")";
    }

    @Override
    public boolean hasContext() {
        return device.getDevice() != 0;
    }

    @Override
    public boolean hasContextOnThread() {
        return hasContext() && (Thread.currentThread() == GLStateManager.getMainThread() || registeredStates.current() != null);
    }

    @Override
    public boolean isCurrent() {
        return Thread.currentThread() == GLStateManager.getMainThread();
    }

    @Override
    public int getPriority() {
        return 150;
    }

    @Override
    public boolean isIndirectRequired() {
        return true;
    }

    @Override
    public boolean supportsGeometryShaders() {
        return false;
    }

    @Override
    public boolean framebufferCompletenessIsMeaningful() {
        return false;
    }

    @Override
    public boolean isSDLGPU() {
        return true;
    }

    @Override public boolean isOpenGL() { return false; }
    @Override public boolean requiresSpirvShaders() { return true; }
    @Override public boolean requiresSamplerAliasDedup() { return true; }
    @Override public boolean requiresLocalZeroInit() { return true; }
    @Override public boolean requiresClipDistanceMask() { return true; }
    @Override public boolean supportsGraphicsStageStorageWrites() { return false; }
    @Override public boolean supportsSeparateVertexFormat() { return true; }
    @Override public boolean supportsIntegerTextureSampling() { return false; }
    @Override public boolean bufferTexturesAreStorageBuffers() { return true; }
    @Override public boolean supportsTessellationShaders() {
        return device.supportsSpirv() || device.supportsDxil() || device.supportsDxbc();
    }

    // A glslang extension is usable only when SDL can also execute the resulting SPIR-V.
    private static final List<String> VULKAN_PACK_MACROS = List.of(
        "IS_ANGELICA_SDLGPU", "IRIS_VULKAN", "MC_GL_ARB_compute_shader", "MC_GL_ARB_draw_instanced",
        "MC_GL_ARB_explicit_attrib_location", "MC_GL_ARB_shader_image_load_store", "MC_GL_ARB_shader_storage_buffer_object",
        "MC_GL_ARB_uniform_buffer_object", "MC_GL_ARB_shader_bit_encoding", "MC_GL_ARB_shader_texture_lod",
        "MC_GL_ARB_shading_language_420pack", "MC_GL_ARB_shading_language_packing", "MC_GL_ARB_derivative_control",
        "MC_GL_ARB_texture_gather", "MC_GL_ARB_texture_query_lod", "MC_GL_ARB_shader_image_size",
        "MC_GL_ARB_conservative_depth", "MC_GL_ARB_tessellation_shader", "MC_GL_EXT_shader_integer_mix",
        "MC_GL_EXT_shader_explicit_arithmetic_types_int32", "MC_GL_EXT_shader_explicit_arithmetic_types_float32");

    @Override
    public List<String> shaderPackMacros() {
        // SDL may have selected a different driver after the requested one failed.
        if (device.getDevice() == 0 || !device.isVulkan() || !device.supportsSpirv()) return List.of("IS_ANGELICA_SDLGPU");
        if (!device.hasShaderDrawParameters()) return VULKAN_PACK_MACROS;
        var macros = new ObjectArrayList<>(VULKAN_PACK_MACROS);
        macros.add("MC_GL_ARB_shader_draw_parameters");
        if (device.hasZeroInitializeWorkgroupMemory()) macros.add("MC_GL_EXT_null_initializer");
        return macros;
    }

    @Override public boolean hidesMacOsFromShaderPacks() { return true; }
    @Override public boolean prefersUnorderedBufferWrites() { return true; }

    @Override
    public InstanceUploadBuffer createVertexUploadBuffer(int capacity, FenceSource source) {
        if (SystemProperties.FORCE_ORPHAN_STREAMING) return null;
        return new SdlInstanceUploadBufferImpl(resourceManager, frameManager, capacity, (buffer, cycle) -> {
            onBufferContentsWritten(buffer);
            if (cycle) s().lastAppliedVboBindGen = -1;
        }, this::deleteBuffer);
    }

    @Override
    public InstanceUploadBuffer createStorageUploadBuffer(int capacity) {
        return new SdlInstanceUploadBufferImpl(resourceManager, frameManager, capacity,
            SDL_GPU_BUFFERUSAGE_GRAPHICS_STORAGE_READ, this::onBufferContentsWritten, this::deleteBuffer);
    }

    @Override
    public SoftwareVertexTransforms createSoftwareVertexTransforms() {
        return new SdlSoftwareVertexTransformsImpl(this, resourceManager, frameManager,
            this::onBufferContentsWritten, this::deleteBuffer);
    }

    @Override
    public boolean supportsGpuCubeData() {
        return device.getDevice() != 0;
    }

    @Override
    public GpuCubeInstances createGpuCubeInstances() {
        return new SdlGpuCubeInstancesImpl(this, computeBinder, resourceManager, frameManager, SDLGPURenderBackend::s,
            this::onBufferContentsWritten, this::deleteBuffer, InstanceUploadBuffer.DEFAULT_CAPACITY, device.getDriverName());
    }

    @Override
    public int getMinGLSLVersion() {
        return 460;
    }

    @Override
    public void onRenderThreadReleased(Thread t) {
        if (shutdown || t == GLStateManager.getMainThread()) return;
        final ContextState st = registeredStates.current();
        if (frameManager.isFrameActive()) {
            if (st != null) fboClearTracker.materializeAllPendingClears(st);
            endFrameUploadFlush();
            frameManager.endFrame();
        }
        frameManager.releaseThreadState();
        if (st != null) {
            releaseContextStaging(st);
            registeredStates.release();
        }
    }

    @Override
    public boolean handleMakeCurrent(Object drawable) {
        if (!isSDLManagedDrawable(drawable)) return false;
        SDLHostHooks.installCapabilities(advertisedCapabilities());
        final boolean splashDrawable = drawable instanceof SDLDrawable
            || (!GLStateManager.isSplashComplete() && SDLGPUDisplayBridge.isSdlSharedDrawable(drawable));
        enterContext(splashDrawable);
        SDLGPUDisplayBridge.onMadeCurrent(drawable);
        return true;
    }

    private void enterContext(boolean displayDrawable) {
        final ContextState st = s();
        final GLContextState ctx = GLStateManager.ctx();
        if (st.mirroredContext != ctx) {
            st.invalidateMirror();
            st.mirroredContext = ctx;
        }
        final OffscreenTarget splash = splashTarget;
        final boolean splashContext = displayDrawable && splash != null && Thread.currentThread() != GLStateManager.getMainThread();
        st.defaultFboId = splashContext ? splash.fboId() : 0;
        if (splashContext && !frameManager.isFrameActive()) {
            beginSplashFrame();
        } else if (st.needsSeed) {
            st.needsSeed = false;
            GLSMAttribStack.replayStateToBackend();
        }
    }

    private void beginSplashFrame() {
        frameManager.beginFrame();
        beginFrameInit();
        frameManager.frame().swapchainUnavailable = true;
    }

    @Override
    public boolean handleReleaseContext(Object drawable) {
        if (!isSDLManagedDrawable(drawable)) return false;
        SDLGPUDisplayBridge.onReleased(drawable);
        if (Thread.currentThread() == GLStateManager.getMainThread()) return true;
        SDLHostHooks.clearCapabilities();
        onRenderThreadReleased(Thread.currentThread());
        return true;
    }

    private static boolean isSDLManagedDrawable(Object drawable) {
        if (drawable == null) return false;
        if (drawable instanceof SDLDrawable) return true;
        return SDLGPUDisplayBridge.isSdlSharedDrawable(drawable);
    }

    @Override
    public boolean handleSwapBuffers() {
        final OffscreenTarget splash = splashTarget;
        if (splash != null && splash.isFor(s()) && Thread.currentThread() != GLStateManager.getMainThread()) {
            if (frameManager.isFrameActive()) fboClearTracker.materializeAllPendingClears(s());
            endFrameUploadFlush();
            frameManager.endFrame();
            SplashDispatcher.signalFrameReady((int) s().viewportW, (int) s().viewportH);
            beginSplashFrame();
            return true;
        }
        if (frameManager.isFrameActive()) flushAndSubmitMidFrame();
        frameManager.presentFinalTarget();
        return true;
    }

    public void dispatchSplashBlit(OffscreenTarget target) {
        if (shutdown || target == null) return;
        final long drawnSize = SplashDispatcher.getDrawnSize();
        final int srcW = Math.max(1, Math.min((int) (drawnSize >> 32), target.width()));
        final int srcH = Math.max(1, Math.min((int) drawnSize, target.height()));
        frameManager.presentSplash(target.colorTexture(), srcW, srcH);
    }

    private void finishSplash() {
        splashTeardownPending = false;
        final OffscreenTarget target = splashTarget;
        if (target == null) return;
        SplashDispatcher.signalFrameReady();
        SplashDispatcher.tryDispatch(this, target, true);
        if (presenter != null) presenter.drain();
        splashTarget = null;
        target.destroy(resourceManager);
        SplashDispatcher.reset();
    }

    @Override
    public void onFrameBegin() {
        if (shutdown) return;
        if (frameManager.isFrameActive()) return;
        if (splashTeardownPending) finishSplash();
        if (GLStateManager.isSplashComplete()) applyPendingVSync();
        frameManager.beginFrame();
        beginFrameInit();
        movedSamplerCopies.releaseUnused();
    }

    private void beginFrameInit() {
        if (!frameManager.isFrameActive()) return;
        textureOps.drainPendingMipGen();
        final ContextState st = s();
        if (st.needsSeed) {
            st.needsSeed = false;
            GLSMAttribStack.replayStateToBackend();
        }
        ResourceManager.setSingleThreadedReads(GLStateManager.isSplashComplete());
        st.pendingColorTextures.clear();
        st.pendingDepthTextures.clear();
        st.pendingStencilTextures.clear();
        st.pendingSwapchainClear = false;
        st.pendingSwapchainDepthClear = false;
        st.pendingSwapchainStencilClear = false;
        st.uniformBlocks[0].flushedThisFrame = false;
        st.uniformBlocks[1].flushedThisFrame = false;
        st.fanIndexBufferOffset = 0;
        st.deferUploads = true;
        st.clearBufferUses();
        st.frameHighestEnqueuedSeq = TransferThread.currentSeq();
        st.ringAdvancesThisFrame = 0;
        if (transferThread != null) {
            transferThread.resetFrameStats();
        }
    }

    private void flushAndSubmitMidFrame() {
        final ContextState st = s();
        drainDeferredPersistentRegions(st);
        pipelineApplier.flushAttribRingChunk(st);
        resourceManager.flushUploadArena();
        awaitUploadFlush();
        frameManager.submitMidFrame();
        st.clearBufferUses();
    }


    private void midFrameFenceFlush() {
        flushAndSubmitMidFrame();
        fenceTracker.resolvePendingFences();
    }

    private void requestUploadFlush() {
        if (transferThread != null) transferThread.requestFlushUpTo(s().frameHighestEnqueuedSeq);
    }

    private void endFrameUploadFlushNoWait() {
        final ContextState st = s();
        drainDeferredPersistentRegions(st);
        pipelineApplier.flushAttribRingChunk(st);
        st.deferUploads = false;
        resourceManager.flushUploadArena();
    }

    private void drainDeferredPersistentRegions(ContextState st) {
        if (!st.deferUploads) return;
        st.drawsSincePersistentDrain = 0;
        if (persistentSync.enqueueDirtyPersistentRegions() > 0) wakeTransferThread();
    }

    private void awaitUploadFlush() {
        final ContextState st = s();
        if (transferThread != null && st.frameHighestEnqueuedSeq > transferThread.getSubmittedSeq()) {
            transferThread.awaitSubmittedUpTo(st.frameHighestEnqueuedSeq);
        }
    }

    private void endFrameUploadFlush() {
        endFrameUploadFlushNoWait();
        awaitUploadFlush();
    }

    @Override
    public void onFrameEnd() {
        if (shutdown) return;
        endFrameUploadFlushNoWait();
        requestUploadFlush();

        final FrameState f = frameManager.frame();
        if (f.frameActive && !f.fbo0UsedThisFrame) {
            LOG.info("Frame {} ended without drawing to FBO 0; presenting the previous contents", f.frameNumber);
            frameManager.markFrameEmpty(f);
        }

        if (f.frameActive) fboClearTracker.materializeAllPendingClears(s());
        awaitUploadFlush();
        final long frameSync = f.frameActive ? fenceTracker.fenceSync() : 0L;
        frameManager.endFrame();
        frameManager.presentFinalTarget();
        fenceTracker.resolvePendingFences();
        device.fenceReleaser().drain();
        if (frameSync != 0L) {
            frameSyncs.enqueue(frameSync);
            while (frameSyncs.size() > RenderBackend.MAX_FRAMES_IN_FLIGHT - 1) {
                final long sync = frameSyncs.dequeueLong();
                fenceTracker.clientWaitSync(sync, 0, Long.MAX_VALUE);
                fenceTracker.deleteSync(sync);
            }
        }
        resourceManager.flushDeferredReleases();
        resourceManager.recycleGpuBufferPool(frameManager.getFrameNumber());
    }

    @Override
    public void onPreSwapchainInvalidatingChange(Object change) {
        super.onPreSwapchainInvalidatingChange(change);
        if (presenter != null) presenter.drain();
        if (frameManager.isFrameActive()) fboClearTracker.materializeAllPendingClears(s());
        endFrameUploadFlush();
        if (frameManager.isFrameActive()) {
            frameManager.endFrame();
        }
        device.waitIdle();
    }


    private void enqueueUpload(TransferThread.DeferredUpload upload) {
        if (shutdown) return;
        if (transferThread == null) {
            transferThread = new TransferThread(device, resourceManager);
            resourceManager.setTransferThread(transferThread);
        }
        transferThread.enqueue(upload);
        s().frameHighestEnqueuedSeq = upload.seq();
    }

    /**
     * Wake the transfer thread once after a batch of enqueueUpload calls.
     */
    private void wakeTransferThread() {
        if (transferThread != null) transferThread.wake();
    }

    private static final int INLINE_UPLOAD_MAX_BYTES = 64 * 1024;

    private void enqueuePreCopied(ByteBuffer data, long dstHandle, long dstOffset) {
        final ContextState st = s();
        if (data.remaining() <= INLINE_UPLOAD_MAX_BYTES && !st.transferUses.contains(dstHandle)
            && resourceManager.arenaUpload(data, dstHandle, dstOffset)) {
            return;
        }
        noteTransferUse(st, dstHandle);
        final long dataSize = data.remaining();
        final long xfer = resourceManager.acquireTransferBufferThreadSafe(dataSize);
        if (xfer == 0) return;
        final long mapSize = resourceManager.getTransferBufferMapSize(dataSize);
        final ByteBuffer mapped = SDL_MapGPUTransferBuffer(device.getDevice(), xfer, true, mapSize);
        if (mapped != null) {
            final int prevPos = data.position();
            mapped.put(data);
            data.position(prevPos);
        }
        SDL_UnmapGPUTransferBuffer(device.getDevice(), xfer);
        final long seq = TransferThread.nextSeq();
        enqueueUpload(TransferThread.PreCopiedUpload.acquire(xfer, dataSize, dstHandle, dstOffset, seq));
        wakeTransferThread();
    }

    private void noteTransferUse(ContextState st, long handle) {
        if (resourceManager.hasPendingArenaWrite(handle)) resourceManager.flushUploadArena();
        st.transferUses.add(handle);
    }

    private void drainMappedWrites(ContextState st, int glId) {
        if (!resourceManager.hasDirtyPersistentRegions() || resourceManager.getPersistentMapping(glId) == null) return;
        if (st.deferUploads) drainDeferredPersistentRegions(st);
        else persistentSync.uploadDirtyPersistentRegion();
    }

    private void writeMappedSnapshot(int glId, long handle, long offset, ByteBuffer bytes) {
        final ContextState st = s();
        final ByteBuffer shadow = resourceManager.getUboShadow(glId);
        if (shadow != null) {
            shadow.put((int) offset, bytes, 0, bytes.remaining());
            st.uboRangeGen++;
        } else if (handle != 0) {
            resourceManager.dropShadows(glId);
            writeStore(st, bytes, handle, offset, false);
            for (int bound : st.boundUboByIndex) {
                if (bound == glId) {
                    st.uboRangeGen++;
                    break;
                }
            }
        }
        onBufferContentsWritten(glId);
    }

    private void writeStore(ContextState st, ByteBuffer data, long handle, long offset, boolean unordered) {
        if (st.deferUploads && (unordered || !st.frameUses.contains(handle))) {
            enqueuePreCopied(data, handle, offset);
        } else if (frameManager.getCommandBuffer() != 0) {
            resourceManager.uploadToBuffer(frameManager.ensureCopyPass(), data, handle, offset, false);
        }
    }

    @Override
    public String getTransferDebugInfo() {
        return transferThread != null ? transferThread.getDebugInfo() : null;
    }

    @Override
    public void enable(int cap) {
        setBoolCap(cap, true);
    }

    @Override
    public void enablei(int cap, int index) {
        setBoolCapIndexed(cap, index, true);
    }

    @Override
    public boolean isEnabledIndexed(int cap, int index) {
        if (cap == GL11.GL_BLEND && index >= 0 && index < ContextState.MAX_COLOR_ATTACHMENTS) {
            return s().pipeline.blendEnabledPerDrawBuffer[index];
        }
        if (cap == GL11.GL_SCISSOR_TEST && index == 0) return s().scissorEnabled;
        throw new IllegalArgumentException("Unsupported indexed enable query: capability=" + cap + ", index=" + index);
    }

    @Override
    public void disable(int cap) {
        setBoolCap(cap, false);
    }

    @Override
    public void disablei(int cap, int index) {
        setBoolCapIndexed(cap, index, false);
    }

    private void setBoolCapIndexed(int cap, int index, boolean on) {
        final ContextState cs = s();
        if (cap == GL11.GL_BLEND) {
            if (index < 0 || index >= ContextState.MAX_COLOR_ATTACHMENTS) return;
            if (cs.pipeline.blendEnabledPerDrawBuffer[index] != on) {
                cs.pipeline.blendEnabledPerDrawBuffer[index] = on;
                cs.pipeline.markOutputDirty();
            }
            return;
        }
        if (cap == GL11.GL_SCISSOR_TEST) requireViewportZero(index);
        setBoolCap(cap, on);
    }

    private void setBoolCap(int cap, boolean on) {
        final ContextState cs = s();
        switch (cap) {
            case GL11.GL_BLEND -> {
                boolean changed = false;
                for (int i = 0; i < ContextState.MAX_COLOR_ATTACHMENTS; i++) {
                    if (cs.pipeline.blendEnabledPerDrawBuffer[i] != on) {
                        cs.pipeline.blendEnabledPerDrawBuffer[i] = on;
                        changed = true;
                    }
                }
                if (changed) cs.pipeline.markOutputDirty();
            }
            case GL11.GL_DEPTH_TEST -> {
                if (cs.pipeline.depthTestEnabled != on) {
                    cs.pipeline.depthTestEnabled = on;
                    cs.pipeline.markOutputDirty();
                }
            }
            case GL11.GL_CULL_FACE -> {
                if (cs.pipeline.cullEnabled != on) {
                    cs.pipeline.cullEnabled = on;
                    cs.pipeline.markOutputDirty();
                }
            }
            case GL11.GL_POLYGON_OFFSET_FILL -> {
                if (cs.pipeline.polygonOffsetFillEnabled != on) {
                    cs.pipeline.polygonOffsetFillEnabled = on;
                    cs.pipeline.markOutputDirty();
                }
            }
            case GL11.GL_STENCIL_TEST -> {
                if (cs.pipeline.stencilTestEnabled != on) {
                    cs.pipeline.stencilTestEnabled = on;
                    cs.pipeline.markOutputDirty();
                }
            }
            case GL11.GL_SCISSOR_TEST -> {
                final ContextState st = cs;
                st.scissorEnabled = on;
                st.scissorDirty = true;
            }
            case GL11.GL_COLOR_LOGIC_OP -> {
                if (cs.logicOpEnabled != on) {
                    cs.logicOpEnabled = on;
                    cs.pipeline.logicOpEnabled = on;
                    cs.pipeline.markOutputDirty();
                }
            }
            case GL31.GL_PRIMITIVE_RESTART -> cs.primitiveRestartEnabled = on;
            case GL43.GL_PRIMITIVE_RESTART_FIXED_INDEX -> cs.fixedIndexRestart = on;
            case GL30.GL_RASTERIZER_DISCARD -> cs.rasterizerDiscard = on;
        }
    }

    @Override
    public void blendFunc(int sfactor, int dfactor) {
        blendFuncSeparate(sfactor, dfactor, sfactor, dfactor);
    }

    @Override
    public void blendFuncSeparate(int srcRGB, int dstRGB, int srcAlpha, int dstAlpha) {
        s().pipeline.setBlendFactors(FormatMap.mapBlendFactor(srcRGB), FormatMap.mapBlendFactor(dstRGB), FormatMap.mapBlendFactor(srcAlpha), FormatMap.mapBlendFactor(dstAlpha));
    }

    @Override
    public void blendFuncSeparatei(int buf, int srcRGB, int dstRGB, int srcAlpha, int dstAlpha) {
        if (buf < 0 || buf >= ContextState.MAX_COLOR_ATTACHMENTS) return;
        s().pipeline.setBlendFactors(buf, FormatMap.mapBlendFactor(srcRGB), FormatMap.mapBlendFactor(dstRGB), FormatMap.mapBlendFactor(srcAlpha), FormatMap.mapBlendFactor(dstAlpha));
    }

    @Override
    public void blendEquation(int mode) {
        blendEquationSeparate(mode, mode);
    }

    @Override
    public void blendEquationSeparate(int modeRGB, int modeAlpha) {
        s().pipeline.setBlendOps(FormatMap.mapBlendOp(modeRGB), FormatMap.mapBlendOp(modeAlpha));
    }

    @Override
    public void blendEquationSeparatei(int buf, int modeRGB, int modeAlpha) {
        if (buf < 0 || buf >= ContextState.MAX_COLOR_ATTACHMENTS) return;
        s().pipeline.setBlendOps(buf, FormatMap.mapBlendOp(modeRGB), FormatMap.mapBlendOp(modeAlpha));
    }

    @Override
    public void blendColor(float red, float green, float blue, float alpha) {
        final ContextState cs = s();
        cs.blendColorR = red;
        cs.blendColorG = green;
        cs.blendColorB = blue;
        cs.blendColorA = alpha;
        cs.blendColorDirty = true;
    }

    @Override
    public void depthFunc(int func) {
        final ContextState cs = s();
        final int op = FormatMap.mapCompareOp(func);
        if (op == cs.pipeline.depthCompareOp) return;
        cs.pipeline.depthCompareOp = op;
        cs.pipeline.markOutputDirty();
    }

    @Override
    public void depthMask(boolean flag) {
        final ContextState cs = s();
        if (flag == cs.pipeline.depthWriteEnabled) return;
        cs.pipeline.depthWriteEnabled = flag;
        cs.pipeline.markOutputDirty();
    }

    @Override
    public void colorMask(boolean red, boolean green, boolean blue, boolean alpha) {
        s().pipeline.setColorWriteMask(colorWriteMask(red, green, blue, alpha));
    }

    @Override
    public void colorMaski(int buf, boolean red, boolean green, boolean blue, boolean alpha) {
        if (buf < 0 || buf >= ContextState.MAX_COLOR_ATTACHMENTS) return;
        s().pipeline.setColorWriteMask(buf, colorWriteMask(red, green, blue, alpha));
    }

    private static int colorWriteMask(boolean red, boolean green, boolean blue, boolean alpha) {
        return (red ? SDL_GPU_COLORCOMPONENT_R : 0) | (green ? SDL_GPU_COLORCOMPONENT_G : 0)
            | (blue ? SDL_GPU_COLORCOMPONENT_B : 0) | (alpha ? SDL_GPU_COLORCOMPONENT_A : 0);
    }

    @Override
    public void cullFace(int mode) {
        final ContextState cs = s();
        final boolean newCullAll = (mode == GL11.GL_FRONT_AND_BACK);
        final int newMode = switch (mode) {
            case GL11.GL_BACK -> SDL_GPU_CULLMODE_BACK;
            case GL11.GL_FRONT -> SDL_GPU_CULLMODE_FRONT;
            case GL11.GL_FRONT_AND_BACK -> SDL_GPU_CULLMODE_BACK;
            default -> SDL_GPU_CULLMODE_BACK;
        };
        if (newCullAll == cs.pipeline.cullAll && newMode == cs.pipeline.cullFaceMode) return;
        cs.pipeline.cullAll = newCullAll;
        cs.pipeline.cullFaceMode = newMode;
        cs.pipeline.markOutputDirty();
    }

    @Override
    public void frontFace(int mode) {
        final ContextState cs = s();
        final int ff = mode == GL11.GL_CW
            ? SDL_GPU_FRONTFACE_CLOCKWISE
            : SDL_GPU_FRONTFACE_COUNTER_CLOCKWISE;
        if (ff == cs.pipeline.frontFace) return;
        cs.pipeline.frontFace = ff;
        cs.pipeline.markOutputDirty();
    }

    @Override
    public void polygonMode(int face, int mode) {
        final ContextState cs = s();
        final int fm = mode == GL11.GL_LINE ? SDL_GPU_FILLMODE_LINE : SDL_GPU_FILLMODE_FILL;
        if (fm == cs.pipeline.fillMode) return;
        cs.pipeline.fillMode = fm;
        cs.pipeline.markOutputDirty();
    }

    @Override
    public void polygonOffset(float factor, float units) {
        polygonOffsetClamp(factor, units, 0.0f);
    }

    @Override
    public void polygonOffsetClamp(float factor, float units, float clamp) {
        final ContextState cs = s();
        if (factor == cs.pipeline.depthBiasSlopeFactor && units == cs.pipeline.depthBiasConstant && clamp == cs.pipeline.depthBiasClamp)
            return;
        cs.pipeline.depthBiasSlopeFactor = factor;
        cs.pipeline.depthBiasConstant = units;
        cs.pipeline.depthBiasClamp = clamp;
        cs.pipeline.markOutputDirty();
    }

    @Override
    public void viewport(int x, int y, int width, int height) {
        setViewport(x, y, width, height);
    }

    @Override
    public void viewportIndexed(int index, float x, float y, float width, float height) {
        requireViewportZero(index);
        setViewport(x, y, width, height);
    }

    private static void requireViewportZero(int index) {
        if (index != 0) throw new UnsupportedOperationException("SDL GPU has one viewport");
    }

    private static void setViewport(float x, float y, float width, float height) {
        final ContextState cs = s();
        cs.viewportX = x;
        cs.viewportY = y;
        cs.viewportW = width;
        cs.viewportH = height;
        cs.viewportDirty = true;
    }

    @Override
    public void depthRange(double nearVal, double farVal) {
        final ContextState cs = s();
        cs.viewportDepthNear = (float) nearVal;
        cs.viewportDepthFar = (float) farVal;
        cs.viewportDirty = true;
    }

    @Override
    public void depthRangeIndexed(int index, double nearVal, double farVal) {
        requireViewportZero(index);
        depthRange(nearVal, farVal);
    }

    @Override
    public void scissorIndexed(int index, int x, int y, int width, int height) {
        requireViewportZero(index);
        scissor(x, y, width, height);
    }

    @Override
    public void scissor(int x, int y, int width, int height) {
        final ContextState cs = s();
        cs.scissorX = x;
        cs.scissorY = y;
        cs.scissorW = width;
        cs.scissorH = height;
        cs.scissorDirty = true;
    }

    @Override
    public void clearColor(float red, float green, float blue, float alpha) {
        final ContextState cs = s();
        cs.clearR = red;
        cs.clearG = green;
        cs.clearB = blue;
        cs.clearA = alpha;
    }

    @Override
    public void clearDepth(double depth) {
        s().depthClearValue = (float) depth;
    }

    @Override
    public void clearStencil(int s) {
        s().stencilClearValue = s & 0xFF;
    }

    @Override
    public void clear(int mask) {
        final ContextState st = s();
        if (!frameManager.isFrameActive()) return;
        boolean wantColor = (mask & GL11.GL_COLOR_BUFFER_BIT) != 0;
        boolean wantDepth = (mask & GL11.GL_DEPTH_BUFFER_BIT) != 0;
        boolean wantStencil = (mask & GL11.GL_STENCIL_BUFFER_BIT) != 0;
        if (wantDepth && !st.pipeline.depthWriteEnabled) {
            wantDepth = false;
            LOG.warn("clear: GL_DEPTH_BUFFER_BIT requested with glDepthMask(false); clear suppressed per GL semantics");
        }
        if (wantStencil && st.pipeline.stencilWriteMask == 0) {
            wantStencil = false;
            LOG.warn("clear: GL_STENCIL_BUFFER_BIT requested with a zero glStencilMask; clear suppressed per GL semantics");
        }
        if (wantColor && st.pipeline.packedColorWriteMasks(ContextState.MAX_COLOR_ATTACHMENTS) == 0) {
            wantColor = false;
        }
        if (!wantColor && !wantDepth && !wantStencil) return;

        final FboState fbo;
        if (st.boundFboId == 0) {
            fbo = null;
        } else {
            fbo = resourceManager.getFbo(st.boundFboId);
            if (fbo == null) return;
            if (fbo.targetsDirty) fbo.recomputeTargets();
            if (fbo.cachedFormatsDirty && fbo.hasAnyColor) fboClearTracker.updatePipelineCacheColorFormats(st, fbo);
        }

        final AttachmentClear.Target target = fbo != null ? attachmentClear.forFbo(fbo) : attachmentClear.forFbo0(cachedSwapchainFormatArray, frameManager.getFbo0Width(), frameManager.getFbo0Height());

        int skipSlots = 0;
        boolean colorPartial = false;
        if (wantColor) {

            final int[] formats = target.colorFormats;
            final int slotCount = formats != null ? formats.length : 0;
            boolean anyLive = false;
            for (int i = 0; i < slotCount; i++) {
                final boolean present;
                if (fbo != null) {
                    final int db = target.drawBuffers[i];
                    present = db >= 0 && db < ContextState.MAX_COLOR_ATTACHMENTS && fbo.colorTextures[db] != 0;
                } else {
                    present = i == 0;
                }
                if (!present) continue;
                final int fm = PixelOps.colorWriteMask(PixelOps.colorComponentMask(formats[i]), target.opaqueDrawSlots, i);
                final int m = st.pipeline.colorWriteMasks[i] & fm;
                if (m == 0) {
                    skipSlots |= 1 << i;
                } else {
                    anyLive = true;
                    if (m != fm) colorPartial = true;
                }
            }
            wantColor = anyLive;
        }

        if (fbo != null && vertexWriteReplayer.hasPending() && pendingCapturesUseCleared(fbo, wantColor, wantDepth || wantStencil)) {
            flushVertexWritesBeforeTextureChange();
        }

        if (target.width > 0 && target.height > 0) {
            final int coverage = attachmentClear.coverage(st, target);
            if (coverage == AttachmentClear.EMPTY) return;
            final boolean partial = coverage == AttachmentClear.PARTIAL || colorPartial || (wantStencil && (st.pipeline.stencilWriteMask & 0xFF) != 0xFF);
            // A floating-point load operation rounds INT_MAX and UINT_MAX to the next power of two.
            final boolean needsIntegerOutput = wantColor && !device.isVulkan()
                && (st.clearR >= 0x1p31f || st.clearG >= 0x1p31f || st.clearB >= 0x1p31f || st.clearA >= 0x1p31f)
                && attachmentClear.hasIntegerColorTarget(target);
            if ((partial || needsIntegerOutput) && clearPartial(st, fbo, target, wantColor, wantDepth, wantStencil)) {
                return;
            }
        }

        if (st.boundFboId == 0) {
            if (wantColor) {
                st.pendingSwapchainClear = true;
                st.pendingSwapchainR = st.clearR;
                st.pendingSwapchainG = st.clearG;
                st.pendingSwapchainB = st.clearB;
                st.pendingSwapchainA = st.clearA;
            }
            final int swapDepthFormat = resourceManager.getSwapchainDepthStencilFormat();
            if (wantDepth && swapDepthFormat != 0) {
                st.pendingSwapchainDepthClear = true;
                st.pendingSwapchainDepth = st.depthClearValue;
            }
            if (wantStencil && PixelOps.isDepthStencilFormat(swapDepthFormat)) {
                st.pendingSwapchainStencilClear = true;
                st.pendingSwapchainStencil = st.stencilClearValue;
            }
            return;
        }

        final FrameState f = frameManager.frame();
        if (!wantColor && f.renderPass != 0 && f.activeLayoutHash == fbo.structuralLayoutHash && !FBOClearTracker.fboHasPendingClear(st, fbo) && clearPartial(st, fbo, target, false, wantDepth, wantStencil)) {
            return;
        }

        boolean affectsActivePass = false;
        final boolean passActive = frameManager.isRenderPassActive();
        final long activeColor = passActive ? frameManager.getCurrentColorTarget() : 0;
        final long activeDepth = passActive ? frameManager.getCurrentDepthTarget() : 0;

        if (wantColor) {
            final int[] drawBuffers = fbo.drawBuffers;
            for (int i = 0; i < drawBuffers.length; i++) {
                if ((skipSlots & (1 << i)) != 0) continue;
                final int db = drawBuffers[i];
                if (db < 0 || db >= ContextState.MAX_COLOR_ATTACHMENTS) continue;
                final long tex = fbo.colorTextures[db];
                if (tex == 0) continue;
                float red = st.clearR, green = st.clearG, blue = st.clearB;
                float alpha = fbo.hasImplicitAlpha(db) ? 1.0f : st.clearA;
                int format = fbo.colorFormats[db];
                if (PixelOps.isSdlFormatInteger(format)) {
                    if (fbo.colorGlFormats[db] == GL33.GL_RGB10_A2UI) {
                        red = Math.min(red, 1023f);
                        green = Math.min(green, 1023f);
                        blue = Math.min(blue, 1023f);
                        alpha = Math.min(alpha, 3f);
                    }
                    // SDL writes VkClearColorValue through float32 even for integer attachments.
                    boolean unsigned = PixelOps.isSdlFormatUnsignedInteger(format);
                    red = integerClearColor(red, unsigned);
                    green = integerClearColor(green, unsigned);
                    blue = integerClearColor(blue, unsigned);
                    alpha = integerClearColor(alpha, unsigned);
                }
                if (fbo.colorLevels[db] != 0) {
                    fboClearTracker.clearColorLevel(tex, fbo.colorLevels[db], red, green, blue, alpha);
                    continue;
                }
                FBOClearTracker.recordPendingColorClear(st, tex, red, green, blue, alpha);
                if (passActive && tex == activeColor) affectsActivePass = true;
            }
        }
        final boolean clearStencilAspect = wantStencil && fbo.depthTexture != 0 && PixelOps.isDepthStencilFormat(fbo.depthFormat);
        final ResourceManager.TextureMeta depthMeta = clearStencilAspect ? resourceManager.getTextureMeta(fbo.depthGlId) : null;
        if (depthMeta != null && depthMeta.levels() > 1 && resourceManager.copiesStencilMipPlane()) {
            fboClearTracker.materializePendingClearForTexture(st, fbo.depthTexture);
            frameManager.endCopyPassIfActive();
            frameManager.endRenderPassIfActive(FrameManager.PASS_END_CLEAR);
            depthMipmaps.clearStencilLevel(frameManager.getCommandBuffer(), fbo.depthTexture, depthMeta, fbo.depthLevel, wantDepth,
                st.depthClearValue, st.stencilClearValue);
            resourceManager.markTextureContentDefined(fbo.depthTexture);
            resourceManager.markTextureWritten(fbo.depthTexture);
        } else if (fbo.depthTexture != 0 && fbo.depthLevel != 0) {
            fboClearTracker.materializePendingClearForTexture(st, fbo.depthTexture);
            fboClearTracker.clearDepthStencilLevel(fbo.depthTexture, fbo.depthLevel, wantDepth, st.depthClearValue, clearStencilAspect, st.stencilClearValue);
        } else {
            if (wantDepth && fbo.depthTexture != 0) {
                FBOClearTracker.recordPendingDepthClear(st, fbo.depthTexture, st.depthClearValue);
                if (passActive && fbo.depthTexture == activeDepth) affectsActivePass = true;
            }
            if (clearStencilAspect) {
                FBOClearTracker.recordPendingStencilClear(st, fbo.depthTexture, st.stencilClearValue);
                if (passActive && fbo.depthTexture == activeDepth) affectsActivePass = true;
            }
        }

        if (affectsActivePass) {
            frameManager.endRenderPassIfActive(FrameManager.PASS_END_CLEAR);
        }
    }

    private float integerClearColor(float value, boolean unsigned) {
        int component = unsigned ? unsignedClearValue(value) : (int) value;
        if (device.isVulkan()) return Float.intBitsToFloat(component);
        return unsigned ? Integer.toUnsignedLong(component) : component;
    }

    private boolean pendingCapturesUseCleared(FboState fbo, boolean color, boolean depthStencil) {
        if (depthStencil && vertexWriteReplayer.pendingCapturesUse(fbo.depthGlId)) return true;
        if (!color) return false;
        for (int db : fbo.drawBuffers) {
            if (db >= 0 && db < ContextState.MAX_COLOR_ATTACHMENTS && vertexWriteReplayer.pendingCapturesUse(fbo.colorGlIds[db])) return true;
        }
        return false;
    }

    private boolean clearPartial(ContextState st, FboState fbo, AttachmentClear.Target t, boolean color, boolean depth, boolean stencil) {
        final FrameState f = frameManager.frame();
        pipelineApplier.ensureRenderPass(st, f);
        final long expectedLayout = fbo == null ? FrameManager.FBO0_LAYOUT_HASH : fbo.structuralLayoutHash;
        if (f.renderPass == 0 || f.activeLayoutHash != expectedLayout) {
            return warnPartialClearFallback();
        }
        if (fbo == null) {
            t.depthTexture = f.currentDepthTarget;
            t.depthFormat = t.depthTexture != 0 ? resourceManager.getSwapchainDepthStencilFormat() : 0;
        }
        color &= t.colorFormats != null && (fbo == null || fbo.hasAnyColor);
        depth &= t.depthTexture != 0;
        stencil &= PixelOps.isDepthStencilFormat(t.depthFormat);
        if (!color && !depth && !stencil) return true;
        if (attachmentClear.clearInPass(st, f, t, color, depth, stencil)) return true;
        return warnPartialClearFallback();
    }

    private boolean warnPartialClearFallback() {
        LOG.error("clear: in-pass partial clear unavailable; falling back to the legacy clear path");
        return false;
    }

    @Override
    public void lineWidth(float width) { /* no-op */ }

    @Override
    public void pointSize(float size) { /* no-op */ }

    @Override
    public void logicOp(int opcode) {
        s().logicOpMode = opcode;
    }

    @Override
    public void hint(int target, int mode) { /* no-op */ }

    @Override
    public void flush() { /* no-op */ }

    @Override
    public void finish() {
        if (device.getDevice() != 0) {
            device.waitIdle();
        }
    }

    private static boolean hasGeometry(ContextState state) {
        return state.boundProgramObj != null && state.boundProgramObj.geometry != null;
    }

    private static boolean stageDrawParameters(ContextState st, int drawId, boolean arrays) {
        var program = st.boundProgramObj;
        if (program == null || program.drawParametersOffset < 0) return false;
        int offset = program.drawParametersOffset;
        var staging = st.uniformStaging(program);
        var data = staging.vsUniformBuf;
        int arrayFlag = arrays ? 1 : 0;
        if (data.getInt(offset) == drawId && data.getInt(offset + Integer.BYTES) == arrayFlag) return false;
        data.putInt(offset, drawId);
        data.putInt(offset + Integer.BYTES, arrayFlag);
        staging.vsUniformDirty = true;
        return true;
    }

    private void drawGeometry(ContextState st, int mode, int first, int count, int type, long indices,
                              int instances, int baseVertex, int baseInstance, int drawId) {
        if (count <= 0 || instances <= 0 || !frameManager.isFrameActive()) return;
        var geometry = st.boundProgramObj.geometry;
        boolean patches = geometry.tessellation() != null;
        if (patches != (mode == GL40.GL_PATCHES) || !patches && !geometry.vertexOnly()
            && GeometryPrimitives.topology(mode) != geometry.plan().inputTopology()) {
            LOG.error("Program {} expects geometry input {}, draw mode was 0x{}", st.boundProgram,
                patches ? "patches" : geometry.vertexOnly() ? "points, lines or triangles" : geometry.plan().inputTopology(),
                Integer.toHexString(mode));
            return;
        }
        GeometryPrimitives.Batch batch;
        if (type == 0) {
            batch = GeometryPrimitives.arrays(mode, first, count, st.patchVertices);
        } else {
            if (st.currentVao.elementBuffer == 0) {
                LOG.error("Indexed geometry draw has no element buffer");
                return;
            }
            int bytes = Math.multiplyExact(count, FormatMap.indexElementSize(type));
            ByteBuffer data = MemoryUtilities.memAlloc(bytes);
            try {
                readDrawBuffer(st, GL15.GL_ELEMENT_ARRAY_BUFFER, indices, data);
                boolean fixed = st.fixedIndexRestart;
                int sentinel = fixed ? switch (type) {
                    case GL11.GL_UNSIGNED_BYTE -> 0xff;
                    case GL11.GL_UNSIGNED_SHORT -> 0xffff;
                    case GL11.GL_UNSIGNED_INT -> -1;
                    default -> throw new IllegalArgumentException("Invalid index type " + type);
                } : st.primitiveRestartSentinel;
                batch = GeometryPrimitives.indexed(mode, data, type, count, baseVertex,
                    fixed || st.primitiveRestartEnabled, sentinel, st.patchVertices);
            } finally {
                MemoryUtilities.memFree(data);
            }
        }
        var topology = geometry.vertexOnly() ? GeometryPrimitives.topology(mode) : geometry.plan().outputTopology();
        if (geometry.vertexOnly()) batch = batch.withoutAdjacency(topology);
        int rasterMode = switch (topology) {
            case POINTS -> GL11.GL_POINTS;
            case LINES, LINES_ADJACENCY -> GL11.GL_LINES;
            case TRIANGLES, TRIANGLES_ADJACENCY -> GL11.GL_TRIANGLES;
        };
        geometryDispatcher.dispatch(st, geometry, batch, instances, baseInstance, baseVertex, drawId,
            GeometryPrimitives.topology(rasterMode).vertices(),
            (slots, elements) -> drawGeometryOutput(st, geometry, slots, elements, rasterMode));
    }

    private void drawGeometryOutput(ContextState st, GeometryProgram geometry, int slots, long elements, int mode) {
        if (geometry.minimumProgram() != 0) drawFragmentMinimum(st, geometry, slots, elements, mode);
        drawGeometryStage(st, geometry, geometry.rasterProgram(), slots, elements, mode);
    }

    private void drawFragmentMinimum(ContextState st, GeometryProgram geometry, int slots, long elements, int mode) {
        int unit = st.boundProgramObj.imageTextureUnits.getOrDefault(geometry.minimumImage(), 0);
        int image = unit >= 0 && unit < ContextState.MAX_IMAGE_UNITS ? st.boundStorageTextureByUnit[unit] : 0;
        var meta = resourceManager.getTextureMeta(image);
        if (image == 0 || meta == null || meta.glTarget() != GL11.GL_TEXTURE_2D || meta.glFormat() != GL30.GL_R32F
            || st.boundStorageTextureLevel[unit] != 0 || st.boundStorageTextureAccess[unit] != GL15.GL_READ_WRITE) {
            st.recordError(GL11.GL_INVALID_OPERATION);
            LOG.error("Fragment depth minimum {} requires a read-write 2D R32F image at level 0, unit {} has texture {} ({})",
                geometry.minimumImage(), unit, image, meta);
            return;
        }
        if (st.minimumFbo == 0) st.minimumFbo = genFramebuffers();
        var pipeline = st.pipeline;
        boolean logic = st.logicOpEnabled;
        boolean blend = pipeline.blendEnabledPerDrawBuffer[0];
        boolean stencil = pipeline.stencilTestEnabled;
        int rgb = pipeline.colorBlendOps[0], alpha = pipeline.alphaBlendOps[0], mask = pipeline.colorWriteMasks[0];
        int source = st.boundFboId;
        try {
            // Image atomics precede late depth and stencil tests, even if those tests reject the color.
            st.minimumSourceFbo = source;
            bindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, st.minimumFbo);
            framebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, image, 0);
            st.logicOpEnabled = pipeline.logicOpEnabled = false;
            pipeline.stencilTestEnabled = false;
            pipeline.blendEnabledPerDrawBuffer[0] = true;
            blendEquationSeparatei(0, GL14.GL_MIN, GL14.GL_MIN);
            pipeline.colorWriteMasks[0] = SDL_GPU_COLORCOMPONENT_R;
            pipeline.markOutputDirty();
            drawGeometryStage(st, geometry, geometry.minimumProgram(), slots, elements, mode);
        } finally {
            frameManager.endRenderPassIfActive(FrameManager.PASS_END_TARGET);
            st.minimumSourceFbo = -1;
            st.logicOpEnabled = pipeline.logicOpEnabled = logic;
            pipeline.stencilTestEnabled = stencil;
            pipeline.blendEnabledPerDrawBuffer[0] = blend;
            pipeline.setBlendOps(0, rgb, alpha);
            pipeline.colorWriteMasks[0] = mask;
            pipeline.markOutputDirty();
            bindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, source);
        }
    }

    private void drawGeometryStage(ContextState st, GeometryProgram geometry, int raster, int slots, long elements, int mode) {
        int owner = st.boundProgram;
        var ownerObject = st.boundProgramObj;
        geometry.syncUniforms(st, pipelineApplier, raster);
        try {
            st.boundProgram = raster;
            st.boundProgramObj = shaderManager.getProgram(raster);
            refreshBoundProgramShaderHandles(raster);
            drawDispatch.setPrimitiveTypeForDraw(st, FormatMap.mapPrimitiveType(mode));
            if (!pipelineApplier.ensureDrawRenderPass(st)) return;
            if (!pipelineApplier.applyPipelineAndState(st)) return;
            long pass = frameManager.getRenderPass();
            if (elements == 0) {
                SDL_DrawGPUPrimitives(pass, slots, 1, 0, 0);
            } else {
                drawDispatch.bindIndexBufferIfChanged(st, pass, elements, SDL_GPU_INDEXELEMENTSIZE_32BIT, 0);
                SDL_DrawGPUIndexedPrimitives(pass, slots, 1, 0, 0, 0);
            }
        } finally {
            st.boundProgram = owner;
            st.boundProgramObj = ownerObject;
            refreshBoundProgramShaderHandles(owner);
        }
    }

    private void readDrawBuffer(ContextState st, int target, long offset, ByteBuffer data) {
        int buffer = st.getBoundBuffer(target);
        int size = data.remaining();
        if (buffer == 0) {
            if (offset == 0) throw new IllegalArgumentException("Missing draw buffer or client pointer");
            MemoryUtilities.memCopy(offset, MemoryUtilities.memAddress(data), size);
            return;
        }
        if (offset < 0 || offset > resourceManager.getBufferSize(buffer) - size)
            throw new IllegalArgumentException("Draw reads outside buffer " + buffer);
        drainMappedWrites(st, buffer);
        // Indirect shadows are invalidated on SSBO binding and writes, independent of allocation flags.
        if (target != GL40.GL_DRAW_INDIRECT_BUFFER
            && (resourceManager.getBufferUsage(buffer) & SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_WRITE) != 0) {
            downloadBufferBlocking(resourceManager.getBufferHandle(buffer), Math.toIntExact(offset), size, data);
        } else {
            getBufferSubData(target, offset, data);
        }
        if (data.position() != size) throw new IllegalStateException("Incomplete draw buffer read for " + buffer);
        data.flip();
    }

    @Override
    public void provokingVertex(int convention) {
        s().firstProvoking = convention == GL32.GL_FIRST_VERTEX_CONVENTION;
    }

    @Override public int primitiveSupport() { return PrimitiveSupport.ANY_RESTART_INDEX; }
    @Override public int fixedProvokingVertex() { return GL32.GL_FIRST_VERTEX_CONVENTION; }
    @Override public boolean vertexIdIncludesBaseVertex() { return !"direct3d12".equalsIgnoreCase(device.getDriverName()); }

    @Override
    public boolean programHasFlatFragmentInputs(int program) {
        final ContextState state = s();
        final ShaderManager.ProgramObject executable = state.boundProgram == program ? state.boundProgramObj : shaderManager.getProgram(program);
        return executable != null && executable.hasFlatFragmentInputs();
    }

    @Override
    public void drawArrays(int mode, int first, int count) {
        drawArrays(mode, first, count, 0);
    }

    private void drawArrays(int mode, int first, int count, int drawId) {
        if (count <= 0) return;
        final ContextState st = s();
        if (hasGeometry(st)) {
            drawGeometry(st, mode, first, count, 0, 0, 1, 0, 0, drawId);
            return;
        }
        if (st.rasterizerDiscard) return;
        final FrameState f = frameManager.frame();
        if (!f.frameActive) {
            f.droppedDrawsThisFrame++;
            return;
        }
        prepareVertexWrites(st);
        stageDrawParameters(st, drawId, true);
        if (mode == GL11.GL_TRIANGLE_FAN && count >= 3) {
            if (!drawDispatch.drawTriangleFanAsTriangleList(st, first, count)) {
                f.droppedDrawsThisFrame++;
                return;
            }
            drawCapture.draw(st, "arraysFan", mode, count, 0, first, 0, 1);
            captureVertexWrites(st, first, count, 1, 0, 0, 0, 0, drawId);
            return;
        }
        drawDispatch.setPrimitiveTypeForDraw(st, FormatMap.mapPrimitiveType(mode));
        if (!pipelineApplier.ensureDrawRenderPass(st, f)) {
            f.droppedDrawsThisFrame++;
            return;
        }
        if (!pipelineApplier.applyPipelineAndState(st, f)) {
            f.droppedDrawsThisFrame++;
            return;
        }
        drawCapture.draw(st, "arrays", mode, count, 0, first, 0, 1);
        SDL_DrawGPUPrimitives(f.renderPass, count, 1, first, 0);
        captureVertexWrites(st, first, count, 1, 0, 0, 0, 0, drawId);
    }

    @Override
    public void drawElements(int mode, int count, int type, long indices) {
        final ContextState st = s();
        if (hasGeometry(st)) {
            drawGeometry(st, mode, 0, count, type, indices, 1, 0, 0, 0);
            return;
        }
        final long rp = prepareIndexedDrawBind(st, mode, type, "drawElements");
        if (rp == 0) return;
        final int firstIndex = (int) (indices / FormatMap.indexElementSize(type));
        drawCapture.draw(st, "elements", mode, count, type, firstIndex, 0, 1);
        drawDispatch.issueIndexedDraw(st, rp, st.currentVao.elementBuffer, type, count, 1, firstIndex, 0, 0);
        captureVertexWrites(st, 0, count, 1, type, indices, 0);
    }

    @Override
    public void drawElementsInstanced(int mode, int count, int type, long indices, int primcount) {
        final ContextState st = s();
        if (hasGeometry(st)) {
            drawGeometry(st, mode, 0, count, type, indices, primcount, 0, 0, 0);
            return;
        }
        final long rp = prepareIndexedDrawBind(st, mode, type, "drawElementsInstanced");
        if (rp == 0) return;
        final int firstIndex = (int) (indices / FormatMap.indexElementSize(type));
        drawCapture.draw(st, "elementsInstanced", mode, count, type, firstIndex, 0, primcount);
        pipelineApplier.bindInstancedConstants(st, rp, primcount);
        drawDispatch.issueIndexedDraw(st, rp, st.currentVao.elementBuffer, type, count, primcount, firstIndex, 0, 0);
        captureVertexWrites(st, 0, count, primcount, type, indices, 0);
    }

    @Override
    public void drawElementsInstancedBaseVertexBaseInstance(int mode, int count, int type, long indices, int instances, int baseVertex, int baseInstance) {
        if (count <= 0 || instances <= 0) return;
        final ContextState st = s();
        if (hasGeometry(st)) {
            drawGeometry(st, mode, 0, count, type, indices, instances, baseVertex, baseInstance, 0);
            return;
        }
        final long pass = prepareIndexedDrawBind(st, mode, type, "drawElementsInstancedBaseVertexBaseInstance");
        if (pass == 0) return;
        final int firstIndex = Math.toIntExact(indices / FormatMap.indexElementSize(type));
        drawCapture.draw(st, "elementsInstancedBaseVertexBaseInstance", mode, count, type, firstIndex, baseVertex, instances);
        pipelineApplier.bindInstancedConstants(st, pass, Math.addExact(instances, baseInstance));
        drawDispatch.issueIndexedDraw(st, pass, st.currentVao.elementBuffer, type, count, instances, firstIndex, baseVertex, baseInstance);
        captureVertexWrites(st, 0, count, instances, type, indices, baseVertex, baseInstance, 0);
    }

    @Override
    public void drawElementsBaseVertex(int mode, int count, int type, long indices, int baseVertex) {
        final ContextState st = s();
        if (hasGeometry(st)) {
            drawGeometry(st, mode, 0, count, type, indices, 1, baseVertex, 0, 0);
            return;
        }
        final long rp = prepareIndexedDrawBind(st, mode, type, "drawElementsBaseVertex");
        if (rp == 0) return;
        final int firstIndex = (int) (indices / FormatMap.indexElementSize(type));
        drawCapture.draw(st, "elementsBaseVertex", mode, count, type, firstIndex, baseVertex, 1);
        drawDispatch.issueIndexedDraw(st, rp, st.currentVao.elementBuffer, type, count, 1, firstIndex, baseVertex, 0);
        captureVertexWrites(st, 0, count, 1, type, indices, baseVertex);
    }

    private long prepareIndexedDrawBind(ContextState st, int mode, int type, String opName) {
        if (st.rasterizerDiscard) return 0;
        prepareVertexWrites(st);
        stageDrawParameters(st, 0, false);
        if (!drawDispatch.prepareIndexedDraw(st, mode, type)) return 0;
        final int ebo = st.currentVao.elementBuffer;
        final long eboHandle = resourceManager.getBufferHandle(ebo);
        if (eboHandle == 0) {
            LOG.warn("{}: EBO {} has no GPU handle, skipping draw", opName, ebo);
            return 0;
        }
        final long rp = frameManager.getRenderPass();
        drawDispatch.bindIndexBufferIfChanged(st, rp, eboHandle, FormatMap.mapIndexElementSize(type), 0);
        return rp;
    }

    @Override
    public void multiDrawElementsBaseVertex(int mode, long pCount, int type, long pIndices, int drawcount, long pBaseVertex) {
        if (drawcount <= 0) return;
        final ContextState st = s();
        if (hasGeometry(st)) {
            for (int i = 0; i < drawcount; i++) {
                long offset = (long) i * Integer.BYTES;
                drawGeometry(st, mode, 0, MemoryUtilities.memGetInt(pCount + offset), type,
                    MemoryUtilities.memGetAddress(pIndices + (long) i * Pointer.POINTER_SIZE), 1,
                    MemoryUtilities.memGetInt(pBaseVertex + offset), 0, i);
            }
            return;
        }
        final long rp = prepareIndexedDrawBind(st, mode, type, "multiDrawElementsBaseVertex");
        if (rp == 0) return;
        final int elementSize = FormatMap.indexElementSize(type);
        final int ebo = st.currentVao.elementBuffer;
        final boolean replay = st.boundProgramObj != null && st.boundProgramObj.vertexWriteReplay != null;
        for (int i = 0; i < drawcount; i++) {
            final long offset = (long) i * Integer.BYTES;
            final int count = MemoryUtilities.memGetInt(pCount + offset);
            if (count <= 0) continue;
            final long indices = MemoryUtilities.memGetAddress(pIndices + (long) i * Pointer.POINTER_SIZE);
            final int firstIndex = (int) (indices / elementSize);
            final int baseVertex = MemoryUtilities.memGetInt(pBaseVertex + offset);
            if (i > 0 && stageDrawParameters(st, i, false)) pipelineApplier.pushUniforms(rp, st);
            drawCapture.draw(st, "multiElementsBaseVertex", mode, count, type, firstIndex, baseVertex, 1);
            drawDispatch.issueIndexedDraw(st, rp, ebo, type, count, 1, firstIndex, baseVertex, 0);
            if (replay) vertexWriteReplayer.capture(st, 0, count, 1, type, indices, baseVertex, 0, i);
        }
        if (replay) finishVertexWrites();
    }

    @Override
    public void multiDrawElementsIndirect(int mode, int type, long indirect, int drawcount, int stride) {
        final ContextState cs = s();
        if (drawcount == 0) return;
        if (drawcount < 0 || stride < 0 || (stride & 3) != 0 || indirect < 0 || (indirect & 3) != 0) {
            cs.recordError(GL11.GL_INVALID_VALUE);
            return;
        }
        if (hasGeometry(cs)) {
            drawGeometryIndirect(cs, mode, type, indirect, drawcount, stride);
            return;
        }
        long sdlIndirectDrawToken1 = RenderProfiling.beginCpu(Z_SDL_INDIRECT_DRAW);
        ByteBuffer replayCommands = null;
        try {
            final ContextState st = cs;
            final long indirectHandle = resourceManager.getBufferHandle(st.boundIndirectBuffer);
            if (indirectHandle == 0) {
                LOG.warn("multiDrawElementsIndirect: indirect buffer {} has no GPU handle", st.boundIndirectBuffer);
                return;
            }
            final int commandBytes = 5 * Integer.BYTES;
            final int spacing = stride == 0 ? commandBytes : stride;
            final long bytes = (long) (drawcount - 1) * spacing + commandBytes;
            if (indirect > resourceManager.getBufferSize(st.boundIndirectBuffer) - bytes) {
                st.recordError(GL11.GL_INVALID_OPERATION);
                return;
            }
            if (st.boundProgramObj != null && st.boundProgramObj.vertexWriteReplay != null
                && !st.rasterizerDiscard && frameManager.isFrameActive()) {
                // Resolve command writes before opening a render pass. GPU-only stores can require a copy pass.
                long token = RenderProfiling.beginCpu(Z_SDL_REPLAY_COMMANDS);
                try {
                    replayCommands = MemoryUtilities.memAlloc(Math.toIntExact(bytes));
                    readDrawBuffer(st, GL40.GL_DRAW_INDIRECT_BUFFER, indirect, replayCommands);
                } finally {
                    RenderProfiling.endCpu(token);
                }
            }
            final long rp = prepareIndexedDrawBind(st, mode, type, "multiDrawElementsIndirect");
            if (rp == 0) return;
            if (cs.primitiveRestartEnabled) {
                LOG.warn("multiDrawElementsIndirect with primitive restart is not supported on the SDL backend; "
                    + "sentinel indices in the EBO will be drawn as regular indices.");
            }
            final boolean drawParameters = st.boundProgramObj != null && st.boundProgramObj.drawParametersOffset >= 0;
            final boolean split = drawcount > 1 && (spacing != commandBytes || drawParameters && !device.hasMultiDrawIndirect());
            drawCapture.indirect(st, mode, type, indirect, drawcount, stride, split ? drawcount : 1);
            if (!split) {
                SDL_DrawGPUIndexedPrimitivesIndirect(rp, indirectHandle, (int) indirect, drawcount);
            } else {
                // SDL fixes the stride at sizeof(SDL_GPUIndexedIndirectDrawCommand). Keep commands on the GPU.
                for (int i = 0; i < drawcount; i++) {
                    if (i > 0 && stageDrawParameters(st, i, false)) pipelineApplier.pushUniforms(rp, st);
                    SDL_DrawGPUIndexedPrimitivesIndirect(rp, indirectHandle, (int) (indirect + (long) i * spacing), 1);
                }
            }
            st.frameUses.add(indirectHandle);
            if (replayCommands != null) {
                vertexWriteReplayer.captureIndexedIndirect(st, type, replayCommands, drawcount, spacing);
                finishVertexWrites();
            }
        } finally {
            if (replayCommands != null) MemoryUtilities.memFree(replayCommands);
            RenderProfiling.endCpu(sdlIndirectDrawToken1);
        }
    }

    @Override
    public void drawBuffer(int mode) {
        if (mode == GL11.GL_NONE || classifyDrawBuffer(mode) >= 0) drawBuffers(mode);
    }

    @Override
    public void dispatchCompute(int numGroupsX, int numGroupsY, int numGroupsZ) {
        final ContextState st = s();
        computeBinder.executeComputeDispatch(st, numGroupsX, numGroupsY, numGroupsZ, 0L, false);
        if (numGroupsX > 0 && numGroupsY > 0 && numGroupsZ > 0) invalidateComputeBufferWrites(st);
    }

    @Override
    public void dispatchComputeIndirect(long offset) {
        final int indirectGlId = getBoundBuffer(GL43.GL_DISPATCH_INDIRECT_BUFFER);
        if (indirectGlId == 0) return;
        final long indirectHandle = resourceManager.getBufferHandle(indirectGlId);
        if (indirectHandle == 0) return;
        final ContextState st = s();
        computeBinder.executeComputeDispatch(st, 0, 0, 0, indirectHandle, true, (int) offset);
        invalidateComputeBufferWrites(st);
        st.frameUses.add(indirectHandle);
    }

    private void invalidateComputeBufferWrites(ContextState st) {
        final ShaderManager.ProgramObject program = st.boundProgramObj;
        if (!frameManager.isFrameActive() || program == null || !program.linked || program.sdlComputePipeline == 0) return;
        for (int slot : program.computeBindingMap.rwSsboGlSlots()) {
            final int buffer = st.boundSsboByIndex[slot];
            if (buffer == 0) continue;
            resourceManager.dropShadows(buffer);
            onBufferContentsWritten(buffer);
        }
    }

    public void beginComputeDispatchBatch() {
        s().computeBatchRequested = true;
    }

    public void endComputeDispatchBatch() {
        final ContextState st = s();
        st.computeBatchRequested = false;
        computeBinder.endBatchPassIfOpen(st);
    }

    @Override
    public void copyBufferSubData(int readTarget, int writeTarget, long readOffset, long writeOffset, long size) {
        final int srcGlId = getBoundBuffer(readTarget);
        final int dstGlId = getBoundBuffer(writeTarget);
        if (srcGlId == 0 || dstGlId == 0 || size <= 0) return;
        final long srcSize = resourceManager.getBufferSize(srcGlId);
        final long dstSize = resourceManager.getBufferSize(dstGlId);
        if (readOffset < 0 || writeOffset < 0 || (srcSize > 0 && (readOffset > srcSize || size > srcSize - readOffset)) || (dstSize > 0 && (writeOffset > dstSize || size > dstSize - writeOffset))) {
            warnInvalidBufferOp("glCopyBufferSubData out of range", dstGlId);
            return;
        }
        resourceManager.dropShadows(dstGlId);
        onBufferContentsWritten(dstGlId);

        final ContextState cs = s();
        drainMappedWrites(cs, srcGlId);
        drainMappedWrites(cs, dstGlId);
        final long srcHandle = resourceManager.getBufferHandle(srcGlId);
        final long dstHandle = resourceManager.getBufferHandle(dstGlId);
        final PersistentMapping dstMapping = resourceManager.getPersistentMapping(dstGlId);
        final ByteBuffer dstShadow = resourceManager.getUboShadow(dstGlId);
        if (srcHandle == 0) {
            ByteBuffer source = resourceManager.getUboShadow(srcGlId);
            long start = readOffset;
            if (source == null) {
                final PersistentMapping mapped = resourceManager.getPersistentMapping(srcGlId);
                if (mapped == null || !mapped.covers(readOffset, size)) {
                    LOG.warn("copyBufferSubData: source {} has no store covering the copy", srcGlId);
                    return;
                }
                source = mapped.staging.duplicate().clear();
                start = mapped.stagingIndex(readOffset);
            }
            final ByteBuffer bytes = source.slice((int) start, (int) size);
            if (dstShadow != null) {
                dstShadow.put((int) writeOffset, bytes, 0, bytes.remaining());
                cs.uboRangeGen++;
            } else if (dstHandle != 0) {
                writeStore(cs, bytes, dstHandle, writeOffset, false);
            } else if (dstMapping == null || !dstMapping.covers(writeOffset, size)) {
                LOG.warn("copyBufferSubData: destination {} has no store covering the copy", dstGlId);
                return;
            }
            mirrorMappedDestination(dstMapping, writeOffset, bytes);
            return;
        }
        if (dstShadow != null) {
            final ByteBuffer bytes = dstShadow.slice((int) writeOffset, (int) size);
            downloadBufferBlocking(srcHandle, (int) readOffset, (int) size, bytes);
            if (bytes.hasRemaining()) return;
            mirrorMappedDestination(dstMapping, writeOffset, bytes.flip());
            cs.uboRangeGen++;
            return;
        }
        if (dstHandle == 0) {
            LOG.warn("copyBufferSubData: destination {} has no GPU store", dstGlId);
            return;
        }
        if (cs.deferUploads && !cs.frameUses.contains(srcHandle) && !cs.frameUses.contains(dstHandle)) {
            noteTransferUse(cs, srcHandle);
            noteTransferUse(cs, dstHandle);
            enqueueUpload(TransferThread.GpuCopyUpload.acquire(srcHandle, dstHandle, readOffset, writeOffset, size, TransferThread.nextSeq()));
            wakeTransferThread();
            refreshMappedDestination(dstMapping, dstHandle, writeOffset, size);
            return;
        }
        if (frameManager.getCommandBuffer() == 0) {
            FrameManager.warnDroppedOutsideFrame("copyBufferSubData");
            return;
        }
        final long cp = frameManager.ensureCopyPass();
        if (cp == 0) return;
        if (resourceManager.getBufferGlUsage(dstGlId) == GL15.GL_STREAM_READ
            && !isBoundAsSsbo(cs, dstGlId)) {
            readbackShadows.scheduleDownload(cp, srcHandle, readOffset, dstGlId, writeOffset, size);
        }
        try (var stack = MemoryStack.stackPush()) {
            final SDL_GPUBufferLocation src = SDL_GPUBufferLocation.calloc(stack).buffer(srcHandle).offset((int) readOffset);
            final SDL_GPUBufferLocation dst = SDL_GPUBufferLocation.calloc(stack).buffer(dstHandle).offset((int) writeOffset);
            SDL_CopyGPUBufferToBuffer(cp, src, dst, (int) size, false);
            cs.frameUses.add(srcHandle);
            cs.frameUses.add(dstHandle);
        }
        refreshMappedDestination(dstMapping, dstHandle, writeOffset, size);
    }

    private static void mirrorMappedDestination(PersistentMapping mapping, long writeOffset, ByteBuffer bytes) {
        if (mapping == null) return;
        final long first = Math.max(writeOffset, mapping.offset);
        final long end = Math.min(writeOffset + bytes.remaining(), mapping.offset + mapping.length);
        if (first < end) mapping.staging.duplicate().clear().put((int) mapping.stagingIndex(first),
            bytes, bytes.position() + (int) (first - writeOffset), (int) (end - first));
    }

    private void refreshMappedDestination(PersistentMapping mapping, long handle, long writeOffset, long size) {
        if (mapping == null) return;
        final long first = Math.max(writeOffset, mapping.offset);
        final long end = Math.min(writeOffset + size, mapping.offset + mapping.length);
        if (first < end) {
            final ByteBuffer dst = mapping.staging.duplicate().clear().slice((int) mapping.stagingIndex(first), (int) (end - first));
            downloadBufferBlocking(handle, (int) first, dst.remaining(), dst);
        }
    }

    @Override
    public int genTextures() {
        return resourceManager.genTexture();
    }

    @Override
    public void genTextures(IntBuffer textures) {
        for (int i = 0; i < textures.remaining(); i++) {
            textures.put(textures.position() + i, resourceManager.genTexture());
        }
    }

    @Override
    public void deleteTextures(int texture) {
        textureOps.clearPendingMipGen(texture);
        fboClearTracker.scrubPendingClearsForTexture(s(), texture);
        resourceManager.deleteTexture(texture);
        for (ContextState state : registeredStates.snapshot()) state.forgetTexture(texture);
        sampledViews.parametersChanged(texture);
    }

    /**
     * Captured vertex-write replays name textures by GL id, which a delete or reallocation would make mean something else.
     */
    private void flushVertexWritesBeforeTextureChange() {
        if (vertexWriteReplayer.hasPending()) frameManager.endRenderPassIfActive(FrameManager.PASS_END_COMPUTE);
    }


    @Override
    public void bindTexture(int target, int texture) {
        if (isProxyTarget(target)) return;
        resourceManager.recordTextureTarget(texture, target);
        final ContextState st = s();
        st.bindTexture(st.activeTextureUnit, target, texture);
    }

    @Override
    public void texBuffer(int target, int internalFormat, int buffer) {
        if (target != GL31.GL_TEXTURE_BUFFER) throw new IllegalArgumentException("Invalid glTexBuffer target " + target);
        resourceManager.attachTextureBuffer(boundTextureFor(s(), target), internalFormat, buffer);
    }

    @Override
    public void activeTexture(int texture) {
        final ContextState st = s();
        st.activeTextureUnit = texture - GL13.GL_TEXTURE0;
    }

    static boolean isProxyTarget(int target) {
        return TextureInfoCache.isProxyTarget(target);
    }

    public static ProxyTexture createProxyTexture() {
        return new ProxyTexture(MAX_TEXTURE_SIZE, MAX_3D_TEXTURE_SIZE, MAX_CUBE_MAP_TEXTURE_SIZE, MAX_ARRAY_TEXTURE_LAYERS);
    }

    public static int proxyLevelSize(int base, int level) {
        return ProxyTexture.mipLevelSize(base, level);
    }

    private void recordProxyTexImage(ContextState st, int target, int level, int internalFormat, int width, int height, int depth) {
        st.proxyTexture.record(target, level, internalFormat, width, height, depth, resourceManager.isMappableTextureFormat(internalFormat));
    }

    private static boolean isCubeFace(int target) {
        return target >= GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_X && target <= GL13.GL_TEXTURE_CUBE_MAP_NEGATIVE_Z;
    }

    private static int boundTextureFor(ContextState st, int target) {
        return st.boundTexture(st.activeTextureUnit, target);
    }

    private int requestedMipLevels(int glId, int width, int height) {
        return Math.max(1, Math.min(resourceManager.getOrCreateTexSamplerState(glId).maxLevel + 1, PixelOps.defaultMipLevels(width, height)));
    }

    private int fullMipLevels(int glId, int width, int height) {
        final ResourceManager.TextureMeta meta = resourceManager.getTextureMeta(glId);
        final int depth = meta != null && meta.glTarget() == GL12.GL_TEXTURE_3D ? meta.depth() : 1;
        final int full = PixelOps.defaultMipLevels(Math.max(depth, width), meta != null && meta.glTarget() == GL30.GL_TEXTURE_1D_ARRAY ? 1 : height);
        final int maxLevel = resourceManager.getOrCreateTexSamplerState(glId).maxLevel;
        return maxLevel >= 0 ? Math.min(full, maxLevel + 1) : full;
    }

    private boolean growForLevel(int glId, int level) {
        final ResourceManager.TextureMeta meta = resourceManager.getTextureMeta(glId);
        final int wanted = meta != null
            ? Math.max(level + 1, fullMipLevels(glId, meta.width(), meta.height()))
            : level + 1;
        return resourceManager.ensureTextureLevels(glId, wanted);
    }

    private boolean defineMipImage(ContextState st, int texture, int target, int level, int internalFormat,
                                   int width, int height, int depth, int format, boolean mipmapped) {
        if (level < 0 || level >= Integer.SIZE - 1) return false;
        textureOps.finishPendingMipGen(texture);
        boolean face = isCubeFace(target);
        int storageTarget = face ? GL13.GL_TEXTURE_CUBE_MAP : target;
        long previous = resourceManager.getTextureHandle(texture);
        if (level == 0 || previous == 0) {
            int w = ProxyTexture.levelZeroEquivalentSize(width, level);
            int h = target == GL11.GL_TEXTURE_1D || target == GL30.GL_TEXTURE_1D_ARRAY ? height : ProxyTexture.levelZeroEquivalentSize(height, level);
            int d = target == GL12.GL_TEXTURE_3D ? ProxyTexture.levelZeroEquivalentSize(depth, level) : face ? 6 : depth;
            if (w == 0 || h == 0 || d == 0) return false;
            ensureLevel0Storage(st, texture, storageTarget, internalFormat, w, h, d, format, mipmapped);
        }
        TextureSamplerState state = resourceManager.getOrCreateTexSamplerState(texture);
        if (previous != resourceManager.getTextureHandle(texture)) state.definedImageLevels = 0;
        if (level > 0 && !growForLevel(texture, level)) return false;
        state.definedImageLevels |= 1 << level;
        return resourceManager.getTextureHandle(texture) != 0;
    }

    private void ensureLevel0Storage(ContextState st, int glId, int target, int internalFormat, int width, int height, int depth, int format, boolean mipmapped) {
        final boolean bgraSwizzle = format == GL12.GL_BGRA && (internalFormat == GL11.GL_RGBA || internalFormat == GL11.GL_RGBA8);
        final int targetSdlFormat = bgraSwizzle
            ? SDLGPU.SDL_GPU_TEXTUREFORMAT_B8G8R8A8_UNORM
            : resourceManager.mapTextureFormat(internalFormat);
        int mipHeight = target == GL30.GL_TEXTURE_1D_ARRAY ? 1 : height;
        int numLevels = mipmapped ? requestedMipLevels(glId, width, mipHeight) : 1;
        if (PixelOps.isDepthStencilFormat(targetSdlFormat) && !resourceManager.copiesStencilMipPlane()) {
            numLevels = PixelOps.defaultMipLevels(width, mipHeight);
        }
        if (canReuseTexture(resourceManager.getTextureMeta(glId), resourceManager.getTextureHandle(glId),
            target, internalFormat, targetSdlFormat, width, height, depth, numLevels)) {
            return;
        }
        textureOps.releaseTextureForRealloc(st, glId);
        if (bgraSwizzle) {
            resourceManager.createTextureWithSdlFormat(glId, target, SDLGPU.SDL_GPU_TEXTUREFORMAT_B8G8R8A8_UNORM, internalFormat, width, height, depth, numLevels);
        } else {
            resourceManager.createTexture(glId, target, internalFormat, width, height, depth, numLevels);
        }
        resourceManager.refreshTextureReferences(glId);
    }

    private boolean dropStorageIfEmpty(ContextState st, int glId, int level, int width, int height, int depth) {
        if (width > 0 && height > 0 && depth > 0) return false;
        if (level == 0) {
            textureOps.releaseTextureForRealloc(st, glId);
            resourceManager.refreshTextureReferences(glId);
        }
        return true;
    }

    private static boolean canReuseTexture(ResourceManager.TextureMeta m, long handle, int target, int glFormat, int sdlFormat, int w, int h, int d, int levels) {
        return m != null
            && handle != 0
            && m.width() == w
            && m.height() == h
            && m.depth() == d
            && m.levels() >= levels
            && m.glTarget() == target
            && m.glFormat() == glFormat
            && m.sdlFormat() == sdlFormat;
    }

    @Override
    public void texImage2D(int target, int level, int internalFormat, int width, int height, int border, int format, int type, ByteBuffer pixels) {
        final ContextState st = s();
        if (isProxyTarget(target)) {
            recordProxyTexImage(st, target, level, internalFormat, width, height, 1);
            return;
        }
        final int glId = boundTextureFor(st, target);
        if (glId == 0 || dropStorageIfEmpty(st, glId, level, width, height, 1)) return;

        if (!defineMipImage(st, glId, target, level, internalFormat, width, height, 1, format, true)) return;

        texSubImage2D(target, level, 0, 0, width, height, format, type, pixels);
    }

    @Override
    public void texImage2D(int target, int level, int internalFormat, int width, int height, int border, int format, int type, DoubleBuffer pixels) {
        texImage2D(target, level, internalFormat, width, height, border, format, type, pixels != null ? MemoryUtilities.memByteBuffer(pixels) : (ByteBuffer) null);
    }

    @Override
    public void texImage2D(int target, int level, int internalFormat, int width, int height, int border, int format, int type, FloatBuffer pixels) {
        texImage2D(target, level, internalFormat, width, height, border, format, type, pixels != null ? MemoryUtilities.memByteBuffer(pixels) : (ByteBuffer) null);
    }

    @Override
    public void texImage2D(int target, int level, int internalFormat, int width, int height, int border, int format, int type, IntBuffer pixels) {
        texImage2D(target, level, internalFormat, width, height, border, format, type, pixels != null ? MemoryUtilities.memByteBuffer(pixels) : (ByteBuffer) null);
    }

    @Override
    public void texImage3D(int target, int level, int internalFormat, int width, int height, int depth, int border, int format, int type, ByteBuffer pixels) {
        final ContextState st = s();
        if (isProxyTarget(target)) {
            recordProxyTexImage(st, target, level, internalFormat, width, height, depth);
            return;
        }
        final int glId = boundTextureFor(st, target);
        if (glId == 0 || dropStorageIfEmpty(st, glId, level, width, height, depth)) return;

        if (!defineMipImage(st, glId, target, level, internalFormat, width, height, depth, format, false)) return;
        if (pixels == null) return;
        if (target == GL30.GL_TEXTURE_2D_ARRAY) {
            textureSubImage3D(glId, level, 0, 0, 0, width, height, depth, format, type, pixels);
            return;
        }
        final long texHandle = resourceManager.getTextureHandle(glId);
        if (texHandle == 0 || frameManager.getCommandBuffer() == 0) return;
        final ResourceManager.TextureMeta meta = resourceManager.getTextureMeta(glId);
        fboClearTracker.resolvePendingClearBeforeUpload(st, texHandle, meta, level, 0, 0, width, height);
        final long cp = frameManager.ensureCopyPass();
        if (cp == 0) return;
        final ByteBuffer prepped = st.pixelUploads.prepare(format, type, meta, pixels, width, height, depth, true, st.pixelStore);
        try {
            resourceManager.uploadToTexture3D(cp, prepped, texHandle, 0, 0, 0, width, height, depth, level);
        } finally {
            st.pixelUploads.release(prepped, pixels);
        }
        textureOps.trackMipUploadForTexture(glId, level, meta.levels());
    }

    @Override
    public void texImage3D(int target, int level, int internalFormat, int width, int height, int depth, int border, int format, int type, IntBuffer pixels) {
        texImage3D(target, level, internalFormat, width, height, depth, border, format, type, pixels != null ? MemoryUtilities.memByteBuffer(pixels) : (ByteBuffer) null);
    }

    @Override
    public void texImage1D(int target, int level, int internalFormat, int width, int border, int format, int type, ByteBuffer pixels) {
        final ContextState st = s();
        if (isProxyTarget(target)) {
            recordProxyTexImage(st, target, level, internalFormat, width, 1, 1);
            return;
        }
        final int glId = boundTextureFor(st, target);
        if (glId == 0 || dropStorageIfEmpty(st, glId, level, width, 1, 1)) return;

        if (!defineMipImage(st, glId, target, level, internalFormat, width, 1, 1, format, false)) return;
        texSubImage1D(target, level, 0, width, format, type, pixels);
    }

    @Override
    public void texImage1D(int target, int level, int internalFormat, int width, int border, int format, int type, long pixelBufferOffset) {
        texImage1D(target, level, internalFormat, width, border, format, type,
            pixelUnpackSource(target, pixelBufferOffset, width, 1, 1, format, type));
    }

    @Override
    public void texImage2D(int target, int level, int internalFormat, int width, int height, int border, int format, int type, long pixelBufferOffset) {
        texImage2D(target, level, internalFormat, width, height, border, format, type,
            pixelUnpackSource(target, pixelBufferOffset, width, height, 1, format, type));
    }

    @Override
    public void texImage3D(int target, int level, int internalFormat, int width, int height, int depth, int border, int format, int type, long pixelBufferOffset) {
        texImage3D(target, level, internalFormat, width, height, depth, border, format, type,
            pixelUnpackSource(target, pixelBufferOffset, width, height, depth, format, type));
    }

    @Override
    public void texSubImage1D(int target, int level, int xoffset, int width, int format, int type, ByteBuffer pixels) {
        texSubImage2D(target, level, xoffset, 0, width, 1, format, type, pixels);
    }

    @Override
    public void texSubImage1D(int target, int level, int xoffset, int width, int format, int type, long pboOffset) {
        texSubImage2D(target, level, xoffset, 0, width, 1, format, type, pboOffset);
    }

    @Override
    public void texSubImage2D(int target, int level, int xoffset, int yoffset, int width, int height, int format, int type, ByteBuffer pixels) {
        if (isCubeFace(target)) {
            uploadTextureSlices(boundTextureFor(s(), target), level, xoffset, yoffset, target - GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_X,
                width, height, 1, format, type, pixels, false);
            return;
        }
        if (target == GL30.GL_TEXTURE_1D_ARRAY) {
            textureSubImage3D(boundTextureFor(s(), target), level, xoffset, 0, yoffset, width, 1, height, format, type, pixels);
            return;
        }
        final ContextState st = s();
        final int glId = boundTextureFor(st, target);
        if (glId == 0 || pixels == null) return;
        textureOps.uploadTextureRegion(st, glId, resourceManager.getTextureMeta(glId), resourceManager.getTextureHandle(glId), pixels, xoffset, yoffset, width, height, level, format, type);
    }

    @Override
    public void texSubImage2D(int target, int level, int xoffset, int yoffset, int width, int height, int format, int type, IntBuffer pixels) {
        if (pixels != null)
            texSubImage2D(target, level, xoffset, yoffset, width, height, format, type, MemoryUtilities.memByteBuffer(pixels));
    }

    @Override
    public void texSubImage2D(int target, int level, int xoffset, int yoffset, int width, int height, int format, int type, long pboOffset) {
        texSubImage2D(target, level, xoffset, yoffset, width, height, format, type,
            pixelUnpackSource(target, pboOffset, width, height, 1, format, type));
    }

    private ByteBuffer pixelUnpackSource(int target, long pboOffset, int width, int height, int depth, int format, int type) {
        final ContextState st = s();
        if (boundTextureFor(st, target) == 0 || width <= 0 || height <= 0 || depth <= 0) return null;
        if (st.boundPixelUnpackBuffer == 0) {
            if (pboOffset == 0) return null;
            throw new IllegalStateException("A pixel unpack offset requires a bound GL_PIXEL_UNPACK_BUFFER");
        }
        final boolean volume = target == GL12.GL_TEXTURE_3D || target == GL30.GL_TEXTURE_2D_ARRAY;
        final int size = PixelOps.unpackedBytes(width, height, depth, format, type, volume, st.pixelStore);
        final long capacity = resourceManager.getBufferSize(st.boundPixelUnpackBuffer);
        if (pboOffset < 0 || pboOffset > capacity - size) throw new IllegalArgumentException("Pixel unpack exceeds buffer storage");
        final ByteBuffer bytes = st.pixelUploads.unpackBuffer(size);
        getBufferSubData(GL21.GL_PIXEL_UNPACK_BUFFER, pboOffset, bytes);
        if (bytes.hasRemaining()) throw new IllegalStateException("Incomplete pixel unpack read from buffer " + st.boundPixelUnpackBuffer);
        return bytes.flip();
    }

    @Override
    public TextureStaging beginTextureStaging(int level, int x, int y, int width, int height) {
        final int glId = boundTextureFor(s(), GL11.GL_TEXTURE_2D);
        if (glId == 0) return null;
        final ResourceManager.TextureMeta meta = resourceManager.getTextureMeta(glId);
        if (meta == null || level >= meta.levels() || meta.glFormat() == GL30.GL_RGB16F
            || meta.glFormat() == GL30.GL_RG16 || meta.glFormat() == GL33.GL_RGB10_A2UI) return null;
        final long texHandle = resourceManager.getTextureHandle(glId);
        if (texHandle == 0 || frameManager.getCommandBuffer() == 0) return null;
        return resourceManager.beginTextureStaging(glId, texHandle, PixelOps.isBgraSdlFormat(meta.sdlFormat()), level, x, y, width, height);
    }

    @Override
    public boolean commitTextureStaging(TextureStaging staging) {
        final ResourceManager.TextureStagingRegion region = (ResourceManager.TextureStagingRegion) staging;
        final ContextState st = s();
        final ResourceManager.TextureMeta meta = resourceManager.getTextureMeta(region.glId());
        final boolean clearResolved = fboClearTracker.resolvePendingClearBeforeUpload(st, region.texHandle(), meta, region.level(), region.x(), region.y(), region.width(), region.height());
        final boolean defer = !clearResolved && resourceManager.shouldDeferTextureUpload(st, region.glId(), region.texHandle());
        if (!defer || !resourceManager.commitTextureStagingDeferred(st, region)) {
            final long cp = frameManager.ensureCopyPass();
            if (cp == 0) {
                resourceManager.abandonTextureStaging(region);
                return false;
            }
            resourceManager.commitTextureStagingInline(cp, region);
        }
        if (meta != null) textureOps.trackMipUploadForTexture(region.glId(), region.level(), meta.levels());
        return true;
    }

    @Override
    public void abandonTextureStaging(TextureStaging staging) {
        resourceManager.abandonTextureStaging((ResourceManager.TextureStagingRegion) staging);
    }

    @Override
    public void copyTexSubImage2D(int target, int level, int xoffset, int yoffset, int x, int y, int width, int height) {
        final ContextState cs = s();
        textureOps.copyTexSubImageImpl(cs, attachmentClear, packedCopy, boundTextureFor(cs, target), level, xoffset, yoffset, x, y, width, height);
    }

    @Override
    public void copyTexImage2D(int target, int level, int internalFormat, int x, int y, int width, int height, int border) {
        final ContextState cs = s();
        int format = resourceManager.mapTextureFormat(internalFormat);
        if (!PixelOps.isDepthFormat(format) && !TextureOps.validColorCopy(resourceManager.getFbo(cs.boundReadFboId),
                textureOps.colorReadBufferIndex(cs, cs.boundReadFboId), internalFormat, format)) {
            cs.recordError(GL11.GL_INVALID_OPERATION);
            return;
        }
        final int destGlId = boundTextureFor(cs, target);
        if (destGlId == 0 || dropStorageIfEmpty(cs, destGlId, level, width, height, 1)) return;

        if (!defineMipImage(cs, destGlId, target, level, internalFormat, width, height, 1, GL11.GL_NONE, true)) return;

        textureOps.copyTexSubImageImpl(cs, attachmentClear, packedCopy, destGlId, level, 0, 0, x, y, width, height);
    }

    @Override
    public void texParameteri(int target, int pname, int param) {
        final ContextState cs = s();
        textureOps.texParameteri(cs, pname, param, boundTextureFor(cs, target));
    }

    @Override
    public void texParameterf(int target, int pname, float param) {
        final ContextState cs = s();
        textureOps.texParameterf(cs, pname, param, boundTextureFor(cs, target));
    }

    @Override
    public void texParameteriv(int target, int pname, IntBuffer params) {
        if (params != null && params.remaining() > 0) texParameteri(target, pname, params.get(0));
    }

    @Override
    public void texParameterfv(int target, int pname, FloatBuffer params) {
        if (params != null && params.remaining() > 0) texParameterf(target, pname, params.get(params.position()));
    }

    @Override
    public int getTexParameteri(int target, int pname) {
        final ContextState cs = s();
        return getTextureParameteri(boundTextureFor(cs, target), target, pname);
    }

    @Override
    public float getTexParameterf(int target, int pname) {
        final ContextState cs = s();
        return getTextureParameterf(boundTextureFor(cs, target), target, pname);
    }

    @Override
    public int getTexLevelParameteri(int target, int level, int pname) {
        final ContextState cs = s();
        if (isProxyTarget(target)) {
            return cs.proxyTexture.levelParameter(target, level, pname);
        }
        return getTextureLevelParameteri(boundTextureFor(cs, target), level, pname);
    }

    @Override
    public void generateMipmap(int target) {
        generateTextureMipmap(boundTextureFor(s(), target));
    }

    @Override
    public void pixelStorei(int pname, int param) {
        final ContextState.PixelStoreState ps = s().pixelStore;
        switch (pname) {
            case GL11.GL_UNPACK_ALIGNMENT -> {
                if (param == 1 || param == 2 || param == 4 || param == 8) ps.unpackAlignment = param;
            }
            case GL11.GL_PACK_ALIGNMENT -> {
                if (param == 1 || param == 2 || param == 4 || param == 8) ps.packAlignment = param;
            }
            case GL11.GL_PACK_ROW_LENGTH -> {
                if (param >= 0) ps.packRowLength = param;
            }
            case GL11.GL_PACK_SKIP_PIXELS -> {
                if (param >= 0) ps.packSkipPixels = param;
            }
            case GL11.GL_PACK_SKIP_ROWS -> {
                if (param >= 0) ps.packSkipRows = param;
            }
            case GL11.GL_PACK_SWAP_BYTES -> ps.packSwapBytes = param != 0;
            case GL11.GL_UNPACK_ROW_LENGTH -> { if (param >= 0) ps.unpackRowLength = param; }
            case GL11.GL_UNPACK_SKIP_PIXELS -> { if (param >= 0) ps.unpackSkipPixels = param; }
            case GL11.GL_UNPACK_SKIP_ROWS -> { if (param >= 0) ps.unpackSkipRows = param; }
            case GL12.GL_PACK_IMAGE_HEIGHT -> { if (param >= 0) ps.packImageHeight = param; }
            case GL12.GL_PACK_SKIP_IMAGES -> { if (param >= 0) ps.packSkipImages = param; }
            case GL12.GL_UNPACK_IMAGE_HEIGHT -> { if (param >= 0) ps.unpackImageHeight = param; }
            case GL12.GL_UNPACK_SKIP_IMAGES -> { if (param >= 0) ps.unpackSkipImages = param; }
            case GL11.GL_UNPACK_SWAP_BYTES -> ps.unpackSwapBytes = param != 0;
            default -> { }
        }
    }

    @Override
    public int genSamplers() {
        return resourceManager.genSampler();
    }

    @Override
    public void deleteSamplers(int sampler) {
        resourceManager.deleteSamplerObject(sampler);
        final ContextState st = s();
        for (int i = 0; i < st.boundSamplerObjects.length; i++) {
            if (st.boundSamplerObjects[i] == sampler) {
                st.boundSamplerObjects[i] = 0;
                st.samplerBindGen++;
            }
        }
        resourceManager.deleteSampler(sampler);
    }

    @Override
    public void bindSampler(int unit, int sampler) {
        final ContextState st = s();
        if (unit >= 0 && unit < st.boundSamplerObjects.length) {
            if (st.boundSamplerObjects[unit] != sampler) {
                st.boundSamplerObjects[unit] = sampler;
                st.samplerBindGen++;
            }
        }
    }

    @Override
    public void samplerParameteri(int sampler, int pname, int param) {
        if (sampler == 0) return;
        final TextureSamplerState ss = resourceManager.getOrCreateSamplerObject(sampler);
        if (ss.invalidate(ss.seti(pname, param))) s().samplerBindGen++;
    }

    @Override
    public void samplerParameterf(int sampler, int pname, float param) {
        if (sampler == 0) return;
        final TextureSamplerState ss = resourceManager.getOrCreateSamplerObject(sampler);
        if (ss.invalidate(ss.setf(pname, param))) s().samplerBindGen++;
    }

    @Override
    public int genFramebuffers() {
        final int id = resourceManager.genFboId();
        resourceManager.createFbo(id);
        return id;
    }

    @Override
    public void deleteFramebuffers(int framebuffer) {
        final ContextState cs = s();
        final boolean drawBound = cs.boundFboId == framebuffer;
        final boolean readBound = cs.boundReadFboId == framebuffer;
        resourceManager.deleteFbo(framebuffer);
        if (drawBound) bindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, 0);
        if (readBound) bindFramebuffer(GL30.GL_READ_FRAMEBUFFER, 0);
    }

    @Override
    public void bindFramebuffer(int target, int framebuffer) {
        final ContextState cs = s();
        if (framebuffer == 0) framebuffer = cs.defaultFboId;
        final boolean isRead = target == GL30.GL_READ_FRAMEBUFFER;
        final boolean isDraw = target == GL30.GL_DRAW_FRAMEBUFFER;
        final boolean isBoth = !isRead && !isDraw;

        if (isRead) {
            cs.boundReadFboId = framebuffer;
            return;
        }

        if (isBoth) {
            cs.boundReadFboId = framebuffer;
        }

        if (cs.boundFboId == framebuffer) return;
        final FboState drawing = framebuffer != 0 ? resourceManager.getFbo(framebuffer) : null;
        if (drawing != null && drawing.readOnlyColor) makeColorTargets(drawing);
        final int oldFboId = cs.boundFboId;
        final boolean structurallyIdentical = oldFboId != 0 && framebuffer != 0 && fboClearTracker.fbosHaveSameAttachments(cs, oldFboId, framebuffer);
        cs.boundFboId = framebuffer;

        if (structurallyIdentical) {
            return;
        }

        if (framebuffer == 0) {
            cs.pipeline.setColorTargetFormats(cachedSwapchainFormatArray);
            cs.pipeline.setDrawBuffers(null);
            cs.pipeline.setFboDebug(0);
            cs.pipeline.setDepthTargetFormat(resourceManager.getSwapchainDepthStencilFormat());
        } else if (drawing != null) {
            fboClearTracker.updatePipelineCacheColorFormats(cs, drawing);
            cs.pipeline.setDepthTargetFormat(drawing.depthTexture != 0 ? drawing.depthFormat : 0);
        }
        cs.pipeline.markOutputDirty();
    }

    private void makeColorTargets(FboState fbo) {
        for (int i = 0; i < fbo.colorAttachmentCount; i++) {
            final int glId = fbo.colorGlIds[i];
            if (glId == 0) continue;
            fbo.colorTextures[i] = colorAttachmentHandle(glId, true);
            resourceManager.markFboAttachment(glId);
        }
        fbo.readOnlyColor = false;
        fbo.targetsDirty = true;
    }

    private long colorAttachmentHandle(int texture, boolean drawTarget) {
        final ResourceManager.TextureMeta meta = resourceManager.getTextureMeta(texture);
        if (meta == null) return resourceManager.getTextureHandle(texture);
        int usage = drawTarget ? SDL_GPU_TEXTUREUSAGE_COLOR_TARGET : 0;
        if (!ResourceManager.isIntegerFormat(meta.sdlFormat())) usage |= SDL_GPU_TEXTUREUSAGE_SAMPLER;
        return resourceManager.ensureTextureUsage(texture, usage);
    }

    @Override
    public void framebufferTexture2D(int target, int attachment, int textarget, int texture, int level) {
        final ContextState cs = s();
        final int fboId = target == GL30.GL_READ_FRAMEBUFFER ? cs.boundReadFboId : cs.boundFboId;
        if (fboId == cs.defaultFboId) return;
        final FboState fbo = resourceManager.getFbo(fboId);
        if (fbo == null) return;
        final boolean drawTarget = fboId == cs.boundFboId;

        final int colorIdx = attachment - GL30.GL_COLOR_ATTACHMENT0;
        if (colorIdx >= 0 && colorIdx < ContextState.MAX_COLOR_ATTACHMENTS) {
            if (texture == 0) {
                fbo.detachColor(colorIdx);
                if (drawTarget) {
                    fboClearTracker.updatePipelineCacheColorFormats(cs, fbo);
                    cs.pipeline.markOutputDirty();
                }
                return;
            }
            final long handle = colorAttachmentHandle(texture, drawTarget);
            final ResourceManager.TextureMeta meta = resourceManager.getTextureMeta(texture);
            fbo.colorTextures[colorIdx] = handle;
            fbo.colorGlIds[colorIdx] = texture;
            fbo.colorLevels[colorIdx] = level;
            fbo.colorGlFormats[colorIdx] = meta == null ? 0 : meta.glFormat();
            if (drawTarget) {
                resourceManager.markFboAttachment(texture);
            } else {
                fbo.readOnlyColor = true;
            }
            fbo.targetsDirty = true;
            if (meta != null) {
                fbo.colorFormats[colorIdx] = meta.sdlFormat();
                if (colorIdx == 0) {
                    fbo.width = PixelOps.mipLevelSize(meta.width(), level);
                    fbo.height = PixelOps.mipLevelSize(meta.height(), level);
                }
            }
            fbo.colorAttachmentCount = Math.max(fbo.colorAttachmentCount, colorIdx + 1);
            fbo.cachedFormatsDirty = true;
            if (drawTarget) {
                fboClearTracker.updatePipelineCacheColorFormats(cs, fbo);
                cs.pipeline.markOutputDirty();
            }
        } else if (attachment == GL30.GL_DEPTH_ATTACHMENT || attachment == GL30.GL_DEPTH_STENCIL_ATTACHMENT || attachment == GL30.GL_STENCIL_ATTACHMENT) {
            final boolean stencilOnly = attachment == GL30.GL_STENCIL_ATTACHMENT;
            if (texture == 0) {
                if (stencilOnly && fbo.depthGlId != 0) return;
                fbo.detachDepth();
                if (drawTarget) {
                    cs.pipeline.hasDepthTarget = false;
                    cs.pipeline.depthTargetFormat = 0;
                    cs.pipeline.markOutputDirty();
                }
                return;
            }
            if (stencilOnly && fbo.depthGlId != 0 && fbo.depthGlId != texture) {
                LOG.warn("Separate stencil attachment (tex {}) on an FBO whose depth attachment is tex {}; SDL has no separate stencil aspect, keeping depth", texture, fbo.depthGlId);
                return;
            }
            final long handle = resourceManager.ensureTextureUsage(texture, SDL_GPU_TEXTUREUSAGE_DEPTH_STENCIL_TARGET);
            final ResourceManager.TextureMeta meta = resourceManager.getTextureMeta(texture);
            fbo.depthTexture = handle;
            fbo.depthGlId = texture;
            fbo.depthLevel = level;
            resourceManager.markFboAttachment(texture);
            fbo.targetsDirty = true;
            if (meta != null) {
                fbo.depthFormat = meta.sdlFormat();
                if (fbo.colorAttachmentCount == 0) {
                    fbo.width = PixelOps.mipLevelSize(meta.width(), level);
                    fbo.height = TextureTransfers.mipHeight(meta, level);
                }
            }
            if (drawTarget) {
                cs.pipeline.hasDepthTarget = true;
                cs.pipeline.depthTargetFormat = fbo.depthFormat;
                cs.pipeline.markOutputDirty();
            }
        }
    }

    @Override
    public void framebufferTexture1D(int target, int attachment, int textarget, int texture, int level) {
        framebufferTexture2D(target, attachment, GL11.GL_TEXTURE_2D, texture, level);
    }

    @Override
    public void framebufferTexture3D(int target, int attachment, int textarget, int texture, int level, int zoffset) {
        throw new UnsupportedOperationException("SDL-GPU FboState attachments store only texture and mip level; no depth-plane (layer_or_depth_plane) slot for glFramebufferTexture3D");
    }

    @Override
    public void framebufferTextureLayer(int target, int attachment, int texture, int level, int layer) {
        throw new UnsupportedOperationException("SDL-GPU FboState attachments store only texture and mip level; no array-layer slot for glFramebufferTextureLayer");
    }

    @Override
    public void framebufferTexture(int target, int attachment, int texture, int level) {
        framebufferTexture2D(target, attachment, GL11.GL_TEXTURE_2D, texture, level);
    }

    @Override
    public int checkFramebufferStatus(int target) {
        return GL30.GL_FRAMEBUFFER_COMPLETE;
    }

    @Override
    public void blitFramebuffer(int srcX0, int srcY0, int srcX1, int srcY1, int dstX0, int dstY0, int dstX1, int dstY1, int mask, int filter) {
        final ContextState cs = s();
        blitNamedFramebuffer(cs.boundReadFboId, cs.boundFboId, srcX0, srcY0, srcX1, srcY1, dstX0, dstY0, dstX1, dstY1, mask, filter);
    }

    private static final int[] EMPTY_DRAW_BUFFERS = new int[0];

    private static int classifyDrawBuffer(int buf) {
        if (buf >= GL30.GL_COLOR_ATTACHMENT0 && buf < GL30.GL_COLOR_ATTACHMENT0 + ContextState.MAX_COLOR_ATTACHMENTS) {
            return buf - GL30.GL_COLOR_ATTACHMENT0;
        }
        return -1;
    }

    @Override
    public void drawBuffers(int buffer) {
        final ContextState cs = s();
        if (cs.boundFboId == cs.defaultFboId) return;
        namedFramebufferDrawBuffer(cs.boundFboId, buffer);
    }

    @Override
    public void namedFramebufferDrawBuffer(int framebuffer, int buffer) {
        final FboState fbo = resourceManager.getFbo(framebuffer);
        if (fbo == null) return;
        final boolean isBound = framebuffer == s().boundFboId;

        if (buffer == GL11.GL_NONE) {
            if (fbo.drawBuffers.length == 0) return;
            if (isBound) frameManager.endRenderPassIfActive(FrameManager.PASS_END_TARGET);
            fbo.drawBuffers = EMPTY_DRAW_BUFFERS;
            markDrawBuffersChanged(fbo, isBound);
            return;
        }
        final int idx = classifyDrawBuffer(buffer);
        if (fbo.drawBuffers.length == 1 && fbo.drawBuffers[0] == idx) return;
        if (isBound) frameManager.endRenderPassIfActive(FrameManager.PASS_END_TARGET);
        if (fbo.drawBuffers.length == 1) {
            fbo.drawBuffers[0] = idx;
        } else {
            fbo.drawBuffers = new int[]{idx};
        }
        markDrawBuffersChanged(fbo, isBound);
    }

    @Override
    public void drawBuffers(IntBuffer bufs) {
        final ContextState cs = s();
        if (cs.boundFboId == cs.defaultFboId) return;
        final FboState fbo = resourceManager.getFbo(cs.boundFboId);
        if (fbo == null) return;
        applyDrawBuffersFromIntBuffer(fbo, bufs, true);
    }

    private void applyDrawBuffersFromIntBuffer(FboState fbo, IntBuffer bufs, boolean isBound) {
        final int count = bufs.remaining();
        if (count > ContextState.MAX_COLOR_ATTACHMENTS) return;
        final int basePos = bufs.position();
        if (fbo.drawBuffers.length == count) {
            boolean same = true;
            for (int i = 0; i < count; i++) {
                if (fbo.drawBuffers[i] != classifyDrawBuffer(bufs.get(basePos + i))) {
                    same = false;
                    break;
                }
            }
            if (same) return;
        }
        if (isBound) frameManager.endRenderPassIfActive(FrameManager.PASS_END_TARGET);
        final int[] indices = (fbo.drawBuffers.length == count) ? fbo.drawBuffers : new int[count];
        for (int i = 0; i < count; i++) {
            indices[i] = classifyDrawBuffer(bufs.get(basePos + i));
        }
        if (indices != fbo.drawBuffers) fbo.drawBuffers = indices;
        markDrawBuffersChanged(fbo, isBound);
    }

    private void markDrawBuffersChanged(FboState fbo, boolean isBound) {
        final ContextState cs = s();
        fbo.targetsDirty = true;
        fbo.cachedFormatsDirty = true;
        if (isBound) {
            fboClearTracker.updatePipelineCacheColorFormats(cs, fbo);
            cs.pipeline.markOutputDirty();
        }
    }

    @Override
    public void readBuffer(int mode) {
        final ContextState cs = s();
        setFramebufferReadBuffer(cs, cs.boundReadFboId, mode);
    }

    private void setFramebufferReadBuffer(ContextState cs, int framebuffer, int mode) {
        if (framebuffer == cs.defaultFboId) {
            cs.defaultReadBuffer = mode;
            return;
        }
        final FboState fbo = resourceManager.getFbo(framebuffer);
        if (fbo == null) return;
        final int index = classifyDrawBuffer(mode);
        if (mode == GL11.GL_NONE || index >= 0) {
            fbo.readBufferIndex = index;
        }
    }


    private static final int READBACK_COLOR = 0;
    private static final int READBACK_DEPTH = 1;
    private static final int READBACK_STENCIL = 2;
    private static final int READBACK_DEPTH_STENCIL = 3;

    @Override
    public void readPixels(int x, int y, int width, int height, int format, int type, ByteBuffer pixels) {
        if (pixels == null) return;
        readPixelsInto(x, y, width, height, format, type, MemoryUtilities.memAddress(pixels), pixels.remaining(), 0, 0L);
    }

    @Override
    public void readPixels(int x, int y, int width, int height, int format, int type, FloatBuffer pixels) {
        if (pixels == null) return;
        readPixelsInto(x, y, width, height, format, type, MemoryUtilities.memAddress(pixels), (long) pixels.remaining() << 2, 0, 0L);
    }

    @Override
    public void readPixels(int x, int y, int width, int height, int format, int type, IntBuffer pixels) {
        if (pixels == null) return;
        readPixelsInto(x, y, width, height, format, type, MemoryUtilities.memAddress(pixels), (long) pixels.remaining() << 2, 0, 0L);
    }

    @Override
    public void readPixels(int x, int y, int width, int height, int format, int type, long pixelBufferOffset) {
        final int pbo = s().boundPixelPackBuffer;
        if (pbo == 0) return;
        readPixelsInto(x, y, width, height, format, type, 0L, resourceManager.getBufferSize(pbo) - pixelBufferOffset, pbo, pixelBufferOffset);
    }

    @Override
    public void getTexImage(int target, int level, int format, int type, ByteBuffer pixels) {
        if (pixels == null) return;
        getTexImageInto(target, level, format, type, MemoryUtilities.memAddress(pixels), pixels.remaining(), 0, 0L);
    }

    @Override
    public void getTexImage(int target, int level, int format, int type, IntBuffer pixels) {
        if (pixels == null) return;
        getTexImageInto(target, level, format, type, MemoryUtilities.memAddress(pixels), (long) pixels.remaining() << 2, 0, 0L);
    }

    @Override
    public void getTexImage(int target, int level, int format, int type, long pixelBufferOffset) {
        final int pbo = s().boundPixelPackBuffer;
        if (pbo == 0) return;
        getTexImageInto(target, level, format, type, 0L, resourceManager.getBufferSize(pbo) - pixelBufferOffset, pbo, pixelBufferOffset);
    }

    private static int readbackKind(int format) {
        if (PixelPack.isDepthStencilFormat(format)) return READBACK_DEPTH_STENCIL;
        if (PixelPack.isDepthFormat(format)) return READBACK_DEPTH;
        if (PixelPack.isStencilFormat(format)) return READBACK_STENCIL;
        return READBACK_COLOR;
    }

    private static PackState loadPackState(ContextState cs) {
        final ContextState.PixelStoreState store = cs.pixelStore;
        final PackState ps = cs.packState;
        ps.alignment = store.packAlignment;
        ps.rowLength = store.packRowLength;
        ps.skipPixels = store.packSkipPixels;
        ps.skipRows = store.packSkipRows;
        ps.swapBytes = store.packSwapBytes;
        ps.imageHeight = store.packImageHeight;
        ps.skipImages = store.packSkipImages;
        return ps;
    }

    private static void checkReadbackCapacity(int format, int type, int width, int height, PackState ps, long capacity) {
        final long needed = PixelPack.imageSize(format, type, width, height, ps);
        if (capacity < needed)
            throw new IllegalArgumentException("readback of " + width + "x" + height + " format 0x" + Integer.toHexString(format) + " type 0x" + Integer.toHexString(type) + " needs " + needed + " bytes, destination has " + capacity);
    }

    private void readPixelsInto(int x, int y, int width, int height, int format, int type, long dst, long capacity, int pbo, long pboOffset) {
        PixelPack.validate(format, type);
        final ContextState cs = s();
        final int kind = readbackKind(format);
        final int readBufferIndex = kind == READBACK_COLOR ? textureOps.colorReadBufferIndex(cs, cs.boundReadFboId) : -1;
        if (kind == READBACK_COLOR && readBufferIndex < 0) {
            cs.recordError(GL11.GL_INVALID_OPERATION);
            return;
        }
        if (width <= 0 || height <= 0) return;
        checkReadbackCapacity(format, type, width, height, loadPackState(cs), capacity);
        final boolean fromFbo0 = cs.boundReadFboId == 0;
        long colorTex = 0L;
        int colorFormat = 0;
        int colorBase = GL11.GL_RGBA;
        long depthTex = 0L;
        int depthFormat = 0;
        final int srcWidth;
        final int srcHeight;
        int srcLevel = 0;
        if (fromFbo0) {
            srcWidth = frameManager.getFbo0Width();
            srcHeight = frameManager.getFbo0Height();
            if (kind == READBACK_COLOR) {
                colorTex = frameManager.getFbo0Texture();
                colorFormat = frameManager.getSwapchainFormat();
            } else {
                depthFormat = resourceManager.getSwapchainDepthStencilFormat();
                if (depthFormat != 0) depthTex = resourceManager.getSwapchainDepthStencil();
            }
        } else {
            final FboState fbo = resourceManager.getFbo(cs.boundReadFboId);
            if (fbo == null) return;
            if (kind == READBACK_COLOR) {
                final int colorGlId = fbo.colorGlIds[readBufferIndex];
                final ResourceManager.TextureMeta meta = resourceManager.getTextureMeta(colorGlId);
                colorTex = resourceManager.getTextureHandle(colorGlId);
                colorFormat = meta != null ? meta.sdlFormat() : SDL_GPU_TEXTUREFORMAT_R8G8B8A8_UNORM;
                if (meta != null) colorBase = PixelPack.glBaseFormat(meta.glFormat());
                srcLevel = fbo.colorLevels[readBufferIndex];
                srcWidth = meta != null ? PixelOps.mipLevelSize(meta.width(), srcLevel) : fbo.width;
                srcHeight = meta != null ? PixelOps.mipLevelSize(meta.height(), srcLevel) : fbo.height;
            } else {
                final ResourceManager.TextureMeta meta = resourceManager.getTextureMeta(fbo.depthGlId);
                srcLevel = fbo.depthLevel;
                depthTex = fbo.depthTexture;
                depthFormat = fbo.depthFormat;
                srcWidth = meta != null ? PixelOps.mipLevelSize(meta.width(), srcLevel) : fbo.width;
                srcHeight = meta != null ? TextureTransfers.mipHeight(meta, srcLevel) : fbo.height;
            }
        }
        if (srcWidth <= 0 || srcHeight <= 0) return;
        final int srcY = fromFbo0 ? srcHeight - y - height : y;
        final long clip = CopyRectClip.clipCopyRect(x, srcY, 0, 0, width, height, srcWidth, srcHeight, width, height);
        if (clip == CopyRectClip.EMPTY) return;
        final int w = CopyRectClip.width(clip);
        final int h = CopyRectClip.height(clip);
        final int dy = CopyRectClip.dstY(clip, srcY, 0);
        readback(cs, true, kind, colorTex, colorFormat, colorBase, depthTex, depthFormat, srcLevel, srcWidth, srcHeight,
            CopyRectClip.srcX(clip), CopyRectClip.srcY(clip), w, h, fromFbo0,
            width, CopyRectClip.dstX(clip, x, 0), fromFbo0 ? height - h - dy : dy, format, type, dst, pbo, pboOffset);
    }

    private void getTexImageInto(int target, int level, int format, int type, long dst, long capacity, int pbo, long pboOffset) {
        final ContextState cs = s();
        getTexImageInto(cs, boundTextureFor(cs, target), target, level, format, type, dst, capacity, pbo, pboOffset);
    }

    private void getTexImageInto(ContextState cs, int glId, int target, int level, int format, int type,
                                 long dst, long capacity, int pbo, long pboOffset) {
        PixelPack.validate(format, type);
        final ResourceManager.TextureMeta meta = resourceManager.getTextureMeta(glId);
        if (meta == null || level < 0 || level >= meta.levels()) return;
        if (CompressedTextureFormats.isCompressedSdl(meta.sdlFormat())) {
            final boolean face = target >= GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_X && target <= GL13.GL_TEXTURE_CUBE_MAP_NEGATIVE_Z;
            final int depth = face ? 1 : TextureTransfers.mipDepth(meta, level);
            final int width = PixelOps.mipLevelSize(meta.width(), level);
            final int rows = Math.multiplyExact(TextureTransfers.mipHeight(meta, level), depth);
            final int size = Math.toIntExact(PixelPack.imageSize(format, type, width, rows, loadPackState(cs)));
            if (capacity < size)
                throw new IllegalArgumentException("Decoded texture readback needs " + size + " bytes");
            if (pbo == 0) {
                sampledTextureImage(glId, level, face ? target - GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_X : 0, depth, format, type, MemoryUtilities.memByteBuffer(dst, size));
            } else {
                final ByteBuffer bytes = MemoryUtilities.memAlloc(size);
                try {
                    getBufferSubData(GL21.GL_PIXEL_PACK_BUFFER, pboOffset, bytes);
                    sampledTextureImage(glId, level, face ? target - GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_X : 0, depth, format, type, bytes);
                    namedBufferSubData(pbo, pboOffset, bytes);
                } finally {
                    MemoryUtilities.memFree(bytes);
                }
            }
            return;
        }
        if (PixelOps.isDepthFormat(meta.sdlFormat()) && TextureTransfers.layered(meta.glTarget())) {
            readDepthLayers(glId, meta, target, level, format, type, dst, capacity, pbo, pboOffset);
            return;
        }
        if (readbackKind(format) == READBACK_COLOR && !PixelOps.isDepthFormat(meta.sdlFormat())
            && (meta.glTarget() == GL12.GL_TEXTURE_3D || TextureTransfers.layered(meta.glTarget()))) {
            readColorVolume(glId, meta, target, level, format, type, dst, capacity, pbo, pboOffset);
            return;
        }
        final int width = PixelOps.mipLevelSize(meta.width(), level);
        final int height = PixelOps.mipLevelSize(meta.height(), level);
        if (width <= 0 || height <= 0) return;
        checkReadbackCapacity(format, type, width, height, loadPackState(cs), capacity);
        final int kind = readbackKind(format);
        final long texHandle = resourceManager.getTextureHandle(glId);
        final int sdlFormat = meta.sdlFormat();
        if ((kind == READBACK_COLOR) == PixelOps.isDepthFormat(sdlFormat)) return;
        readback(cs, false, kind, kind == READBACK_COLOR ? texHandle : 0L, sdlFormat, PixelPack.glBaseFormat(meta.glFormat()), kind == READBACK_COLOR ? 0L : texHandle, sdlFormat, level, width, height,
            0, 0, width, height, false, width, 0, 0, format, type, dst, pbo, pboOffset);
    }

    private void readback(ContextState cs, boolean readPixels, int kind, long colorTex, int colorFormat, int colorBase, long depthTex, int depthFormat, int level, int srcWidth, int srcHeight,
                          int sx, int sy, int w, int h, boolean flipRows, int width, int colOffset, int rowOffset, int format, int type, long dst, int pbo, long pboOffset) {
        final boolean wantsStencil = kind == READBACK_STENCIL || kind == READBACK_DEPTH_STENCIL;
        if (kind == READBACK_COLOR ? colorTex == 0L : depthTex == 0L) return;
        if (wantsStencil && !PixelOps.isDepthStencilFormat(depthFormat)) return;

        final int texelBytes = switch (kind) {
            case READBACK_COLOR -> PixelOps.sdlFormatTexelBytes(colorFormat);
            case READBACK_STENCIL -> 1;
            default -> 4;
        };
        final int primaryBytes = w * h * texelBytes;
        final int stencilOffset = alignReadback(primaryBytes);
        final int downloadEnd = kind == READBACK_DEPTH_STENCIL ? stencilOffset + alignReadback(w * h) : stencilOffset;

        final PackState ps = cs.packState;
        final ContextState.PixelStoreState store = cs.pixelStore;
        final int pixelBytes = PixelOps.glPixelSize(format, type);
        ps.alignment = store.packAlignment;
        ps.rowLength = store.packRowLength > 0 ? store.packRowLength : width;
        ps.skipPixels = store.packSkipPixels + colOffset;
        ps.skipRows = store.packSkipRows + rowOffset;
        final long stride = PixelPack.rowStride(format, type, width, ps);
        final long firstByte = ps.skipRows * stride + (long) ps.skipPixels * pixelBytes;
        final long endByte = (long) (ps.skipRows + h - 1) * stride + (long) (ps.skipPixels + w) * pixelBytes;

        final long base = textureOps.ensureReadbackStaging(pbo != 0 ? downloadEnd + endByte : downloadEnd);
        final long packDst = pbo != 0 ? base + downloadEnd : dst;
        switch (kind) {
            case READBACK_COLOR -> {
                fboClearTracker.materializePendingClearForRead(cs, frameManager.frame(), colorTex);
                flushAndSubmitMidFrame();
                textureOps.readbackTextureToStaging(colorTex, sx, sy, w, h, level, 0, primaryBytes);
                PixelPack.packColor(base, colorFormat, colorBase, w * texelBytes, w, h, flipRows, readPixels, format, type, ps, packDst);
            }
            case READBACK_DEPTH -> {
                final long depth = requireReadbackScratch(depthStencilReadback.renderDepth(cs, depthTex, level, srcWidth, srcHeight), "depth");
                flushAndSubmitMidFrame();
                textureOps.readbackTextureToStaging(depth, sx, sy, w, h, 0, 0, primaryBytes);
                PixelPack.packDepth(base, w * 4, w, h, flipRows, type, ps, packDst);
            }
            case READBACK_STENCIL -> {
                final long stencil = requireReadbackScratch(depthStencilReadback.renderStencil(cs, depthTex, depthFormat, level, srcWidth, srcHeight), "stencil");
                flushAndSubmitMidFrame();
                textureOps.readbackTextureToStaging(stencil, sx, sy, w, h, 0, 0, primaryBytes);
                PixelPack.packStencil(base, w, w, h, flipRows, type, ps, packDst);
            }
            default -> {
                final long depth = requireReadbackScratch(depthStencilReadback.renderDepth(cs, depthTex, level, srcWidth, srcHeight), "depth");
                final long stencil = requireReadbackScratch(depthStencilReadback.renderStencil(cs, depthTex, depthFormat, level, srcWidth, srcHeight), "stencil");
                flushAndSubmitMidFrame();
                textureOps.readbackTextureToStaging(depth, sx, sy, w, h, 0, 0, primaryBytes);
                textureOps.readbackTextureToStaging(stencil, sx, sy, w, h, 0, stencilOffset, w * h);
                PixelPack.packDepthStencil(base, base + stencilOffset, w * 4, w, w, h, flipRows, type, ps, packDst);
            }
        }
        if (pbo != 0)
            uploadReadbackToPixelPackBuffer(pbo, pboOffset + firstByte, Math.toIntExact(downloadEnd + firstByte),
                Math.multiplyExact(w, pixelBytes), Math.toIntExact(stride), h);
    }

    private static long requireReadbackScratch(long scratch, String what) {
        if (scratch == 0L)
            throw new IllegalStateException("SDL-GPU " + what + " readback pass unavailable (no active frame, or the attachment cannot be sampled)");
        return scratch;
    }

    private static int alignReadback(int bytes) {
        return (bytes + 15) & ~15;
    }

    private void uploadReadbackToPixelPackBuffer(int pbo, long pboOffset, int stagingOffset, int rowBytes, int stride, int height) {
        final long handle = resourceManager.getBufferHandle(pbo);
        if (handle == 0 || frameManager.getCommandBuffer() == 0) return;
        final int rows = stride == rowBytes ? 1 : height;
        final int bytes = rows == 1 ? Math.multiplyExact(rowBytes, height) : rowBytes;
        final long pass = frameManager.ensureCopyPass();
        for (int row = 0; row < rows; row++) {
            final int offset = Math.multiplyExact(row, stride);
            final ByteBuffer region = textureOps.readbackStagingRegion(stagingOffset + offset, bytes);
            try {
                resourceManager.uploadToBuffer(pass, region, handle, pboOffset + offset, false);
            } finally {
                region.clear();
            }
        }
        resourceManager.dropShadows(pbo);
        onBufferContentsWritten(pbo);
        flushAndSubmitMidFrame();
    }

    @Override
    public int getFramebufferAttachmentParameteri(int target, int attachment, int pname) {
        final ContextState cs = s();
        final int fboId = target == GL30.GL_READ_FRAMEBUFFER ? cs.boundReadFboId : cs.boundFboId;
        if (fboId == 0) {
            final int colorFormat = cachedSwapchainFormatArray != null ? cachedSwapchainFormatArray[0] : 0;
            return defaultFramebufferAttachmentParameteri(attachment, pname, colorFormat, resourceManager.getSwapchainDepthStencilFormat());
        }
        if (fboId == cs.defaultFboId) {
            final FboState fbo = resourceManager.getFbo(fboId);
            return defaultFramebufferAttachmentParameteri(attachment, pname, fbo.colorFormats[0], fbo.depthFormat);
        }
        return fboAttachmentParameteri(resourceManager.getFbo(fboId), attachment, pname);
    }

    static int fboAttachmentParameteri(FboState fbo, int attachment, int pname) {
        if (fbo == null) return 0;
        final int colorIdx = attachment - GL30.GL_COLOR_ATTACHMENT0;
        final boolean isColor = (colorIdx >= 0 && colorIdx < ContextState.MAX_COLOR_ATTACHMENTS);
        final boolean isDepth = (attachment == GL30.GL_DEPTH_ATTACHMENT || attachment == GL30.GL_DEPTH_STENCIL_ATTACHMENT || attachment == GL30.GL_STENCIL_ATTACHMENT || attachment == GL11.GL_DEPTH || attachment == GL11.GL_STENCIL);
        final boolean colorPresent = isColor && fbo.colorGlIds[colorIdx] != 0;
        final boolean depthPresent = isDepth && fbo.depthGlId != 0;

        if (pname == GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME) {
            return colorPresent ? fbo.colorGlIds[colorIdx] : depthPresent ? fbo.depthGlId : 0;
        }
        if (pname == GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE) {
            return (colorPresent || depthPresent) ? GL11.GL_TEXTURE : GL11.GL_NONE;
        }
        if (pname == GL30.GL_FRAMEBUFFER_ATTACHMENT_TEXTURE_LEVEL) {
            return colorPresent ? fbo.colorLevels[colorIdx] : depthPresent ? fbo.depthLevel : 0;
        }
        if (colorPresent) {
            return colorAttachmentSize(fbo.colorGlFormats[colorIdx], fbo.colorFormats[colorIdx], pname);
        }
        if (depthPresent) return depthAttachmentSize(fbo.depthFormat, pname);
        return 0;
    }

    static int defaultFramebufferAttachmentParameteri(int attachment, int pname, int colorFormat, int depthFormat) {
        final boolean isDepth = attachment == GL11.GL_DEPTH || attachment == GL11.GL_STENCIL || attachment == GL30.GL_DEPTH_ATTACHMENT || attachment == GL30.GL_STENCIL_ATTACHMENT || attachment == GL30.GL_DEPTH_STENCIL_ATTACHMENT;
        if (isDepth) {
            if (depthFormat == 0) {
                return pname == GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE ? GL11.GL_NONE : 0;
            }
            if (pname == GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE) return GL30.GL_FRAMEBUFFER_DEFAULT;
            if (pname == GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME) return 0;
            return depthAttachmentSize(depthFormat, pname);
        }
        if (pname == GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE) return GL30.GL_FRAMEBUFFER_DEFAULT;
        if (pname == GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME) return 0;
        return colorAttachmentSize(0, colorFormat, pname);
    }

    private static int colorAttachmentSize(int glFormat, int sdlFormat, int pname) {
        return switch (pname) {
            case GL30.GL_FRAMEBUFFER_ATTACHMENT_COMPONENT_TYPE -> PixelPack.colorComponentType(sdlFormat);
            case GL30.GL_FRAMEBUFFER_ATTACHMENT_RED_SIZE -> PixelOps.colorChannelBits(glFormat, sdlFormat, 0);
            case GL30.GL_FRAMEBUFFER_ATTACHMENT_GREEN_SIZE -> PixelOps.colorChannelBits(glFormat, sdlFormat, 1);
            case GL30.GL_FRAMEBUFFER_ATTACHMENT_BLUE_SIZE -> PixelOps.colorChannelBits(glFormat, sdlFormat, 2);
            case GL30.GL_FRAMEBUFFER_ATTACHMENT_ALPHA_SIZE -> PixelOps.colorChannelBits(glFormat, sdlFormat, 3);
            default -> 0;
        };
    }

    private static int depthAttachmentSize(int sdlFormat, int pname) {
        return switch (pname) {
            case GL30.GL_FRAMEBUFFER_ATTACHMENT_DEPTH_SIZE -> PixelOps.depthBits(sdlFormat);
            case GL30.GL_FRAMEBUFFER_ATTACHMENT_STENCIL_SIZE -> PixelOps.stencilBits(sdlFormat);
            default -> 0;
        };
    }

    @Override
    public int createShader(int type) {
        return shaderManager.createShader(type);
    }

    @Override
    public void deleteShader(int shader) {
        shaderManager.deleteShader(shader);
    }

    @Override
    public void shaderSource(int shader, CharSequence source) {
        shaderManager.shaderSource(shader, source);
    }

    @Override
    public void compileShader(int shader) {
        shaderManager.compileShader(shader);
    }

    @Override
    public boolean isShader(int obj) {
        return shaderManager.isShader(obj);
    }

    @Override
    public boolean isProgram(int obj) {
        return shaderManager.isProgram(obj);
    }

    @Override
    public int createProgram() {
        return shaderManager.createProgram();
    }

    @Override
    public void deleteProgram(int program) {
        debugLabels.onProgramDeleted(program);
        shaderManager.deleteProgram(program);
    }

    @Override
    public void attachShader(int program, int shader) {
        shaderManager.attachShader(program, shader);
    }

    @Override
    public void detachShader(int program, int shader) {
        shaderManager.detachShader(program, shader);
    }

    @Override
    public void linkProgram(int program) {
        shaderManager.linkProgram(program);
        final ContextState st = s();
        if (st.boundProgram == program && shaderManager.isLinked(program)) {
            shaderManager.changeCurrentProgram(st, program);
            refreshBoundProgramShaderHandles(program);
        }
    }

    private void refreshBoundProgramShaderHandles(int program) {
        final ContextState cs = s();
        final ShaderManager.ProgramObject prog = cs.boundProgramObj;
        if (prog == null) {
            cs.pipeline.invalidateShaderHandles();
            cs.appliedLogicOpKey = 0;
            cs.activeLogicOpVariant = null;
            return;
        }
        if (prog.sdlVertexShader == 0 && prog.vertexSpirv != null) {
            final var vr = prog.vertexResources;
            prog.sdlVertexShader = shaderManager.createSDLShader(prog.vertexSpirv, prog.advancedD3DTextures, SDL_GPU_SHADERSTAGE_VERTEX, vr.numSamplers(), vr.numUBOs(), vr.numStorageBuffers(), vr.numStorageTextures());
        }
        if (prog.sdlFragmentShader == 0 && prog.fragmentSpirv != null) {
            final var fr = prog.fragmentResources;
            prog.sdlFragmentShader = shaderManager.createSDLShader(prog.fragmentSpirv, prog.advancedD3DTextures, SDL_GPU_SHADERSTAGE_FRAGMENT, fr.numSamplers(), fr.numUBOs(), fr.numStorageBuffers(), fr.numStorageTextures());
        }
        cs.pipeline.vertexShader = prog.sdlVertexShader;
        cs.pipeline.fragmentShader = prog.sdlFragmentShader;
        cs.pipeline.programId = program;
        cs.pipeline.linkGeneration = prog.linkGeneration();
        cs.pipeline.setVertexInputs(prog.vertexInputMask, prog.vertexInputVecSize, prog.vertexInputBaseType, prog.vertexInputName, prog.vertexInputSetId);
        cs.pipeline.markInputDirty();
        cs.pipeline.markShaderDirty();
        cs.appliedLogicOpKey = 0;
        cs.activeLogicOpVariant = null;
    }

    @Override
    public void useProgram(int program) {
        final ContextState cs = s();
        if (!shaderManager.changeCurrentProgram(cs, program)) return;
        debugLabels.updateAutoDebugGroup(cs, program);
        refreshBoundProgramShaderHandles(program);
    }

    @Override public int programUseError(int program) {
        return shaderManager.programUseError(program);
    }

    @Override
    public boolean supportsDebugOutput() {
        return debugLabels.isEnabled();
    }

    @Override public boolean supportsDebugGroups() { return debugLabels.isEnabled(); }

    @Override
    public int setupDebugOutput(DebugMessageHandler handler) {
        debugMessageCallback((source, type, id, severity, length, message, userParam) ->
            handler.handleMessage(source, type, id, severity, MemoryUtilities.memUTF8(message, length)), 0L);
        return 3;
    }

    @Override
    public int disableDebugOutput() {
        debugMessageCallback(null, 0L);
        return 3;
    }

    @Override
    public void debugMessageCallback(GLDebugMessageListener listener, long userParam) {
        DebugMessageRelay.setListener(listener, userParam, debugLabels.isEnabled());
    }

    @Override
    public int getDebugMessageLog(int count, IntBuffer sources, IntBuffer types, IntBuffer ids, IntBuffer severities, IntBuffer lengths, ByteBuffer messageLog) {
        return DebugMessageRelay.drain(count, sources, types, ids, severities, lengths, messageLog);
    }

    @Override
    public void objectLabel(int identifier, int name, CharSequence label) {
        debugLabels.objectLabel(identifier, name, label);
    }

    @Override
    public void pushDebugGroup(int source, int id, CharSequence message) {
        debugLabels.pushDebugGroup(message);
    }

    @Override
    public void popDebugGroup() {
        debugLabels.popDebugGroup();
    }

    @Override
    public void debugMessageInsert(int source, int type, int id, int severity, CharSequence message) {
        debugLabels.debugMessageInsert(message);
    }


    @Override
    public String getShaderInfoLog(int shader, int maxLength) {
        return shaderManager.getShaderInfoLog(shader);
    }

    @Override
    public void getShaderInfoLog(int shader, IntBuffer length, ByteBuffer infoLog) {
        writeUtf8(shaderManager.getShaderInfoLog(shader), length, infoLog);
    }

    @Override
    public String getProgramInfoLog(int program, int maxLength) {
        return shaderManager.getProgramInfoLog(program);
    }

    @Override
    public void getProgramInfoLog(int program, IntBuffer length, ByteBuffer infoLog) {
        writeUtf8(shaderManager.getProgramInfoLog(program), length, infoLog);
    }

    private static void writeUtf8(String value, IntBuffer length, ByteBuffer out) {
        int written = 0;
        if (out != null && out.hasRemaining()) {
            final byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
            written = Math.min(bytes.length, out.remaining() - 1);
            out.duplicate().put(bytes, 0, written).put((byte) 0);
        }
        if (length != null && length.hasRemaining()) length.put(length.position(), written);
    }

    private static int glStringLength(String value) {
        return value.isEmpty() ? 0 : value.getBytes(StandardCharsets.UTF_8).length + 1;
    }

    @Override
    public int getShaderi(int shader, int pname) {
        return switch (pname) {
            case GL20.GL_COMPILE_STATUS -> shaderManager.isCompiled(shader) ? 1 : 0;
            case GL20.GL_SHADER_TYPE -> shaderManager.getShaderType(shader);
            case GL20.GL_INFO_LOG_LENGTH -> glStringLength(shaderManager.getShaderInfoLog(shader));
            case GL20.GL_SHADER_SOURCE_LENGTH -> glStringLength(shaderManager.getShaderSource(shader));
            case GL20.GL_DELETE_STATUS -> shaderManager.isShaderDeletePending(shader) ? 1 : 0;
            default -> 0;
        };
    }

    @Override
    public int getProgrami(int program, int pname) {
        return Math.max(0, programParameter(program, pname));
    }

    // LWJGL 3.4.3 exposes the ARB tokens in GL32. Recognize the core tokens from gl.xml too.
    private static final int CORE_GEOMETRY_VERTICES_OUT = 0x8916;
    private static final int CORE_GEOMETRY_INPUT_TYPE = 0x8917;
    private static final int CORE_GEOMETRY_OUTPUT_TYPE = 0x8918;

    // A negative result leaves the caller's glGetProgramiv output untouched on error.
    private int rejectStageQuery(int program, ShaderManager.ProgramObject prog) {
        s().recordError(prog == null && !isShader(program) ? GL11.GL_INVALID_VALUE : GL11.GL_INVALID_OPERATION);
        return -1;
    }

    private int programParameter(int program, int pname) {
        return switch (pname) {
            case GL20.GL_LINK_STATUS, GL20.GL_VALIDATE_STATUS -> shaderManager.isLinked(program) ? 1 : 0;
            case GL20.GL_INFO_LOG_LENGTH -> glStringLength(shaderManager.getProgramInfoLog(program));
            case GL20.GL_DELETE_STATUS -> {
                final ShaderManager.ProgramObject prog = shaderManager.getProgram(program);
                yield prog != null && prog.deletePending ? 1 : 0;
            }
            case GL20.GL_ATTACHED_SHADERS -> shaderManager.getAttachedShaderCount(program);
            case CORE_GEOMETRY_VERTICES_OUT, ARBGeometryShader4.GL_GEOMETRY_VERTICES_OUT_ARB,
                 CORE_GEOMETRY_INPUT_TYPE, ARBGeometryShader4.GL_GEOMETRY_INPUT_TYPE_ARB,
                 CORE_GEOMETRY_OUTPUT_TYPE, ARBGeometryShader4.GL_GEOMETRY_OUTPUT_TYPE_ARB,
                 GL40.GL_GEOMETRY_SHADER_INVOCATIONS -> {
                var prog = shaderManager.getProgram(program);
                // TES-only programs share the raster plan but have no geometry shader.
                if (prog == null || !prog.linked || prog.geometry == null || prog.geometry.computeProgram() == 0) {
                    yield rejectStageQuery(program, prog);
                }
                var plan = prog.geometry.plan();
                yield switch (pname) {
                    case CORE_GEOMETRY_VERTICES_OUT, ARBGeometryShader4.GL_GEOMETRY_VERTICES_OUT_ARB -> plan.maxVertices();
                    case GL40.GL_GEOMETRY_SHADER_INVOCATIONS -> plan.invocations();
                    case CORE_GEOMETRY_INPUT_TYPE, ARBGeometryShader4.GL_GEOMETRY_INPUT_TYPE_ARB -> switch (plan.inputTopology()) {
                        case POINTS -> GL11.GL_POINTS;
                        case LINES -> GL11.GL_LINES;
                        case LINES_ADJACENCY -> GL32.GL_LINES_ADJACENCY;
                        case TRIANGLES -> GL11.GL_TRIANGLES;
                        case TRIANGLES_ADJACENCY -> GL32.GL_TRIANGLES_ADJACENCY;
                    };
                    case CORE_GEOMETRY_OUTPUT_TYPE, ARBGeometryShader4.GL_GEOMETRY_OUTPUT_TYPE_ARB -> switch (plan.outputTopology()) {
                        case POINTS -> GL11.GL_POINTS;
                        case LINES -> GL11.GL_LINE_STRIP;
                        case TRIANGLES -> GL11.GL_TRIANGLE_STRIP;
                        default -> throw new IllegalStateException("Invalid geometry output " + plan.outputTopology());
                    };
                    default -> throw new AssertionError(pname);
                };
            }
            case GL40.GL_TESS_CONTROL_OUTPUT_VERTICES, GL40.GL_TESS_GEN_MODE, GL40.GL_TESS_GEN_SPACING,
                 GL40.GL_TESS_GEN_VERTEX_ORDER, GL40.GL_TESS_GEN_POINT_MODE -> {
                var prog = shaderManager.getProgram(program);
                var plan = prog != null && prog.linked && prog.geometry != null ? prog.geometry.tessellation() : null;
                if (plan == null || (pname == GL40.GL_TESS_CONTROL_OUTPUT_VERTICES && plan.controlVertices() == 0)) {
                    yield rejectStageQuery(program, prog);
                }
                var domain = plan.domain();
                yield switch (pname) {
                    case GL40.GL_TESS_CONTROL_OUTPUT_VERTICES -> plan.controlVertices();
                    case GL40.GL_TESS_GEN_MODE -> switch (domain.primitive()) {
                        case TRIANGLES -> GL11.GL_TRIANGLES;
                        case QUADS -> GL11.GL_QUADS;
                        case ISOLINES -> GL40.GL_ISOLINES;
                    };
                    case GL40.GL_TESS_GEN_SPACING -> switch (domain.spacing()) {
                        case EQUAL -> GL11.GL_EQUAL;
                        case FRACTIONAL_EVEN -> GL40.GL_FRACTIONAL_EVEN;
                        case FRACTIONAL_ODD -> GL40.GL_FRACTIONAL_ODD;
                    };
                    case GL40.GL_TESS_GEN_VERTEX_ORDER -> domain.clockwise() ? GL11.GL_CW : GL11.GL_CCW;
                    case GL40.GL_TESS_GEN_POINT_MODE -> domain.pointMode() ? GL11.GL_TRUE : GL11.GL_FALSE;
                    default -> throw new AssertionError(pname);
                };
            }
            case GL31.GL_ACTIVE_UNIFORM_BLOCKS, GL31.GL_ACTIVE_UNIFORM_BLOCK_MAX_NAME_LENGTH -> {
                var prog = shaderManager.getProgram(program);
                if (prog == null) {
                    s().recordError(isShader(program) ? GL11.GL_INVALID_OPERATION : GL11.GL_INVALID_VALUE);
                    yield -1;
                }
                if (!prog.linked) yield 0;
                yield pname == GL31.GL_ACTIVE_UNIFORM_BLOCKS ? prog.uniformBlocks.count() : prog.uniformBlocks.maxNameLength();
            }
            case GL20.GL_ACTIVE_UNIFORMS -> {
                final var entries = getOrBuildUniformEntries(program);
                yield entries != null ? entries.size() : 0;
            }
            case GL20.GL_ACTIVE_UNIFORM_MAX_LENGTH -> {
                final var entries = getOrBuildUniformEntries(program);
                int max = 0;
                if (entries != null) for (UniformEntry e : entries) max = Math.max(max, e.name().length() + 1);
                yield max;
            }
            case GL20.GL_ACTIVE_ATTRIBUTES -> {
                final ShaderManager.ProgramObject prog = shaderManager.getProgram(program);
                yield prog != null ? prog.getActiveAttribNames().size() : 0;
            }
            case GL20.GL_ACTIVE_ATTRIBUTE_MAX_LENGTH -> {
                final ShaderManager.ProgramObject prog = shaderManager.getProgram(program);
                int max = 0;
                if (prog != null) for (String n : prog.getActiveAttribNames()) max = Math.max(max, n.length() + 1);
                yield max;
            }
            default -> 0;
        };
    }

    private List<UniformEntry> getOrBuildUniformEntries(int program) {
        final ShaderManager.ProgramObject prog = shaderManager.getProgram(program);
        if (prog == null || !prog.linked) return null;
        if (prog.uniformEntries != null) return prog.uniformEntries;
        int[] opaqueTypes = null;
        for (var stage : prog.stages) {
            for (var declaration : stage.reflection.declarations()) {
                if (declaration.structure()) continue;
                int location = prog.nameToLocation.getInt(declaration.name());
                if (location < 0) continue;
                if (opaqueTypes == null) opaqueTypes = new int[prog.uniformSlotCount];
                int[] slots = prog.splitOpaqueSlots(location);
                opaqueTypes[slots == null ? location : slots[0]] = OpaqueUniformTypes.glType(declaration.type());
            }
        }
        final ObjectArrayList<UniformEntry> result = new ObjectArrayList<>(prog.nameToLocation.size());
        for (var iterator = FastutilIterators.fastIterator(prog.nameToLocation); iterator.hasNext(); ) {
            var e = iterator.next();
            final String name = e.getKey();
            final int loc = e.getIntValue();
            final int[] slots = prog.splitOpaqueSlots(loc);
            if (slots != null && slots[0] != loc) continue;
            int glType = opaqueTypes == null ? GL11.GL_NONE : opaqueTypes[loc];
            int arrayLen = slots == null ? 1 : slots.length;
            if (glType == GL11.GL_NONE) {
                UniformMemberInfo umi = prog.anyBlockMemberInfo(loc);
                if (umi == null) umi = prog.locationToMemberInfo.get(loc);
                if (umi != null) {
                    glType = FormatMap.mapMemberInfoToGlType(umi);
                    arrayLen = Math.max(1, umi.arrayLen());
                } else {
                    glType = GL20.GL_FLOAT_VEC4;
                }
            }
            String sourceName = GlslVulkanPreprocess.sourceName(name);
            if (prog.arrayLenBySlot[loc] > 0) sourceName += "[0]";
            result.add(new UniformEntry(sourceName, glType, arrayLen));
        }
        result.sort(Comparator.comparing(UniformEntry::name));
        final List<UniformEntry> immutable = Collections.unmodifiableList(result);
        prog.uniformEntries = immutable;
        return immutable;
    }

    @Override
    public void getAttachedShaders(int program, IntBuffer count, IntBuffer shaders) {
        shaderManager.getAttachedShaders(program, count, shaders);
    }

    @Override
    public String getShaderSource(int shader, int maxLength) {
        final String src = shaderManager.getShaderSource(shader);
        return maxLength > 0 && src.length() > maxLength ? src.substring(0, maxLength) : src;
    }

    @Override
    public void getProgramiv(int program, int pname, IntBuffer params) {
        if (pname == GL43.GL_COMPUTE_WORK_GROUP_SIZE) {
            final ShaderManager.ProgramObject prog = shaderManager.getProgram(program);
            if (prog == null || !prog.linked || prog.compute.spirv == null) {
                rejectStageQuery(program, prog);
                return;
            }
            params.duplicate().put(SpirvPatcher.parseLocalSize(prog.compute.spirv));
            return;
        }
        if (params.hasRemaining()) {
            int value = programParameter(program, pname);
            if (value >= 0) params.put(params.position(), value);
        }
    }

    @Override
    public String getActiveUniform(int program, int index, int maxLength, IntBuffer sizeType) {
        final List<UniformEntry> entries = getOrBuildUniformEntries(program);
        if (entries == null || index < 0 || index >= entries.size()) {
            if (sizeType != null && sizeType.remaining() >= 2) {
                sizeType.put(sizeType.position(), 1);
                sizeType.put(sizeType.position() + 1, GL20.GL_FLOAT_VEC4);
            }
            return "";
        }
        final UniformEntry e = entries.get(index);
        if (sizeType != null && sizeType.remaining() >= 2) {
            sizeType.put(sizeType.position(), e.arrayLen());
            sizeType.put(sizeType.position() + 1, e.glType());
        }
        return maxLength > 0 && e.name().length() > maxLength ? e.name().substring(0, maxLength) : e.name();
    }

    @Override
    public void getActiveUniform(int program, int index, IntBuffer length, IntBuffer size, IntBuffer type, ByteBuffer name) {
        final List<UniformEntry> entries = getOrBuildUniformEntries(program);
        final UniformEntry e = (entries != null && index >= 0 && index < entries.size()) ? entries.get(index) : null;
        if (size != null && size.hasRemaining()) size.put(size.position(), e != null ? e.arrayLen() : 1);
        if (type != null && type.hasRemaining()) type.put(type.position(), e != null ? e.glType() : GL20.GL_FLOAT_VEC4);
        writeUtf8(e != null ? e.name() : "", length, name);
    }

    @Override
    public void bindAttribLocation(int program, int index, CharSequence name) {
        final ShaderManager.ProgramObject prog = shaderManager.getProgram(program);
        if (prog != null) {
            prog.attribLocationBindings.put(name.toString(), index);
        }
    }

    @Override
    public int getAttribLocation(int program, CharSequence name) {
        final ShaderManager.ProgramObject prog = shaderManager.getProgram(program);
        if (prog == null) return -1;
        if (prog.linked) return prog.resolvedAttribLocations.getInt(name.toString());
        return prog.attribLocationBindings.getInt(name.toString());
    }

    @Override
    public int getAttribLocation(int program, ByteBuffer name) {
        return getAttribLocation(program, shaderName(name));
    }

    @Override
    public int getUniformLocation(int program, CharSequence name) {
        return shaderManager.getUniformLocation(program, name.toString());
    }

    @Override
    public int getUniformLocation(int program, ByteBuffer name) {
        return getUniformLocation(program, shaderName(name));
    }

    @Override
    public void getUniformfv(int program, int location, FloatBuffer params) {
        readUniform(program, location, params);
    }

    @Override
    public void getUniformiv(int program, int location, IntBuffer params) {
        readUniform(program, location, params);
    }

    private void readUniform(int program, int location, Buffer params) {
        final var prog = shaderManager.getProgram(program);
        if (prog == null || !prog.linked || location < 0 || location >= prog.uniformSlotCount || !params.hasRemaining()) return;
        final int kind = prog.locationKind[location];
        if (kind != ShaderManager.ProgramObject.LOCATION_KIND_PLAIN) {
            final String name = prog.locationName[location];
            final int unit = kind == ShaderManager.ProgramObject.LOCATION_KIND_SAMPLER
                ? prog.samplerTextureUnits.getInt(name) : prog.imageTextureUnits.getInt(name);
            putUniformComponent(params, 0, Math.max(0, unit));
            return;
        }
        final var info = prog.memberInfo(location);
        if (info == null) return;
        final int index = prog.arrayIndexBySlot[location];
        final int base = location - index;
        final float[] data = s().uniformStaging(prog).uniformDataBySlot[base];
        final int count = Math.min(params.remaining(), info.vectorSize() * info.columns());
        final int start = index * info.wordsPerElement();
        for (int i = 0; i < count; i++) {
            final int offset = start + (info.baseType() == Spvc.SPVC_BASETYPE_FP64 ? 2 * i : i);
            final float raw = data != null && offset < data.length ? data[offset] : 0f;
            final int bits = Float.floatToRawIntBits(raw);
            final double value = switch (info.baseType()) {
                case Spvc.SPVC_BASETYPE_FP32 -> raw;
                case Spvc.SPVC_BASETYPE_FP64 -> {
                    final int high = data != null && offset + 1 < data.length ? Float.floatToRawIntBits(data[offset + 1]) : 0;
                    yield Double.longBitsToDouble((long) high << 32 | Integer.toUnsignedLong(bits));
                }
                case Spvc.SPVC_BASETYPE_UINT32 -> Integer.toUnsignedLong(bits);
                case Spvc.SPVC_BASETYPE_BOOLEAN -> bits == 0 ? 0 : 1;
                default -> bits;
            };
            putUniformComponent(params, i, value);
        }
    }

    private static void putUniformComponent(Buffer params, int component, double value) {
        final int index = params.position() + component;
        if (params instanceof FloatBuffer floats) floats.put(index, (float) value);
        else ((IntBuffer) params).put(index, (int) (long) Math.copySign(Math.floor(Math.abs(value) + 0.5), value));
    }

    @Override
    public void getShaderSource(int shader, IntBuffer length, ByteBuffer source) {
        writeUtf8(shaderManager.getShaderSource(shader), length, source);
    }

    // Validate before borrowing staging storage. A rejected write must preserve both GL readback and GPU data.
    private static boolean acceptsUniformWrite(ContextState st, int location, int vectorWidth, int count) {
        final var prog = st.boundProgramObj;
        if (prog == null || location < 0 || location >= prog.uniformSlotCount) return false;
        final int width = prog.booleanWidth(location);
        if (prog.locationKind[location] != ShaderManager.ProgramObject.LOCATION_KIND_PLAIN
            || width != 0 && (width != vectorWidth || count > 1 && prog.arrayLenBySlot[location] == 0)) {
            st.recordError(GL11.GL_INVALID_OPERATION);
            return false;
        }
        return count > 0;
    }

    private float[] vectorStorage(ContextState st, int location, int width, int count) {
        return acceptsUniformWrite(st, location, width, count) ? pipelineApplier.reuseOrAlloc(st, location, width * count) : null;
    }

    private static boolean validResourceUnit(ContextState state, byte kind, int unit) {
        int limit = kind == ShaderManager.ProgramObject.LOCATION_KIND_SAMPLER
            ? ContextState.MAX_TEXTURE_UNITS : ContextState.MAX_IMAGE_UNITS;
        if (unit >= 0 && unit < limit) return true;
        state.recordError(GL11.GL_INVALID_VALUE);
        return false;
    }

    private static void setResourceUnit(ContextState state, ShaderManager.ProgramObject program, int location, int unit) {
        if (program.locationKind[location] == ShaderManager.ProgramObject.LOCATION_KIND_SAMPLER) {
            if (program.locationSamplerUnit[location] == unit) return;
            program.locationSamplerUnit[location] = unit;
            program.samplerTextureUnits.put(program.locationName[location], unit);
            program.samplerUnitsDirty = true;
        } else if (program.imageTextureUnits.put(program.locationName[location], unit) == unit) {
            return;
        }
        state.samplerBindGen++;
    }

    @Override
    public void uniform1i(int location, int v0) {
        if (location < 0) return;
        final ContextState st = s();
        final ShaderManager.ProgramObject prog = st.boundProgramObj;
        if (prog != null) {
            final boolean inBounds = location < prog.locationKind.length;
            final byte kind = inBounds ? prog.locationKind[location] : ShaderManager.ProgramObject.LOCATION_KIND_PLAIN;
            if (kind != ShaderManager.ProgramObject.LOCATION_KIND_PLAIN) {
                if (validResourceUnit(st, kind, v0)) setResourceUnit(st, prog, location, v0);
                return;
            }
            if (debugLabels.isEnabled() && !inBounds && !prog.allSamplerNames.isEmpty() && v0 >= 0 && v0 <= 31) {
                LOG.warn("uniform1i: loc={} val={} prog={} -- location NOT in locationToName (samplers={})", location, v0, st.boundProgram, prog.allSamplerNames);
            }
        } else if (debugLabels.isEnabled() && v0 >= 0 && v0 <= 16) {
            LOG.warn("uniform1i: loc={} val={} -- NO program bound", location, v0);
        }
        storeInteger(st, location, v0);
    }

    private void storeInteger(ContextState st, int location, int v0) {
        final float[] a = vectorStorage(st, location, 1, 1);
        if (a == null) return;
        a[0] = Float.intBitsToFloat(v0);
        pipelineApplier.putIntUniform(st, location, a);
    }

    @Override
    public void uniform1f(int location, float v0) {
        if (location < 0) return;
        final ContextState st = s();
        final float[] a = vectorStorage(st, location, 1, 1);
        if (a == null) return;
        a[0] = v0;
        pipelineApplier.putFloatUniform(st, location, a);
    }

    @Override
    public void uniform2f(int location, float v0, float v1) {
        if (location < 0) return;
        final ContextState st = s();
        final float[] a = vectorStorage(st, location, 2, 1);
        if (a == null) return;
        a[0] = v0;
        a[1] = v1;
        pipelineApplier.putFloatUniform(st, location, a);
    }

    @Override
    public void uniform2i(int location, int v0, int v1) {
        if (location < 0) return;
        final ContextState st = s();
        final float[] a = vectorStorage(st, location, 2, 1);
        if (a == null) return;
        a[0] = Float.intBitsToFloat(v0);
        a[1] = Float.intBitsToFloat(v1);
        pipelineApplier.putIntUniform(st, location, a);
    }

    @Override
    public void uniform3f(int location, float v0, float v1, float v2) {
        if (location < 0) return;
        final ContextState st = s();
        final float[] a = vectorStorage(st, location, 3, 1);
        if (a == null) return;
        a[0] = v0;
        a[1] = v1;
        a[2] = v2;
        pipelineApplier.putFloatUniform(st, location, a);
    }

    @Override
    public void uniform3i(int location, int v0, int v1, int v2) {
        if (location < 0) return;
        final ContextState st = s();
        final float[] a = vectorStorage(st, location, 3, 1);
        if (a == null) return;
        a[0] = Float.intBitsToFloat(v0);
        a[1] = Float.intBitsToFloat(v1);
        a[2] = Float.intBitsToFloat(v2);
        pipelineApplier.putIntUniform(st, location, a);
    }

    @Override
    public void uniform4f(int location, float v0, float v1, float v2, float v3) {
        if (location < 0) return;
        final ContextState st = s();
        final float[] a = vectorStorage(st, location, 4, 1);
        if (a == null) return;
        a[0] = v0;
        a[1] = v1;
        a[2] = v2;
        a[3] = v3;
        pipelineApplier.putFloatUniform(st, location, a);
    }

    @Override
    public void uniform4i(int location, int v0, int v1, int v2, int v3) {
        if (location < 0) return;
        final ContextState st = s();
        final float[] a = vectorStorage(st, location, 4, 1);
        if (a == null) return;
        a[0] = Float.intBitsToFloat(v0);
        a[1] = Float.intBitsToFloat(v1);
        a[2] = Float.intBitsToFloat(v2);
        a[3] = Float.intBitsToFloat(v3);
        pipelineApplier.putIntUniform(st, location, a);
    }

    @Override
    public void uniform1fv(int location, FloatBuffer value) {
        storeFloatUniform(location, value, 1);
    }

    @Override
    public void uniform2(int location, FloatBuffer value) {
        storeFloatUniform(location, value, 2);
    }

    @Override
    public void uniform1iv(int location, IntBuffer value) {
        if (location < 0 || !value.hasRemaining()) return;
        final ContextState state = s();
        final var program = state.boundProgramObj;
        if (program != null && location < program.uniformSlotCount
            && program.locationKind[location] != ShaderManager.ProgramObject.LOCATION_KIND_PLAIN) {
            final int[] slots = program.splitOpaqueSlots(location);
            final int position = value.position();
            if (slots == null) {
                if (value.remaining() > 1 && program.arrayLenBySlot[location] == 0) state.recordError(GL11.GL_INVALID_OPERATION);
                else uniform1i(location, value.get(position));
                return;
            }
            final int start = program.arrayIndexBySlot[location];
            final int count = Math.min(value.remaining(), slots.length - start);
            // A failed upload must leave every binding intact. GL ignores elements beyond the array.
            for (int i = 0; i < count; i++) {
                if (!validResourceUnit(state, program.locationKind[location], value.get(position + i))) return;
            }
            for (int i = 0; i < count; i++) setResourceUnit(state, program, slots[start + i], value.get(position + i));
            return;
        }
        storeIntUniform(location, value, 1);
    }

    @Override
    public void uniform2iv(int location, IntBuffer value) {
        storeIntUniform(location, value, 2);
    }

    @Override
    public void uniform3iv(int location, IntBuffer value) {
        storeIntUniform(location, value, 3);
    }

    @Override
    public void uniform4iv(int location, IntBuffer value) {
        storeIntUniform(location, value, 4);
    }

    private void storeIntUniform(int location, IntBuffer value, int width) {
        if (location < 0) return;
        final ContextState st = s();
        final int pos = value.position();
        final float[] v = vectorStorage(st, location, width, value.remaining() / width);
        if (v == null) return;
        for (int i = 0; i < v.length; i++) v[i] = Float.intBitsToFloat(value.get(pos + i));
        pipelineApplier.putIntUniform(st, location, v);
    }

    private void storeFloatUniform(int location, FloatBuffer value, int width) {
        final ContextState st = s();
        final int count = value.remaining() / width;
        if (!acceptsUniformWrite(st, location, width, count)) return;
        final int length = count * width;
        pipelineApplier.putUniformFv(st, location, length == value.remaining() ? value : value.slice(value.position(), length));
    }

    @Override
    public void uniform3(int location, FloatBuffer value) {
        storeFloatUniform(location, value, 3);
    }

    @Override
    public void uniform4(int location, FloatBuffer value) {
        storeFloatUniform(location, value, 4);
    }

    @Override
    public void uniform1fv(int location, float[] values) {
        storeFloatUniform(location, values, 1);
    }

    @Override
    public void uniform3fv(int location, float[] values) {
        storeFloatUniform(location, values, 3);
    }

    @Override
    public void uniform4fv(int location, float[] values) {
        storeFloatUniform(location, values, 4);
    }

    private void storeFloatUniform(int location, float[] values, int width) {
        if (location < 0) return;
        final ContextState st = s();
        final float[] a = vectorStorage(st, location, width, values.length / width);
        if (a == null) return;
        System.arraycopy(values, 0, a, 0, a.length);
        pipelineApplier.putFloatUniform(st, location, a);
    }

    private void storeMatrix(int location, boolean transpose, FloatBuffer value, int size) {
        final ContextState st = s();
        if (acceptsUniformWrite(st, location, 0, value.remaining() / (size * size))) {
            pipelineApplier.storeMatrix(st, location, transpose, value, size);
        }
    }

    @Override
    public void uniformMatrix2(int location, boolean transpose, FloatBuffer value) {
        storeMatrix(location, transpose, value, 2);
    }

    @Override
    public void uniformMatrix3(int location, boolean transpose, FloatBuffer value) {
        storeMatrix(location, transpose, value, 3);
    }

    @Override
    public void uniformMatrix4(int location, boolean transpose, FloatBuffer value) {
        storeMatrix(location, transpose, value, 4);
    }

    @Override
    public void uniformMatrix3(int location, boolean transpose, float[] matrices) {
        storeMatrix(location, transpose, FloatBuffer.wrap(matrices), 3);
    }

    @Override
    public void uniformMatrix4(int location, boolean transpose, float[] matrices) {
        storeMatrix(location, transpose, FloatBuffer.wrap(matrices), 4);
    }

    @Override
    public void vertexAttrib2f(int index, float v0, float v1) {
        vertexAttrib4f(index, v0, v1, 0f, 1f);
    }

    @Override
    public void vertexAttrib3f(int index, float v0, float v1, float v2) {
        vertexAttrib4f(index, v0, v1, v2, 1f);
    }

    @Override
    public void vertexAttrib4f(int index, float v0, float v1, float v2, float v3) {
        final ContextState st = s();
        if (!validateVertexIndex(st, index)) return;
        st.setAttribDefault(index, GL11.GL_FLOAT, Float.floatToRawIntBits(v0), Float.floatToRawIntBits(v1),
            Float.floatToRawIntBits(v2), Float.floatToRawIntBits(v3));
    }

    @Override
    public void vertexAttribI4i(int index, int v0, int v1, int v2, int v3) {
        final ContextState st = s();
        if (validateVertexIndex(st, index)) st.setAttribDefault(index, GL11.GL_INT, v0, v1, v2, v3);
    }

    @Override
    public void vertexAttribI4ui(int index, int v0, int v1, int v2, int v3) {
        final ContextState st = s();
        if (validateVertexIndex(st, index)) st.setAttribDefault(index, GL11.GL_UNSIGNED_INT, v0, v1, v2, v3);
    }

    @Override
    public int genBuffers() {
        return resourceManager.genBuffer();
    }

    @Override
    public void deleteBuffers(int buffer) {
        deleteBuffer(buffer);
    }

    @Override
    public void deleteBuffers(IntBuffer buffers) {
        for (int i = 0; i < buffers.remaining(); i++) {
            deleteBuffer(buffers.get(buffers.position() + i));
        }
    }

    private void deleteBuffer(int buffer) {
        if (buffer != 0) {
            freePlainMappingFor(buffer, false);
            unbindDeletedBuffer(s(), buffer);
            resourceManager.detachTextureBuffers(buffer);
        }
        readbackShadows.release(buffer);
        resourceManager.deleteBuffer(buffer);
    }

    private static void unbindDeletedBuffer(ContextState st, int buffer) {
        final ContextState.VAOState vao = st.currentVao;
        boolean vaoChanged = false;
        for (int i = 0; i < ContextState.MAX_VERTEX_ATTRIBS; i++) {
            if (vao.bindingBuffer[i] == buffer) {
                vao.bindingBuffer[i] = 0;
                vaoChanged = true;
            }
            if (vao.attribVBO[i] == buffer) vao.attribVBO[i] = 0;
        }
        if (vao.elementBuffer == buffer) {
            vao.elementBuffer = 0;
            vaoChanged = true;
        }
        if (vaoChanged) st.bumpAttribStateGen();
        if (st.boundArrayBuffer == buffer) st.boundArrayBuffer = 0;
        if (st.boundIndirectBuffer == buffer) st.boundIndirectBuffer = 0;
        if (st.boundDispatchIndirectBuffer == buffer) st.boundDispatchIndirectBuffer = 0;
        if (st.boundCopyReadBuffer == buffer) st.boundCopyReadBuffer = 0;
        if (st.boundCopyWriteBuffer == buffer) st.boundCopyWriteBuffer = 0;
        if (st.boundUniformBuffer == buffer) st.boundUniformBuffer = 0;
        if (st.boundSSBO == buffer) st.boundSSBO = 0;
        if (st.boundTextureBuffer == buffer) st.boundTextureBuffer = 0;
        if (st.boundPixelPackBuffer == buffer) st.boundPixelPackBuffer = 0;
        if (st.boundPixelUnpackBuffer == buffer) st.boundPixelUnpackBuffer = 0;
        boolean uboChanged = false;
        boolean ssboChanged = false;
        for (int i = 0; i < ContextState.MAX_INDEXED_BUFFERS; i++) {
            if (st.boundUboByIndex[i] == buffer) {
                st.boundUboByIndex[i] = 0;
                st.uboRangeOffset[i] = 0;
                st.uboRangeSize[i] = 0;
                uboChanged = true;
            }
            if (st.boundSsboByIndex[i] == buffer) {
                st.boundSsboByIndex[i] = 0;
                st.ssboRangeOffset[i] = 0;
                st.ssboRangeSize[i] = 0;
                st.rangedStorageSlots &= ~(1 << i);
                ssboChanged = true;
            }
        }
        if (uboChanged) st.uboRangeGen++;
        if (ssboChanged) st.ssboBindGen++;
    }

    @Override
    public void bindBuffer(int target, int buffer) {
        final ContextState st = s();
        switch (target) {
            case GL15.GL_ARRAY_BUFFER -> st.boundArrayBuffer = buffer;
            case GL15.GL_ELEMENT_ARRAY_BUFFER -> st.currentVao.elementBuffer = buffer;
            case GL31.GL_UNIFORM_BUFFER -> st.boundUniformBuffer = buffer;
            case GL31.GL_TEXTURE_BUFFER -> st.boundTextureBuffer = buffer;
            case GL30.GL_PIXEL_UNPACK_BUFFER -> st.boundPixelUnpackBuffer = buffer;
            case GL30.GL_PIXEL_PACK_BUFFER -> st.boundPixelPackBuffer = buffer;
            case GL40.GL_DRAW_INDIRECT_BUFFER -> st.boundIndirectBuffer = buffer;
            case GL43.GL_DISPATCH_INDIRECT_BUFFER -> st.boundDispatchIndirectBuffer = buffer;
            case GL31.GL_COPY_READ_BUFFER -> st.boundCopyReadBuffer = buffer;
            case GL31.GL_COPY_WRITE_BUFFER -> st.boundCopyWriteBuffer = buffer;
            case GL43.GL_SHADER_STORAGE_BUFFER -> {
                st.boundSSBO = buffer;
                onBufferContentsWritten(buffer);
            }
        }
    }

    @Override
    public void bindBufferBase(int target, int index, int buffer) {
        bindIndexedBuffer(target, index, buffer, 0, 0, false);
    }

    @Override
    public void bindBufferRange(int target, int index, int buffer, long offset, long size) {
        bindIndexedBuffer(target, index, buffer, offset, size, true);
    }

    private static boolean validBufferIndex(ContextState state, int index) {
        if (index >= 0 && index < ContextState.MAX_INDEXED_BUFFERS) return true;
        state.recordError(GL11.GL_INVALID_VALUE);
        return false;
    }

    private void bindIndexedBuffer(int target, int index, int buffer, long offset, long size, boolean range) {
        final ContextState state = s();
        if (target != GL31.GL_UNIFORM_BUFFER && target != GL43.GL_SHADER_STORAGE_BUFFER) {
            state.recordError(GL11.GL_INVALID_ENUM);
            return;
        }
        if (!validBufferIndex(state, index)) return;
        // The data store may be allocated or resized after this binding is established.
        if (offset < 0 || (range && buffer != 0 && (size <= 0
            || (target == GL43.GL_SHADER_STORAGE_BUFFER && offset % ContextState.STORAGE_BUFFER_OFFSET_ALIGNMENT != 0)))) {
            state.recordError(GL11.GL_INVALID_VALUE);
            return;
        }
        if (buffer == 0) {
            offset = 0;
            size = 0;
        }
        if (target == GL31.GL_UNIFORM_BUFFER) {
            state.boundUboByIndex[index] = buffer;
            state.uboRangeOffset[index] = offset;
            state.uboRangeSize[index] = size;
            state.uboRangeGen++;
        } else {
            state.boundSsboByIndex[index] = buffer;
            state.ssboRangeOffset[index] = offset;
            state.ssboRangeSize[index] = size;
            if (size == 0) state.rangedStorageSlots &= ~(1 << index);
            else state.rangedStorageSlots |= 1 << index;
            state.ssboBindGen++;
        }
        bindBuffer(target, buffer);
    }

    @Override
    public int getUniformBlockIndex(int program, CharSequence name) {
        final ShaderManager.ProgramObject prog = shaderManager.getProgram(program);
        if (prog == null) {
            s().recordError(isShader(program) ? GL11.GL_INVALID_OPERATION : GL11.GL_INVALID_VALUE);
            return -1;
        }
        return prog.linked ? prog.uniformBlocks.index(name.toString()) : -1;
    }

    @Override
    public void uniformBlockBinding(int program, int blockIndex, int binding) {
        final ShaderManager.ProgramObject prog = shaderManager.getProgram(program);
        if (prog == null) {
            s().recordError(isShader(program) ? GL11.GL_INVALID_OPERATION : GL11.GL_INVALID_VALUE);
            return;
        }
        if (!prog.linked || blockIndex < 0 || blockIndex >= prog.uniformBlocks.count()
                || binding < 0 || binding >= ContextState.MAX_INDEXED_BUFFERS) {
            s().recordError(GL11.GL_INVALID_VALUE);
            return;
        }
        if (prog.uniformBlocks.bind(blockIndex, binding)) s().uboRangeGen++;
    }

    @Override
    public int getIndexedBufferBinding(int target, int index) {
        final ContextState state = s();
        if (target != GL31.GL_UNIFORM_BUFFER && target != GL43.GL_SHADER_STORAGE_BUFFER) {
            state.recordError(GL11.GL_INVALID_ENUM);
            return 0;
        }
        if (!validBufferIndex(state, index)) return 0;
        return target == GL31.GL_UNIFORM_BUFFER ? state.boundUboByIndex[index] : state.boundSsboByIndex[index];
    }

    private static boolean isIndexedBufferQuery(int pname) {
        return switch (pname) {
            case GL31.GL_UNIFORM_BUFFER_BINDING, GL31.GL_UNIFORM_BUFFER_START, GL31.GL_UNIFORM_BUFFER_SIZE,
                 GL43.GL_SHADER_STORAGE_BUFFER_BINDING, GL43.GL_SHADER_STORAGE_BUFFER_START, GL43.GL_SHADER_STORAGE_BUFFER_SIZE -> true;
            default -> false;
        };
    }

    @Override
    public long getInteger64Indexed(int pname, int index) {
        final ContextState state = s();
        if (isVertexBindingQuery(pname)) return vertexBindingParam(state, pname, index);
        if (isIndexedBufferQuery(pname) && !validBufferIndex(state, index)) return 0;
        return switch (pname) {
            case GL43.GL_SHADER_STORAGE_BUFFER_BINDING -> state.boundSsboByIndex[index];
            case GL43.GL_SHADER_STORAGE_BUFFER_START -> state.ssboRangeOffset[index];
            case GL43.GL_SHADER_STORAGE_BUFFER_SIZE -> state.ssboRangeSize[index];
            case GL31.GL_UNIFORM_BUFFER_BINDING -> state.boundUboByIndex[index];
            case GL31.GL_UNIFORM_BUFFER_START -> state.uboRangeOffset[index];
            case GL31.GL_UNIFORM_BUFFER_SIZE -> state.uboRangeSize[index];
            default -> getIntegerIndexed(pname, index);
        };
    }

    @Override
    public float getFloatIndexed(int pname, int index) {
        return (float) getDoubleIndexed(pname, index);
    }

    @Override
    public double getDoubleIndexed(int pname, int index) {
        if (isVertexBindingQuery(pname)) return vertexBindingParam(s(), pname, index);
        if (isIndexedBufferQuery(pname)) return getInteger64Indexed(pname, index);
        return switch (pname) {
            case GL11.GL_VIEWPORT -> {
                requireViewportZero(index);
                yield s().viewportX;
            }
            case GL11.GL_DEPTH_RANGE -> {
                requireViewportZero(index);
                yield s().viewportDepthNear;
            }
            default -> getIntegerIndexed(pname, index);
        };
    }

    @Override
    public int getIntegerIndexed(int pname, int index) {
        if (isIndexedBufferQuery(pname)) return (int) Math.min(Integer.MAX_VALUE, getInteger64Indexed(pname, index));
        final ContextState cs = s();
        if (isVertexBindingQuery(pname)) {
            final long value = vertexBindingParam(cs, pname, index);
            return pname == GL43.GL_VERTEX_BINDING_OFFSET ? (int) Math.min(value, Integer.MAX_VALUE) : (int) value;
        }
        if (index < 0 || index >= ContextState.MAX_IMAGE_UNITS) return unknownGetInteger(pname);
        return switch (pname) {
            case GL11.GL_BLEND, GL11.GL_SCISSOR_TEST -> isEnabledIndexed(pname, index) ? GL11.GL_TRUE : GL11.GL_FALSE;
            case GL11.GL_COLOR_WRITEMASK -> {
                if (index >= ContextState.MAX_COLOR_ATTACHMENTS) yield unknownGetInteger(pname);
                yield (cs.pipeline.colorWriteMasks[index] & SDL_GPU_COLORCOMPONENT_R) != 0 ? GL11.GL_TRUE : GL11.GL_FALSE;
            }
            case GL11.GL_VIEWPORT -> {
                final float x = getFloatIndexed(pname, index);
                yield x < 0 ? -Math.round(-x) : Math.round(x);
            }
            case GL11.GL_SCISSOR_BOX -> {
                requireViewportZero(index);
                yield cs.scissorX;
            }
            case GL11.GL_DEPTH_RANGE -> (int) (Integer.MAX_VALUE * getDoubleIndexed(pname, index));
            case GL42.GL_IMAGE_BINDING_NAME -> cs.boundStorageTextureByUnit[index];
            case GL42.GL_IMAGE_BINDING_LEVEL -> cs.boundStorageTextureLevel[index];
            case GL42.GL_IMAGE_BINDING_LAYERED -> cs.boundStorageTextureLayered[index] ? GL11.GL_TRUE : GL11.GL_FALSE;
            case GL42.GL_IMAGE_BINDING_LAYER -> cs.boundStorageTextureLayer[index];
            case GL42.GL_IMAGE_BINDING_ACCESS -> cs.boundStorageTextureAccess[index];
            case GL42.GL_IMAGE_BINDING_FORMAT -> cs.boundStorageTextureFormat[index];
            default -> unknownGetInteger(pname);
        };
    }

    @Override
    public void bufferData(int target, long size, int usage) {
        final ContextState cs = s();
        final int glId = cs.getBoundBuffer(target);
        if (glId == 0) return;
        if (refuseImmutable(glId, "glBufferData on immutable storage")) return;
        respecifyStore(cs, target, glId, size, usage);
    }

    private long createBufferStore(int glId, int sdlUsage, long size) {
        // SDL binds the entire allocation. A pool bucket would inflate an SSBO runtime array's length.
        if ((sdlUsage & SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_WRITE) != 0)
            return resourceManager.createExactStorageBuffer(glId, sdlUsage, size);
        return resourceManager.createBuffer(glId, sdlUsage, size);
    }

    private void respecifyStore(ContextState cs, int target, int glId, long size, int usage) {
        BufferParams.sdlBytes(size);
        freePlainMappingFor(glId, true);
        if (target == GL31.GL_UNIFORM_BUFFER) {
            final ByteBuffer shadow = replaceUniformStore(cs, glId, size, usage);
            if (shadow != null) MemoryUtilities.memSet(shadow, 0);
            return;
        }
        final int sdlUsage = storeUsage(target, glId);
        readbackShadows.release(glId);
        final boolean trackEbo = tracksEbo(target, glId);
        resourceManager.deleteBuffer(glId);
        createBufferStore(glId, sdlUsage, size);
        resourceManager.recordBufferGlParams(glId, usage, BufferParams.MUTABLE_STORE);
        rebindReplacedStore(cs, glId);
        if (trackEbo) resourceManager.markEboShadowWanted(glId);
    }

    private boolean tracksEbo(int target, int glId) {
        return target == GL15.GL_ELEMENT_ARRAY_BUFFER || resourceManager.isEboShadowWanted(glId);
    }

    private void shadowStoreWrite(int target, int glId, ByteBuffer data, long offset) {
        if (resourceManager.mirrorShadowRegions(glId, data, offset)) return;
        if (offset == 0 && data.remaining() == resourceManager.getBufferSize(glId) && tracksEbo(target, glId)) {
            resourceManager.mirrorEboShadowFull(glId, data);
        }
    }

    private static void rebindReplacedStore(ContextState cs, int glId) {
        for (int buffer : cs.currentVao.bindingBuffer) {
            if (buffer == glId) {
                cs.bumpAttribStateGen();
                break;
            }
        }
        if (isBoundAsSsbo(cs, glId)) cs.ssboBindGen++;
    }

    private ByteBuffer replaceUniformStore(ContextState cs, int glId, long size, int usage) {
        final int bytes = Math.toIntExact(size);
        readbackShadows.release(glId);
        resourceManager.deleteBuffer(glId);
        resourceManager.recordBufferGlParams(glId, usage, BufferParams.MUTABLE_STORE);
        resourceManager.recordBufferSizeOnly(glId, size);
        rebindReplacedStore(cs, glId);
        cs.uboRangeGen++;
        return bytes > 0 ? resourceManager.getOrAllocUboShadow(glId, bytes) : null;
    }

    private void freePlainMappingFor(int glId, boolean warn) {
        final ByteBuffer staging = resourceManager.takePlainStaging(glId);
        if (staging == null) return;
        MemoryUtilities.memFree(staging);
        if (warn) warnInvalidBufferOp("glBufferData on mapped buffer", glId);
    }

    private boolean refuseImmutable(int glId, String op) {
        if (resourceManager.getBufferStorageFlags(glId) == BufferParams.MUTABLE_STORE) return false;
        warnInvalidBufferOp(op, glId);
        return true;
    }

    @Override
    public boolean isBufferImmutable(int glId) {
        return resourceManager.getBufferStorageFlags(glId) != BufferParams.MUTABLE_STORE;
    }

    private void warnInvalidBufferOp(String op, int glId) {
        LOG.warn("{} (buffer {})", op, glId, new Throwable());
    }

    @Override
    public void bufferData(int target, ByteBuffer data, int usage) {
        final ContextState cs = s();
        final int glId = cs.getBoundBuffer(target);
        if (glId == 0 || data == null) return;
        if (refuseImmutable(glId, "glBufferData on immutable storage")) return;
        respecifyStore(cs, target, glId, data, usage);
    }

    private void respecifyStore(ContextState cs, int target, int glId, ByteBuffer data, int usage) {
        final long dataSize = data.remaining();
        freePlainMappingFor(glId, true);
        if (target == GL31.GL_UNIFORM_BUFFER) {
            final ByteBuffer shadow = replaceUniformStore(cs, glId, dataSize, usage);
            if (shadow != null) shadow.put(0, data, data.position(), data.remaining());
            return;
        }
        final int sdlUsage = storeUsage(target, glId);
        readbackShadows.release(glId);
        final boolean unpack = target == GL30.GL_PIXEL_UNPACK_BUFFER && !isBoundAsSsbo(cs, glId);
        final ResourceManager.PboStaging previous = unpack ? resourceManager.takePboStaging(glId) : null;
        final boolean trackEbo = tracksEbo(target, glId);
        final boolean trackArray = target == GL15.GL_ARRAY_BUFFER && resourceManager.hasArrayShadow(glId);
        resourceManager.deleteBuffer(glId);
        final long handle = createBufferStore(glId, sdlUsage, dataSize);
        resourceManager.recordBufferGlParams(glId, usage, BufferParams.MUTABLE_STORE);
        rebindReplacedStore(cs, glId);
        if (trackEbo) resourceManager.markEboShadowWanted(glId);
        if (handle != 0) {
            writeStore(cs, data, handle, 0, false);
            if (trackEbo) resourceManager.mirrorEboShadowFull(glId, data);
            if (trackArray && dataSize > 0) resourceManager.mirrorArrayShadowFull(glId, data);
            onBufferContentsWritten(glId);
            if (unpack) {
                if (previous != null) previous.bytes().limit(0);
                resourceManager.stagePixelUnpackWrite(glId, 0, data, previous);
            }
            if (target == GL40.GL_DRAW_INDIRECT_BUFFER && dataSize > 0 && !isBoundAsSsbo(cs, glId)) {
                resourceManager.retainIndirectShadow(glId, data);
            }
        } else if (previous != null) {
            MemoryUtilities.memFree(previous.bytes());
        }
    }


    @Override
    public void bufferData(int target, FloatBuffer data, int usage) {
        if (data != null) bufferData(target, MemoryUtilities.memByteBuffer(data), usage);
    }

    @Override
    public void bufferData(int target, ShortBuffer data, int usage) {
        if (data != null) bufferData(target, MemoryUtilities.memByteBuffer(data), usage);
    }

    @Override
    public void bufferData(int target, IntBuffer data, int usage) {
        if (data != null) bufferData(target, MemoryUtilities.memByteBuffer(data), usage);
    }

    @Override
    public void bufferData(int target, DoubleBuffer data, int usage) {
        if (data != null) bufferData(target, MemoryUtilities.memByteBuffer(data), usage);
    }

    private static final int STACK_PRIM_BYTES_MAX = 64 * 1024;

    @Override
    public void bufferData(int target, int[] data, int usage) {
        final int bytes = data.length * 4;
        if (bytes <= STACK_PRIM_BYTES_MAX) {
            try (var stack = MemoryStack.stackPush()) {
                final ByteBuffer buf = stack.malloc(bytes);
                buf.asIntBuffer().put(data);
                buf.position(0).limit(bytes);
                bufferData(target, buf, usage);
            }
            return;
        }
        final ByteBuffer buf = MemoryUtilities.memAlloc(bytes);
        try {
            buf.asIntBuffer().put(data);
            bufferData(target, buf, usage);
        } finally {
            MemoryUtilities.memFree(buf);
        }
    }

    @Override
    public void bufferData(int target, float[] data, int usage) {
        final int bytes = data.length * 4;
        if (bytes <= STACK_PRIM_BYTES_MAX) {
            try (var stack = MemoryStack.stackPush()) {
                final ByteBuffer buf = stack.malloc(bytes);
                buf.asFloatBuffer().put(data);
                buf.position(0).limit(bytes);
                bufferData(target, buf, usage);
            }
            return;
        }
        final ByteBuffer buf = MemoryUtilities.memAlloc(bytes);
        try {
            buf.asFloatBuffer().put(data);
            bufferData(target, buf, usage);
        } finally {
            MemoryUtilities.memFree(buf);
        }
    }

    @Override
    public void bufferSubData(int target, long offset, ByteBuffer data) {
        final ContextState cs = s();
        final int glId = cs.getBoundBuffer(target);
        if (glId == 0 || data == null) return;
        writeSubData(cs, target, glId, offset, data);
    }

    private void writeSubData(ContextState cs, int target, int glId, long offset, ByteBuffer data) {
        final ByteBuffer shadow = resourceManager.getUboShadow(glId);
        if (shadow != null) {
            if (offset < 0 || offset > resourceManager.getBufferSize(glId) - data.remaining()) {
                warnInvalidBufferOp("glBufferSubData out of range on uniform buffer", glId);
                return;
            }
            shadow.position(0);
            ByteRegionCopy.copyByteRegion(data, data.position(), shadow, (int) offset, data.remaining());
            cs.uboRangeGen++;
            return;
        }
        final long handle = resourceManager.getBufferHandle(glId);
        if (handle != 0) {
            if (offset < 0 || offset > resourceManager.getBufferSize(glId) - data.remaining()) {
                warnInvalidBufferOp("glBufferSubData out of range", glId);
                return;
            }
            drainMappedWrites(cs, glId);
            if (target == GL43.GL_SHADER_STORAGE_BUFFER) {
                if (frameManager.getCommandBuffer() != 0) {
                    resourceManager.uploadToBuffer(frameManager.ensureCopyPass(), data, handle, offset, false);
                    shadowStoreWrite(target, glId, data, offset);
                    cs.frameUses.add(handle);
                } else {
                    FrameManager.warnDroppedOutsideFrame("bufferSubData(GL_SHADER_STORAGE_BUFFER)");
                }
                onBufferContentsWritten(glId);
                return;
            }
            writeStore(cs, data, handle, offset, false);
            shadowStoreWrite(target, glId, data, offset);
            final boolean unpack = target == GL30.GL_PIXEL_UNPACK_BUFFER && !isBoundAsSsbo(cs, glId);
            final ResourceManager.PboStaging previous = unpack ? resourceManager.takePboStaging(glId) : null;
            onBufferContentsWritten(glId);
            if (unpack) resourceManager.stagePixelUnpackWrite(glId, offset, data, previous);
        }
    }

    @Override
    public void bufferSubData(int target, long offset, ShortBuffer data) {
        if (data != null) bufferSubData(target, offset, MemoryUtilities.memByteBuffer(data));
    }

    @Override
    public void bufferSubData(int target, long offset, IntBuffer data) {
        if (data != null) bufferSubData(target, offset, MemoryUtilities.memByteBuffer(data));
    }

    @Override
    public void bufferSubData(int target, long offset, FloatBuffer data) {
        if (data != null) bufferSubData(target, offset, MemoryUtilities.memByteBuffer(data));
    }

    @Override
    public void bufferSubData(int target, long offset, DoubleBuffer data) {
        if (data != null) bufferSubData(target, offset, MemoryUtilities.memByteBuffer(data));
    }

    @Override
    public int getBoundBuffer(int target) {
        return s().getBoundBuffer(target);
    }

    @Override
    public ByteBuffer mapBuffer(int target, int access) {
        final int glId = getBoundBuffer(target);
        final long size = resourceManager.getBufferSize(glId);
        if (size <= 0) {
            LOG.error("mapBuffer: buffer {} has no known size, cannot map", glId);
            return null;
        }
        return mapBufferRange(target, 0, size, BufferParams.accessEnumToBits(access));
    }

    @Override
    public ByteBuffer mapBuffer(int target, int access, long length, ByteBuffer old_buffer) {
        return mapBufferRange(target, 0, length, BufferParams.accessEnumToBits(access));
    }

    @Override
    public boolean unmapBuffer(int target) {
        final ContextState cs = s();
        final int glId = cs.getBoundBuffer(target);

        final PersistentMapping mapped = resourceManager.getPersistentMapping(glId);
        if (mapped != null) {
            persistentSync.consumeDirtyRange(glId, mapped);
            if (mapped.sharesUniformStore) cs.uboRangeGen++;
            final PersistentMapping pm = resourceManager.removePersistentMapping(glId);
            if (pm != null) resourceManager.releasePersistentStaging(pm, glId, "unmap");
            return true;
        }

        final MappedRange m = cs.mappingScratch;
        if (!resourceManager.takePlainMapping(glId, m)) {
            warnInvalidBufferOp("glUnmapBuffer on unmapped buffer", glId);
            return false;
        }

        final ByteBuffer staging = m.staging;
        m.staging = null;
        final boolean writeMap = (m.accessFlags & GL30.GL_MAP_WRITE_BIT) != 0;
        final boolean unordered = (m.accessFlags & GL30.GL_MAP_UNSYNCHRONIZED_BIT) != 0;

        if (target == GL30.GL_PIXEL_UNPACK_BUFFER) {
            staging.position(0).limit((int) m.length);
            final long gpuHandle = resourceManager.getBufferHandle(glId);
            if (writeMap && gpuHandle != 0) {
                writeStore(cs, staging, gpuHandle, m.offset, unordered);
                if (m.invalidate) resourceManager.dropShadows(glId);
                shadowStoreWrite(target, glId, staging, m.offset);
                onBufferContentsWritten(glId);
                if (!isBoundAsSsbo(cs, glId)) {
                    resourceManager.putPboStaging(glId, m.offset, staging);
                    return true;
                }
            }
            MemoryUtilities.memFree(staging);
            return true;
        }

        final ByteBuffer shadow = resourceManager.getUboShadow(glId);
        if (shadow != null) {
            if (writeMap && m.offset + m.length <= resourceManager.getBufferSize(glId)) {
                staging.position(0).limit((int) m.length);
                shadow.position((int) m.offset).limit((int) (m.offset + m.length));
                shadow.put(staging);
                shadow.position(0).limit(shadow.capacity());
                onBufferContentsWritten(glId);
                cs.uboRangeGen++;
            }
            MemoryUtilities.memFree(staging);
            return true;
        }

        if (!writeMap) {
            MemoryUtilities.memFree(staging);
            return true;
        }

        staging.position(0).limit((int) m.length);
        final long gpuHandle;
        if (m.invalidate) {
            final int sdlUsage = resourceManager.getBufferUsage(glId);
            final long glSize = Math.max(resourceManager.getBufferSize(glId), m.length);
            final int glUsage = resourceManager.getBufferGlUsage(glId);
            final int storageFlags = resourceManager.getBufferStorageFlags(glId);
            final boolean trackEbo = tracksEbo(target, glId);
            resourceManager.deleteBuffer(glId);
            gpuHandle = createBufferStore(glId, sdlUsage, glSize);
            resourceManager.recordBufferGlParams(glId, glUsage, storageFlags);
            rebindReplacedStore(cs, glId);
            if (trackEbo) resourceManager.markEboShadowWanted(glId);
        } else {
            gpuHandle = resourceManager.getBufferHandle(glId);
        }
        if (gpuHandle != 0) {
            writeStore(cs, staging, gpuHandle, m.offset, unordered);
            shadowStoreWrite(target, glId, staging, m.offset);
            onBufferContentsWritten(glId);
        }

        MemoryUtilities.memFree(staging);
        return true;
    }

    @Override
    public ByteBuffer mapBufferRange(int target, long offset, long length, int access) {
        final ContextState cs = s();
        final int glId = cs.getBoundBuffer(target);
        if (glId == 0 || length <= 0) return null;

        final boolean persistent = (access & GL44.GL_MAP_PERSISTENT_BIT) != 0;

        if (persistent) {
            final int storageFlags = resourceManager.getBufferStorageFlags(glId);
            if (storageFlags < 0 || (storageFlags & GL44.GL_MAP_PERSISTENT_BIT) == 0) {
                warnInvalidBufferOp("glMapBufferRange persistent without persistent storage", glId);
                return null;
            }
            if (offset < 0 || length > Integer.MAX_VALUE || offset > resourceManager.getBufferSize(glId) - length) {
                cs.recordError(GL11.GL_INVALID_VALUE);
                return null;
            }
            // CPU-backed UBOs must expose the same bytes to coherent writes, copies and later reads after unmapping.
            final ByteBuffer shadow = (access & GL44.GL_MAP_COHERENT_BIT) == 0 ? null : resourceManager.getUboShadow(glId);
            final ByteBuffer staging = shadow == null ? MemoryUtilities.memCalloc((int) length)
                : shadow.slice(Math.toIntExact(offset), (int) length).order(shadow.order());
            final PersistentMapping fresh = new PersistentMapping(staging, offset, length, access, shadow != null);
            if (!resourceManager.putPersistentMappingIfAbsent(glId, fresh)) {
                if (shadow == null) MemoryUtilities.memFree(staging);
                warnInvalidBufferOp("glMapBufferRange on mapped buffer", glId);
                return null;
            }
            resourceManager.dropShadows(glId);
            readbackShadows.invalidateAll(glId);
            resourceManager.dropIndirectShadow(glId);
            resourceManager.dropPboStaging(glId);
            return staging;
        }

        final ByteBuffer staging = MemoryUtilities.memAlloc((int) length);
        if ((access & (GL30.GL_MAP_INVALIDATE_BUFFER_BIT | GL30.GL_MAP_INVALIDATE_RANGE_BIT)) == 0) {
            seedMappedStaging(target, glId, offset, length, staging);
        }
        if (!resourceManager.putPlainMappingIfAbsent(glId, staging, offset, length, (access & GL30.GL_MAP_INVALIDATE_BUFFER_BIT) != 0, access)) {
            MemoryUtilities.memFree(staging);
            warnInvalidBufferOp("glMapBufferRange on mapped buffer", glId);
            return null;
        }
        return staging;
    }

    private void seedMappedStaging(int target, int glId, long offset, long length, ByteBuffer staging) {
        final int len = (int) length;
        if (readUboStore(glId, offset, staging, len)) {
            staging.position(0).limit(len);
            return;
        }
        final long handle = resourceManager.getBufferHandle(glId);

        if (handle == 0 || resourceManager.hasUndefinedContents(glId)) {
            MemoryUtilities.memSet(staging, 0);
            return;
        }

        if (target == GL31.GL_UNIFORM_BUFFER && resourceManager.getUboShadow(glId) != null) {
            MemoryUtilities.memSet(staging, 0);
            return;
        }

        if (readbackShadows.serve(glId, offset, staging, len)
            || readBufferRangeCpuFirst(target, glId, handle, offset, staging, len)) {
            staging.position(0).limit(len);
            return;
        }
        final long size = resourceManager.getBufferSize(glId);
        if (offset < 0 || offset + len > size) {
            MemoryUtilities.memSet(staging, 0);
            return;
        }
        downloadBufferBlocking(handle, (int) offset, len, staging);
        staging.position(0).limit(len);
    }

    private boolean readBufferRangeCpuFirst(int target, int glId, long handle, long offset, ByteBuffer dst, int rem) {
        if (target == GL30.GL_PIXEL_UNPACK_BUFFER) {
            return resourceManager.readPboStaging(glId, offset, dst);
        }
        if (target == GL40.GL_DRAW_INDIRECT_BUFFER) {
            return resourceManager.readIndirectShadow(glId, offset, dst);
        }
        if (resourceManager.getPersistentMapping(glId) != null) return false;
        if (resourceManager.readEboShadow(glId, offset, dst)) return true;
        if (target == GL15.GL_ARRAY_BUFFER) {
            final ByteBuffer shadow = resourceManager.getArrayShadow(glId);
            if (shadow != null && offset >= 0 && offset + rem <= shadow.capacity()) {
                serveFromShadow(shadow, (int) offset, dst, rem);
                return true;
            }
            if (resourceManager.isArrayShadowWanted(glId)) {
                final int fullSize = (int) resourceManager.getBufferSize(glId);
                if (resourceManager.canShadowArrayBuffer(fullSize) && offset >= 0 && offset + rem <= fullSize) {
                    final ByteBuffer full = resourceManager.getOrAllocArrayShadow(glId, fullSize);
                    full.position(0).limit(fullSize);
                    downloadBufferBlocking(handle, 0, fullSize, full);
                    full.position(0).limit(fullSize);
                    serveFromShadow(full, (int) offset, dst, rem);
                    return true;
                }
            } else {
                resourceManager.markArrayShadowWanted(glId);
            }
        } else if (target == GL15.GL_ELEMENT_ARRAY_BUFFER) {
            if (resourceManager.isEboShadowWanted(glId)) {
                final long fullSize = resourceManager.getBufferSize(glId);
                if (fullSize > 0 && fullSize <= Integer.MAX_VALUE && offset >= 0 && offset <= fullSize - rem) {
                    final ByteBuffer full = MemoryUtilities.memAlloc((int) fullSize);
                    try {
                        downloadBufferBlocking(handle, 0, (int) fullSize, full);
                        if (!full.hasRemaining()) {
                            full.flip();
                            resourceManager.mirrorEboShadowFull(glId, full);
                            serveFromShadow(full, (int) offset, dst, rem);
                            return true;
                        }
                    } finally {
                        MemoryUtilities.memFree(full);
                    }
                }
            } else {
                resourceManager.markEboShadowWanted(glId);
            }
        }
        return false;
    }

    @Override
    public void flushMappedBufferRange(int target, long offset, long length) {
        final int glId = getBoundBuffer(target);
        if (glId == 0 || length <= 0) return;
        if (!persistentSync.onPersistentBufferWrite(glId, offset, length)) {
            warnInvalidBufferOp("glFlushMappedBufferRange out of range", glId);
        }
    }

    @Override
    public void bufferStorage(int target, ByteBuffer data, int flags) {
        final ContextState cs = s();
        final int glId = cs.getBoundBuffer(target);
        if (glId == 0) return;
        if (refuseImmutable(glId, "glBufferStorage on immutable storage")) return;
        if (data != null) respecifyStore(cs, target, glId, data, GL15.GL_DYNAMIC_DRAW);
        recordImmutableStorage(glId, flags);
    }

    @Override
    public void bufferStorage(int target, long size, int flags) {
        final ContextState cs = s();
        final int glId = cs.getBoundBuffer(target);
        if (glId == 0) return;
        if (refuseImmutable(glId, "glBufferStorage on immutable storage")) return;
        respecifyStore(cs, target, glId, size, GL15.GL_DYNAMIC_DRAW);
        recordImmutableStorage(glId, flags);
    }

    @Override
    public void initializeShaderStorage(long size, long length, DataInputStream input) throws IOException {
        final ContextState cs = s();
        final int target = GL43.GL_SHADER_STORAGE_BUFFER;
        final int glId = cs.getBoundBuffer(target);
        final long handle = resourceManager.getBufferHandle(glId);

        // Shader reload can create storage between SDL frames.
        final boolean inFrame = frameManager.isFrameActive();
        long command = inFrame ? 0 : SDL_AcquireGPUCommandBuffer(device.getDevice());
        if (!inFrame && command == 0) throw new IllegalStateException("Acquire SSBO upload command: " + SDLError.SDL_GetError());
        try {
            final long pass = inFrame ? frameManager.ensureCopyPass() : SDL_BeginGPUCopyPass(command);
            if (pass == 0) throw new IllegalStateException("Begin SSBO upload: " + SDLError.SDL_GetError());
            resourceManager.dropShadows(glId);
            try {
                final long filled = uploadShaderStoragePrefix(size, length, input,
                    (bytes, offset) -> fillInitializedStorage(pass, bytes, handle, offset, bytes.remaining()));
                if (filled < size) {
                    final ByteBuffer zeros = MemoryUtilities.memCalloc((int) Math.min(size - filled, FILL_CHUNK_BYTES));
                    try {
                        fillInitializedStorage(pass, zeros, handle, filled, size - filled);
                    } finally {
                        MemoryUtilities.memFree(zeros);
                    }
                }
            } finally {
                if (!inFrame) SDL_EndGPUCopyPass(pass);
            }
            if (inFrame) {
                cs.frameUses.add(handle);
            } else {
                final long toSubmit = command;
                command = 0;
                if (!Submits.submit(toSubmit)) throw new IllegalStateException("Submit SSBO upload: " + SDLError.SDL_GetError());
            }
            onBufferContentsWritten(glId);
        } finally {
            if (command != 0) SDL_CancelGPUCommandBuffer(command);
        }
    }

    private void fillInitializedStorage(long pass, ByteBuffer bytes, long handle, long offset, long size) {
        if (!resourceManager.tryFillBuffer(pass, bytes, handle, offset, size)) {
            throw new IllegalStateException("Unable to stage shader storage data at offset " + offset);
        }
    }

    private void recordImmutableStorage(int glId, int flags) {
        resourceManager.recordBufferGlParams(glId, GL15.GL_DYNAMIC_DRAW, flags);
    }

    @Override
    public void getBufferSubData(int target, long offset, ByteBuffer data) {
        final int glId = getBoundBuffer(target);
        if (glId == 0 || data == null) return;
        final int rem = data.remaining();
        if (readUboStore(glId, offset, data, rem)) return;
        final long handle = resourceManager.getBufferHandle(glId);
        if (handle == 0) return;

        if (readbackShadows.serve(glId, offset, data, rem)) return;
        if (readBufferRangeCpuFirst(target, glId, handle, offset, data, rem)) return;

        downloadBufferBlocking(handle, (int) offset, rem, data);
    }

    private void onBufferContentsWritten(int buffer) {
        readbackShadows.invalidateAll(buffer);
        resourceManager.dropIndirectShadow(buffer);
        resourceManager.dropPboStaging(buffer);
        resourceManager.markBufferContentsDefined(buffer);
    }

    private static boolean isBoundAsSsbo(ContextState state, int buffer) {
        if (state.boundSSBO == buffer) return true;
        for (int indexedBuffer : state.boundSsboByIndex) {
            if (indexedBuffer == buffer) return true;
        }
        return false;
    }

    private boolean readUboStore(int glId, long offset, ByteBuffer dst, int len) {
        final ByteBuffer shadow = resourceManager.getUboShadow(glId);
        if (shadow == null) return false;
        if (offset < 0 || offset + len > resourceManager.getBufferSize(glId)) return false;
        serveFromShadow(shadow, (int) offset, dst, len);
        return true;
    }

    private void downloadBufferBlocking(long handle, int offset, int size, ByteBuffer out) {
        if (size <= 0) return;
        flushAndSubmitMidFrame();
        final long cb = SDL_AcquireGPUCommandBuffer(device.getDevice());
        if (cb == 0) return;
        resourceManager.downloadFromBuffer(cb, handle, offset, size, out);
    }

    private static void serveFromShadow(ByteBuffer shadow, int srcOffset, ByteBuffer data, int rem) {
        final int dstPos = data.position();
        if (shadow.isDirect() && data.isDirect()) {
            MemoryUtilities.memCopy(MemoryUtilities.memAddress0(shadow) + srcOffset, MemoryUtilities.memAddress(data), rem);
            data.position(dstPos + rem);
        } else {
            final ByteBuffer s = shadow.duplicate();
            s.position(srcOffset).limit(srcOffset + rem);
            data.put(s);
        }
    }

    @Override
    public void getBufferSubData(int target, long offset, ShortBuffer data) {
        getBufferSubData(target, offset, MemoryUtilities.memByteBuffer(data));
    }

    @Override
    public void getBufferSubData(int target, long offset, IntBuffer data) {
        getBufferSubData(target, offset, MemoryUtilities.memByteBuffer(data));
    }

    @Override
    public void getBufferSubData(int target, long offset, FloatBuffer data) {
        getBufferSubData(target, offset, MemoryUtilities.memByteBuffer(data));
    }

    @Override
    public void getBufferSubData(int target, long offset, DoubleBuffer data) {
        getBufferSubData(target, offset, MemoryUtilities.memByteBuffer(data));
    }

    @Override
    public long getBoundBufferSize(int target) {
        return resourceManager.getBufferSize(getBoundBuffer(target));
    }

    @Override
    public int getBufferParameteri(int target, int pname) {
        if (BufferParams.isUnknownPname(pname)) {
            GLStateManager.LOGGER.warn("getBufferParameteri: unsupported pname 0x{} on target 0x{}",
                Integer.toHexString(pname), Integer.toHexString(target));
            return 0;
        }
        final int glId = getBoundBuffer(target);
        if (glId == 0) {
            GLStateManager.LOGGER.warn("getBufferParameteri: no buffer bound to target 0x{}", Integer.toHexString(target));
            return 0;
        }

        final PersistentMapping pm = resourceManager.getPersistentMapping(glId);
        final MappedRange plain = s().mappingScratch;
        final boolean plainMapped = resourceManager.peekPlainMapping(glId, plain);
        plain.staging = null;

        final boolean mapped;
        final int accessFlags;
        final long mapOffset;
        final long mapLength;
        if (pm != null) {
            mapped = true;
            accessFlags = pm.accessFlags;
            mapOffset = pm.offset;
            mapLength = pm.length;
        } else if (plainMapped) {
            mapped = true;
            accessFlags = plain.accessFlags;
            mapOffset = plain.offset;
            mapLength = plain.length;
        } else {
            mapped = false;
            accessFlags = 0;
            mapOffset = 0;
            mapLength = 0;
        }

        return BufferParams.resolve(pname, resourceManager.getBufferSize(glId),
            resourceManager.getBufferGlUsage(glId), resourceManager.getBufferStorageFlags(glId),
            mapped, accessFlags, mapOffset, mapLength);
    }

    @Override
    public boolean isBuffer(int buffer) {
        return resourceManager.getBufferHandle(buffer) != 0 || resourceManager.getBufferSize(buffer) > 0;
    }

    @Override
    public boolean isTexture(int texture) {
        return resourceManager.getTextureHandle(texture) != 0 || resourceManager.getTextureMeta(texture) != null;
    }

    @Override
    public boolean isFramebuffer(int framebuffer) {
        return resourceManager.getFbo(framebuffer) != null;
    }

    @Override
    public boolean isRenderbuffer(int renderbuffer) {
        return resourceManager.getTextureHandle(renderbuffer) != 0 || resourceManager.getTextureMeta(renderbuffer) != null;
    }

    @Override
    public boolean isSampler(int sampler) {
        return resourceManager.getSamplerHandle(sampler) != 0 || resourceManager.getSamplerObject(sampler) != null;
    }

    @Override
    public boolean isQuery(int query) {
        return query > 0 && query < nextQueryId.get();
    }

    private final AtomicInteger nextQueryId = new AtomicInteger(1);

    @Override
    public void genQueries(IntBuffer ids) {
        for (int i = ids.position(); i < ids.limit(); i++) ids.put(i, nextQueryId.getAndIncrement());
    }

    @Override
    public int genQueries() {
        return nextQueryId.getAndIncrement();
    }

    @Override
    public void deleteQueries(int id) {
    }

    @Override
    public void beginQuery(int target, int id) {
        warnQueriesUnsupported();
    }

    @Override
    public void endQuery(int target) {
    }

    @Override
    public void queryCounter(int id, int target) {
        warnQueriesUnsupported();
    }

    @Override
    public void getQueryObjectui(int id, int pname, IntBuffer params) {
        params.put(params.position(), queryResult(pname));
    }

    @Override
    public int getQueryObjecti(int id, int pname) {
        return queryResult(pname);
    }

    @Override
    public long getQueryObjectui64(int id, int pname) {
        return queryResult(pname);
    }

    private static int queryResult(int pname) {
        return pname == GL15.GL_QUERY_RESULT_AVAILABLE ? 1 : 0;
    }

    private void warnQueriesUnsupported() {
        LOG.warn("GL query objects are unsupported on the SDL GPU backend: SDL_gpu exposes no timestamp or occlusion query API.");
    }

    private final AtomicInteger nextVaoId = new AtomicInteger(1);

    @Override
    public int genVertexArrays() {
        final int id = nextVaoId.getAndIncrement();
        resourceManager.putVao(id, new ContextState.VAOState());
        return id;
    }

    @Override
    public void deleteVertexArrays(int array) {
        final ContextState cs = s();
        final ContextState st = cs;
        if (st.boundVAO == array) {
            st.boundVAO = 0;
            st.currentVao = st.defaultVaoState;
            st.bumpAttribStateGen();
            cs.pipeline.markInputDirty();
        }
        resourceManager.deleteVao(array);
    }

    @Override
    public void bindVertexArray(int array) {
        final ContextState cs = s();
        final ContextState st = cs;
        if (array == st.boundVAO) return;
        st.boundVAO = array;
        st.currentVao = (array == 0) ? st.defaultVaoState : resourceManager.getOrCreateVao(array);
        st.bumpAttribStateGen();
        cs.pipeline.markInputDirty();
    }

    @Override
    public boolean isVertexArray(int array) {
        return array != 0 && resourceManager.getVao(array) != null;
    }

    @Override
    public void vertexAttribPointer(int index, int size, int type, boolean normalized, int stride, long pointer) {
        applyVertexAttribPointer(index, size, type, normalized, false, stride, pointer);
    }

    @Override
    public void vertexAttribIPointer(int index, int size, int type, int stride, long pointer) {
        applyVertexAttribPointer(index, size, type, false, true, stride, pointer);
    }

    private void applyVertexAttribPointer(int index, int size, int type, boolean normalized, boolean isInteger, int stride, long pointer) {
        vertexAttribs.applyVertexAttribPointer(pipelineStore, s(), index, size, type, normalized, isInteger, stride, pointer);
    }

    @Override
    public void enableVertexAttribArray(int index) {
        final ContextState cs = s();
        if (index < ContextState.MAX_VERTEX_ATTRIBS) {
            final ContextState st = cs;
            final ContextState.VAOState vao = st.currentVao;
            if (vao.attribEnabled[index]) return;
            vao.attribEnabled[index] = true;
            vao.attribEnabledMask |= (1 << index);
            st.bumpAttribStateGen();
            cs.pipeline.markInputDirty();
        }
    }

    @Override
    public void disableVertexAttribArray(int index) {
        final ContextState cs = s();
        if (index < ContextState.MAX_VERTEX_ATTRIBS) {
            final ContextState st = cs;
            final ContextState.VAOState vao = st.currentVao;
            if (!vao.attribEnabled[index]) return;
            vao.attribEnabled[index] = false;
            vao.attribEnabledMask &= ~(1 << index);
            st.bumpAttribStateGen();
            cs.pipeline.markInputDirty();
        }
    }

    @Override
    public void vertexAttribDivisor(int index, int divisor) {
        final ContextState st = s();
        if (!validateVertexIndex(st, index)) return;
        final ContextState.VAOState vao = st.currentVao;
        final boolean bindingChanged = vao.attribBinding[index] != index;
        vao.attribBinding[index] = index;
        setVertexBindingDivisor(st, index, divisor, bindingChanged);
    }

    @Override
    public void vertexBindingDivisor(int bindingindex, int divisor) {
        final ContextState st = s();
        if (validateVertexIndex(st, bindingindex)) setVertexBindingDivisor(st, bindingindex, divisor, false);
    }

    private void setVertexBindingDivisor(ContextState st, int binding, int divisor, boolean bindingChanged) {
        final ContextState.VAOState vao = st.currentVao;
        if (!bindingChanged && vao.bindingDivisor[binding] == divisor) return;
        if (!hasGeometry(st) && Integer.compareUnsigned(divisor, 1) > 0)
            vertexAttribs.warnDivisorClamp(st.boundProgram, binding, divisor);
        vao.bindingDivisor[binding] = divisor;
        st.bumpAttribStateGen();
        st.pipeline.markInputDirty();
        vao.invalidateInputHash();
    }

    @Override
    public void bindVertexBuffer(int bindingindex, int buffer, long offset, int stride) {
        final ContextState st = s();
        if (!validateVertexIndex(st, bindingindex)) return;
        final ContextState.VAOState vao = st.currentVao;
        final int oldBuffer = vao.bindingBuffer[bindingindex];
        final long oldOffset = vao.bindingOffset[bindingindex];
        final int oldStride = vao.bindingStride[bindingindex];
        if (oldBuffer == buffer && oldOffset == offset && oldStride == stride) return;
        vao.bindingBuffer[bindingindex] = buffer;
        vao.bindingOffset[bindingindex] = offset;
        vao.bindingStride[bindingindex] = stride;
        st.bumpAttribStateGen();
        final boolean livenessChanged = oldBuffer != buffer && st.pipeline.markInputDirtyIfLivenessChanged(pipelineStore, oldBuffer, buffer);
        if (oldStride != stride || PipelineCache.vertexOffsetMisalign(oldOffset) != PipelineCache.vertexOffsetMisalign(offset)) {
            st.pipeline.markInputDirty();
            vao.invalidateInputHash();
        } else if (livenessChanged) {
            vao.invalidateInputHash();
        }
    }

    @Override
    public void vertexAttribFormat(int attribindex, int size, int type, boolean normalized, int relativeoffset) {
        final ContextState st = s();
        if (!validateVertexIndex(st, attribindex)) return;
        final ContextState.VAOState vao = st.currentVao;
        if (vao.attribSize[attribindex] == size && vao.attribType[attribindex] == type && vao.attribNormalized[attribindex] == normalized
            && !vao.attribIsInteger[attribindex] && vao.attribRelativeOffset[attribindex] == relativeoffset)
            return;
        vao.attribSize[attribindex] = size;
        vao.attribType[attribindex] = type;
        vao.attribNormalized[attribindex] = normalized;
        vao.attribIsInteger[attribindex] = false;
        vao.attribRelativeOffset[attribindex] = relativeoffset;
        st.bumpAttribStateGen();
        st.pipeline.markInputDirty();
        vao.invalidateInputHash();
    }

    @Override
    public void vertexAttribIFormat(int attribindex, int size, int type, int relativeoffset) {
        final ContextState st = s();
        if (!validateVertexIndex(st, attribindex)) return;
        final ContextState.VAOState vao = st.currentVao;
        if (vao.attribSize[attribindex] == size && vao.attribType[attribindex] == type && vao.attribIsInteger[attribindex]
            && vao.attribRelativeOffset[attribindex] == relativeoffset)
            return;
        vao.attribSize[attribindex] = size;
        vao.attribType[attribindex] = type;
        vao.attribNormalized[attribindex] = false;
        vao.attribIsInteger[attribindex] = true;
        vao.attribRelativeOffset[attribindex] = relativeoffset;
        st.bumpAttribStateGen();
        st.pipeline.markInputDirty();
        vao.invalidateInputHash();
    }

    @Override
    public void vertexAttribBinding(int attribindex, int bindingindex) {
        final ContextState st = s();
        if (!validateVertexIndex(st, attribindex) || !validateVertexIndex(st, bindingindex)) return;
        final ContextState.VAOState vao = st.currentVao;
        if (vao.attribBinding[attribindex] != bindingindex) {
            vao.attribBinding[attribindex] = bindingindex;
            st.bumpAttribStateGen();
            st.pipeline.markInputDirty();
            vao.invalidateInputHash();
        }
    }

    @Override
    public int createTextures(int target) {
        final int texture = resourceManager.genTexture();
        resourceManager.recordTextureTarget(texture, target);
        return texture;
    }

    @Override
    public void bindTextureUnit(int unit, int texture) {
        final ContextState st = s();
        if (texture == 0) st.unbindTextureUnit(unit);
        else st.bindTexture(unit, resourceManager.textureTarget(texture), texture);
    }

    @Override
    public void textureParameteri(int texture, int target, int pname, int param) {
        textureOps.texParameteri(s(), pname, param, texture);
    }

    @Override
    public void textureParameterf(int texture, int target, int pname, float param) {
        textureOps.texParameterf(s(), pname, param, texture);
    }

    @Override
    public void textureParameteriv(int texture, int target, int pname, IntBuffer params) {
        if (params.remaining() > 0) textureParameteri(texture, target, pname, params.get(params.position()));
    }

    @Override
    public void texStorage2D(int target, int levels, int internalFormat, int width, int height) {
        final ContextState st = s();
        if (isProxyTarget(target)) {
            recordProxyTexImage(st, target, 0, internalFormat, width, height, 1);
            return;
        }
        texStorageImpl(st, boundTextureFor(st, target), target, internalFormat, width, height, target == GL13.GL_TEXTURE_CUBE_MAP ? 6 : 1, levels);
    }

    private void texStorageImpl(ContextState st, int glId, int target, int internalFormat, int w, int h, int d, int levels) {
        if (glId == 0) return;
        textureOps.releaseTextureForRealloc(st, glId);
        resourceManager.createTexture(glId, target, internalFormat, w, h, d, levels);
        final TextureSamplerState params = resourceManager.getOrCreateTexSamplerState(glId);
        params.immutableLevels = levels;
        params.definedImageLevels = -1;
        resourceManager.refreshTextureReferences(glId);
    }

    @Override
    public void generateTextureMipmap(int texture) {
        textureOps.clearPendingMipGen(texture);
        ResourceManager.TextureMeta meta = resourceManager.getTextureMeta(texture);
        if (meta == null) return;
        final TextureSamplerState params = resourceManager.getOrCreateTexSamplerState(texture);
        final int base = params.immutableLevels == 0 ? params.baseLevel : Math.min(params.baseLevel, params.immutableLevels - 1);
        int levels = fullMipLevels(texture, meta.width(), meta.height());
        if (params.immutableLevels > 0) levels = Math.min(levels, params.immutableLevels);
        if (base < 0 || base >= meta.levels() || levels - 1 <= base || frameManager.getCommandBuffer() == 0) return;
        if ((params.definedImageLevels & (1 << base)) == 0) return;
        if (PixelOps.isDepthStencilFormat(meta.sdlFormat()) && !resourceManager.copiesStencilMipPlane()
            && TextureTransfers.mipDepth(meta, base) > 255) {
            LOG.error("Cannot generate stencil mipmaps for texture {}: SDL limits depth attachments to 255 layers and the driver copies only the depth plane", texture);
            return;
        }
        final ContextState st = s();
        awaitUploadFlush();
        fboClearTracker.materializePendingClearForTexture(st, resourceManager.getTextureHandle(texture));
        if (levels > meta.levels()) {
            if (!resourceManager.ensureTextureLevels(texture, levels)) return;
            meta = resourceManager.getTextureMeta(texture);
            st.samplerBindGen++;
        }
        frameManager.endCopyPassIfActive();
        frameManager.endRenderPassIfActive(FrameManager.PASS_END_COPY);
        final long handle = resourceManager.getTextureHandle(texture);
        if (PixelOps.isDepthFormat(meta.sdlFormat())) {
            depthMipmaps.generate(st, frameManager.getCommandBuffer(), handle, meta, base, levels - 1);
        } else if (!resourceManager.generateColorMips(handle, meta, base, levels - 1)) {
            return;
        }
        resourceManager.markTextureWritten(handle);
        params.definedImageLevels |= ((1 << levels) - 1) & (-1 << base);
        frameManager.noteMipGen();
    }

    @Override
    public void textureImage2DEXT(int texture, int target, int level, int internalformat, int width, int height, int border, int format, int type, ByteBuffer pixels) {
        if (texture == 0) return;
        final ContextState st = s();
        if (dropStorageIfEmpty(st, texture, level, width, height, 1)) return;
        if (!defineMipImage(st, texture, target, level, internalformat, width, height, 1, format, true)) return;
        textureOps.uploadTextureRegion(st, texture, resourceManager.getTextureMeta(texture), resourceManager.getTextureHandle(texture), pixels, 0, 0, width, height, level, format, type);
    }

    @Override
    public void textureImage2DEXT(int texture, int target, int level, int internalformat, int width, int height, int border, int format, int type, IntBuffer pixels) {
        if (pixels != null)
            textureImage2DEXT(texture, target, level, internalformat, width, height, border, format, type, MemoryUtilities.memByteBuffer(pixels));
        else
            textureImage2DEXT(texture, target, level, internalformat, width, height, border, format, type, (ByteBuffer) null);
    }

    @Override
    public void textureSubImage2D(int texture, int level, int xoffset, int yoffset, int width, int height, int format, int type, ByteBuffer pixels) {
        if (texture == 0 || pixels == null) return;
        if (resourceManager.textureTarget(texture) == GL30.GL_TEXTURE_1D_ARRAY) {
            textureSubImage3D(texture, level, xoffset, 0, yoffset, width, 1, height, format, type, pixels);
            return;
        }
        textureOps.uploadTextureRegion(s(), texture, resourceManager.getTextureMeta(texture),
            resourceManager.getTextureHandle(texture),
            pixels, xoffset, yoffset, width, height, level, format, type);
    }

    @Override
    public void textureSubImage2D(int texture, int level, int xoffset, int yoffset, int width, int height, int format, int type, IntBuffer pixels) {
        if (pixels != null)
            textureSubImage2D(texture, level, xoffset, yoffset, width, height, format, type, MemoryUtilities.memByteBuffer(pixels));
    }

    @Override
    public int createFramebuffers() {
        return genFramebuffers();
    }

    @Override
    public void namedFramebufferTexture(int framebuffer, int attachment, int texture, int level) {
        final ContextState cs = s();
        final int savedFbo = cs.boundFboId;
        cs.boundFboId = framebuffer;
        if (resourceManager.getFbo(framebuffer) == null) resourceManager.createFbo(framebuffer);
        framebufferTexture2D(GL30.GL_FRAMEBUFFER, attachment, GL11.GL_TEXTURE_2D, texture, level);
        cs.boundFboId = savedFbo;
        if (savedFbo != 0 && savedFbo != framebuffer) {
            final FboState currentFbo = resourceManager.getFbo(savedFbo);
            if (currentFbo != null) {
                fboClearTracker.updatePipelineCacheColorFormats(cs, currentFbo);
                cs.pipeline.markOutputDirty();
            }
        }
    }

    @Override
    public void namedFramebufferReadBuffer(int framebuffer, int mode) {
        final ContextState cs = s();
        setFramebufferReadBuffer(cs, framebuffer == 0 ? cs.defaultFboId : framebuffer, mode);
    }

    @Override
    public void namedFramebufferDrawBuffers(int framebuffer, IntBuffer bufs) {
        final FboState fbo = resourceManager.getFbo(framebuffer);
        if (fbo == null) return;
        applyDrawBuffersFromIntBuffer(fbo, bufs, framebuffer == s().boundFboId);
    }

    @Override
    public void blitNamedFramebuffer(int readFramebuffer, int drawFramebuffer, int srcX0, int srcY0, int srcX1, int srcY1, int dstX0, int dstY0, int dstX1, int dstY1, int mask, int filter) {
        final ContextState cs = s();
        if (readFramebuffer == 0) readFramebuffer = cs.defaultFboId;
        if (drawFramebuffer == 0) drawFramebuffer = cs.defaultFboId;
        final boolean srcIsFbo0 = readFramebuffer == 0;
        final boolean dstIsFbo0 = drawFramebuffer == 0;
        final FboState srcFbo = srcIsFbo0 ? null : resourceManager.getFbo(readFramebuffer);
        final FboState dstFbo = dstIsFbo0 ? null : resourceManager.getFbo(drawFramebuffer);
        if ((srcFbo == null && !srcIsFbo0) || (dstFbo == null && !dstIsFbo0)) return;

        final boolean anyFbo0 = srcIsFbo0 || dstIsFbo0;
        final int fbo0Height = frameManager.getFbo0Height();
        if (anyFbo0 && fbo0Height <= 0) return;

        final int colorReadIndex = (mask & GL11.GL_COLOR_BUFFER_BIT) != 0 ? textureOps.colorReadBufferIndex(cs, readFramebuffer) : -1;
        final long colorSrcTex = colorReadIndex < 0 ? 0L : srcIsFbo0 ? frameManager.getFbo0Texture() : srcFbo.colorTextures[colorReadIndex];
        final int colorSrcGlId = (colorReadIndex < 0 || srcIsFbo0) ? 0 : srcFbo.colorGlIds[colorReadIndex];
        final int colorSrcLevel = (colorReadIndex < 0 || srcIsFbo0) ? 0 : srcFbo.colorLevels[colorReadIndex];
        final boolean blitColor = colorSrcTex != 0 && (dstIsFbo0 ? frameManager.getFbo0Texture() != 0 : dstFbo.drawBuffers.length > 0);

        final boolean depthRequested = (mask & (GL11.GL_DEPTH_BUFFER_BIT | GL11.GL_STENCIL_BUFFER_BIT)) != 0;
        final long depthSrcTex = (depthRequested && !anyFbo0) ? srcFbo.depthTexture : 0L;
        final long depthDstTex = (depthRequested && !anyFbo0) ? dstFbo.depthTexture : 0L;
        final int depthSrcLevel = depthSrcTex != 0 ? srcFbo.depthLevel : 0;
        final int depthDstLevel = depthDstTex != 0 ? dstFbo.depthLevel : 0;
        final boolean blitDepth = depthSrcTex != 0 && depthDstTex != 0 && (depthSrcTex != depthDstTex || depthSrcLevel != depthDstLevel);

        if (!blitColor && !blitDepth) return;
        if (blitColor && !PackedIntegerCopy.validBlit(srcFbo, colorReadIndex, dstFbo, filter)) {
            cs.recordError(GL11.GL_INVALID_OPERATION);
            return;
        }

        final int srcX = Math.min(srcX0, srcX1);
        final int dstX = Math.min(dstX0, dstX1);
        final int srcW = Math.abs(srcX1 - srcX0);
        final int srcH = Math.abs(srcY1 - srcY0);
        final int dstW = Math.abs(dstX1 - dstX0);
        final int dstH = Math.abs(dstY1 - dstY0);
        if (srcW == 0 || srcH == 0 || dstW == 0 || dstH == 0) return;

        final boolean mirrorX = (srcX1 < srcX0) != (dstX1 < dstX0);
        final boolean mirrorY = (srcY1 < srcY0) != (dstY1 < dstY0);
        if (blitDepth && (mirrorX || mirrorY)) {
            throw new UnsupportedOperationException("glBlitFramebuffer: mirrored depth/stencil blit is not supported on SDL-GPU (src " + srcX0 + "," + srcY0 + "," + srcX1 + "," + srcY1 + " dst " + dstX0 + "," + dstY0 + "," + dstX1 + "," + dstY1 + ")");
        }

        if (dstIsFbo0 || (srcIsFbo0 && (cs.pendingSwapchainClear || cs.pendingSwapchainDepthClear || cs.pendingSwapchainStencilClear))) {
            frameManager.ensureFbo0RenderPass(frameManager.frame(), cs);
        }

        final int srcY = srcIsFbo0 ? (fbo0Height - Math.max(srcY0, srcY1)) : Math.min(srcY0, srcY1);
        final int dstY = dstIsFbo0 ? (fbo0Height - Math.max(dstY0, dstY1)) : Math.min(dstY0, dstY1);
        final boolean flipV = mirrorY != (srcIsFbo0 != dstIsFbo0);
        final int flipMode = mirrorX ? (flipV ? SDL_FLIP_HORIZONTAL_AND_VERTICAL : SDL_FLIP_HORIZONTAL) : (flipV ? SDL_FLIP_VERTICAL : SDL_FLIP_NONE);

        if (blitColor) {
            final ResourceManager.TextureMeta srcMeta = resourceManager.getTextureMeta(colorSrcGlId);
            if (dstIsFbo0) {
                blitColorTarget(cs, srcMeta, colorSrcTex, colorSrcLevel, srcX, srcY, srcW, srcH, frameManager.getFbo0Texture(), 0, 0, dstX, dstY, dstW, dstH, filter, flipMode, srcIsFbo0, true);
            } else {
                final int[] drawBuffers = dstFbo.drawBuffers;
                for (int i = 0; i < drawBuffers.length; i++) {
                    final int db = drawBuffers[i];
                    if (db < 0 || db >= ContextState.MAX_COLOR_ATTACHMENTS) continue;
                    final long dstTex = dstFbo.colorTextures[db];
                    if (dstTex == 0) continue;
                    blitColorTarget(cs, srcMeta, colorSrcTex, colorSrcLevel, srcX, srcY, srcW, srcH, dstTex, dstFbo.colorGlIds[db], dstFbo.colorLevels[db], dstX, dstY, dstW, dstH, filter, flipMode, srcIsFbo0, false);
                }
            }
        }
        if (blitDepth) {
            final boolean allAspects = !PixelOps.isDepthStencilFormat(dstFbo.depthFormat) || (mask & (GL11.GL_DEPTH_BUFFER_BIT | GL11.GL_STENCIL_BUFFER_BIT)) == (GL11.GL_DEPTH_BUFFER_BIT | GL11.GL_STENCIL_BUFFER_BIT);
            copyClipped(cs, depthSrcTex, resourceManager.getTextureMeta(srcFbo.depthGlId), depthSrcLevel, srcX, srcY, depthDstTex, resourceManager.getTextureMeta(dstFbo.depthGlId), depthDstLevel, dstX, dstY, srcW, srcH, allAspects);
        }
    }

    private void copyClipped(ContextState cs, long srcTex, ResourceManager.TextureMeta srcMeta, int srcLevel, int sx, int sy, long dstTex, ResourceManager.TextureMeta dstMeta, int dstLevel, int dx, int dy, int w, int h, boolean allAspects) {
        final long clip = CopyRectClip.clipCopyRect(sx, sy, dx, dy, w, h, TextureOps.levelWidth(srcMeta, srcLevel), TextureOps.levelHeight(srcMeta, srcLevel), TextureOps.levelWidth(dstMeta, dstLevel), TextureOps.levelHeight(dstMeta, dstLevel));
        if (clip == CopyRectClip.EMPTY) return;
        final int cw = CopyRectClip.width(clip);
        final int ch = CopyRectClip.height(clip);
        final int cdx = CopyRectClip.dstX(clip, sx, dx);
        final int cdy = CopyRectClip.dstY(clip, sy, dy);
        resolveBlitClears(cs, srcTex, dstTex, dstMeta, dstLevel, cdx, cdy, cw, ch, allAspects);
        textureOps.copyTexture(srcTex, srcLevel, CopyRectClip.srcX(clip), CopyRectClip.srcY(clip), dstTex, dstLevel, cdx, cdy, cw, ch);
    }

    private void blitColorTarget(ContextState cs, ResourceManager.TextureMeta srcMeta, long srcTex, int srcLevel, int sx, int sy, int sw, int sh, long dstTex, int dstGlId, int dstLevel, int dx, int dy, int dw, int dh, int filter, int flipMode, boolean srcIsFbo0, boolean dstIsFbo0) {
        final ResourceManager.TextureMeta dstMeta = resourceManager.getTextureMeta(dstGlId);
        final boolean direct = flipMode == SDL_FLIP_NONE && TextureOps.canCopyInsteadOfBlit(srcMeta, dstMeta, sw, sh, dw, dh);
        if ((!direct || cs.scissorEnabled || srcTex == dstTex)
                && (PackedIntegerCopy.packed(srcMeta) || PackedIntegerCopy.packed(dstMeta))) {
            packedCopy.copy(cs, srcMeta, srcTex, srcLevel, sx, sy, sw, sh, dstMeta, dstGlId, dstLevel, dx, dy, dw, dh,
                (flipMode & SDL_FLIP_HORIZONTAL) != 0, (flipMode & SDL_FLIP_VERTICAL) != 0, cs.scissorEnabled);
            return;
        }
        if (srcTex == dstTex && srcLevel == dstLevel) return;
        if (direct) {
            copyClipped(cs, srcTex, srcMeta, srcLevel, sx, sy, dstTex, dstMeta, dstLevel, dx, dy, sw, sh, true);
            TextureOps.restoreCopiedAlpha(cs, attachmentClear, srcMeta, dstMeta, dstTex, dstLevel);
            return;
        }
        final boolean flipH = (flipMode & SDL_FLIP_HORIZONTAL) != 0;
        final boolean flipV = (flipMode & SDL_FLIP_VERTICAL) != 0;
        final int[] r = cs.blitRect;
        r[0] = sx;
        r[1] = sy;
        r[2] = sw;
        r[3] = sh;
        r[4] = dx;
        r[5] = dy;
        r[6] = dw;
        r[7] = dh;
        if (!clipScaled(r, 0, srcIsFbo0 ? frameManager.getFbo0Width() : TextureOps.levelWidth(srcMeta, srcLevel), srcIsFbo0 ? frameManager.getFbo0Height() : TextureOps.levelHeight(srcMeta, srcLevel), flipH, flipV))
            return;
        if (!clipScaled(r, 4, dstIsFbo0 ? frameManager.getFbo0Width() : TextureOps.levelWidth(dstMeta, dstLevel), dstIsFbo0 ? frameManager.getFbo0Height() : TextureOps.levelHeight(dstMeta, dstLevel), flipH, flipV))
            return;
        resolveBlitClears(cs, srcTex, dstTex, dstMeta, dstLevel, r[4], r[5], r[6], r[7], true);
        textureOps.blitTexture(srcTex, srcLevel, r[0], r[1], r[2], r[3], dstTex, dstLevel, r[4], r[5], r[6], r[7], filter, flipMode);
        TextureOps.restoreCopiedAlpha(cs, attachmentClear, srcMeta, dstMeta, dstTex, dstLevel);
    }

    static boolean clipScaled(int[] r, int a, int limW, int limH, boolean flipH, boolean flipV) {
        final int b = 4 - a;
        final int aw = r[a + 2];
        final int ah = r[a + 3];
        final int bw = r[b + 2];
        final int bh = r[b + 3];
        if (aw <= 0 || ah <= 0 || bw <= 0 || bh <= 0 || limW <= 0 || limH <= 0) return true;
        final int left = Math.max(0, -r[a]);
        final int right = Math.max(0, r[a] + aw - limW);
        final int top = Math.max(0, -r[a + 1]);
        final int bottom = Math.max(0, r[a + 1] + ah - limH);
        if (left + right >= aw || top + bottom >= ah) return false;
        if ((left | right | top | bottom) == 0) return true;
        final int bLeft = (int) ((long) left * bw / aw);
        final int bRight = (int) ((long) right * bw / aw);
        final int bTop = (int) ((long) top * bh / ah);
        final int bBottom = (int) ((long) bottom * bh / ah);
        r[a] += left;
        r[a + 2] -= left + right;
        r[a + 1] += top;
        r[a + 3] -= top + bottom;
        r[b] += flipH ? bRight : bLeft;
        r[b + 2] -= bLeft + bRight;
        r[b + 1] += flipV ? bBottom : bTop;
        r[b + 3] -= bTop + bBottom;
        return r[b + 2] > 0 && r[b + 3] > 0;
    }

    private void resolveBlitClears(ContextState cs, long srcTex, long dstTex, ResourceManager.TextureMeta dstMeta, int dstLevel, int dstX, int dstY, int dstW, int dstH, boolean allAspects) {
        fboClearTracker.materializePendingClearForTexture(cs, srcTex);
        fboClearTracker.resolveDestinationForWrite(cs, dstTex, dstMeta, dstLevel, dstX, dstY, 0, dstW, dstH, allAspects);
    }

    @Override
    public int createBuffers() {
        return resourceManager.genBuffer();
    }

    @Override
    public void namedBufferData(int buffer, long size, int usage) {
        if (buffer == 0 || size <= 0) return;
        if (refuseImmutable(buffer, "glNamedBufferData on immutable storage")) return;
        respecifyStore(s(), namedStoreTarget(buffer), buffer, size, usage);
    }

    @Override
    public void namedBufferData(int buffer, ByteBuffer data, int usage) {
        if (buffer == 0 || data == null) return;
        if (refuseImmutable(buffer, "glNamedBufferData on immutable storage")) return;
        respecifyStore(s(), namedStoreTarget(buffer), buffer, data, usage);
    }

    private int namedStoreTarget(int buffer) {
        return resourceManager.getUboShadow(buffer) != null ? GL31.GL_UNIFORM_BUFFER : 0;
    }

    private int storeUsage(int target, int buffer) {
        if (target != 0) return FormatMap.mapBufferUsage(target);
        final int previous = resourceManager.getBufferUsage(buffer);
        if (previous != 0) return previous;
        return FormatMap.mapBufferUsage(isBoundAsSsbo(s(), buffer) ? GL43.GL_SHADER_STORAGE_BUFFER : GL15.GL_ARRAY_BUFFER);
    }

    @Override
    public void namedBufferData(int buffer, FloatBuffer data, int usage) {
        if (data != null) namedBufferData(buffer, MemoryUtilities.memByteBuffer(data), usage);
    }

    @Override
    public void namedBufferSubData(int buffer, long offset, ByteBuffer data) {
        if (buffer == 0 || data == null) return;
        writeSubData(s(), namedStoreTarget(buffer), buffer, offset, data);
    }

    @Override
    public void copyTextureSubImage2D(int texture, int target, int level, int xoffset, int yoffset, int x, int y, int width, int height) {
        textureOps.copyTexSubImageImpl(s(), attachmentClear, packedCopy, texture, level, xoffset, yoffset, x, y, width, height);
    }


    @Override
    public int getTextureParameteri(int texture, int target, int pname) {
        final TextureSamplerState ss = resourceManager.getTexSamplerState(texture);
        if (ss == null) {
            return switch (pname) {
                case GL11.GL_TEXTURE_MIN_FILTER -> GL11.GL_NEAREST_MIPMAP_LINEAR;
                case GL11.GL_TEXTURE_MAG_FILTER -> GL11.GL_LINEAR;
                case GL11.GL_TEXTURE_WRAP_S, GL11.GL_TEXTURE_WRAP_T, GL12.GL_TEXTURE_WRAP_R -> GL11.GL_REPEAT;
                case GL12.GL_TEXTURE_MAX_LEVEL -> 1000;
                case GL43.GL_DEPTH_STENCIL_TEXTURE_MODE -> GL11.GL_DEPTH_COMPONENT;
                default -> 0;
            };
        }
        return switch (pname) {
            case GL11.GL_TEXTURE_MIN_FILTER -> ss.minFilter;
            case GL11.GL_TEXTURE_MAG_FILTER -> ss.magFilter;
            case GL11.GL_TEXTURE_WRAP_S -> ss.wrapS;
            case GL11.GL_TEXTURE_WRAP_T -> ss.wrapT;
            case GL12.GL_TEXTURE_WRAP_R -> ss.wrapR;
            case GL12.GL_TEXTURE_MAX_LEVEL -> ss.maxLevel < 0 ? 1000 : ss.maxLevel;
            case GL12.GL_TEXTURE_BASE_LEVEL -> ss.baseLevel;
            case GL43.GL_DEPTH_STENCIL_TEXTURE_MODE -> ss.depthStencilMode;
            case GL14.GL_GENERATE_MIPMAP -> ss.generateMipmap ? GL11.GL_TRUE : GL11.GL_FALSE;
            default -> 0;
        };
    }

    @Override
    public float getTextureParameterf(int texture, int target, int pname) {
        final TextureSamplerState ss = resourceManager.getTexSamplerState(texture);
        if (ss == null) {
            return switch (pname) {
                case GL12.GL_TEXTURE_MIN_LOD -> -1000.0f;
                case GL12.GL_TEXTURE_MAX_LOD -> 1000.0f;
                case GL14.GL_TEXTURE_LOD_BIAS -> 0.0f;
                case EXTTextureFilterAnisotropic.GL_TEXTURE_MAX_ANISOTROPY_EXT -> 1.0f;
                default -> getTextureParameteri(texture, target, pname);
            };
        }
        return switch (pname) {
            case GL12.GL_TEXTURE_MIN_LOD -> ss.minLod;
            case GL12.GL_TEXTURE_MAX_LOD -> ss.maxLod;
            case GL14.GL_TEXTURE_LOD_BIAS -> ss.lodBias;
            case EXTTextureFilterAnisotropic.GL_TEXTURE_MAX_ANISOTROPY_EXT -> ss.maxAnisotropy;
            default -> getTextureParameteri(texture, target, pname);
        };
    }

    @Override
    public int getTextureLevelParameteri(int texture, int level, int pname) {
        TextureBuffer view = resourceManager.textureBuffer(texture);
        if (view != null && level == 0) {
            return switch (pname) {
                case GL11.GL_TEXTURE_WIDTH -> view.width(resourceManager.getBufferSize(view.buffer()));
                case GL11.GL_TEXTURE_INTERNAL_FORMAT -> view.format();
                case GL31.GL_TEXTURE_BUFFER_DATA_STORE_BINDING -> view.buffer();
                default -> 0;
            };
        }
        final ResourceManager.TextureMeta meta = resourceManager.getTextureMeta(texture);
        if (meta == null || level < 0 || level >= meta.levels()) return 0;
        final TextureSamplerState params = resourceManager.getTexSamplerState(texture);
        if (params != null && (params.definedImageLevels & (1 << level)) == 0) return 0;
        return switch (pname) {
            case GL11.GL_TEXTURE_WIDTH -> PixelOps.mipLevelSize(meta.width(), level);
            case GL11.GL_TEXTURE_HEIGHT ->
                meta.glTarget() == GL30.GL_TEXTURE_1D_ARRAY ? meta.height() : PixelOps.mipLevelSize(meta.height(), level);
            case GL12.GL_TEXTURE_DEPTH ->
                meta.glTarget() == GL30.GL_TEXTURE_1D_ARRAY ? 1 : TextureTransfers.mipDepth(meta, level);
            case GL13.GL_TEXTURE_COMPRESSED ->
                CompressedTextureFormats.isCompressedSdl(meta.sdlFormat()) ? GL11.GL_TRUE : GL11.GL_FALSE;
            case GL13.GL_TEXTURE_COMPRESSED_IMAGE_SIZE -> CompressedTextureFormats.isCompressedSdl(meta.sdlFormat())
                ? CompressedTextureFormats.byteSize(meta.glFormat(), PixelOps.mipLevelSize(meta.width(), level), TextureTransfers.mipHeight(meta, level), TextureTransfers.mipDepth(meta, level)) : 0;
            case GL11.GL_TEXTURE_RED_SIZE -> PixelOps.colorChannelBits(meta.glFormat(), meta.sdlFormat(), 0);
            case GL11.GL_TEXTURE_GREEN_SIZE -> PixelOps.colorChannelBits(meta.glFormat(), meta.sdlFormat(), 1);
            case GL11.GL_TEXTURE_BLUE_SIZE -> PixelOps.colorChannelBits(meta.glFormat(), meta.sdlFormat(), 2);
            case GL11.GL_TEXTURE_ALPHA_SIZE -> PixelOps.colorChannelBits(meta.glFormat(), meta.sdlFormat(), 3);
            case GL11.GL_TEXTURE_INTERNAL_FORMAT -> {
                final int stored = meta.glFormat();
                yield TextureInfoCache.isGenericCompressedInternalFormat(stored) ? GL11.GL_RGBA8 : stored;
            }
            default -> 0;
        };
    }

    @Override
    public int getInteger(int pname) {
        if (pname == GL30.GL_MAX_CLIP_DISTANCES) {
            return device.hasClipDistance() ? GLStateManager.MAX_CLIP_PLANES : 0;
        }
        final ContextState cs = s();
        return switch (pname) {
            // Iris budgets unit assignments here; only 16 can be filtered, with up to 8 float 2D fetch-only samplers.
            case GL20.GL_MAX_TEXTURE_IMAGE_UNITS, GL20.GL_MAX_VERTEX_TEXTURE_IMAGE_UNITS ->
                ContextState.MAX_SAMPLERS + ContextState.MAX_IMAGE_UNITS;
            case GL20.GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS -> ContextState.MAX_TEXTURE_UNITS;
            case GL20.GL_MAX_VERTEX_ATTRIBS, GL43.GL_MAX_VERTEX_ATTRIB_BINDINGS -> ContextState.MAX_VERTEX_ATTRIBS;
            case GL43.GL_MAX_VERTEX_ATTRIB_RELATIVE_OFFSET -> 2047;
            case GL44.GL_MAX_VERTEX_ATTRIB_STRIDE -> 2048;
            case GL20.GL_MAX_DRAW_BUFFERS -> ContextState.MAX_COLOR_ATTACHMENTS;
            case GL40.GL_PATCH_VERTICES -> cs.patchVertices;
            case GL40.GL_MAX_PATCH_VERTICES -> ConstantInts.MAX_PATCH_VERTICES;
            case GL40.GL_MAX_TESS_GEN_LEVEL -> 64;
            case GL41.GL_MAX_VIEWPORTS -> 1;
            case GL32.GL_MAX_SAMPLE_MASK_WORDS -> 1;
            case GL30.GL_MAX_COLOR_ATTACHMENTS -> 8;
            case GL15.GL_ARRAY_BUFFER_BINDING -> cs.boundArrayBuffer;
            case GL31.GL_UNIFORM_BUFFER_BINDING -> cs.boundUniformBuffer;
            case GL31.GL_MAX_UNIFORM_BLOCK_SIZE -> UniformBlockBindings.MAX_BLOCK_BYTES;
            case GL31.GL_MAX_VERTEX_UNIFORM_BLOCKS, GL31.GL_MAX_FRAGMENT_UNIFORM_BLOCKS, GL31.GL_MAX_GEOMETRY_UNIFORM_BLOCKS,
                 GL40.GL_MAX_TESS_CONTROL_UNIFORM_BLOCKS, GL40.GL_MAX_TESS_EVALUATION_UNIFORM_BLOCKS,
                 GL43.GL_MAX_COMPUTE_UNIFORM_BLOCKS -> UniformBlockBindings.MAX_PER_STAGE;
            case GL31.GL_TEXTURE_BUFFER -> cs.boundTextureBuffer;
            case GL31.GL_MAX_TEXTURE_BUFFER_SIZE -> 1 << 23;
            case GL43.GL_SHADER_STORAGE_BUFFER_BINDING -> cs.boundSSBO;
            case GL15.GL_ELEMENT_ARRAY_BUFFER_BINDING -> cs.currentVao.elementBuffer;
            case GL20.GL_CURRENT_PROGRAM -> cs.boundProgram;
            case GL32.GL_CONTEXT_PROFILE_MASK -> GL32.GL_CONTEXT_CORE_PROFILE_BIT;
            case GL30.GL_MAJOR_VERSION -> 4;
            case GL30.GL_MINOR_VERSION -> 6;
            case GL30.GL_NUM_EXTENSIONS -> ADVERTISED_EXTENSIONS.length;
            case GL42.GL_MAX_IMAGE_UNITS -> ContextState.MAX_IMAGE_UNITS;
            case GL31.GL_MAX_UNIFORM_BUFFER_BINDINGS, GL43.GL_MAX_SHADER_STORAGE_BUFFER_BINDINGS -> ContextState.MAX_INDEXED_BUFFERS;
            case GL31.GL_UNIFORM_BUFFER_OFFSET_ALIGNMENT -> 1;
            case GL43.GL_SHADER_STORAGE_BUFFER_OFFSET_ALIGNMENT -> ContextState.STORAGE_BUFFER_OFFSET_ALIGNMENT;
            case GL43.GL_MAX_VERTEX_SHADER_STORAGE_BLOCKS, GL43.GL_MAX_FRAGMENT_SHADER_STORAGE_BLOCKS ->
                ContextState.MAX_STORAGE_BUFFERS_PER_STAGE;
            case GL43.GL_MAX_DEBUG_GROUP_STACK_DEPTH -> 64;
            case GL43.GL_MAX_LABEL_LENGTH -> 256;
            case GL43.GL_MAX_DEBUG_MESSAGE_LENGTH -> 1024;
            case GL30.GL_DRAW_FRAMEBUFFER_BINDING -> cs.boundFboId == cs.defaultFboId ? 0 : cs.boundFboId;
            case GL30.GL_READ_FRAMEBUFFER_BINDING -> cs.boundReadFboId == cs.defaultFboId ? 0 : cs.boundReadFboId;
            case GL11.GL_DRAW_BUFFER -> drawBufferEnum(cs.boundFboId, cs.defaultFboId);
            case GL11.GL_READ_BUFFER -> readBufferEnum(cs);
            case GL11.GL_TEXTURE_BINDING_2D, GL11.GL_TEXTURE_BINDING_1D, GL12.GL_TEXTURE_BINDING_3D,
                 GL13.GL_TEXTURE_BINDING_CUBE_MAP, GL30.GL_TEXTURE_BINDING_1D_ARRAY, GL30.GL_TEXTURE_BINDING_2D_ARRAY,
                 GL31.GL_TEXTURE_BINDING_RECTANGLE, GL31.GL_TEXTURE_BINDING_BUFFER, GL32.GL_TEXTURE_BINDING_2D_MULTISAMPLE,
                 GL32.GL_TEXTURE_BINDING_2D_MULTISAMPLE_ARRAY, GL40.GL_TEXTURE_BINDING_CUBE_MAP_ARRAY ->
                cs.boundTextureAt(cs.activeTextureUnit, TextureTargets.queryIndex(pname));
            case GL11.GL_DEPTH_BITS ->
                getFramebufferAttachmentParameteri(GL30.GL_DRAW_FRAMEBUFFER, GL11.GL_DEPTH, GL30.GL_FRAMEBUFFER_ATTACHMENT_DEPTH_SIZE);
            case GL11.GL_STENCIL_BITS ->
                getFramebufferAttachmentParameteri(GL30.GL_DRAW_FRAMEBUFFER, GL11.GL_STENCIL, GL30.GL_FRAMEBUFFER_ATTACHMENT_STENCIL_SIZE);
            case GL12.GL_PACK_IMAGE_HEIGHT -> cs.pixelStore.packImageHeight;
            case GL12.GL_PACK_SKIP_IMAGES -> cs.pixelStore.packSkipImages;
            case GL12.GL_UNPACK_IMAGE_HEIGHT -> cs.pixelStore.unpackImageHeight;
            case GL12.GL_UNPACK_SKIP_IMAGES -> cs.pixelStore.unpackSkipImages;
            case GL11.GL_UNPACK_SWAP_BYTES -> cs.pixelStore.unpackSwapBytes ? GL11.GL_TRUE : GL11.GL_FALSE;
            case GL11.GL_UNPACK_ALIGNMENT -> cs.pixelStore.unpackAlignment;
            case GL11.GL_UNPACK_ROW_LENGTH -> cs.pixelStore.unpackRowLength;
            case GL11.GL_UNPACK_SKIP_PIXELS -> cs.pixelStore.unpackSkipPixels;
            case GL11.GL_UNPACK_SKIP_ROWS -> cs.pixelStore.unpackSkipRows;
            case GL11.GL_PACK_ALIGNMENT -> cs.pixelStore.packAlignment;
            case GL11.GL_PACK_ROW_LENGTH -> cs.pixelStore.packRowLength;
            case GL11.GL_PACK_SKIP_PIXELS -> cs.pixelStore.packSkipPixels;
            case GL11.GL_PACK_SKIP_ROWS -> cs.pixelStore.packSkipRows;
            case GL11.GL_PACK_SWAP_BYTES -> cs.pixelStore.packSwapBytes ? GL11.GL_TRUE : GL11.GL_FALSE;
            default -> {
                final int limit = deviceLimit(pname);
                yield limit >= 0 ? limit : unknownGetInteger(pname);
            }
        };
    }

    @Override
    public long getInteger64(int pname) {
        if (pname == GL43.GL_MAX_SHADER_STORAGE_BLOCK_SIZE) return BufferParams.MAX_BUFFER_SIZE;
        return getInteger(pname);
    }

    static int bufferEnum(int fboId, int attachmentIndex) {
        if (fboId == 0) return GL11.GL_BACK;
        if (attachmentIndex < 0) return GL11.GL_NONE;
        return GL30.GL_COLOR_ATTACHMENT0 + attachmentIndex;
    }

    private int drawBufferEnum(int fboId, int defaultFboId) {
        if (fboId == defaultFboId) return bufferEnum(0, 0);
        final FboState fbo = resourceManager.getFbo(fboId);
        final int idx = (fbo == null || fbo.drawBuffers.length == 0) ? -1 : fbo.drawBuffers[0];
        return bufferEnum(fboId, idx);
    }

    private int readBufferEnum(ContextState cs) {
        final int framebuffer = cs.boundReadFboId;
        if (framebuffer == cs.defaultFboId) return cs.defaultReadBuffer;
        return bufferEnum(framebuffer, textureOps.colorReadBufferIndex(cs, framebuffer));
    }

    static int deviceLimit(int pname) {
        return switch (pname) {
            case GL43.GL_MAX_SHADER_STORAGE_BLOCK_SIZE -> Integer.MAX_VALUE;
            case GL20.GL_MAX_VERTEX_UNIFORM_COMPONENTS, GL20.GL_MAX_FRAGMENT_UNIFORM_COMPONENTS ->
                MAX_UNIFORM_COMPONENTS_PER_STAGE;
            case GL30.GL_MAX_ARRAY_TEXTURE_LAYERS -> MAX_ARRAY_TEXTURE_LAYERS;
            case GL11.GL_MAX_TEXTURE_SIZE -> MAX_TEXTURE_SIZE;
            case GL12.GL_MAX_3D_TEXTURE_SIZE -> MAX_3D_TEXTURE_SIZE;
            case GL13.GL_MAX_CUBE_MAP_TEXTURE_SIZE -> MAX_CUBE_MAP_TEXTURE_SIZE;
            case EXTTextureFilterAnisotropic.GL_MAX_TEXTURE_MAX_ANISOTROPY_EXT -> (int) MAX_ANISOTROPY;
            default -> -1;
        };
    }

    static final int MAX_UNIFORM_COMPONENTS_PER_STAGE = 4096 / Float.BYTES;
    static final int MAX_ARRAY_TEXTURE_LAYERS = 256;
    static final int MAX_TEXTURE_SIZE = 16384;
    static final int MAX_CUBE_MAP_TEXTURE_SIZE = 16384;
    static final int MAX_3D_TEXTURE_SIZE = 2048;
    /**
     * D3D12 and Metal both cap anisotropy at 16, and every desktop Vulkan driver reports 16.
     */
    static final float MAX_ANISOTROPY = 16.0f;

    private static int unknownGetInteger(int pname) {
        synchronized (UNKNOWN_GET_INTEGER_SEEN) {
            if (UNKNOWN_GET_INTEGER_SEEN.add(pname)) {
                LOG.warn("getInteger: unhandled pname 0x{}, returning 0; callers that save/restore this state will corrupt it", Integer.toHexString(pname));
            }
        }
        return 0;
    }

    private static final IntOpenHashSet UNKNOWN_GET_INTEGER_SEEN = new IntOpenHashSet();

    @Override
    public void getInteger(int pname, IntBuffer params) {
        if (params.remaining() > 0) params.put(params.position(), getInteger(pname));
    }

    private static float unknownGetFloat(int pname) {
        synchronized (UNKNOWN_GET_FLOAT_SEEN) {
            if (UNKNOWN_GET_FLOAT_SEEN.add(pname)) {
                LOG.warn("getFloat: unhandled pname 0x{}, returning 0; callers reading this as a device limit will treat the feature as unavailable", Integer.toHexString(pname));
            }
        }
        return 0.0f;
    }

    private static final IntOpenHashSet UNKNOWN_GET_FLOAT_SEEN = new IntOpenHashSet();

    @Override
    public float getFloat(int pname) {
        return switch (pname) {
            case GL11.GL_LINE_WIDTH -> 1.0f;
            case GL11.GL_POINT_SIZE -> 1.0f;
            case EXTTextureFilterAnisotropic.GL_MAX_TEXTURE_MAX_ANISOTROPY_EXT -> MAX_ANISOTROPY;
            default -> unknownGetFloat(pname);
        };
    }

    @Override
    public void getFloat(int pname, FloatBuffer params) {
        if (params == null || params.remaining() == 0) return;
        if (pname == GL40.GL_PATCH_DEFAULT_INNER_LEVEL || pname == GL40.GL_PATCH_DEFAULT_OUTER_LEVEL) {
            params.duplicate().put(patchLevels(pname));
        } else if (pname == GL12.GL_ALIASED_LINE_WIDTH_RANGE || pname == GL11.GL_LINE_WIDTH_RANGE || pname == GL12.GL_ALIASED_POINT_SIZE_RANGE || pname == GL11.GL_POINT_SIZE_RANGE) {
            if (params.remaining() >= 2) {
                params.put(params.position(), 1.0f);
                params.put(params.position() + 1, 1.0f);
            }
        } else {
            params.put(params.position(), getFloat(pname));
        }
    }

    @Override
    public boolean getBoolean(int pname) {
        final ContextState cs = s();
        return switch (pname) {
            case GL11.GL_DEPTH_TEST -> cs.pipeline.depthTestEnabled;
            case GL11.GL_BLEND -> cs.pipeline.blendEnabledPerDrawBuffer[0];
            case GL11.GL_CULL_FACE -> cs.pipeline.cullEnabled;
            case GL11.GL_POLYGON_OFFSET_FILL -> cs.pipeline.polygonOffsetFillEnabled;
            case GL11.GL_SCISSOR_TEST -> cs.scissorEnabled;
            case GL11.GL_STENCIL_TEST -> cs.pipeline.stencilTestEnabled;
            case GL11.GL_DEPTH_WRITEMASK -> cs.pipeline.depthWriteEnabled;
            case GL30.GL_RASTERIZER_DISCARD -> cs.rasterizerDiscard;
            case GL31.GL_PRIMITIVE_RESTART -> cs.primitiveRestartEnabled;
            case GL43.GL_PRIMITIVE_RESTART_FIXED_INDEX -> cs.fixedIndexRestart;
            case GL11.GL_COLOR_LOGIC_OP -> cs.logicOpEnabled;
            case GL11.GL_UNPACK_SWAP_BYTES -> cs.pixelStore.unpackSwapBytes;
            case GL11.GL_PACK_SWAP_BYTES -> cs.pixelStore.packSwapBytes;
            default -> false;
        };
    }

    @Override
    public void getBoolean(int pname, ByteBuffer params) {
        if (params != null && params.remaining() > 0) params.put(params.position(), (byte) (getBoolean(pname) ? 1 : 0));
    }

    @Override
    public String getString(int pname) {
        if (pname == GL11.GL_RENDERER) return cachedRenderer;
        if (pname == GL11.GL_VENDOR) return cachedVendor;
        if (pname == GL11.GL_VERSION) return cachedVersion;
        if (pname == GL20.GL_SHADING_LANGUAGE_VERSION) return "4.60";
        if (pname == GL11.GL_EXTENSIONS) return cachedExtensions;
        return "";
    }

    @Override
    public String getStringi(int name, int index) {
        if (name == GL11.GL_EXTENSIONS && index >= 0 && index < ADVERTISED_EXTENSIONS.length) {
            return ADVERTISED_EXTENSIONS[index];
        }
        return "";
    }

    @Override
    public int getError() {
        return s().takeError();
    }

    @Override
    public void clipControl(int origin, int depth) {
        if (origin != GL20.GL_LOWER_LEFT || depth != GL45.GL_NEGATIVE_ONE_TO_ONE) {
            throw new UnsupportedOperationException("SDL GPU requires GL_LOWER_LEFT and GL_NEGATIVE_ONE_TO_ONE clip control");
        }
    }

    @Override
    public void sampleMaski(int index, int mask) {
        if (index != 0 || (mask & 1) == 0) {
            throw new UnsupportedOperationException("SDL GPU requires sample mask word 0 to include its single sample");
        }
    }

    @Override
    public void minSampleShading(float value) {
        if (value > 0) throw new UnsupportedOperationException("SDL GPU pipelines shade once per pixel");
    }

    @Override
    public void patchParameteri(int pname, int value) {
        if (pname != GL40.GL_PATCH_VERTICES || value < 1 || value > ConstantInts.MAX_PATCH_VERTICES)
            throw new IllegalArgumentException("Invalid patch parameter " + pname + " = " + value);
        s().patchVertices = value;
    }

    @Override
    public void patchParameterfv(int pname, FloatBuffer values) {
        values.duplicate().get(patchLevels(pname));
    }

    private static float[] patchLevels(int pname) {
        return switch (pname) {
            case GL40.GL_PATCH_DEFAULT_OUTER_LEVEL -> s().patchOuter;
            case GL40.GL_PATCH_DEFAULT_INNER_LEVEL -> s().patchInner;
            default -> throw new IllegalArgumentException("Invalid patch level parameter " + pname);
        };
    }

    @Override
    public void clampColor(int target, int clamp) {
        if (target != GL30.GL_CLAMP_READ_COLOR || clamp != GL30.GL_FIXED_ONLY) {
            throw new UnsupportedOperationException("SDL GPU requires GL_FIXED_ONLY read color clamping");
        }
    }

    @Override
    public long fenceSync(int condition, int flags) {
        return fenceTracker.fenceSync();
    }

    @Override
    public int clientWaitSync(long sync, int flags, long timeout) {
        return fenceTracker.clientWaitSync(sync, flags, timeout);
    }

    @Override
    public void deleteSync(long sync) {
        fenceTracker.deleteSync(sync);
    }

    public boolean isFenceSignaled(long sync) {
        return fenceTracker.isFenceSignaled(sync);
    }

    public int getSyncStatus(long sync) {
        return fenceTracker.getSyncStatus(sync);
    }

    @Override
    public void waitSync(long sync, int flags, long timeout) {
        fenceTracker.waitSync(sync);
    }

    @Override
    public int getSynci(long sync, int pname, IntBuffer length) {
        final int val = fenceTracker.getSyncStatus(sync);
        if (length != null && length.remaining() > 0) length.put(length.position(), val);
        return val;
    }

    private static final int CLEAR_CHUNK_BYTES = 64 * 1024;
    private static final int FILL_CHUNK_BYTES = 4 * 1024 * 1024;

    private static boolean isAllZero(ByteBuffer data, int elemBytes) {
        final int n = Math.min(elemBytes, data.remaining());
        for (int i = 0; i < n; i++) {
            if (data.get(data.position() + i) != 0) return false;
        }
        return true;
    }

    @Override
    public void clearBufferSubData(int target, int internalFormat, long offset, long size, int format, int type, ByteBuffer data) {
        final int glId = getBoundBuffer(target);
        if (glId == 0 || size <= 0) return;
        final long bufSize = resourceManager.getBufferSize(glId);
        if (offset < 0 || (bufSize > 0 && (offset > bufSize || size > bufSize - offset))) {
            warnInvalidBufferOp("glClearBufferSubData out of range", glId);
            return;
        }
        final int elemBytes = Math.max(1, PixelOps.glPixelSize(format, type));
        final ByteBuffer uboShadow = resourceManager.getUboShadow(glId);
        if (uboShadow != null) {
            for (int i = 0; i < (int) size; i++) {
                final int e = i % elemBytes;
                uboShadow.put((int) offset + i, data != null && e < data.remaining() ? data.get(data.position() + e) : 0);
            }
            s().uboRangeGen++;
            return;
        }
        final long handle = resourceManager.getBufferHandle(glId);
        if (handle == 0 || frameManager.getCommandBuffer() == 0) return;

        final ContextState cs = s();
        drainMappedWrites(cs, glId);
        final boolean defer = cs.deferUploads && target != GL43.GL_SHADER_STORAGE_BUFFER && !cs.frameUses.contains(handle);
        final int chunkBytes = (int) Math.min(size, defer ? CLEAR_CHUNK_BYTES : FILL_CHUNK_BYTES);
        final int alignedChunk = (chunkBytes / elemBytes) * elemBytes;
        if (alignedChunk == 0) return;
        resourceManager.dropShadows(glId);
        onBufferContentsWritten(glId);
        final boolean zero = data == null || isAllZero(data, elemBytes);
        final ByteBuffer chunk = zero ? MemoryUtilities.memCalloc(alignedChunk) : MemoryUtilities.memAlloc(alignedChunk);
        try {
            if (!zero) {
                for (int i = 0; i < alignedChunk; i++) {
                    final byte v = (i % elemBytes) < data.remaining() ? data.get(data.position() + (i % elemBytes)) : 0;
                    chunk.put(i, v);
                }
            }
            chunk.position(0).limit(alignedChunk);
            if (!defer) {
                resourceManager.fillBuffer(frameManager.ensureCopyPass(), chunk, handle, offset, size);
                cs.frameUses.add(handle);
                return;
            }
            long remaining = size;
            long writeOffset = offset;
            while (remaining > 0) {
                final int n = (int) Math.min(remaining, alignedChunk);
                chunk.position(0).limit(n);
                enqueuePreCopied(chunk, handle, writeOffset);
                remaining -= n;
                writeOffset += n;
            }
        } finally {
            MemoryUtilities.memFree(chunk);
        }
    }

    @Override
    public void texStorage1D(int target, int levels, int internalFormat, int width) {
        texStorageImpl(s(), boundTextureFor(s(), target), target, internalFormat, width, 1, 1, levels);
    }

    @Override
    public void texStorage3D(int target, int levels, int internalFormat, int width, int height, int depth) {
        texStorageImpl(s(), boundTextureFor(s(), target), target, internalFormat, width, height, depth, levels);
    }

    @Override
    public void textureStorage1D(int texture, int levels, int internalFormat, int width) {
        texStorageImpl(s(), texture, resourceManager.textureTarget(texture), internalFormat, width, 1, 1, levels);
    }

    @Override
    public void textureStorage2D(int texture, int levels, int internalFormat, int width, int height) {
        final int target = resourceManager.textureTarget(texture);
        texStorageImpl(s(), texture, target, internalFormat, width, height, target == GL13.GL_TEXTURE_CUBE_MAP ? 6 : 1, levels);
    }

    @Override
    public void textureStorage3D(int texture, int levels, int internalFormat, int width, int height, int depth) {
        texStorageImpl(s(), texture, resourceManager.textureTarget(texture), internalFormat, width, height, depth, levels);
    }

    @Override
    public void texSubImage3D(int target, int level, int xoffset, int yoffset, int zoffset, int width, int height, int depth, int format, int type, long pboOffset) {
        texSubImage3D(target, level, xoffset, yoffset, zoffset, width, height, depth, format, type,
            pixelUnpackSource(target, pboOffset, width, height, depth, format, type));
    }

    @Override
    public void texSubImage3D(int target, int level, int x, int y, int z, int width, int height, int depth, int format, int type, ByteBuffer pixels) {
        textureSubImage3D(boundTextureFor(s(), target), level, x, y, z, width, height, depth, format, type, pixels);
    }

    @Override
    public void textureSubImage3D(int texture, int level, int x, int y, int z, int width, int height, int depth, int format, int type, ByteBuffer pixels) {
        uploadTextureSlices(texture, level, x, y, z, width, height, depth, format, type, pixels, true);
    }

    private void uploadTextureSlices(int texture, int level, int x, int y, int z, int width, int height, int depth,
        int format, int type, ByteBuffer pixels, boolean volume) {
        if (pixels == null || width == 0 || height == 0 || depth == 0) return;
        textureOps.finishPendingMipGen(texture);
        final ResourceManager.TextureMeta meta = requireTextureRegion(texture, level, x, y, z, width, height, depth);
        final ContextState state = s();
        final ByteBuffer converted = state.pixelUploads.prepare(format, type, meta, pixels, width, height, depth,
            volume && meta.glTarget() != GL30.GL_TEXTURE_1D_ARRAY, state.pixelStore);
        try {
            fboClearTracker.resolvePendingClearBeforeUpload(state, resourceManager.getTextureHandle(texture), meta, level, x, y, width, height);
            TextureTransfers.upload(device, frameManager, resourceManager, texture, level, x, y, z, width, height, depth, converted);
        } finally {
            state.pixelUploads.release(converted, pixels);
        }
        textureOps.trackMipUploadForTexture(texture, level, meta.levels());
    }

    @Override
    public void compressedTexImage2D(int target, int level, int format, int width, int height, int border, ByteBuffer pixels) {
        compressedImage(target, level, format, width, height, 1, border, pixels);
    }

    @Override
    public void compressedTexImage2D(int target, int level, int format, int width, int height, int border, int imageSize, long data) {
        final ContextState state = s();
        if (state.boundPixelUnpackBuffer == 0) {
            compressedTexImage2D(target, level, format, width, height, border, data == 0L ? null : MemoryUtilities.memByteBuffer(data, imageSize));
            return;
        }
        final ByteBuffer bytes = MemoryUtilities.memAlloc(imageSize);
        try {
            getBufferSubData(GL21.GL_PIXEL_UNPACK_BUFFER, data, bytes);
            compressedTexImage2D(target, level, format, width, height, border, bytes);
        } finally {
            MemoryUtilities.memFree(bytes);
        }
    }

    @Override
    public void compressedTexImage3D(int target, int level, int format, int width, int height, int depth, int border, ByteBuffer pixels) {
        compressedImage(target, level, format, width, height, depth, border, pixels);
    }

    private void compressedImage(int target, int level, int format, int width, int height, int depth, int border, ByteBuffer pixels) {
        if (border != 0 || level < 0)
            throw new IllegalArgumentException("Compressed textures require a nonnegative level and zero border");
        if (CompressedTextureFormats.sdlFormat(format) == SDL_GPU_TEXTUREFORMAT_INVALID) {
            throw new IllegalArgumentException("Unsupported compressed texture format 0x" + Integer.toHexString(format));
        }
        final ContextState state = s();
        if (isProxyTarget(target)) {
            recordProxyTexImage(state, target, level, format, width, height, depth);
            return;
        }
        final int texture = boundTextureFor(state, target);
        if (texture == 0 || dropStorageIfEmpty(state, texture, level, width, height, depth)) return;
        final boolean face = target >= GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_X && target <= GL13.GL_TEXTURE_CUBE_MAP_NEGATIVE_Z;
        final int storageTarget = face ? GL13.GL_TEXTURE_CUBE_MAP : target;
        final int storageDepth = face ? 6 : depth;
        final ResourceManager.TextureMeta existing = resourceManager.getTextureMeta(texture);
        if (existing == null || (level == 0 && (existing.glFormat() != format || existing.width() != width || existing.height() != height || existing.depth() != storageDepth))) {
            final int baseWidth = Math.multiplyExact(width, 1 << level);
            final int baseHeight = Math.multiplyExact(height, 1 << level);
            final int baseDepth = storageTarget == GL12.GL_TEXTURE_3D ? Math.multiplyExact(storageDepth, 1 << level) : storageDepth;
            ensureLevel0Storage(state, texture, storageTarget, format, baseWidth, baseHeight, baseDepth, GL11.GL_NONE, true);
        } else if (!growForLevel(texture, level)) {
            throw new IllegalStateException("Failed to allocate compressed texture mip " + level);
        }
        if (pixels != null) {
            compressedTextureSubImage3D(texture, level, 0, 0, face ? target - GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_X : 0,
                width, target == GL30.GL_TEXTURE_1D_ARRAY ? 1 : height, target == GL30.GL_TEXTURE_1D_ARRAY ? height : depth, format, pixels);
        }
    }

    @Override
    public void compressedTexSubImage3D(int target, int level, int x, int y, int z, int width, int height, int depth, int format, ByteBuffer pixels) {
        compressedTextureSubImage3D(boundTextureFor(s(), target), level, x, y, z, width, height, depth, format, pixels);
    }

    @Override
    public void compressedTextureSubImage3D(int texture, int level, int x, int y, int z, int width, int height, int depth, int format, ByteBuffer pixels) {
        final ResourceManager.TextureMeta meta = requireTextureRegion(texture, level, x, y, z, width, height, depth);
        if (meta.glFormat() != format)
            throw new IllegalArgumentException("Compressed update format differs from texture storage");
        CompressedTextureFormats.checkRegion(x, y, width, height, PixelOps.mipLevelSize(meta.width(), level), TextureTransfers.mipHeight(meta, level));
        final int size = CompressedTextureFormats.byteSize(format, width, height, depth);
        if (size == 0) return;
        if (pixels == null || pixels.remaining() < size)
            throw new IllegalArgumentException("Compressed update needs " + size + " source bytes");
        final ByteBuffer region = pixels.slice(pixels.position(), size);
        TextureTransfers.upload(device, frameManager, resourceManager, texture, level, x, y, z, width, height, depth, region);
    }

    @Override
    public void getCompressedTexImage(int target, int level, ByteBuffer pixels) {
        final int texture = boundTextureFor(s(), target);
        final boolean face = target >= GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_X && target <= GL13.GL_TEXTURE_CUBE_MAP_NEGATIVE_Z;
        compressedReadback(texture, level, face ? target - GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_X : 0, face ? 1 : -1, pixels);
    }

    @Override
    public void getCompressedTextureImage(int texture, int level, ByteBuffer pixels) {
        compressedReadback(texture, level, 0, -1, pixels);
    }

    private void compressedReadback(int texture, int level, int firstLayer, int requestedDepth, ByteBuffer pixels) {
        final ResourceManager.TextureMeta meta = resourceManager.getTextureMeta(texture);
        if (meta == null || level < 0 || level >= meta.levels())
            throw new IllegalArgumentException("Undefined compressed texture level");
        final int width = PixelOps.mipLevelSize(meta.width(), level);
        final int height = TextureTransfers.mipHeight(meta, level);
        final int depth = requestedDepth > 0 ? requestedDepth : TextureTransfers.mipDepth(meta, level);
        final int size = CompressedTextureFormats.byteSize(meta.glFormat(), width, height, depth);
        if (pixels.remaining() < size)
            throw new IllegalArgumentException("Compressed readback needs " + size + " destination bytes");
        flushAndSubmitMidFrame();
        TextureTransfers.download(device, resourceManager, texture, level, firstLayer, width, height, depth, pixels.slice(pixels.position(), size));
    }

    private ResourceManager.TextureMeta requireTextureRegion(int texture, int level, int x, int y, int z, int width, int height, int depth) {
        final ResourceManager.TextureMeta meta = resourceManager.getTextureMeta(texture);
        if (meta == null || level < 0 || level >= meta.levels())
            throw new IllegalArgumentException("Undefined texture level " + level);
        final int mipWidth = PixelOps.mipLevelSize(meta.width(), level);
        final int mipHeight = TextureTransfers.mipHeight(meta, level);
        final int mipDepth = TextureTransfers.mipDepth(meta, level);
        if (x < 0 || y < 0 || z < 0 || width < 0 || height < 0 || depth < 0
            || x > mipWidth - width || y > mipHeight - height || z > mipDepth - depth) {
            throw new IllegalArgumentException("Texture region exceeds mip storage");
        }
        return meta;
    }

    @Override
    public void textureParameterfv(int texture, int target, int pname, FloatBuffer params) {
        if (params.hasRemaining()) textureParameterf(texture, target, pname, params.get(params.position()));
    }

    @Override
    public void texParameterIiv(int target, int pname, IntBuffer params) {
        texParameteriv(target, pname, params);
    }

    @Override
    public void texParameterIuiv(int target, int pname, IntBuffer params) {
        texParameteriv(target, pname, params);
    }

    @Override
    public void textureParameterIiv(int texture, int target, int pname, IntBuffer params) {
        textureParameteriv(texture, target, pname, params);
    }

    @Override
    public void textureParameterIuiv(int texture, int target, int pname, IntBuffer params) {
        textureParameteriv(texture, target, pname, params);
    }

    @Override
    public void getTextureImage(int texture, int level, int format, int type, ByteBuffer pixels) {
        final ResourceManager.TextureMeta meta = resourceManager.getTextureMeta(texture);
        if (meta == null || level < 0 || level >= meta.levels())
            throw new IllegalArgumentException("Undefined texture level " + level);
        final int depth = TextureTransfers.mipDepth(meta, level);
        if (CompressedTextureFormats.isCompressedSdl(meta.sdlFormat())) {
            sampledTextureImage(texture, level, 0, depth, format, type, pixels);
            return;
        }
        if (!PixelOps.isDepthFormat(meta.sdlFormat()) && (meta.glTarget() == GL12.GL_TEXTURE_3D || TextureTransfers.layered(meta.glTarget()))) {
            readColorVolume(texture, meta, meta.glTarget(), level, format, type, MemoryUtilities.memAddress(pixels), pixels.remaining(), 0, 0);
            return;
        }
        if (PixelOps.isDepthFormat(meta.sdlFormat()) && TextureTransfers.layered(meta.glTarget())) {
            readDepthLayers(texture, meta, meta.glTarget(), level, format, type, MemoryUtilities.memAddress(pixels), pixels.remaining(), 0, 0);
            return;
        }
        getTexImageInto(s(), texture, resourceManager.textureTarget(texture), level, format, type,
            MemoryUtilities.memAddress(pixels), pixels.remaining(), 0, 0L);
    }

    private void readDepthLayers(int texture, ResourceManager.TextureMeta meta, int target, int level, int format, int type,
                                 long dst, long capacity, int pbo, long pboOffset) {
        PixelPack.validate(format, type);
        int kind = readbackKind(format);
        if (kind == READBACK_COLOR) return;
        ContextState state = s();
        int width = PixelOps.mipLevelSize(meta.width(), level);
        int height = TextureTransfers.mipHeight(meta, level);
        boolean face = isCubeFace(target);
        int first = face ? target - GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_X : 0;
        int layers = face ? 1 : TextureTransfers.mipDepth(meta, level);
        PackState pack = loadPackState(state);
        if (face || target == GL30.GL_TEXTURE_1D_ARRAY) {
            pack.imageHeight = 0;
            pack.skipImages = 0;
        }
        if (PixelPack.volumeSize(format, type, width, height, layers, pack) > capacity)
            throw new IllegalArgumentException("Depth texture readback exceeds destination capacity");
        long sliceBytes = Math.multiplyExact((long) PixelPack.rowStride(format, type, width, pack),
            pack.imageHeight > 0 ? pack.imageHeight : height);
        long offset = pack.skipImages * sliceBytes;
        long handle = resourceManager.getTextureHandle(texture);
        awaitUploadFlush();
        fboClearTracker.materializePendingClearForTexture(state, handle);
        long scratch = resourceManager.createScratchTexture(meta.sdlFormat(), width, height,
            SDL_GPU_TEXTUREUSAGE_DEPTH_STENCIL_TARGET | SDLGPU.SDL_GPU_TEXTUREUSAGE_SAMPLER);
        try {
            for (int i = 0; i < layers; i++, offset += sliceBytes) {
                frameManager.endCopyPassIfActive();
                frameManager.endRenderPassIfActive(FrameManager.PASS_END_READBACK);
                DepthMipmapPass.copyLevel(frameManager.getCommandBuffer(), handle, level, first + i, scratch, width, height);
                readback(state, false, kind, 0, 0, 0, scratch, meta.sdlFormat(), 0, width, height,
                    0, 0, width, height, false, width, 0, 0, format, type, dst + offset, pbo, pboOffset + offset);
            }
        } finally {
            resourceManager.releaseTextureHandle(scratch);
        }
    }

    private void readColorVolume(int texture, ResourceManager.TextureMeta meta, int target, int level, int format, int type,
        long dst, long capacity, int pbo, long pboOffset) {
        final int width = PixelOps.mipLevelSize(meta.width(), level);
        final int height = TextureTransfers.mipHeight(meta, level);
        final boolean face = target >= GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_X && target <= GL13.GL_TEXTURE_CUBE_MAP_NEGATIVE_Z;
        final int depth = face ? 1 : TextureTransfers.mipDepth(meta, level);
        final int firstSlice = face ? target - GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_X : 0;
        PixelPack.validate(format, type);
        final PackState pack = loadPackState(s());
        if (face || target == GL30.GL_TEXTURE_1D_ARRAY) {
            pack.imageHeight = 0;
            pack.skipImages = 0;
        }
        final int size = Math.toIntExact(PixelPack.volumeSize(format, type, width, height, depth, pack));
        if (size > capacity) throw new IllegalArgumentException("Texture readback requires " + size + " bytes");
        final int bytes = Math.multiplyExact(Math.multiplyExact(width, height),
            Math.multiplyExact(depth, PixelOps.sdlFormatTexelBytes(meta.sdlFormat())));
        final ByteBuffer nativeBytes = MemoryUtilities.memAlloc(bytes);
        try {
            fboClearTracker.materializePendingClearForRead(s(), frameManager.frame(), resourceManager.getTextureHandle(texture));
            flushAndSubmitMidFrame();
            TextureTransfers.download(device, resourceManager, texture, level, firstSlice, width, height, depth, nativeBytes);
            final ByteBuffer packed = pbo == 0 ? null : MemoryUtilities.memAlloc(size);
            try {
                if (packed != null) getBufferSubData(GL21.GL_PIXEL_PACK_BUFFER, pboOffset, packed.duplicate());
                PixelPack.packVolume(MemoryUtilities.memAddress(nativeBytes), meta.sdlFormat(), PixelPack.glBaseFormat(meta.glFormat()),
                    width, height, depth, format, type, pack, packed == null ? dst : MemoryUtilities.memAddress(packed));
                if (packed != null) namedBufferSubData(pbo, pboOffset, packed);
            } finally {
                MemoryUtilities.memFree(packed);
            }
        } finally {
            MemoryUtilities.memFree(nativeBytes);
        }
    }

    private void sampledTextureImage(int texture, int level, int firstLayer, int depth, int format, int type, ByteBuffer output) {
        final ResourceManager.TextureMeta meta = resourceManager.getTextureMeta(texture);
        final int width = PixelOps.mipLevelSize(meta.width(), level);
        final int height = TextureTransfers.mipHeight(meta, level);
        final int rows = Math.multiplyExact(height, depth);
        final PackState pack = loadPackState(s());
        PixelPack.validate(format, type);
        checkReadbackCapacity(format, type, width, rows, pack, output.remaining());
        final ByteBuffer decoded = MemoryUtilities.memAlloc(Math.multiplyExact(Math.multiplyExact(width, rows), 16));
        try {
            flushAndSubmitMidFrame();
            textureSampleReadback.read(s(), texture, level, firstLayer, depth, decoded);
            PixelPack.packColor(MemoryUtilities.memAddress(decoded), SDL_GPU_TEXTUREFORMAT_R32G32B32A32_FLOAT,
                CompressedTextureFormats.baseFormat(meta.glFormat()), width * 16, width, rows, false, false,
                format, type, pack, MemoryUtilities.memAddress(output));
        } finally {
            MemoryUtilities.memFree(decoded);
        }
    }

    @Override
    public void copyTextureSubImage3D(int texture, int level, int x, int y, int z, int sourceX, int sourceY, int width, int height) {
        final ResourceManager.TextureMeta meta = requireTextureRegion(texture, level, x, y, z, width, height, 1);
        final boolean integer = ResourceManager.isIntegerFormat(meta.sdlFormat());
        final int format = PixelOps.isDepthFormat(meta.sdlFormat()) ? GL11.GL_DEPTH_COMPONENT : integer ? GL30.GL_RGBA_INTEGER : GL11.GL_RGBA;
        final ContextState state = s();
        if (format != GL11.GL_DEPTH_COMPONENT && textureOps.colorReadBufferIndex(state, state.boundReadFboId) < 0) {
            state.recordError(GL11.GL_INVALID_OPERATION);
            return;
        }
        final int type = integer ? GL11.GL_UNSIGNED_INT : GL11.GL_FLOAT;
        final ByteBuffer bytes = MemoryUtilities.memAlloc(Math.multiplyExact(Math.multiplyExact(width, height), PixelOps.glPixelSize(format, type)));
        final ContextState.PixelStoreState store = state.pixelStore;
        final int oldPackBuffer = state.boundPixelPackBuffer;
        final int unpackSkipImages = store.unpackSkipImages;
        final boolean packSwap = store.packSwapBytes, unpackSwap = store.unpackSwapBytes;
        final int packAlignment = store.packAlignment, packRowLength = store.packRowLength, packRows = store.packSkipRows, packPixels = store.packSkipPixels;
        final int unpackAlignment = store.unpackAlignment, unpackRowLength = store.unpackRowLength, unpackRows = store.unpackSkipRows, unpackPixels = store.unpackSkipPixels;
        try {
            state.boundPixelPackBuffer = 0;
            store.packAlignment = store.unpackAlignment = 1;
            store.packSwapBytes = store.unpackSwapBytes = false;
            store.unpackSkipImages = 0;
            store.packRowLength = store.unpackRowLength = store.packSkipRows = store.unpackSkipRows = store.packSkipPixels = store.unpackSkipPixels = 0;
            readPixels(sourceX, sourceY, width, height, format, type, bytes);
            textureSubImage3D(texture, level, x, y, z, width, height, 1, format, type, bytes);
        } finally {
            state.boundPixelPackBuffer = oldPackBuffer;
            store.packSwapBytes = packSwap;
            store.unpackSwapBytes = unpackSwap;
            store.unpackSkipImages = unpackSkipImages;
            store.packAlignment = packAlignment;
            store.packRowLength = packRowLength;
            store.packSkipRows = packRows;
            store.packSkipPixels = packPixels;
            store.unpackAlignment = unpackAlignment;
            store.unpackRowLength = unpackRowLength;
            store.unpackSkipRows = unpackRows;
            store.unpackSkipPixels = unpackPixels;
            MemoryUtilities.memFree(bytes);
        }
    }

    @Override
    public void clearTexSubImage(int texture, int level, int x, int y, int z, int width, int height, int depth, int format, int type, ByteBuffer data) {
        if (width == 0 || height == 0 || depth == 0) return;
        final ResourceManager.TextureMeta meta = requireTextureRegion(texture, level, x, y, z, width, height, depth);
        final int sourceBytes = PixelOps.glPixelSize(format, type);
        final ByteBuffer pixel = MemoryUtilities.memCalloc(sourceBytes);
        ByteBuffer converted = null;
        try {
            if (data != null) {
                if (data.remaining() < sourceBytes)
                    throw new IllegalArgumentException("Texture clear pixel is incomplete");
                MemoryUtilities.memCopy(data.slice(data.position(), sourceBytes), pixel);
            }
            converted = s().pixelUploads.prepare(format, type, meta, pixel, 1, 1, 1, false, null);
            final int texelBytes = PixelOps.sdlFormatTexelBytes(meta.sdlFormat());
            final int rowBytes = Math.multiplyExact(width, texelBytes);
            final int rows = Math.min(height, Math.max(1, 65536 / rowBytes));
            final ByteBuffer stripe = MemoryUtilities.memAlloc(Math.multiplyExact(rowBytes, rows));
            try {
                for (int i = 0; i < stripe.capacity(); i++)
                    stripe.put(i, converted.get(converted.position() + i % texelBytes));
                fboClearTracker.resolvePendingClearBeforeUpload(s(), resourceManager.getTextureHandle(texture), meta, level, x, y, width, height);
                TextureTransfers.uploadRepeatedStripe(device, frameManager, resourceManager, texture, level,
                    x, y, z, width, height, depth, rows, stripe);
            } finally {
                MemoryUtilities.memFree(stripe);
            }
        } finally {
            if (converted != null) s().pixelUploads.release(converted, pixel);
            MemoryUtilities.memFree(pixel);
        }
    }

    @Override
    public void uniform1ui(int location, int value) {
        storeInteger(s(), location, value);
    }

    @Override
    public void uniform2ui(int location, int x, int y) {
        uniform2i(location, x, y);
    }

    @Override
    public void uniform3ui(int location, int x, int y, int z) {
        uniform3i(location, x, y, z);
    }

    @Override
    public void uniform4ui(int location, int x, int y, int z, int w) {
        uniform4i(location, x, y, z, w);
    }

    @Override
    public void uniform1d(int location, double value) {
        final ContextState state = s();
        if (!acceptsUniformWrite(state, location, 0, 1)) return;
        final float[] words = pipelineApplier.reuseOrAlloc(state, location, 2);
        if (words == null) return;
        final long bits = Double.doubleToRawLongBits(value);
        words[0] = Float.intBitsToFloat((int) bits);
        words[1] = Float.intBitsToFloat((int) (bits >>> 32));
        pipelineApplier.putUniform(state, location, words);
    }

    @Override
    public void getVertexAttribi(int index, int pname, IntBuffer params) {
        getVertexAttribInts(index, pname, params, false);
    }

    @Override
    public void getVertexAttribIiv(int index, int pname, IntBuffer params) {
        getVertexAttribInts(index, pname, params, true);
    }

    @Override
    public void getVertexAttribIuiv(int index, int pname, IntBuffer params) {
        getVertexAttribInts(index, pname, params, true);
    }

    private void getVertexAttribInts(int index, int pname, IntBuffer params, boolean integer) {
        final ContextState st = s();
        final int count = vertexAttribQuerySize(st, index, pname);
        if (count == 0 || params.remaining() < count) return;
        if (count == 1) {
            params.put(params.position(), vertexAttribParam(st.currentVao, index, pname));
            return;
        }
        for (int i = 0; i < count; i++) {
            params.put(params.position() + i, integer ? st.queryIntegerAttribDefault(index, i) : (int) st.queryAttribDefault(index, i));
        }
    }

    @Override
    public void getVertexAttribfv(int index, int pname, FloatBuffer params) {
        final ContextState st = s();
        final int count = vertexAttribQuerySize(st, index, pname);
        if (count == 0 || params.remaining() < count) return;
        if (count == 1) {
            params.put(params.position(), vertexAttribParam(st.currentVao, index, pname));
            return;
        }
        for (int i = 0; i < count; i++) params.put(params.position() + i, (float) st.queryAttribDefault(index, i));
    }

    @Override
    public void getVertexAttribdv(int index, int pname, DoubleBuffer params) {
        final ContextState st = s();
        final int count = vertexAttribQuerySize(st, index, pname);
        if (count == 0 || params.remaining() < count) return;
        if (count == 1) {
            params.put(params.position(), vertexAttribParam(st.currentVao, index, pname));
            return;
        }
        for (int i = 0; i < count; i++) params.put(params.position() + i, st.queryAttribDefault(index, i));
    }

    @Override
    public long getVertexAttribPointer(int index, int pname) {
        final ContextState st = s();
        if (!validateVertexIndex(st, index)) return 0;
        if (pname != GL20.GL_VERTEX_ATTRIB_ARRAY_POINTER) {
            recordVertexInputError(st, GL11.GL_INVALID_ENUM);
            return 0;
        }
        return st.currentVao.attribOffset[index];
    }

    private static int vertexAttribQuerySize(ContextState st, int index, int pname) {
        if (!validateVertexIndex(st, index)) return 0;
        return switch (pname) {
            case GL20.GL_CURRENT_VERTEX_ATTRIB -> {
                if (index != 0) yield ContextState.ATTRIB_DEFAULT_COMPONENTS;
                recordVertexInputError(st, GL11.GL_INVALID_OPERATION);
                yield 0;
            }
            case GL20.GL_VERTEX_ATTRIB_ARRAY_ENABLED, GL20.GL_VERTEX_ATTRIB_ARRAY_SIZE, GL20.GL_VERTEX_ATTRIB_ARRAY_TYPE,
                 GL20.GL_VERTEX_ATTRIB_ARRAY_NORMALIZED, GL30.GL_VERTEX_ATTRIB_ARRAY_INTEGER, GL43.GL_VERTEX_ATTRIB_ARRAY_LONG,
                 GL20.GL_VERTEX_ATTRIB_ARRAY_STRIDE, GL15.GL_VERTEX_ATTRIB_ARRAY_BUFFER_BINDING,
                 GL33.GL_VERTEX_ATTRIB_ARRAY_DIVISOR, GL43.GL_VERTEX_ATTRIB_BINDING, GL43.GL_VERTEX_ATTRIB_RELATIVE_OFFSET -> 1;
            default -> {
                recordVertexInputError(st, GL11.GL_INVALID_ENUM);
                yield 0;
            }
        };
    }

    private static int vertexAttribParam(ContextState.VAOState vao, int index, int pname) {
        return switch (pname) {
            case GL20.GL_VERTEX_ATTRIB_ARRAY_ENABLED -> (vao.attribEnabledMask >>> index) & 1;
            case GL20.GL_VERTEX_ATTRIB_ARRAY_SIZE -> vao.attribSize[index];
            case GL20.GL_VERTEX_ATTRIB_ARRAY_TYPE -> vao.attribType[index];
            case GL20.GL_VERTEX_ATTRIB_ARRAY_NORMALIZED -> vao.attribNormalized[index] ? 1 : 0;
            case GL30.GL_VERTEX_ATTRIB_ARRAY_INTEGER -> vao.attribIsInteger[index] ? 1 : 0;
            case GL43.GL_VERTEX_ATTRIB_ARRAY_LONG -> GL11.GL_FALSE;
            case GL20.GL_VERTEX_ATTRIB_ARRAY_STRIDE -> vao.attribStride[index];
            case GL15.GL_VERTEX_ATTRIB_ARRAY_BUFFER_BINDING -> vao.bindingBuffer[vao.attribBinding[index]];
            case GL33.GL_VERTEX_ATTRIB_ARRAY_DIVISOR -> vao.bindingDivisor[vao.attribBinding[index]];
            case GL43.GL_VERTEX_ATTRIB_BINDING -> vao.attribBinding[index];
            case GL43.GL_VERTEX_ATTRIB_RELATIVE_OFFSET -> vao.attribRelativeOffset[index];
            default ->
                throw new IllegalArgumentException("Not a vertex attribute array query: " + pname);
        };
    }

    private static boolean isVertexBindingQuery(int pname) {
        return switch (pname) {
            case GL43.GL_VERTEX_BINDING_BUFFER, GL43.GL_VERTEX_BINDING_OFFSET,
                 GL43.GL_VERTEX_BINDING_STRIDE, GL43.GL_VERTEX_BINDING_DIVISOR -> true;
            default -> false;
        };
    }

    private static long vertexBindingParam(ContextState st, int pname, int index) {
        if (!validateVertexIndex(st, index)) return 0;
        final ContextState.VAOState vao = st.currentVao;
        return switch (pname) {
            case GL43.GL_VERTEX_BINDING_BUFFER -> vao.bindingBuffer[index];
            case GL43.GL_VERTEX_BINDING_OFFSET -> vao.bindingOffset[index];
            case GL43.GL_VERTEX_BINDING_STRIDE -> vao.bindingStride[index];
            case GL43.GL_VERTEX_BINDING_DIVISOR -> vao.bindingDivisor[index];
            default -> throw new IllegalArgumentException("Not a vertex binding query: " + pname);
        };
    }

    private static boolean validateVertexIndex(ContextState st, int index) {
        if (index >= 0 && index < ContextState.MAX_VERTEX_ATTRIBS) return true;
        recordVertexInputError(st, GL11.GL_INVALID_VALUE);
        return false;
    }

    private static void recordVertexInputError(ContextState st, int error) {
        st.recordError(error);
    }

    @Override
    public void multiDrawArraysIndirect(int mode, long indirect, int drawcount, int stride) {
        if (drawcount == 0) return;
        final ContextState st = s();
        final int buffer = st.boundIndirectBuffer;
        if (drawcount < 0 || stride < 0 || (stride & 3) != 0 || (buffer != 0 && (indirect < 0 || (indirect & 3) != 0))) {
            st.recordError(GL11.GL_INVALID_VALUE);
            return;
        }
        final int commandBytes = 4 * Integer.BYTES;
        final int commandStride = stride == 0 ? commandBytes : stride;
        final long size = (long) (drawcount - 1) * commandStride + commandBytes;
        if (buffer == 0 ? indirect == 0 : indirect > resourceManager.getBufferSize(buffer) - size) {
            st.recordError(GL11.GL_INVALID_OPERATION);
            return;
        }
        if (hasGeometry(st)) {
            drawGeometryIndirect(st, mode, 0, indirect, drawcount, stride);
            return;
        }
        if (st.rasterizerDiscard || !frameManager.isFrameActive()) return;
        // Logic ops need a fresh destination copy per draw. Vertex replay needs the command contents.
        if (buffer != 0 && device.hasMultiDrawIndirect() && !st.logicOpEnabled
            && st.boundProgramObj != null && st.boundProgramObj.vertexWriteReplay == null
            && (resourceManager.getBufferUsage(buffer) & SDL_GPU_BUFFERUSAGE_INDIRECT) != 0) {
            long token = RenderProfiling.beginCpu(Z_SDL_INDIRECT_DRAW);
            try {
                drainMappedWrites(st, buffer);
                long handle = resourceManager.getBufferHandle(buffer);
                if (handle == 0) {
                    st.recordError(GL11.GL_INVALID_OPERATION);
                    return;
                }
                long pass = prepareArrayIndirectDraw(st, mode, 0);
                if (pass == 0) return;
                boolean split = drawcount > 1 && commandStride != commandBytes;
                drawCapture.indirect(st, mode, 0, indirect, drawcount, stride, split ? drawcount : 1);
                if (split) {
                    for (int i = 0; i < drawcount; i++) {
                        if (i > 0 && stageDrawParameters(st, i, true)) pipelineApplier.pushUniforms(pass, st);
                        SDL_DrawGPUPrimitivesIndirect(pass, handle, (int) (indirect + (long) i * commandStride), 1);
                    }
                } else {
                    SDL_DrawGPUPrimitivesIndirect(pass, handle, (int) indirect, drawcount);
                }
                st.frameUses.add(handle);
            } finally {
                RenderProfiling.endCpu(token);
            }
            return;
        }
        final ByteBuffer commands = MemoryUtilities.memAlloc(Math.toIntExact(size));
        try {
            readDrawBuffer(st, GL40.GL_DRAW_INDIRECT_BUFFER, indirect, commands);
            for (int draw = 0; draw < drawcount; draw++) {
                final int offset = draw * commandStride;
                final int count = commands.getInt(offset), instances = commands.getInt(offset + 4), first = commands.getInt(offset + 8), baseInstance = commands.getInt(offset + 12);
                if (count <= 0 || instances <= 0) continue;
                long pass = prepareArrayIndirectDraw(st, mode, draw);
                if (pass == 0) continue;
                pipelineApplier.bindInstancedConstants(st, pass, Math.addExact(instances, baseInstance));
                drawCapture.draw(st, "arraysIndirect", mode, count, 0, first, 0, instances);
                SDL_DrawGPUPrimitives(pass, count, instances, first, baseInstance);
                captureVertexWrites(st, first, count, instances, 0, 0L, 0, baseInstance, draw);
            }
        } finally {
            MemoryUtilities.memFree(commands);
        }
    }

    private void drawGeometryIndirect(ContextState st, int mode, int type, long indirect, int drawCount, int stride) {
        if (stride < 0 || (stride & 3) != 0)
            throw new IllegalArgumentException("Indirect draw stride must be a nonnegative multiple of four");
        int commandBytes = type == 0 ? 16 : 20;
        int spacing = stride == 0 ? commandBytes : stride;
        int size = Math.addExact(Math.multiplyExact(drawCount - 1, spacing), commandBytes);
        ByteBuffer commands = MemoryUtilities.memAlloc(size);
        try {
            readDrawBuffer(st, GL40.GL_DRAW_INDIRECT_BUFFER, indirect, commands);
            for (int i = 0; i < drawCount; i++) {
                int offset = i * spacing;
                int count = commands.getInt(offset);
                int instances = commands.getInt(offset + 4);
                int first = commands.getInt(offset + 8);
                int baseInstance = commands.getInt(offset + commandBytes - 4);
                long indexOffset = type == 0 ? 0 : Integer.toUnsignedLong(first) * FormatMap.indexElementSize(type);
                int baseVertex = type == 0 ? 0 : commands.getInt(offset + 12);
                drawGeometry(st, mode, first, count, type, indexOffset, instances, baseVertex, baseInstance, i);
            }
        } finally {
            MemoryUtilities.memFree(commands);
        }
    }

    private long prepareArrayIndirectDraw(ContextState state, int mode, int drawId) {
        prepareVertexWrites(state);
        stageDrawParameters(state, drawId, true);
        drawDispatch.setPrimitiveTypeForDraw(state, FormatMap.mapPrimitiveType(mode));
        if (!pipelineApplier.ensureDrawRenderPass(state) || !pipelineApplier.applyPipelineAndState(state)) return 0;
        return frameManager.getRenderPass();
    }

    @Override
    public void clearTexImage(int texture, int level, int format, int type) {
        final long texHandle = resourceManager.getTextureHandle(texture);
        if (texHandle == 0 || frameManager.getCommandBuffer() == 0) return;
        final ResourceManager.TextureMeta meta = resourceManager.getTextureMeta(texture);
        if (meta == null || level >= meta.levels()) return;
        final int mipW = PixelOps.mipLevelSize(meta.width(), level);
        final int mipH = TextureTransfers.mipHeight(meta, level);
        final int mipD = TextureTransfers.mipDepth(meta, level);
        if (TextureTransfers.layered(meta.glTarget()) || meta.glFormat() == GL30.GL_RGB16F || meta.glFormat() == GL30.GL_RG16) {
            clearTexSubImage(texture, level, 0, 0, 0, mipW, mipH, mipD, format, type, null);
            return;
        }
        final int bpp = PixelOps.sdlFormatTexelBytes(meta.sdlFormat());
        if (mipW <= 0 || mipH <= 0 || bpp <= 0) return;
        fboClearTracker.resolvePendingClearBeforeUpload(s(), texHandle, meta, level, 0, 0, mipW, mipH);

        if (level == 0 && mipD > 1 && PixelOps.isSdlFormatUnsignedInteger(meta.sdlFormat())
            && image3DClear.clear(texture, mipW, mipH, mipD)) {
            return;
        }

        final long cp = frameManager.ensureCopyPass();
        if (cp == 0) return;
        // Limit staging memory for large volumes.
        if (mipD > 1 && resourceManager.zeroTexture3D(cp, texHandle, mipW, mipH, mipD, level, bpp)) {
            return;
        }
        final long totalBytes = (long) mipW * mipH * mipD * bpp;
        if (totalBytes <= 0 || totalBytes > Integer.MAX_VALUE) return;
        final ByteBuffer zeros = MemoryUtilities.memCalloc((int) totalBytes);
        try {
            if (mipD > 1) {
                resourceManager.uploadToTexture3D(cp, zeros, texHandle, 0, 0, 0, mipW, mipH, mipD, level);
            } else {
                resourceManager.uploadToTexture(cp, zeros, texHandle, 0, 0, mipW, mipH, level);
            }
        } finally {
            MemoryUtilities.memFree(zeros);
        }
    }

    @Override
    public void bindImageTexture(int unit, int texture, int level, boolean layered, int layer, int access, int format) {
        final ContextState cs = s();
        if (unit < 0 || unit >= ContextState.MAX_IMAGE_UNITS) return;
        if (cs.boundStorageTextureByUnit[unit] != texture) cs.samplerBindGen++;
        cs.boundStorageTextureByUnit[unit] = texture;
        cs.boundStorageTextureLevel[unit] = level;
        cs.boundStorageTextureLayered[unit] = layered;
        cs.boundStorageTextureLayer[unit] = layer;
        cs.boundStorageTextureAccess[unit] = access;
        cs.boundStorageTextureFormat[unit] = format;
    }

    public static int imageUsageForAccess(int access) {
        return switch (access) {
            case GL15.GL_READ_ONLY -> SDL_GPU_TEXTUREUSAGE_COMPUTE_STORAGE_READ;
            case GL15.GL_WRITE_ONLY -> SDL_GPU_TEXTUREUSAGE_COMPUTE_STORAGE_WRITE;
            case GL15.GL_READ_WRITE -> SDL_GPU_TEXTUREUSAGE_COMPUTE_STORAGE_READ | SDL_GPU_TEXTUREUSAGE_COMPUTE_STORAGE_WRITE;
            default -> throw new IllegalArgumentException("Unknown image access 0x" + Integer.toHexString(access));
        };
    }

    @Override
    public void memoryBarrier(int barriers) {
        boolean images = (barriers & (GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT | GL42.GL_TEXTURE_FETCH_BARRIER_BIT)) != 0;
        boolean buffers = (barriers & (GL43.GL_SHADER_STORAGE_BARRIER_BIT | GL42.GL_COMMAND_BARRIER_BIT)) != 0;
        if (images || buffers) {
            // SDL orders dependent dispatches across passes. Iris may bind the indirect buffer after the barrier.
            var state = s();
            if (images || state.computeBatchRwBufCount > 0) computeBinder.endBatchPassIfOpen(state);
        }
        frameManager.endCopyPassIfActive();
        if ((images && vertexWriteReplayer.hasPending()) || (buffers && vertexWriteReplayer.hasPendingStorageWrites())) {
            frameManager.endRenderPassIfActive(FrameManager.PASS_END_COMPUTE);
        }
    }

    @Override
    public void copyImageSubData(int srcName, int srcTarget, int srcLevel, int srcX, int srcY, int srcZ,
                                 int dstName, int dstTarget, int dstLevel, int dstX, int dstY, int dstZ,
                                 int srcWidth, int srcHeight, int srcDepth) {
        if (srcWidth == 0 || srcHeight == 0 || srcDepth == 0) return;
        final long srcTex = resourceManager.getTextureHandle(srcName);
        final long dstTex = resourceManager.getTextureHandle(dstName);
        if (srcTex == 0 || dstTex == 0) return;
        final ContextState copySt = s();
        fboClearTracker.materializePendingClearForTexture(copySt, srcTex);
        fboClearTracker.resolveDestinationForWrite(copySt, dstTex, resourceManager.getTextureMeta(dstName), dstLevel, dstX, dstY, dstZ, srcWidth, srcHeight, true);
        final long cp = frameManager.ensureCopyPass();
        if (cp == 0) return;
        resourceManager.flushBatchedUploads(cp);
        final boolean srcVolume = srcTarget == GL12.GL_TEXTURE_3D;
        final boolean dstVolume = dstTarget == GL12.GL_TEXTURE_3D;
        try (var stack = MemoryStack.stackPush()) {
            final var src = SDL_GPUTextureLocation.calloc(stack).texture(srcTex).mip_level(srcLevel).x(srcX).y(srcY);
            final var dst = SDL_GPUTextureLocation.calloc(stack).texture(dstTex).mip_level(dstLevel).x(dstX).y(dstY);
            if (srcVolume && dstVolume) {
                SDL_CopyGPUTextureToTexture(cp, src.z(srcZ), dst.z(dstZ), srcWidth, srcHeight, srcDepth, false);
            } else {
                for (int i = 0; i < srcDepth; i++) {
                    if (srcVolume) src.z(srcZ + i); else src.layer(srcZ + i);
                    if (dstVolume) dst.z(dstZ + i); else dst.layer(dstZ + i);
                    SDL_CopyGPUTextureToTexture(cp, src, dst, srcWidth, srcHeight, 1, false);
                }
            }
            resourceManager.markTextureUsed(srcTex);
            resourceManager.markTextureWritten(dstTex);
        }
    }

    @Override
    public void stencilFunc(int func, int ref, int mask) {
        final ContextState cs = s();
        final int op = FormatMap.mapCompareOp(func);
        final int cm = mask & 0xFF;
        cs.stencilRef = ref;
        if (op == cs.pipeline.stencilFrontCompareOp && op == cs.pipeline.stencilBackCompareOp && cm == cs.pipeline.stencilCompareMask)
            return;
        cs.pipeline.stencilFrontCompareOp = op;
        cs.pipeline.stencilBackCompareOp = op;
        cs.pipeline.stencilCompareMask = cm;
        cs.pipeline.markOutputDirty();
    }

    @Override
    public void stencilFuncSeparate(int face, int func, int ref, int mask) {
        final ContextState cs = s();
        final int op = FormatMap.mapCompareOp(func);
        final int cm = mask & 0xFF;
        cs.stencilRef = ref;
        final boolean front = (face == GL11.GL_FRONT || face == GL20.GL_FRONT_AND_BACK);
        final boolean back = (face == GL11.GL_BACK || face == GL20.GL_FRONT_AND_BACK);
        final int newFront = front ? op : cs.pipeline.stencilFrontCompareOp;
        final int newBack = back ? op : cs.pipeline.stencilBackCompareOp;
        if (newFront == cs.pipeline.stencilFrontCompareOp && newBack == cs.pipeline.stencilBackCompareOp && cm == cs.pipeline.stencilCompareMask)
            return;
        cs.pipeline.stencilFrontCompareOp = newFront;
        cs.pipeline.stencilBackCompareOp = newBack;
        cs.pipeline.stencilCompareMask = cm;
        cs.pipeline.markOutputDirty();
    }

    @Override
    public void stencilOp(int sfail, int dpfail, int dppass) {
        final ContextState cs = s();
        final int sf = FormatMap.mapStencilOp(sfail);
        final int df = FormatMap.mapStencilOp(dpfail);
        final int pa = FormatMap.mapStencilOp(dppass);
        if (sf == cs.pipeline.stencilFrontFailOp && df == cs.pipeline.stencilFrontDepthFailOp && pa == cs.pipeline.stencilFrontPassOp && sf == cs.pipeline.stencilBackFailOp && df == cs.pipeline.stencilBackDepthFailOp && pa == cs.pipeline.stencilBackPassOp)
            return;
        cs.pipeline.stencilFrontFailOp = sf;
        cs.pipeline.stencilFrontDepthFailOp = df;
        cs.pipeline.stencilFrontPassOp = pa;
        cs.pipeline.stencilBackFailOp = sf;
        cs.pipeline.stencilBackDepthFailOp = df;
        cs.pipeline.stencilBackPassOp = pa;
        cs.pipeline.markOutputDirty();
    }

    @Override
    public void stencilOpSeparate(int face, int sfail, int dpfail, int dppass) {
        final ContextState cs = s();
        final int sf = FormatMap.mapStencilOp(sfail);
        final int df = FormatMap.mapStencilOp(dpfail);
        final int pa = FormatMap.mapStencilOp(dppass);
        final boolean front = (face == GL11.GL_FRONT || face == GL20.GL_FRONT_AND_BACK);
        final boolean back = (face == GL11.GL_BACK || face == GL20.GL_FRONT_AND_BACK);
        final int nFFail = front ? sf : cs.pipeline.stencilFrontFailOp;
        final int nFDFail = front ? df : cs.pipeline.stencilFrontDepthFailOp;
        final int nFPass = front ? pa : cs.pipeline.stencilFrontPassOp;
        final int nBFail = back ? sf : cs.pipeline.stencilBackFailOp;
        final int nBDFail = back ? df : cs.pipeline.stencilBackDepthFailOp;
        final int nBPass = back ? pa : cs.pipeline.stencilBackPassOp;
        if (nFFail == cs.pipeline.stencilFrontFailOp && nFDFail == cs.pipeline.stencilFrontDepthFailOp && nFPass == cs.pipeline.stencilFrontPassOp && nBFail == cs.pipeline.stencilBackFailOp && nBDFail == cs.pipeline.stencilBackDepthFailOp && nBPass == cs.pipeline.stencilBackPassOp)
            return;
        cs.pipeline.stencilFrontFailOp = nFFail;
        cs.pipeline.stencilFrontDepthFailOp = nFDFail;
        cs.pipeline.stencilFrontPassOp = nFPass;
        cs.pipeline.stencilBackFailOp = nBFail;
        cs.pipeline.stencilBackDepthFailOp = nBDFail;
        cs.pipeline.stencilBackPassOp = nBPass;
        cs.pipeline.markOutputDirty();
    }

    @Override
    public void stencilMask(int mask) {
        final ContextState cs = s();
        final int wm = mask & 0xFF;
        if (wm == cs.pipeline.stencilWriteMask) return;
        cs.pipeline.stencilWriteMask = wm;
        cs.pipeline.markOutputDirty();
    }

    @Override
    public void stencilMaskSeparate(int face, int mask) {
        final ContextState cs = s();
        final int wm = mask & 0xFF;
        if (wm == cs.pipeline.stencilWriteMask) return;
        cs.pipeline.stencilWriteMask = wm;
        cs.pipeline.markOutputDirty();
    }

    public long getFrameNumber() {
        return frameManager.getFrameNumber();
    }

    /** Borrows the active resource manager on the render thread. The backend owns its lifetime. */
    public ResourceManager getResourceManager() {
        return resourceManager;
    }

    private int voxLocRangeBase = -1;
    private int voxLocRangeCount = -1;
    private int voxLocVertexTotal = -1;
    private int voxLocInvocationBase = -1;
    private int voxLocRegionOffset = -1;

    /**
     * Reflected at link time, so it names exactly the images the compute writes rather than everything bound.
     */
    public String[] getComputeWrittenImageNames(int programId) {
        final ShaderManager.ProgramObject prog = shaderManager.getProgram(programId);
        if (prog == null || !prog.linked || prog.computeBindingMap == null) return new String[0];
        final String[] names = prog.computeBindingMap.rwStorageTextureNames();
        return names == null ? new String[0] : names.clone();
    }

    @Override
    public long beginVoxelizationBatch(int ssboBinding) {
        if (ssboBinding < 0 || ssboBinding >= ContextState.MAX_INDEXED_BUFFERS) return 0;
        final ContextState st = s();
        final ShaderManager.ProgramObject program = st.boundProgramObj;
        if (program == null || st.boundSsboByIndex[ssboBinding] == 0) return 0;
        voxLocRangeBase = program.nameToLocation.getInt("_vg_rangeBase");
        voxLocRangeCount = program.nameToLocation.getInt("_vg_rangeCount");
        voxLocVertexTotal = program.nameToLocation.getInt("_vg_vertexTotal");
        voxLocInvocationBase = program.nameToLocation.getInt("_vg_invocationBase");
        voxLocRegionOffset = program.nameToLocation.getInt("u_RegionOffset");
        return voxelizationDispatcher.beginBatch(st);
    }

    @Override
    public void voxelizeRegion(long pass, boolean rebindVertexBuffer, float x, float y, float z, int rangeBase, int rangeCount, int vertexTotal) {
        final ContextState st = s();
        if (voxLocRegionOffset >= 0) GLSMPrograms.glUniform3f(voxLocRegionOffset, x, y, z);
        if (rebindVertexBuffer) voxelizationDispatcher.rebindVertexBuffer(st, pass);
        voxelizationDispatcher.dispatchRegion(pass, voxLocRangeBase, voxLocRangeCount, voxLocVertexTotal, voxLocInvocationBase, rangeBase, rangeCount, vertexTotal, st);
    }

    @Override
    public void endVoxelizationBatch(long pass) {
        voxelizationDispatcher.endBatch(pass);
        if (pass != 0) invalidateComputeBufferWrites(s());
    }

    @Override
    public void setVertexWriteReplay(int graphicsProgram, VertexWriteReplaySetup setup) {
        vertexWriteReplayer.setReplay(graphicsProgram, setup);
    }

    @Override
    public boolean supportsComputeImageAtomics() {
        return device.supportsSpirv() || !device.supportsMsl();
    }

    @Override
    public boolean supportsComputeImageAtomics(int width, int height, int depth) {
        return supportsComputeImageAtomics() || device.supportsImageAtomics(width, height, depth);
    }

    private void prepareVertexWrites(ContextState st) {
        final ShaderManager.ProgramObject prog = st.boundProgramObj;
        if (prog != null && prog.vertexWriteReplay != null)
            vertexWriteReplayer.ensureImageUsage(prog.vertexWriteReplay);
    }

    private void captureVertexWrites(ContextState st, int first, int count, int instances, int indexType, long indexOffset, int baseVertex) {
        captureVertexWrites(st, first, count, instances, indexType, indexOffset, baseVertex, 0, 0);
    }

    private void captureVertexWrites(ContextState st, int first, int count, int instances, int indexType, long indexOffset,
                                     int baseVertex, int baseInstance, int drawId) {
        final ShaderManager.ProgramObject prog = st.boundProgramObj;
        if (prog != null && prog.vertexWriteReplay != null) {
            vertexWriteReplayer.capture(st, first, count, instances, indexType, indexOffset, baseVertex, baseInstance, drawId);
            finishVertexWrites();
        }
    }

    private void finishVertexWrites() {
        if (vertexWriteReplayer.needsStorageFlush()) frameManager.endRenderPassIfActive(FrameManager.PASS_END_COMPUTE);
        if (!frameManager.isRenderPassActive()) vertexWriteReplayer.flush();
    }

    @Override
    public boolean supportsInstancedDrawing() {
        return true;
    }

    @Override
    public void drawArraysInstanced(int mode, int first, int count, int primcount) {
        if (count <= 0 || primcount <= 0) return;
        final ContextState st = s();
        if (hasGeometry(st)) {
            drawGeometry(st, mode, first, count, 0, 0, primcount, 0, 0, 0);
            return;
        }
        if (st.rasterizerDiscard) return;
        if (!frameManager.isFrameActive()) return;
        prepareVertexWrites(st);
        stageDrawParameters(st, 0, true);
        drawDispatch.setPrimitiveTypeForDraw(st, FormatMap.mapPrimitiveType(mode));
        if (!pipelineApplier.ensureDrawRenderPass(st)) return;
        if (!pipelineApplier.applyPipelineAndState(st)) return;
        drawCapture.draw(st, "arraysInstanced", mode, count, 0, first, 0, primcount);
        final long rp = frameManager.getRenderPass();
        pipelineApplier.bindInstancedConstants(st, rp, primcount);
        SDL_DrawGPUPrimitives(rp, count, primcount, first, 0);
        captureVertexWrites(st, first, count, primcount, 0, 0, 0);
    }

    @Override
    public void multiDrawArrays(int mode, IntBuffer firsts, IntBuffer counts) {
        if (firsts == null || counts == null) return;
        final int n = Math.min(firsts.remaining(), counts.remaining());
        for (int i = 0; i < n; i++) {
            drawArrays(mode, firsts.get(firsts.position() + i), counts.get(counts.position() + i), i);
        }
    }

    @Override
    public void primitiveRestartIndex(int index) {
        final ContextState cs = s();
        if (cs.primitiveRestartSentinel == index) return;
        cs.primitiveRestartSentinel = index;
        resourceManager.clearSplitCache();
    }

    @Override
    public void pointParameterf(int pname, float param) {
    }

    @Override
    public void pointParameteri(int pname, int param) {
    }

    @Override
    public void getActiveAttrib(int program, int index, IntBuffer length, IntBuffer size, IntBuffer type, ByteBuffer name) {
        final ShaderManager.ProgramObject prog = shaderManager.getProgram(program);
        final List<String> names = prog != null ? prog.getActiveAttribNames() : List.of();
        final String aname = (index >= 0 && index < names.size()) ? names.get(index) : "";
        if (size != null && size.hasRemaining()) size.put(size.position(), 1);
        if (type != null && type.remaining() > 0)
            type.put(type.position(), prog != null ? prog.getAttribGlType(aname) : GL20.GL_FLOAT_VEC4);
        writeUtf8(aname, length, name);
    }

    @Override
    public String getActiveAttrib(int program, int index, int maxLength, IntBuffer sizeType) {
        final ShaderManager.ProgramObject prog = shaderManager.getProgram(program);
        if (prog == null) {
            if (sizeType != null && sizeType.remaining() >= 2) {
                sizeType.put(sizeType.position(), 1);
                sizeType.put(sizeType.position() + 1, GL20.GL_FLOAT_VEC4);
            }
            return "";
        }
        final var names = prog.getActiveAttribNames();
        final String aname = (index >= 0 && index < names.size()) ? names.get(index) : "";
        if (sizeType != null && sizeType.remaining() >= 2) {
            sizeType.put(sizeType.position(), 1);
            sizeType.put(sizeType.position() + 1, prog.getAttribGlType(aname));
        }
        if (aname.isEmpty()) return "";
        return maxLength > 0 && aname.length() > maxLength ? aname.substring(0, maxLength) : aname;
    }

    private int boundRenderbufferId;

    @Override
    public int genRenderbuffers() {
        return resourceManager.genTexture();
    }

    @Override
    public void deleteRenderbuffers(int renderbuffer) {
        if (renderbuffer == boundRenderbufferId) boundRenderbufferId = 0;
        deleteTextures(renderbuffer);
    }

    @Override
    public void bindRenderbuffer(int target, int renderbuffer) {
        boundRenderbufferId = renderbuffer;
    }

    @Override
    public void renderbufferStorage(int target, int internalformat, int width, int height) {
        texStorageImpl(s(), boundRenderbufferId, GL11.GL_TEXTURE_2D, internalformat, width, height, 1, 1);
    }

    @Override
    public void renderbufferStorageMultisample(int target, int samples, int internalformat, int width, int height) {
        if (samples > 1) {
            LOG.warn("SDL backend: MSAA renderbuffer requested (samples={}) but unsupported; falling back to 1-sample.", samples);
        }
        renderbufferStorage(target, internalformat, width, height);
    }

    @Override
    public void framebufferRenderbuffer(int target, int attachment, int renderbuffertarget, int renderbuffer) {
        framebufferTexture2D(target, attachment, GL11.GL_TEXTURE_2D, renderbuffer, 0);
    }

    @Override
    public void clearBufferData(int target, int internalformat, int format, int type, ByteBuffer data) {
        final int glId = getBoundBuffer(target);
        if (glId == 0) return;
        final long size = resourceManager.getBufferSize(glId);
        if (size <= 0) return;
        clearBufferSubData(target, internalformat, 0L, size, format, type, data);
    }

}

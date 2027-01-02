package com.gtnewhorizons.angelica.sdlgpu.frame;

import com.gtnewhorizons.angelica.glsm.texture.TextureTargets;
import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.threading.ThreadRegistry;
import com.gtnewhorizons.angelica.glsm.texture.ProxyTexture;
import com.gtnewhorizons.angelica.sdlgpu.SDLGPURenderBackend;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.PipelineCache;
import com.gtnewhorizons.angelica.sdlgpu.resource.MappedRange;
import com.gtnewhorizons.angelica.sdlgpu.resource.PackState;
import com.gtnewhorizons.angelica.sdlgpu.resource.PixelUploadWorkspace;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager;
import com.gtnewhorizons.angelica.sdlgpu.shader.LogicOpVariant;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import com.gtnewhorizons.angelica.sdlgpu.shader.UniformStaging;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2FloatOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import org.lwjgl.PointerBuffer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL43;
import org.lwjgl.sdl.SDL_FColor;
import org.lwjgl.sdl.SDL_GPUBufferBinding;
import org.lwjgl.sdl.SDL_GPUTextureSamplerBinding;
import org.lwjgl.sdl.SDL_GPUViewport;
import org.lwjgl.sdl.SDL_Rect;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.Arrays;
import java.util.BitSet;

/**
 * Per-thread (per-GL-context) client state for {@link SDLGPURenderBackend}.
 */
public final class ContextState extends ThreadRegistry.Owned {

    /** Reuses CPU texture conversion memory after each upload copies it into transfer storage. */
    public final PixelUploadWorkspace pixelUploads = new PixelUploadWorkspace();

    // Voxelization and vertex replay use GL bindings 16 to 20 before SDL remaps them to dense slots.
    public static final int MAX_INDEXED_BUFFERS = 32;
    // Storage aliases in SPIR-V are addressed in whole words. Uniform views are byte slices.
    public static final int STORAGE_BUFFER_OFFSET_ALIGNMENT = Integer.BYTES;
    public static final int MAX_IMAGE_UNITS = 8;
    public static final int MAX_SAMPLERS = 16;
    public static final int MAX_TEXTURE_UNITS = 32;
    public static final int MAX_STORAGE_BUFFERS_PER_STAGE = 8;
    public static final int MAX_VERTEX_ATTRIBS = 16;
    public static final int MAX_COLOR_ATTACHMENTS = 8;

    public static final class PixelStoreState {
        public int unpackAlignment = 4;
        public int unpackRowLength = 0;
        public int unpackSkipPixels = 0;
        public int unpackSkipRows = 0;
        public int unpackImageHeight;
        public int unpackSkipImages;
        public boolean unpackSwapBytes;
        public int packAlignment = 4;
        public int packRowLength = 0;
        public int packSkipPixels = 0;
        public int packSkipRows = 0;
        public int packImageHeight;
        public int packSkipImages;
        public boolean packSwapBytes;
        public boolean isDefault() {
            return unpackAlignment == 4 && unpackRowLength == 0 && unpackSkipPixels == 0 && unpackSkipRows == 0 && packAlignment == 4;
        }
    }

    public final PixelStoreState pixelStore = new PixelStoreState();
    public final PackState packState = new PackState();

    public final ProxyTexture proxyTexture = SDLGPURenderBackend.createProxyTexture();

    public static final class VAOState {
        public final boolean[] attribEnabled = new boolean[MAX_VERTEX_ATTRIBS];
        public int attribEnabledMask;
        public final int[] attribSize = new int[MAX_VERTEX_ATTRIBS];
        public final int[] attribType = new int[MAX_VERTEX_ATTRIBS];
        public final boolean[] attribNormalized = new boolean[MAX_VERTEX_ATTRIBS];
        public final boolean[] attribIsInteger = new boolean[MAX_VERTEX_ATTRIBS];
        public final int[] attribStride = new int[MAX_VERTEX_ATTRIBS];
        public final long[] attribOffset = new long[MAX_VERTEX_ATTRIBS];
        public final int[] attribVBO = new int[MAX_VERTEX_ATTRIBS];
        public final int[] attribRelativeOffset = new int[MAX_VERTEX_ATTRIBS];
        public final int[] attribBinding = new int[MAX_VERTEX_ATTRIBS];
        public final int[] bindingBuffer = new int[MAX_VERTEX_ATTRIBS];
        public final long[] bindingOffset = new long[MAX_VERTEX_ATTRIBS];
        public final int[] bindingStride = new int[MAX_VERTEX_ATTRIBS];
        public final int[] bindingDivisor = new int[MAX_VERTEX_ATTRIBS];
        public int elementBuffer;

        public static final int INPUT_HASH_SLOTS = 8;
        public final int[] slotInputSetId = new int[INPUT_HASH_SLOTS];
        public final int[] slotEnabledMask = new int[INPUT_HASH_SLOTS];
        public final int[] slotMaxAttribs = new int[INPUT_HASH_SLOTS];
        public final long[] slotHash = new long[INPUT_HASH_SLOTS];
        public final int[] slotVertexBindings = new int[INPUT_HASH_SLOTS];
        public final int[] slotConstantInputs = new int[INPUT_HASH_SLOTS];
        public int slotsLivenessGen;
        public int slotCursor;
        public void invalidateInputHash() { Arrays.fill(slotInputSetId, 0); }

        public VAOState() {
            Arrays.fill(attribSize, 4);
            Arrays.fill(attribType, GL11.GL_FLOAT);
            Arrays.fill(bindingStride, 4 * Float.BYTES);
            for (int i = 0; i < MAX_VERTEX_ATTRIBS; i++) attribBinding[i] = i;
        }
    }

    public float clearR, clearG, clearB, clearA;
    public float viewportX, viewportY, viewportW, viewportH;
    public float viewportDepthNear = 0.0f;
    public float viewportDepthFar = 1.0f;
    public int scissorX, scissorY, scissorW, scissorH;
    public boolean scissorEnabled;
    public boolean rasterizerDiscard;
    public int activeTextureUnit;
    public int boundProgram;
    private int glError;

    public void recordError(int error) {
        if (glError == GL11.GL_NO_ERROR) glError = error;
    }

    public int takeError() {
        final int error = glError;
        glError = GL11.GL_NO_ERROR;
        return error;
    }
    public int autoPushedProgram;

    public final PipelineCache pipeline = new PipelineCache();

    public int slotWrites;
    public int slotWritesElided;
    public int ssboBinds;

    public float blendColorR, blendColorG, blendColorB, blendColorA;
    public boolean logicOpEnabled;
    public int logicOpMode = GL11.GL_COPY;
    public long appliedLogicOpKey;
    public LogicOpVariant activeLogicOpVariant;
    public final int[] blitRect = new int[8];
    public final long[] logicOpScratch = new long[MAX_COLOR_ATTACHMENTS];
    public final int[] logicOpScratchFormat = new int[MAX_COLOR_ATTACHMENTS];
    public final int[] logicOpScratchWidth = new int[MAX_COLOR_ATTACHMENTS];
    public final int[] logicOpScratchHeight = new int[MAX_COLOR_ATTACHMENTS];
    public long readbackDepthScratch;
    public int readbackDepthScratchWidth;
    public int readbackDepthScratchHeight;
    public long readbackStencilScratch;
    public int readbackStencilScratchWidth;
    public int readbackStencilScratchHeight;
    public int stencilRef;
    public float depthClearValue = 1.0f;
    public int stencilClearValue;
    public boolean primitiveRestartEnabled;
    public boolean fixedIndexRestart;
    public boolean firstProvoking;
    public int patchVertices = 3;
    public final float[] patchOuter = {1, 1, 1, 1};
    public final float[] patchInner = {1, 1};
    public int primitiveRestartSentinel;

    public boolean viewportDirty = true;
    public boolean scissorDirty = true;
    public boolean blendColorDirty = true;
    public long lastBoundPipeline;
    public long lastAppliedRenderPassGen;

    public int lastAppliedStencilRef = Integer.MIN_VALUE;
    public long lastBoundEboHandle;
    public int lastBoundEboIndexSize = -1;
    public int lastBoundEboOffset;
    public int samplerBindGen;
    public int lastAppliedSamplerBindGen = -1;
    public int lastAppliedSamplerProgram;
    public long lastAppliedSamplerCb;
    public int lastAppliedStorageTexBindGen = -1;
    public int lastAppliedStorageTexProgram;
    public long lastAppliedStorageTexCb;
    public ShaderManager.ProgramObject lastPreparedMovedSamplerProgram;
    public final int[] lastPreparedVertexMovedSamplerTextures = new int[MAX_IMAGE_UNITS];
    public final int[] lastPreparedFragmentMovedSamplerTextures = new int[MAX_IMAGE_UNITS];
    public int lastPreparedMovedSamplerUnitsGen = -1;
    public long lastPreparedMovedSamplerWriteGen = -1;
    public long lastPreparedMovedSamplerPass = -1;
    public int ssboBindGen;
    public int lastAppliedStorageBufBindGen = -1;
    public int lastAppliedStorageBufProgram;
    public long lastAppliedStorageBufCb;
    public int pendingMutationGen;
    public int lastFlushedSamplerBindGen = -1;
    public int lastFlushedProgram = -1;
    public int lastFlushedPendingMutationGen = -1;
    public long lastPushedCbVs;
    public long lastPushedCbFs;
    public int lastPushedProgramVs;
    public int lastPushedProgramFs;
    public int uboRangeGen;
    public int lastPushedUboGenVs = -1;
    public int lastPushedUboGenFs = -1;
    public ShaderManager.ProgramObject boundProgramObj;

    private final Reference2ObjectOpenHashMap<ShaderManager.ProgramObject, UniformStaging> uniformStagingByProgram = new Reference2ObjectOpenHashMap<>();
    private ShaderManager.ProgramObject stagingProg;
    private UniformStaging currentUniformStaging;

    public UniformStaging uniformStaging(ShaderManager.ProgramObject prog) {
        if (prog == stagingProg) return currentUniformStaging;
        return loadUniformStaging(prog);
    }

    // Program release can remove another executable from this map on a shared context's thread.
    private synchronized UniformStaging loadUniformStaging(ShaderManager.ProgramObject prog) {
        UniformStaging us = uniformStagingByProgram.get(prog);
        if (us == null) {
            us = new UniformStaging();
            us.allocate(prog);
            uniformStagingByProgram.put(prog, us);
        }
        stagingProg = prog;
        currentUniformStaging = us;
        return us;
    }

    public synchronized void releaseUniformStaging(ShaderManager.ProgramObject prog) {
        final UniformStaging us = uniformStagingByProgram.remove(prog);
        if (us != null) us.free();
        lastPushedCbVs = 0;
        lastPushedCbFs = 0;
        if (stagingProg == prog) { stagingProg = null; currentUniformStaging = null; }
    }

    /** A context can retire while its programs are still in use on other threads. */
    public synchronized void releaseAllUniformStaging() {
        for (UniformStaging staging : uniformStagingByProgram.values()) staging.free();
        uniformStagingByProgram.clear();
        stagingProg = null;
        currentUniformStaging = null;
        for (UniformBlockState block : uniformBlocks) block.free();
    }

    public static final class UniformBlockState {
        private ByteBuffer buf;
        public FloatBuffer fb;
        public boolean dirty;
        public int glId;
        public int allocSize;
        public int size;
        public boolean flushedThisFrame;

        private final BitSet cachedStarts = new BitSet();
        private long[] valueHashes;
        private int[] valueEnds;

        public FloatBuffer staging(int sizeBytes) {
            if (buf == null || buf.capacity() < sizeBytes) {
                if (buf != null) MemoryUtilities.memFree(buf);
                buf = MemoryUtilities.memCalloc(sizeBytes);
                fb = buf.asFloatBuffer();
                cachedStarts.clear();
                valueHashes = new long[fb.capacity()];
                valueEnds = new int[fb.capacity()];
            }
            return fb;
        }

        public boolean matches(int byteOffset, int byteSize, long hash) {
            final int start = byteOffset >> 2;
            final int end = (byteOffset + byteSize + 3) >> 2;
            return cachedStarts.get(start) && valueEnds[start] == end && valueHashes[start] == hash;
        }

        public void cacheWrite(int byteOffset, int byteSize, long hash) {
            final int start = byteOffset >> 2;
            final int end = (byteOffset + byteSize + 3) >> 2;
            // Cached ranges are disjoint, so only the closest earlier start can overlap.
            final int previous = cachedStarts.previousSetBit(start - 1);
            if (previous >= 0 && valueEnds[previous] > start) cachedStarts.clear(previous);
            cachedStarts.clear(start, end);
            valueEnds[start] = end;
            valueHashes[start] = hash;
            cachedStarts.set(start);
        }

        public ByteBuffer bytes() {
            return buf;
        }

        public void free() {
            if (buf != null) {
                MemoryUtilities.memFree(buf);
                buf = null;
                fb = null;
            }
        }
    }

    public final UniformBlockState[] uniformBlocks = { new UniformBlockState(), new UniformBlockState() };

    public boolean anyUniformBlockDirty() {
        return uniformBlocks[0].dirty || uniformBlocks[1].dirty;
    }

    public int boundArrayBuffer;
    public int boundIndirectBuffer;
    public int boundDispatchIndirectBuffer;
    public int boundUniformBuffer;
    public int boundCopyReadBuffer;
    public int boundCopyWriteBuffer;
    public int boundSSBO;
    public int boundTextureBuffer;
    public int boundPixelUnpackBuffer;
    public int boundPixelPackBuffer;

    public int getBoundBuffer(int target) {
        return switch (target) {
            case GL15.GL_ARRAY_BUFFER -> boundArrayBuffer;
            case GL15.GL_ELEMENT_ARRAY_BUFFER -> currentVao.elementBuffer;
            case GL31.GL_UNIFORM_BUFFER -> boundUniformBuffer;
            case GL30.GL_PIXEL_UNPACK_BUFFER -> boundPixelUnpackBuffer;
            case GL30.GL_PIXEL_PACK_BUFFER -> boundPixelPackBuffer;
            case GL40.GL_DRAW_INDIRECT_BUFFER -> boundIndirectBuffer;
            case GL43.GL_DISPATCH_INDIRECT_BUFFER -> boundDispatchIndirectBuffer;
            case GL31.GL_COPY_READ_BUFFER -> boundCopyReadBuffer;
            case GL31.GL_COPY_WRITE_BUFFER -> boundCopyWriteBuffer;
            case GL43.GL_SHADER_STORAGE_BUFFER -> boundSSBO;
            case GL31.GL_TEXTURE_BUFFER -> boundTextureBuffer;
            default -> 0;
        };
    }
    public final int[] boundUboByIndex = new int[MAX_INDEXED_BUFFERS];
    public final long[] uboRangeOffset = new long[MAX_INDEXED_BUFFERS];
    public final long[] uboRangeSize = new long[MAX_INDEXED_BUFFERS];
    final ByteBuffer[] gpuUniformBlocks = new ByteBuffer[MAX_INDEXED_BUFFERS];
    int gpuUniformSlots;
    public final int[] boundSsboByIndex = new int[MAX_INDEXED_BUFFERS];
    public final long[] ssboRangeOffset = new long[MAX_INDEXED_BUFFERS];
    public final long[] ssboRangeSize = new long[MAX_INDEXED_BUFFERS];
    /** Explicit application ranges. Internal substitutions temporarily reset their size to zero. */
    public int rangedStorageSlots;
    /** Render-pass input for the current draw, indexed by active ranged storage binding. */
    public final long[] graphicsRangeHandles = new long[MAX_INDEXED_BUFFERS];

    /** Mask only the queried GL bindings whose byte ranges cannot contain a complete D3D12 raw word. */
    public int emptyStorageSlots(ResourceManager resources, int queried) {
        int empty = 0;
        for (int remaining = queried; remaining != 0; remaining &= remaining - 1) {
            int slot = Integer.numberOfTrailingZeros(remaining);
            int buffer = boundSsboByIndex[slot];
            if (buffer == 0) continue;
            long size = resources.getBufferSize(buffer) - ssboRangeOffset[slot];
            if (ssboRangeSize[slot] != 0) size = Math.min(size, ssboRangeSize[slot]);
            if (size < Integer.BYTES) empty |= 1 << slot;
        }
        return empty;
    }

    public boolean usesStorageRange(int[] slots) {
        if (rangedStorageSlots == 0) return false;
        for (int slot : slots) {
            if (slot >= 0 && slot < MAX_INDEXED_BUFFERS && ssboRangeSize[slot] != 0) return true;
        }
        return false;
    }

    public final int[] boundStorageTextureByUnit = new int[MAX_IMAGE_UNITS];
    public final int[] boundStorageTextureLevel = new int[MAX_IMAGE_UNITS];
    public final boolean[] boundStorageTextureLayered = new boolean[MAX_IMAGE_UNITS];
    public final int[] boundStorageTextureLayer = new int[MAX_IMAGE_UNITS];
    public final int[] boundStorageTextureAccess = new int[MAX_IMAGE_UNITS];
    public final int[] boundStorageTextureFormat = new int[MAX_IMAGE_UNITS];
    private final int[][] textureBindings = new int[TextureTargets.TARGET_COUNT][MAX_TEXTURE_UNITS];

    public int boundTexture(int unit, int target) {
        return boundTextureAt(unit, TextureTargets.index(TextureTargets.bindingTarget(target)));
    }

    public int boundTextureAt(int unit, int slot) {
        return slot >= 0 && unit >= 0 && unit < MAX_TEXTURE_UNITS ? textureBindings[slot][unit] : 0;
    }

    public void bindTexture(int unit, int target, int texture) {
        bindTextureAt(unit, TextureTargets.index(target), texture);
    }

    public boolean bindTextureAt(int unit, int slot, int texture) {
        if (slot < 0 || unit < 0 || unit >= MAX_TEXTURE_UNITS || textureBindings[slot][unit] == texture) return false;
        textureBindings[slot][unit] = texture;
        samplerBindGen++;
        return true;
    }

    public void unbindTextureUnit(int unit) {
        if (unit < 0 || unit >= MAX_TEXTURE_UNITS) return;
        for (int[] bindings : textureBindings) {
            if (bindings[unit] != 0) {
                bindings[unit] = 0;
                samplerBindGen++;
            }
        }
    }

    public void forgetTexture(int texture) {
        if (texture == 0) return;
        boolean changed = false;
        for (int[] bindings : textureBindings) {
            for (int unit = 0; unit < bindings.length; unit++) {
                if (bindings[unit] != texture) continue;
                bindings[unit] = 0;
                changed = true;
            }
        }
        if (changed) samplerBindGen++;
    }
    public final int[] boundSamplerObjects = new int[MAX_TEXTURE_UNITS];
    public ShaderManager.ProgramObject samplerTargetProgram;
    public int[] vertexSamplerTargets;
    public int[] fragmentSamplerTargets;

    public boolean computeBatchRequested;
    public long computeBatchPass;
    public ShaderManager.ProgramObject computeBatchProgram;
    public int computeBatchRwBufCount = -1;
    public int computeBatchEmptyStorageSlots;
    public int computeBatchRwTexCount = -1;
    public final long[] computeBatchRwBufs = new long[MAX_INDEXED_BUFFERS];
    public final long[] computeBatchRwTexs = new long[MAX_IMAGE_UNITS];
    public final int[] computeBatchRwTexLevels = new int[MAX_IMAGE_UNITS];
    public final int[] computeAliasImageBySampler = new int[MAX_SAMPLERS];
    public final int[] computeAliasFormatByImage = new int[MAX_IMAGE_UNITS];

    public final MappedRange mappingScratch = new MappedRange();

    public final SDL_GPUTextureSamplerBinding.Buffer fragSamplerBindings = SDL_GPUTextureSamplerBinding.calloc(MAX_SAMPLERS);
    public final SDL_GPUTextureSamplerBinding.Buffer vertSamplerBindings = SDL_GPUTextureSamplerBinding.calloc(MAX_SAMPLERS);
    public final long[] lastFragSamplerTex = new long[MAX_SAMPLERS];
    public final long[] lastFragSamplerSmp = new long[MAX_SAMPLERS];
    public final long[] lastVertSamplerTex = new long[MAX_SAMPLERS];
    public final long[] lastVertSamplerSmp = new long[MAX_SAMPLERS];
    public int lastFragSamplerProgram;
    public LogicOpVariant lastFragSamplerVariant;
    public int lastVertSamplerProgram;

    public final PointerBuffer fragStorageTexBindings = PointerBuffer.allocateDirect(MAX_IMAGE_UNITS);
    public final PointerBuffer vertStorageTexBindings = PointerBuffer.allocateDirect(MAX_IMAGE_UNITS);
    public final long[] lastFragStorageTex = new long[MAX_IMAGE_UNITS];
    public final long[] lastVertStorageTex = new long[MAX_IMAGE_UNITS];
    public int lastFragStorageTexProgram;
    public int lastVertStorageTexProgram;

    public final PointerBuffer fragStorageBufBindings = PointerBuffer.allocateDirect(MAX_STORAGE_BUFFERS_PER_STAGE);
    public final PointerBuffer vertStorageBufBindings = PointerBuffer.allocateDirect(MAX_STORAGE_BUFFERS_PER_STAGE);
    public final long[] lastFragStorageBuf = new long[MAX_STORAGE_BUFFERS_PER_STAGE];
    public final long[] lastVertStorageBuf = new long[MAX_STORAGE_BUFFERS_PER_STAGE];
    public int lastFragStorageBufProgram;
    public int lastVertStorageBufProgram;

    public boolean deferUploads;
    public final LongOpenHashSet frameUses = new LongOpenHashSet();
    public final LongOpenHashSet transferUses = new LongOpenHashSet();

    public void clearBufferUses() {
        frameUses.clear();
        transferUses.clear();
    }

    public int drawsSincePersistentDrain;

    public boolean needsSeed = true;
    public long frameHighestEnqueuedSeq;

    public int boundFboId;
    public int boundReadFboId;
    public int minimumFbo;
    /** Preserve the original raster coordinates during an image reduction. */
    public int minimumSourceFbo = -1;
    public int defaultFboId;
    public int defaultReadBuffer = GL11.GL_BACK;
    public GLContextState mirroredContext;

    public final LongOpenHashSet pendingColorTextures = new LongOpenHashSet();
    public final Long2ObjectOpenHashMap<float[]> pendingColorValues = new Long2ObjectOpenHashMap<>();
    public final LongOpenHashSet pendingDepthTextures = new LongOpenHashSet();
    public final Long2FloatOpenHashMap pendingDepthValues = new Long2FloatOpenHashMap();
    public final LongOpenHashSet pendingStencilTextures = new LongOpenHashSet();
    public final Long2IntOpenHashMap pendingStencilValues = new Long2IntOpenHashMap();
    public boolean pendingSwapchainClear;
    public float pendingSwapchainR, pendingSwapchainG, pendingSwapchainB, pendingSwapchainA;
    public boolean pendingSwapchainDepthClear;
    public boolean pendingSwapchainStencilClear;
    public float pendingSwapchainDepth;
    public int pendingSwapchainStencil;

    public final LongArrayList samplerFlushColorHandles = new LongArrayList();
    public final IntArrayList samplerFlushColorGlIds = new IntArrayList();
    public final LongArrayList samplerFlushDepthHandles = new LongArrayList();

    public boolean[] materializeFlushConsumed = new boolean[MAX_COLOR_ATTACHMENTS * 4];
    public final int[] materializeFlushBatchIdx = new int[MAX_COLOR_ATTACHMENTS];

    public long vboBindingsAddr;
    /** GL names resolved during the current vertex buffer binding update. */
    public final int[] resolvedVertexBufferIds = new int[MAX_VERTEX_ATTRIBS];
    /** Handles paired with the current update's resolved GL names. */
    public final long[] resolvedVertexBufferHandles = new long[MAX_VERTEX_ATTRIBS];
    public SDL_GPUBufferBinding eboBinding;
    public SDL_GPUViewport cachedViewport;
    public SDL_Rect cachedScissor;
    public SDL_FColor cachedBlendColor;

    public long attribStateGen = 1;
    public long nextAttribStateGen = 1;
    public void bumpAttribStateGen() { attribStateGen = ++nextAttribStateGen; }
    public long lastAppliedVboBindGen;
    public int lastAppliedVboBindProgram;
    public long lastAppliedVboBindCb;
    public int boundVAO;
    public final VAOState defaultVaoState = new VAOState();
    public VAOState currentVao = defaultVaoState;

    public long fanIndexBuffer;
    public int fanIndexBufferCapacity;
    public int fanIndexBufferOffset;

    public int[] eboSplitFirsts = new int[16];
    public int[] eboSplitCounts = new int[16];

    public void ensureEboSplitScratch(int min) {
        if (eboSplitFirsts.length < min) {
            final int n = Math.max(min, eboSplitFirsts.length * 2);
            eboSplitFirsts = new int[n];
            eboSplitCounts = new int[n];
        }
    }

    public int attribDefaultsDirtyMask;
    public static final int ATTRIB_DEFAULT_COMPONENTS = 4;
    public static final int ATTRIB_DEFAULT_WORDS = ATTRIB_DEFAULT_COMPONENTS * 2;
    public static final int ATTRIB_DEFAULT_BYTES = ATTRIB_DEFAULT_WORDS * Integer.BYTES;
    // Each slot stores the float representation followed by the integer representation.
    public final int[] attribDefaults = initialAttribDefaults();
    private final int[] attribDefaultTypes = new int[MAX_VERTEX_ATTRIBS];
    public int attribDefaultsRingBase;
    public int ringAdvancesThisFrame;
    public int ringChunkBaseOffset;
    public int ringChunkUsedBlocks;
    public ByteBuffer ringChunkStaging;
    public IntBuffer ringChunkWords;

    public static int[] initialAttribDefaults() {
        final int[] defaults = new int[MAX_VERTEX_ATTRIBS * ATTRIB_DEFAULT_WORDS];
        final int one = Float.floatToRawIntBits(1.0f);
        for (int i = 0; i < MAX_VERTEX_ATTRIBS; i++) {
            final int base = i * ATTRIB_DEFAULT_WORDS;
            defaults[base + 3] = one;
            defaults[base + ATTRIB_DEFAULT_COMPONENTS + 3] = 1;
        }
        // The fixed-function color input begins white before any color setter runs.
        Arrays.fill(defaults, ATTRIB_DEFAULT_WORDS, ATTRIB_DEFAULT_WORDS + 3, one);
        Arrays.fill(defaults, ATTRIB_DEFAULT_WORDS + ATTRIB_DEFAULT_COMPONENTS, ATTRIB_DEFAULT_WORDS + ATTRIB_DEFAULT_COMPONENTS + 3, 1);
        return defaults;
    }

    public void setAttribDefault(int index, int type, int x, int y, int z, int w) {
        final int base = index * ATTRIB_DEFAULT_WORDS;
        final int src = type == GL11.GL_FLOAT ? base : base + ATTRIB_DEFAULT_COMPONENTS;
        if (attribDefaultTypes[index] == type && attribDefaults[src] == x && attribDefaults[src + 1] == y
            && attribDefaults[src + 2] == z && attribDefaults[src + 3] == w) return;
        attribDefaultTypes[index] = type;
        attribDefaults[src] = x;
        attribDefaults[src + 1] = y;
        attribDefaults[src + 2] = z;
        attribDefaults[src + 3] = w;
        for (int lane = 0; lane < ATTRIB_DEFAULT_COMPONENTS; lane++) {
            final int value = attribDefaults[src + lane];
            if (type == GL11.GL_FLOAT) {
                attribDefaults[base + ATTRIB_DEFAULT_COMPONENTS + lane] = (int) (long) Float.intBitsToFloat(value);
            } else {
                final long number = type == GL11.GL_UNSIGNED_INT ? Integer.toUnsignedLong(value) : value;
                attribDefaults[base + lane] = Float.floatToRawIntBits(number);
            }
        }
        attribDefaultsDirtyMask |= 1 << index;
    }

    public double queryAttribDefault(int index, int lane) {
        final int base = index * ATTRIB_DEFAULT_WORDS + lane;
        return switch (attribDefaultTypes[index]) {
            case GL11.GL_FLOAT -> Float.intBitsToFloat(attribDefaults[base]);
            case GL11.GL_INT -> attribDefaults[base + ATTRIB_DEFAULT_COMPONENTS];
            case GL11.GL_UNSIGNED_INT -> Integer.toUnsignedLong(attribDefaults[base + ATTRIB_DEFAULT_COMPONENTS]);
            default -> lane == 3 ? 1 : 0;
        };
    }

    public int queryIntegerAttribDefault(int index, int lane) {
        final int type = attribDefaultTypes[index];
        if (type == GL11.GL_INT || type == GL11.GL_UNSIGNED_INT) {
            return attribDefaults[index * ATTRIB_DEFAULT_WORDS + ATTRIB_DEFAULT_COMPONENTS + lane];
        }
        return (int) queryAttribDefault(index, lane);
    }

    public ContextState() {
        vboBindingsAddr = MemoryUtilities.nmemCalloc(MAX_VERTEX_ATTRIBS, SDL_GPUBufferBinding.SIZEOF);
        eboBinding = SDL_GPUBufferBinding.calloc();
        cachedViewport = SDL_GPUViewport.calloc();
        cachedScissor = SDL_Rect.calloc();
        cachedBlendColor = SDL_FColor.calloc();
    }

    public void invalidateMirror() {
        boundFboId = -1;
        boundReadFboId = -1;
        viewportDirty = true;
        scissorDirty = true;
        blendColorDirty = true;
        lastBoundPipeline = 0;
        lastAppliedRenderPassGen = 0;
        lastAppliedStencilRef = Integer.MIN_VALUE;
        lastBoundEboHandle = 0;
        lastBoundEboIndexSize = -1;
        lastBoundEboOffset = 0;
        invalidateProgramBindings();
        pipeline.markInputDirty();
        pipeline.markOutputDirty();
        pipeline.markShaderDirty();
        currentVao.invalidateInputHash();
        needsSeed = true;
    }

    /** A new executable can reuse a GL name while changing every reflected resource slot. */
    public void invalidateProgramBindings() {
        lastPreparedMovedSamplerProgram = null;
        lastAppliedSamplerBindGen = -1;
        lastAppliedSamplerProgram = 0;
        lastAppliedSamplerCb = 0;
        lastFragSamplerProgram = 0;
        lastFragSamplerVariant = null;
        lastVertSamplerProgram = 0;
        lastAppliedStorageTexBindGen = -1;
        lastAppliedStorageTexProgram = 0;
        lastAppliedStorageTexCb = 0;
        lastFragStorageTexProgram = 0;
        lastVertStorageTexProgram = 0;
        lastAppliedStorageBufBindGen = -1;
        lastAppliedStorageBufProgram = 0;
        lastAppliedStorageBufCb = 0;
        lastFragStorageBufProgram = 0;
        lastVertStorageBufProgram = 0;
        lastAppliedVboBindGen = -1;
        lastAppliedVboBindProgram = 0;
        lastAppliedVboBindCb = 0;
        lastFlushedSamplerBindGen = -1;
        lastFlushedProgram = -1;
        lastFlushedPendingMutationGen = -1;
        lastPushedCbVs = 0;
        lastPushedCbFs = 0;
        lastPushedProgramVs = -1;
        lastPushedProgramFs = -1;
        lastPushedUboGenVs = -1;
        lastPushedUboGenFs = -1;
    }
}

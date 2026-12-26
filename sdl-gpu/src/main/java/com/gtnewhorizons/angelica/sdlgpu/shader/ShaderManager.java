package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizon.gtnhlib.util.FastutilIterators;
import com.gtnewhorizons.angelica.config.SystemProperties;
import com.gtnewhorizons.angelica.glsm.debug.capture.ShaderCapture;
import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.backend.BackendOptions;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMConfig;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.hooks.PerFrameUniformBlock;
import com.gtnewhorizons.angelica.glsm.hooks.PerFrameUniformBlock.Member;
import com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO;
import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.glsm.shader.UniformDefaults;
import com.gtnewhorizons.angelica.glsm.threading.AngelicaWorkers;
import com.gtnewhorizons.angelica.sdlgpu.compute.VertexWriteReplayer;
import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.shader.cross.CrossCompileCache;
import com.gtnewhorizons.angelica.sdlgpu.shader.cross.CrossCompileUtil;
import com.gtnewhorizons.angelica.sdlgpu.shader.dxbc.DxbcCrossCompile;
import com.gtnewhorizons.angelica.sdlgpu.shader.geometry.GeometryProgram;
import com.gtnewhorizons.angelica.sdlgpu.shader.geometry.GeometryShaderCompiler;
import com.gtnewhorizons.angelica.sdlgpu.shader.geometry.GeometryVertexCompiler;
import com.gtnewhorizons.angelica.sdlgpu.shader.msl.MslCrossCompile;
import com.gtnewhorizons.angelica.spirv.link.BindingAssignment;
import com.gtnewhorizons.angelica.spirv.link.BindingPolicy;
import com.gtnewhorizons.angelica.spirv.link.LinkedProgram;
import com.gtnewhorizons.angelica.spirv.link.ProgramLinker;
import com.gtnewhorizons.angelica.spirv.link.ProgramLinker.UniformDeclarationConflict;
import com.gtnewhorizons.angelica.spirv.link.UniformMemberInfo;
import com.gtnewhorizons.angelica.spirv.link.UniformNames;
import com.gtnewhorizons.angelica.spirv.patch.SpirvPatcher;
import com.gtnewhorizons.angelica.spirv.prewarm.PrewarmCache;
import com.gtnewhorizons.angelica.spirv.prewarm.PrewarmCache.SourceKey;
import com.gtnewhorizons.angelica.spirv.reflect.ResourceCounts;
import com.gtnewhorizons.angelica.spirv.reflect.SpirvReflector;
import com.gtnewhorizons.angelica.spirv.reflect.SpvImageFormatMap;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflection;
import com.gtnewhorizons.angelica.spirv.reflect.UboMember;
import com.gtnewhorizons.angelica.spirv.reflect.VsInput;
import com.gtnewhorizons.angelica.spirv.reflect.VsOutput;
import com.gtnewhorizons.angelica.spirv.transform.ShaderTransform;
import com.gtnewhorizons.angelica.spirv.transform.ShaderTransform.Transformed;
import com.gtnewhorizons.angelica.spirv.transform.TransformOptions;
import com.gtnewhorizons.angelica.spirv.transform.UscaledRetype;
import it.unimi.dsi.fastutil.booleans.BooleanArrayList;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.PointerBuffer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL43;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDL_GPUComputePipelineCreateInfo;
import org.lwjgl.sdl.SDL_GPUShaderCreateInfo;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.shaderc.Shaderc;
import org.lwjgl.util.spvc.Spv;
import org.lwjgl.util.spvc.Spvc;
import org.lwjgl.util.spvc.SpvcReflectedResource;
import org.taumc.glsl.grammar.GLSLParser;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.Supplier;

import static org.lwjgl.sdl.SDLGPU.SDL_CreateGPUComputePipeline;
import static org.lwjgl.sdl.SDLGPU.SDL_BindGPUComputePipeline;
import static org.lwjgl.sdl.SDLGPU.SDL_CreateGPUShader;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_SHADERFORMAT_DXBC;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_SHADERFORMAT_DXIL;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_SHADERFORMAT_MSL;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_SHADERFORMAT_SPIRV;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_SHADERSTAGE_FRAGMENT;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_SHADERSTAGE_VERTEX;
import static org.lwjgl.sdl.SDLGPU.SDL_ReleaseGPUComputePipeline;
import static org.lwjgl.sdl.SDLGPU.SDL_ReleaseGPUShader;
import static org.lwjgl.system.MemoryStack.stackPush;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAlloc;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;

/**
 * Manages shader compilation: GLSL -> SPIR-V (via shaderc) -> per-backend (via SPIRV-Cross).
 * Tracks shader/program objects with synthetic GL IDs.
 */
public final class ShaderManager {

    private static final Logger LOG = LogManager.getLogger("Actinium-SDLGPU");
    private static final int DEFAULT_UBO_BINDING = 0;
    private static final BindingPolicy<GraphicsBindingMap> GRAPHICS_POLICY = new GraphicsBindingPolicy();
    private static final BindingPolicy<ComputeBindingMap> COMPUTE_POLICY = new ComputeBindingPolicy();

    private final Device device;
    private Consumer<ProgramObject> uniformReleaseListener;

    public void setUniformReleaseListener(Consumer<ProgramObject> listener) { this.uniformReleaseListener = listener; }

    // ARB_shader_objects queries and deletes both object types by name alone.
    private int nextShaderOrProgramId = 1;
    private final Int2ObjectOpenHashMap<ShaderObject> shaderObjects = new Int2ObjectOpenHashMap<>();
    private final Int2ObjectOpenHashMap<ProgramObject> programObjects = new Int2ObjectOpenHashMap<>();

    private record VertexInputSetKey(int mask, int[] vecSize, int[] baseType) {
        @Override public boolean equals(Object o) {
            if (!(o instanceof VertexInputSetKey k)) return false;
            return mask == k.mask && Arrays.equals(vecSize, k.vecSize) && Arrays.equals(baseType, k.baseType);
        }
        @Override public int hashCode() {
            return (mask * 31 + Arrays.hashCode(vecSize)) * 31 + Arrays.hashCode(baseType);
        }
    }

    private final Object2IntMap<VertexInputSetKey> vertexInputSetIds = new Object2IntOpenHashMap<>();
    private int nextVertexInputSetId = 1;

    private static final TransformOptions TRANSFORM_OPTIONS = new TransformOptions(true, true, true,
        ContextState.MAX_SAMPLERS, ContextState.MAX_IMAGE_UNITS, true, SpirvCompiler.Options.vulkanForced460Core());
    private static final PrewarmCache<GraphicsBindingMap> PREWARM_CACHE = new PrewarmCache<>(
        GRAPHICS_POLICY, TRANSFORM_OPTIONS, DEFAULT_UBO_BINDING, new PrewarmStore());
    private static final int TRANSFORM_CACHE_MAX = 256;
    private static final Object2ObjectLinkedOpenHashMap<SourceKey, Transformed> TRANSFORM_CACHE = new Object2ObjectLinkedOpenHashMap<>();

    public static void clearPrewarmCache() {
        PREWARM_CACHE.clear();
        synchronized (TRANSFORM_CACHE) { TRANSFORM_CACHE.clear(); }
    }

    static ShaderDiskCache.Key stageKey(String source, int glShaderType) {
        return ShaderDiskCache.key(glShaderType == GL20.GL_FRAGMENT_SHADER ? "sdl-stage-v3" : "sdl-stage-v2").str(SpirvCompiler.toolchainId()).str(CrossCompileUtil.spvcId()).str(source).i(glShaderType);
    }

    static ShaderDiskCache.Key prewarmKey(String source, int glShaderType, PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass) {
        final String namespace = glShaderType == GL20.GL_FRAGMENT_SHADER ? "sdl-prewarm-v3" : "sdl-prewarm-v2";
        final ShaderDiskCache.Key key = ShaderDiskCache.key(namespace).str(SpirvCompiler.toolchainId()).str(CrossCompileUtil.spvcId());
        return appendTransformInputs(key, source, glShaderType, perFrame, perPass);
    }

    static ShaderDiskCache.Key transformDiskKey(String source, int glShaderType, PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass) {
        final String namespace = glShaderType == GL43.GL_COMPUTE_SHADER ? "sdl-compute-transform-v3" : "sdl-transform-v2";
        return appendTransformInputs(ShaderDiskCache.key(namespace), source, glShaderType, perFrame, perPass);
    }

    private static ShaderDiskCache.Key appendTransformInputs(ShaderDiskCache.Key key, String source, int glShaderType,
                                                              PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass) {
        key.str(source).i(glShaderType);
        if (glShaderType == GL20.GL_VERTEX_SHADER) key.b(BackendOptions.precisePosition());
        appendBlock(key, perFrame);
        appendBlock(key, perPass);
        return key;
    }

    private static void appendBlock(ShaderDiskCache.Key key, PerFrameUniformBlock block) {
        if (block == null) {
            key.i(-1);
            return;
        }
        key.i(block.members().size());
        for (Member m : block.members()) key.str(m.name()).str(m.type().name());
    }

    private static ShaderStageSerializer.Stage loadStage(ShaderDiskCache.Key key) {
        final byte[] payload = ShaderDiskCache.get(key);
        return payload == null ? null : ShaderStageSerializer.decode(payload);
    }

    private static Transformed loadTransform(ShaderDiskCache.Key key) {
        final byte[] payload = ShaderDiskCache.get(key);
        return payload == null ? null : ShaderStageSerializer.decodeTransform(payload);
    }

    private static void warnSeparateSamplerOnHit(StageReflection reflection, int glShaderType) {
        if (!reflection.extraUniformNames().isEmpty()) {
            warnSeparateSampler(glShaderType == GL20.GL_VERTEX_SHADER ? "vertex" : "fragment");
        }
    }

    private static final class PrewarmStore implements PrewarmCache.Store<GraphicsBindingMap> {
        @Override
        public ShaderDiskCache.Key prewarmKey(String source, int glShaderType, PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass) {
            return ShaderManager.prewarmKey(source, glShaderType, perFrame, perPass);
        }

        @Override
        public PrewarmCache.Stage<GraphicsBindingMap> load(ShaderDiskCache.Key key, int glShaderType) {
            final ShaderStageSerializer.Stage stage = loadStage(key);
            if (stage == null) return null;
            if (ShaderTransform.isGraphics(glShaderType)) warnSeparateSamplerOnHit(stage.reflection(), glShaderType);
            return new PrewarmCache.Stage<>(stage.spirv(), stage.reflection(), stage.bindingMap(), stage.boolUniforms(),
                stage.uniformDefaults(), stage.source());
        }

        @Override
        public void save(ShaderDiskCache.Key key, PrewarmCache.Stage<GraphicsBindingMap> stage) {
            ShaderDiskCache.put(key, ShaderStageSerializer.encode(new ShaderStageSerializer.Stage(
                stage.spirv(), stage.reflection(), stage.bindingMap(), stage.boolUniforms(), stage.uniformDefaults(), stage.source())));
        }
    }

    public ShaderManager(Device device) {
        this.device = device;
    }

    public int createShader(int type) {
        final int id = nextShaderOrProgramId++;
        shaderObjects.put(id, new ShaderObject(type));
        return id;
    }

    public void shaderSource(int shader, CharSequence source) {
        final ShaderObject obj = shaderObjects.get(shader);
        if (obj == null) return;
        final Runnable barrier = GLSMHooks.uniformBlockBarrier;
        if (barrier != null && !AngelicaWorkers.isWorkerThread()) barrier.run();
        discardSpirvFuture(obj);

        String raw = source.toString();
        if (!raw.isEmpty() && raw.charAt(raw.length() - 1) == '\0') {
            raw = raw.substring(0, raw.length() - 1);
        }
        obj.originalSource = raw;

        final PerFrameUniformBlock perFrame = GLSMHooks.perFrameUniformBlock;
        final PerFrameUniformBlock perPass = GLSMHooks.perPassUniformBlock;
        final SourceKey transformKey = new SourceKey(raw, obj.type, perFrame, perPass);
        final PrewarmCache.Hit<GraphicsBindingMap> hit = PREWARM_CACHE.lookup(transformKey);
        if (hit != null) {
            final Set<String> explicit = new ObjectOpenHashSet<>();
            for (VsInput input : hit.reflection().vsInputs()) if (input.explicit()) explicit.add(input.name());
            obj.pending = new Transformed(hit.transformedSource(), hit.boolUniforms(), hit.uniformDefaults(), explicit);
            UniformDefaults.warnNotEvaluated(LOG, shader, hit.uniformDefaults());
            obj.spirvFuture = CompletableFuture.completedFuture(new AsyncCompile(
                new SpirvCompiler.Result(hit.spirv(), null, null), hit.bindingMap(), hit.reflection()));
            return;
        }

        Transformed transformed;
        synchronized (TRANSFORM_CACHE) {
            transformed = TRANSFORM_CACHE.getAndMoveToFirst(transformKey);
        }
        if (transformed == null) {
            final ShaderDiskCache.Key diskKey = ShaderDiskCache.isEnabled() ? transformDiskKey(raw, obj.type, perFrame, perPass) : null;
            if (diskKey != null) transformed = loadTransform(diskKey);
            if (transformed == null) {
                transformed = ShaderTransform.transformOrNull(TRANSFORM_OPTIONS, raw, obj.type, "shader" + shader, perFrame, perPass);
                if (transformed == null) transformed = new Transformed(raw, Set.of(), Map.of(), Set.of());
                else if (diskKey != null) ShaderDiskCache.put(diskKey, ShaderStageSerializer.encodeTransform(transformed));
            }
            ShaderCacheIO.lruPut(TRANSFORM_CACHE, transformKey, transformed, TRANSFORM_CACHE_MAX);
        }
        obj.pending = transformed;
        UniformDefaults.warnNotEvaluated(LOG, shader, transformed.uniformDefaults());

        final int shaderKind = ShaderTransform.shaderKindFor(obj.type);
        final int glType = obj.type;
        final String finalSrc = transformed.source();
        final Set<String> explicitInputs = transformed.explicitVsInputs();
        final QueuedCompile compile = new QueuedCompile(() -> compileStageAsync(finalSrc, shaderKind, glType, shader, explicitInputs));
        AngelicaWorkers.run(compile);
        obj.queuedCompile = compile;
        obj.spirvFuture = compile.result;
    }

    private static final class QueuedCompile implements Runnable {
        private final AtomicBoolean claimed = new AtomicBoolean();
        private final Supplier<AsyncCompile> work;
        final CompletableFuture<AsyncCompile> result = new CompletableFuture<>();

        QueuedCompile(Supplier<AsyncCompile> work) {
            this.work = work;
        }

        @Override
        public void run() {
            if (!claimed.compareAndSet(false, true)) return;
            try {
                result.complete(work.get());
            } catch (Throwable t) {
                result.completeExceptionally(t);
            }
        }

        /** Stops the compile if no thread has started it; false when it is running or done. */
        boolean cancel() {
            return claimed.compareAndSet(false, true);
        }
    }

    private static AsyncCompile compileStageAsync(String src, int shaderKind, int glType, int shader, Set<String> explicitInputs) {
        final boolean graphics = ShaderTransform.isGraphics(glType);
        final ShaderDiskCache.Key diskKey = graphics && ShaderDiskCache.isEnabled() ? stageKey(src, glType) : null;
        if (diskKey != null) {
            final ShaderStageSerializer.Stage d = loadStage(diskKey);
            if (d != null) {
                warnSeparateSamplerOnHit(d.reflection(), glType);
                return new AsyncCompile(new SpirvCompiler.Result(ShaderCacheIO.toNative(d.spirv()), null, null), d.bindingMap(), d.reflection());
            }
        }
        final SpirvCompiler.Result r = SpirvCompiler.compile(src, shaderKind, "shader" + shader, TRANSFORM_OPTIONS.compileOptions(), diskKey == null);
        if (r.spirv() != null && graphics) {
            final GraphicsBindingMap map = remapSpirvForSDLGPU(r.spirv(), glType);
            final StageReflection reflection = reflectStage(r.spirv(), glType == GL20.GL_VERTEX_SHADER, explicitInputs);
            if (diskKey != null && reflection != StageReflection.EMPTY) {
                // Different initializers can produce identical transformed GLSL and share this binary.
                final var stage = new ShaderStageSerializer.Stage(ShaderCacheIO.toHeap(r.spirv()), reflection, map, Set.of(), Map.of(), null);
                ShaderDiskCache.put(diskKey, ShaderStageSerializer.encode(stage));
            }
            return new AsyncCompile(r, map, reflection);
        }
        return new AsyncCompile(r, null, null);
    }

    public static Transformed applyPrewarmTransformsFull(String source, int glShaderType,
                                                         PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass) {
        return ShaderTransform.applyPrewarmTransformsFull(TRANSFORM_OPTIONS, source, glShaderType, perFrame, perPass);
    }

    public static Transformed applyPrewarmTransformsFull(String source, GLSLParser.Translation_unitContext bodyTree, int headerLen,
                                                         int glShaderType, PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass) {
        return ShaderTransform.applyPrewarmTransformsFull(TRANSFORM_OPTIONS, source, bodyTree, headerLen, glShaderType, perFrame, perPass);
    }

    private static String preprocessed(String source, int glShaderType) {
        return ShaderTransform.preprocessed(TRANSFORM_OPTIONS, source, glShaderType);
    }

    public static void prewarmSpirv(String source, int glShaderType) {
        PREWARM_CACHE.prewarm(source, null, 0, glShaderType);
    }

    public static void prewarmSpirv(String source, GLSLParser.Translation_unitContext bodyTree, int headerLen, int glShaderType) {
        PREWARM_CACHE.prewarm(source, bodyTree, headerLen, glShaderType);
    }

    public static ComputeBindingMap remapSpirvForComputeSDLGPU(ByteBuffer spirv) {
        return SpirvPatcher.remap(spirv, COMPUTE_POLICY, GL43.GL_COMPUTE_SHADER);
    }

    private static final class ComputeBindingPolicy implements BindingPolicy<ComputeBindingMap> {
        @Override
        public BindingAssignment<ComputeBindingMap> assign(long compiler, long resources, MemoryStack stack, int glShaderType) {
            final Int2IntOpenHashMap idToNewSet = new Int2IntOpenHashMap();
            final Int2IntOpenHashMap idToNewBinding = new Int2IntOpenHashMap();
            final IntArrayList samplerSlots = new IntArrayList();
            final IntArrayList roTexSlots = new IntArrayList();
            final IntArrayList rwTexSlots = new IntArrayList();
            final IntArrayList roBufSlots = new IntArrayList();
            final IntArrayList rwBufSlots = new IntArrayList();
            final IntArrayList uboSlots = new IntArrayList();

            final List<String> samplerNames = new ObjectArrayList<>();
            final List<String> roTexNames = new ObjectArrayList<>();
            final List<String> rwTexNames = new ObjectArrayList<>();
            final BooleanArrayList uboDefault = new BooleanArrayList();
            final IntArrayList uboSizes = new IntArrayList();
            final IntArrayList roTexFormats = new IntArrayList();
            final IntArrayList rwTexFormats = new IntArrayList();
            final IntArrayList roTexTargets = new IntArrayList();
            final IntArrayList rwTexTargets = new IntArrayList();

            final StorageSplitOut roTex = new StorageSplitOut(roTexSlots, roTexNames, roTexFormats, roTexTargets);
            final StorageSplitOut rwTex = new StorageSplitOut(rwTexSlots, rwTexNames, rwTexFormats, rwTexTargets);

            int s0 = 0, s1 = 0;
            s0 = collectComputeBindings(resources, compiler, Spvc.SPVC_RESOURCE_TYPE_SAMPLED_IMAGE, idToNewSet, idToNewBinding, samplerSlots, 0, s0, stack, samplerNames);
            final int[] sepSplit = collectComputeStorageSplit(resources, compiler, Spvc.SPVC_RESOURCE_TYPE_SEPARATE_IMAGE, idToNewSet, idToNewBinding, roTex, rwTex, s0, s1, stack, (c, id, st) -> true);
            s0 = sepSplit[0];
            s1 = sepSplit[1];
            final int[] imgSplit = collectComputeStorageSplit(resources, compiler, Spvc.SPVC_RESOURCE_TYPE_STORAGE_IMAGE, idToNewSet, idToNewBinding, roTex, rwTex, s0, s1, stack, (c, id, st) -> Spvc.spvc_compiler_has_decoration(c, id, Spv.SpvDecorationNonWritable));
            s0 = imgSplit[0];
            s1 = imgSplit[1];
            collectComputeStorageSplit(resources, compiler, Spvc.SPVC_RESOURCE_TYPE_STORAGE_BUFFER, idToNewSet, idToNewBinding, StorageSplitOut.slotsOnly(roBufSlots), StorageSplitOut.slotsOnly(rwBufSlots), s0, s1, stack, SpirvReflector::isStorageBufferReadOnly);
            collectComputeUbos(resources, compiler, idToNewSet, idToNewBinding, uboSlots, uboDefault, uboSizes, stack);
            warnOnSeparateSamplers(resources, stack, "compute");

            return new BindingAssignment<>(idToNewSet, idToNewBinding, new ComputeBindingMap(
                samplerSlots.toIntArray(),
                roTexSlots.toIntArray(),
                rwTexSlots.toIntArray(),
                roBufSlots.toIntArray(),
                rwBufSlots.toIntArray(),
                uboSlots.toIntArray(),
                samplerNames.toArray(new String[0]),
                roTexNames.toArray(new String[0]),
                rwTexNames.toArray(new String[0]),
                uboDefault.toBooleanArray(),
                uboSizes.toIntArray(),
                roTexFormats.toIntArray(),
                rwTexFormats.toIntArray(),
                roTexTargets.toIntArray(),
                rwTexTargets.toIntArray()));
        }

        @Override
        public ComputeBindingMap emptyMap() {
            return ComputeBindingMap.EMPTY;
        }
    }

    private void releaseShaderAttachment(int shader) {
        if (shader == 0) return;
        final ShaderObject obj = shaderObjects.get(shader);
        if (obj == null) return;
        if (obj.attachCount > 0) obj.attachCount--;
        if (obj.deletePending && obj.attachCount == 0) {
            shaderObjects.remove(shader);
            discardSpirvFuture(obj);
            if (obj.spirv != null) memFree(obj.spirv);
        }
    }

    private static void discardSpirvFuture(ShaderObject obj) {
        final CompletableFuture<AsyncCompile> future = obj.spirvFuture;
        if (future == null) return;
        obj.spirvFuture = null;
        final QueuedCompile queued = obj.queuedCompile;
        obj.queuedCompile = null;
        if (queued != null && queued.cancel()) return;
        future.thenAccept(ShaderManager::freeSpirvResult);
    }

    private static void freeSpirvResult(AsyncCompile compiled) {
        if (compiled != null && compiled.result().spirv() != null) memFree(compiled.result().spirv());
    }

    private record AsyncCompile(SpirvCompiler.Result result, GraphicsBindingMap graphicsBindingMap, StageReflection reflection) {}

    public boolean isCompiled(int shader) {
        final ShaderObject obj = shaderObjects.get(shader);
        return obj != null && obj.compiled;
    }

    public String getShaderInfoLog(int shader) {
        final ShaderObject obj = shaderObjects.get(shader);
        return obj != null ? obj.infoLog : "";
    }

    public int getShaderType(int shader) {
        final ShaderObject obj = shaderObjects.get(shader);
        return obj != null ? obj.type : 0;
    }

    public String getShaderSource(int shader) {
        final ShaderObject obj = shaderObjects.get(shader);
        return obj != null ? obj.originalSource : "";
    }

    public int createProgram() {
        final int id = nextShaderOrProgramId++;
        programObjects.put(id, new ProgramObject());
        return id;
    }

    public void attachShader(int program, int shader) {
        final ProgramObject prog = programObjects.get(program);
        final ShaderObject shObj = shaderObjects.get(shader);
        if (prog == null || shObj == null) return;

        final int oldSlot;
        if (shObj.isVertex())        { oldSlot = prog.vertexShader;   prog.vertexShader   = shader; }
        else if (shObj.isGeometry()) { oldSlot = prog.geometryShader; prog.geometryShader = shader; }
        else if (shObj.isCompute())  { oldSlot = prog.computeShader;  prog.computeShader  = shader; }
        else                         { oldSlot = prog.fragmentShader; prog.fragmentShader = shader; }

        if (oldSlot == shader) return;
        releaseShaderAttachment(oldSlot);
        shObj.attachCount++;
    }

    public void detachShader(int program, int shader) {
        ProgramObject prog = programObjects.get(program);
        if (prog == null || shader == 0) return;
        if (prog.vertexShader == shader) prog.vertexShader = 0;
        else if (prog.geometryShader == shader) prog.geometryShader = 0;
        else if (prog.fragmentShader == shader) prog.fragmentShader = 0;
        else if (prog.computeShader == shader) prog.computeShader = 0;
        else return;
        releaseShaderAttachment(shader);
    }

    private static String stageLinkError(String stage, ShaderObject obj) {
        return stage + (obj == null ? " shader missing" : " shader not compiled");
    }

    private static @Nullable String slotBudgetError(String stage, ResourceCounts counts, boolean[] movedSamplers, int integerSamplers) {
        if (counts.numSamplers() > ContextState.MAX_SAMPLERS) {
            int moved = 0;
            for (boolean m : movedSamplers) if (m) moved++;
            final String limit = "Too many " + stage + " shader texture samplers (" + counts.numSamplers() + ", maximum " + ContextState.MAX_SAMPLERS + ")";
            return moved == 0 ? limit : limit + ", even after moving " + moved + " that are only read through texelFetch/textureSize to texture slots";
        }
        int storageTextures = counts.numStorageTextures() + Integer.bitCount(integerSamplers);
        if (storageTextures > ContextState.MAX_IMAGE_UNITS) {
            return stage + " shader needs " + storageTextures + " read-only texture slots but SDL_GPU binds at most "
                + ContextState.MAX_IMAGE_UNITS + " per stage";
        }
        if (counts.numStorageBuffers() > ContextState.MAX_STORAGE_BUFFERS_PER_STAGE) {
            return stage + " shader reads " + counts.numStorageBuffers() + " storage buffers but SDL_GPU binds at most "
                + ContextState.MAX_STORAGE_BUFFERS_PER_STAGE + " per stage";
        }
        return null;
    }

    private void linkComputeProgram(int program, ProgramObject prog) {
        final ShaderObject cs = shaderObjects.get(prog.computeShader);
        if (cs == null || !cs.compiled || cs.spirv == null) {
            prog.linked = false;
            prog.infoLog = "Compute shader not compiled";
            return;
        }

        releaseProgramGpuResources(prog);
        prog.resetUniformLayout();

        prog.computeSpirv = copyBuffer(cs.spirv);
        prog.computeBindingMap = remapSpirvForComputeSDLGPU(prog.computeSpirv);
        final ComputeBindingMap bindings = prog.computeBindingMap;
        prog.computeIntegerSamplers = IntegerSampledImages.bindings(prog.computeSpirv);
        prog.computeSignedIntegerSamplers = prog.computeIntegerSamplers == 0
            ? 0 : IntegerSampledImages.signedBindings(prog.computeSpirv);
        applyInitialTextureUnits(cs.source, bindings);
        final String bindingError = bindings.roStorageTextureNames().length + Integer.bitCount(prog.computeIntegerSamplers) > ContextState.MAX_IMAGE_UNITS
            ? "Compute integer samplers and readonly images exceed SDL texture slots " + ContextState.MAX_IMAGE_UNITS : computeBindingError(bindings);
        if (bindingError != null) {
            prog.linked = false;
            prog.infoLog = bindingError;
            LOG.error("Compute program {}: {}", program, bindingError);
            return;
        }

        final StageReflection refl = cs.reflection != StageReflection.EMPTY ? cs.reflection : reflectStage(prog.computeSpirv, false);
        prog.computeResources = refl.counts();

        prog.samplerUnitsDirty = true;
        prog.uniformDefaults = cs.uniformDefaults;
        try {
            ProgramLinker.linkCompute(prog, refl, cs.boolUniforms);
        } catch (UniformDeclarationConflict conflict) {
            releaseProgramGpuResources(prog);
            failUniformLink(program, prog, conflict);
            return;
        }

        prog.computeImageAccess = new ComputeImageAccess(prog.computeSpirv,
            bindings.samplerNames().length + bindings.roStorageTextureNames().length, bindings.rwStorageTextureNames().length);
        prog.sdlComputePipeline = createComputePipeline(prog.computeSpirv, bindings);
        prog.linked = prog.sdlComputePipeline != 0;
        prog.infoLog = prog.linked ? "" : "Compute pipeline creation failed: " + SDLError.SDL_GetError();
        if (!prog.linked) LOG.error("Compute program {}: {}", program, prog.infoLog);
    }

    public long computePipeline(ProgramObject prog, List<ComputeImageAccess.Alias> aliases) {
        if (aliases.isEmpty()) return prog.sdlComputePipeline;
        if (prog.computeAliasPipelines == null) prog.computeAliasPipelines = new Object2LongOpenHashMap<>();
        if (prog.computeAliasPipelines.containsKey(aliases)) return prog.computeAliasPipelines.getLong(aliases);
        long pipeline = 0;
        try {
            final ByteBuffer module = prog.computeImageAccess.specialize(prog.computeSpirv, aliases);
            try {
                pipeline = createComputePipeline(module, prog.computeBindingMap);
                if (pipeline == 0) LOG.error("Compute image aliases {}: {}", aliases, SDLError.SDL_GetError());
            } finally {
                memFree(module);
            }
        } catch (IllegalArgumentException ex) {
            LOG.error("Cannot bind compute image aliases {}: {}", aliases, ex.getMessage());
        }
        prog.computeAliasPipelines.put(List.copyOf(aliases), pipeline);
        return pipeline;
    }

    private record StoragePipelineKey(List<ComputeStorageAliases.Range> ranges, List<ComputeImageAccess.Alias> images) {}

    /** Binds a pipeline with one writable descriptor for each group of overlapping storage ranges. */
    public void bindStorageAliasPipeline(long pass, ProgramObject prog, ComputeStorageAliases storage,
                                         List<ComputeImageAccess.Alias> images) {
        var key = new StoragePipelineKey(storage.ranges, List.copyOf(images));
        synchronized (prog) {
            var variants = prog.storageAliasPipelines;
            if (variants == null) variants = prog.storageAliasPipelines = new LinkedHashMap<>(16, .75f, true);
            Long pipeline = variants.get(key);
            if (pipeline == null) {
                ByteBuffer imageModule = images.isEmpty() ? prog.computeSpirv : prog.computeImageAccess.specialize(prog.computeSpirv, images);
                try {
                    ByteBuffer module = storage.specialize(imageModule);
                    try {
                        pipeline = createComputePipeline(module, prog.computeBindingMap, storage.readers.length, storage.writers.length);
                    } finally {
                        memFree(module);
                    }
                } finally {
                    if (imageModule != prog.computeSpirv) memFree(imageModule);
                }
                if (pipeline == 0) throw new IllegalStateException("Geometry storage pipeline: " + SDLError.SDL_GetError());
                // Draw offsets and lengths may change every frame.
                if (variants.size() == 32) SDL_ReleaseGPUComputePipeline(device.getDevice(), variants.pollFirstEntry().getValue());
                variants.put(key, pipeline);
            }
            SDL_BindGPUComputePipeline(pass, pipeline);
        }
    }

    private long createComputePipeline(ByteBuffer module, ComputeBindingMap bindings) {
        return createComputePipeline(module, bindings, bindings.roSsboGlSlots().length, bindings.rwSsboGlSlots().length);
    }

    private long createComputePipeline(ByteBuffer module, ComputeBindingMap bindings, int readers, int writers) {
        final int[] localSize = SpirvPatcher.parseLocalSize(module);
        int integerSamplers = IntegerSampledImages.bindings(module);
        ByteBuffer split = IntegerSampledImages.split(module, integerSamplers, 0,
            bindings.samplerNames().length + bindings.roStorageTextureNames().length);
        CrossCompiled cc = null;
        try (var stack = stackPush()) {
            cc = crossCompile(split, GL43.GL_COMPUTE_SHADER, false);
            final SDL_GPUComputePipelineCreateInfo ci = SDL_GPUComputePipelineCreateInfo.calloc(stack)
                .code(cc.code())
                .entrypoint(stack.ASCII(cc.entrypoint()))
                .format(cc.targetFormat())
                .num_samplers(bindings.samplerNames().length)
                .num_readonly_storage_textures(bindings.roStorageTextureNames().length + Integer.bitCount(integerSamplers))
                .num_readonly_storage_buffers(readers)
                .num_readwrite_storage_textures(bindings.rwStorageTextureNames().length)
                .num_readwrite_storage_buffers(writers)
                .num_uniform_buffers(bindings.uboGlSlots().length)
                .threadcount_x(localSize[0]).threadcount_y(localSize[1]).threadcount_z(localSize[2]);
            return SDL_CreateGPUComputePipeline(device.getDevice(), ci);
        } finally {
            if (cc != null && cc.ownsCode()) memFree(cc.code());
            if (split != module) memFree(split);
        }

    }

    private static void failUniformLink(int program, ProgramObject prog, UniformDeclarationConflict conflict) {
        prog.resetUniformLayout();
        prog.linked = false;
        prog.infoLog = conflict.getMessage();
        LOG.error("Program {}: {}. Rejecting link.", program, prog.infoLog);
    }

    public VertexVariant getOrBuildVertexVariant(int program, long key, List<UscaledRetype.Attrib> attribs) {
        final ProgramObject prog = programObjects.get(program);
        if (prog == null || !prog.linked || prog.vertexSource.isEmpty()) return null;
        final VertexVariant hit = prog.vertexVariants.get(key);
        if (hit != null) return hit;
        if (prog.vertexVariantFailed.contains(key)) return null;

        final VertexVariant built = buildVertexVariant(program, prog, attribs);
        if (built == null) {
            prog.vertexVariantFailed.add(key);
            return null;
        }
        prog.vertexVariants.put(key, built);
        return built;
    }

    private static ShaderDiskCache.Key variantKey(String vertexSource, List<UscaledRetype.Attrib> attribs) {
        final ShaderDiskCache.Key key = ShaderDiskCache.key("sdl-vertex-variant").str(SpirvCompiler.toolchainId()).str(CrossCompileUtil.spvcId())
            .str(vertexSource).i(attribs.size());
        for (UscaledRetype.Attrib a : attribs) {
            key.str(a.name()).i(a.location()).i(a.declVecSize()).i(a.boundVecSize()).i(a.signed() ? 1 : 0);
        }
        return key;
    }

    private VertexVariant buildVertexVariant(int program, ProgramObject prog, List<UscaledRetype.Attrib> attribs) {
        final ShaderDiskCache.Key diskKey = ShaderDiskCache.isEnabled() ? variantKey(prog.vertexSource, attribs) : null;
        final ShaderStageSerializer.Stage cached = diskKey != null ? loadStage(diskKey) : null;
        final ShaderStageSerializer.Stage stage = cached != null ? cached : compileVertexVariant(program, prog.vertexSource, attribs, diskKey);
        if (stage == null) return null;

        final StageReflection refl = stage.reflection();
        if (!sameVaryingLayout(prog.vertexReflection.vsOutputs(), refl.vsOutputs())) {
            LOG.error("Vertex attribute conversion: program {} variant changed VS output locations; the fragment stage is patched against the base layout. Falling back to normalized coercion.", program);
            return null;
        }
        final VertexVariant v = new VertexVariant();
        v.spirv = ShaderCacheIO.toNative(stage.spirv());

        final Object2IntOpenHashMap<String> bindings = new Object2IntOpenHashMap<>(prog.resolvedAttribLocations);
        bindings.defaultReturnValue(-1);
        for (UscaledRetype.Attrib a : attribs) bindings.put(a.name() + UscaledRetype.SUFFIX, a.location());
        try {
            v.inputMask = SpirvPatcher.patchAttribLocations(v.spirv, refl, bindings, v.inputVecSize, v.inputBaseType, null, null);
        } catch (IllegalArgumentException conflict) {
            memFree(v.spirv);
            LOG.error("Vertex conversion for program {}: {}", program, conflict.getMessage());
            return null;
        }
        if (v.inputMask != prog.vertexInputMask) {
            memFree(v.spirv);
            LOG.error("Vertex attribute conversion: program {} variant resolved inputs to 0x{} but the program binds 0x{}; a renamed input landed on the wrong location. Falling back to normalized coercion.",
                program, Integer.toHexString(v.inputMask), Integer.toHexString(prog.vertexInputMask));
            return null;
        }
        v.sdlShader = createSDLShader(v.spirv, prog.advancedD3DTextures, SDL_GPU_SHADERSTAGE_VERTEX, prog.vertexResources.numSamplers(), prog.vertexResources.numUBOs(), prog.vertexResources.numStorageBuffers(), prog.vertexResources.numStorageTextures());
        if (v.sdlShader == 0) {
            memFree(v.spirv);
            LOG.error("Vertex attribute conversion: program {} variant shader creation failed: {}", program, SDLError.SDL_GetError());
            return null;
        }
        LOG.info("Vertex attribute conversion: program {} converted {}", program, attribs);
        if (SystemProperties.dumpShaders()) dumpVariantSource(program, stage.source());
        return v;
    }

    private static ShaderStageSerializer.Stage compileVertexVariant(int program, String vertexSource, List<UscaledRetype.Attrib> attribs, ShaderDiskCache.Key diskKey) {
        final String preprocessed = SpirvCompiler.preprocess(vertexSource, Shaderc.shaderc_vertex_shader, "variant" + program, TRANSFORM_OPTIONS.compileOptions());
        if (preprocessed == null) {
            LOG.warn("Vertex attribute conversion: program {} preprocessing failed; falling back to normalized coercion, values will be scaled", program);
            return null;
        }
        final String src = UscaledRetype.retype(preprocessed, attribs);
        if (src == null) {
            LOG.warn("Vertex attribute conversion: program {} source rewrite failed for {}; falling back to normalized coercion, values will be scaled", program, attribs);
            return null;
        }
        final SpirvCompiler.Result r = SpirvCompiler.compile(src, Shaderc.shaderc_vertex_shader, "variant" + program, TRANSFORM_OPTIONS.compileOptions());
        if (r.spirv() == null) {
            LOG.warn("Vertex attribute conversion: program {} variant failed to compile ({}); falling back to normalized coercion, values will be scaled", program, r.error());
            return null;
        }
        try {
            remapSpirvForSDLGPU(r.spirv(), GL20.GL_VERTEX_SHADER);
            final StageReflection refl = reflectStage(r.spirv(), true);
            final var stage = new ShaderStageSerializer.Stage(ShaderCacheIO.toHeap(r.spirv()), refl, GraphicsBindingMap.EMPTY,
                Set.of(), Map.of(), src);
            if (diskKey != null && refl != StageReflection.EMPTY) {
                ShaderDiskCache.put(diskKey, ShaderStageSerializer.encode(stage));
            }
            return stage;
        } finally {
            memFree(r.spirv());
        }
    }

    public LogicOpVariant getOrBuildLogicOpVariant(int program, long key) {
        final ProgramObject prog = programObjects.get(program);
        if (prog == null || !prog.linked || prog.fragmentSource.isEmpty()) {
            throw new IllegalStateException("glLogicOp variant: program " + program + " is not a linked graphics program");
        }
        final LogicOpVariant hit = prog.logicOpVariants.get(key);
        if (hit != null) return hit;
        final LogicOpVariant built = buildLogicOpVariant(program, prog, key);
        prog.logicOpVariants.put(key, built);
        return built;
    }

    private LogicOpVariant buildLogicOpVariant(int program, ProgramObject prog, long key) {
        final String preprocessed = SpirvCompiler.preprocess(prog.fragmentSource, Shaderc.shaderc_fragment_shader, "logicop" + program, TRANSFORM_OPTIONS.compileOptions());
        if (preprocessed == null) throw new IllegalStateException("glLogicOp variant: program " + program + " fragment preprocessing failed");
        final String src = LogicOpLowering.lower(preprocessed, key, program);
        if (SystemProperties.dumpShaders()) dumpLogicOpSource(program, key, src);
        final SpirvCompiler.Result r = SpirvCompiler.compile(src, Shaderc.shaderc_fragment_shader, "logicop" + program, TRANSFORM_OPTIONS.compileOptions());
        if (r.spirv() == null) throw new IllegalStateException("glLogicOp variant: program " + program + " failed to compile: " + r.error());
        try {
            final GraphicsBindingMap bindingMap = remapSpirvForSDLGPU(r.spirv(), GL20.GL_FRAGMENT_SHADER);
            final StageReflection refl = reflectStage(r.spirv(), false);
            final ResourceCounts base = prog.fragmentResources;
            final ResourceCounts counts = refl.counts();
            if (counts.numUBOs() != base.numUBOs() || counts.numStorageBuffers() != base.numStorageBuffers() || counts.numStorageTextures() != base.numStorageTextures()
                    || !Arrays.equals(bindingMap.roStorageTextureGlSlots(), prog.fragmentGraphicsBindingMap.roStorageTextureGlSlots())
                    || !Arrays.equals(bindingMap.roSsboGlSlots(), prog.fragmentGraphicsBindingMap.roSsboGlSlots())) {
                throw new IllegalStateException("glLogicOp variant: program " + program + " variant resources " + counts + " differ from base " + base);
            }
            final List<String> names = refl.samplerNames();
            final List<String> baseNames = prog.fragmentSamplerNames;
            final int extra = names.size() - baseNames.size();
            if (extra < 0 || !names.subList(0, baseNames.size()).equals(baseNames)) {
                throw new IllegalStateException("glLogicOp variant: program " + program + " sampler order " + names + " does not extend base " + baseNames);
            }
            final byte[] dstLocation = new byte[extra];
            int prev = -1;
            for (int i = 0; i < extra; i++) {
                final String name = names.get(baseNames.size() + i);
                if (!name.startsWith(LogicOpLowering.DST_SAMPLER_PREFIX)) {
                    throw new IllegalStateException("glLogicOp variant: program " + program + " unexpected appended sampler " + name);
                }
                final int loc = Integer.parseInt(name.substring(LogicOpLowering.DST_SAMPLER_PREFIX.length()));
                if (loc <= prev || LogicOpFormats.classAt(key, loc) == 0) {
                    throw new IllegalStateException("glLogicOp variant: program " + program + " appended samplers " + names.subList(baseNames.size(), names.size()) + " are not in location order");
                }
                prev = loc;
                dstLocation[i] = (byte) loc;
            }
            SpirvPatcher.applyVaryingMatch(r.spirv(), prog.vertexReflection, refl);
            final long shader = createSDLShader(r.spirv(), prog.advancedD3DTextures, SDL_GPU_SHADERSTAGE_FRAGMENT, counts.numSamplers(), counts.numUBOs(), counts.numStorageBuffers(), counts.numStorageTextures());
            if (shader == 0) throw new IllegalStateException("glLogicOp variant: program " + program + " shader creation failed: " + SDLError.SDL_GetError());
            final LogicOpVariant v = new LogicOpVariant();
            v.sdlShader = shader;
            v.numSamplers = names.size();
            v.baseSamplers = baseNames.size();
            v.dstLocation = dstLocation;
            return v;
        } finally {
            memFree(r.spirv());
        }
    }

    private static void dumpLogicOpSource(int program, long key, String source) {
        ShaderCapture.source("sdl:" + program, "logic_op_variant",
            () -> Map.of("program", program, "key", key, "fragment", source));
    }

    private static void dumpLinkedSource(int program, String vertexSource, String fragmentSource) {
        ShaderCapture.source("sdl:" + program, "link",
            () -> Map.of("program", program, "vertex", vertexSource, "fragment", fragmentSource));
    }

    private static void dumpVariantSource(int program, String source) {
        ShaderCapture.source("sdl:" + program, "vertex_variant",
            () -> Map.of("program", program, "vertex", source));
    }

    private static boolean sameVaryingLayout(List<VsOutput> base, List<VsOutput> variant) {
        if (base.size() != variant.size()) return false;
        for (VsOutput b : base) {
            boolean matched = false;
            for (VsOutput v : variant) {
                if (b.name().equals(v.name())) {
                    if (b.originalLocation() != v.originalLocation()) return false;
                    matched = true;
                    break;
                }
            }
            if (!matched) return false;
        }
        return true;
    }

    private void releaseProgramGpuResources(ProgramObject prog) {
        if (prog.geometry != null) {
            prog.geometry.close();
            prog.geometry = null;
        }
        final long dev = device.getDevice();
        for (VertexVariant v : prog.vertexVariants.values()) {
            if (v.sdlShader != 0) SDL_ReleaseGPUShader(dev, v.sdlShader);
            if (v.spirv != null) memFree(v.spirv);
        }
        prog.vertexVariants.clear();
        prog.vertexVariantFailed.clear();
        for (LogicOpVariant v : prog.logicOpVariants.values()) {
            if (v.sdlShader != 0) SDL_ReleaseGPUShader(dev, v.sdlShader);
        }
        prog.logicOpVariants.clear();
        if (prog.sdlVertexShader   != 0) { SDL_ReleaseGPUShader(dev, prog.sdlVertexShader);   prog.sdlVertexShader   = 0; }
        if (prog.sdlFragmentShader != 0) { SDL_ReleaseGPUShader(dev, prog.sdlFragmentShader); prog.sdlFragmentShader = 0; }
        if (prog.sdlComputePipeline != 0) { SDL_ReleaseGPUComputePipeline(dev, prog.sdlComputePipeline); prog.sdlComputePipeline = 0; }
        if (prog.computeAliasPipelines != null) {
            for (long variant : prog.computeAliasPipelines.values()) if (variant != 0) SDL_ReleaseGPUComputePipeline(dev, variant);
            prog.computeAliasPipelines = null;
        }
        if (prog.storageAliasPipelines != null) {
            for (long variant : prog.storageAliasPipelines.values()) SDL_ReleaseGPUComputePipeline(dev, variant);
            prog.storageAliasPipelines = null;
        }
        if (prog.vertexSpirv   != null) { memFree(prog.vertexSpirv);   prog.vertexSpirv   = null; }
        if (prog.fragmentSpirv != null) { memFree(prog.fragmentSpirv); prog.fragmentSpirv = null; }
        if (prog.geometrySpirv != null) { memFree(prog.geometrySpirv); prog.geometrySpirv = null; }
        if (prog.computeSpirv  != null) { memFree(prog.computeSpirv);  prog.computeSpirv  = null; }
        if (uniformReleaseListener != null) uniformReleaseListener.accept(prog);
    }

    private int internVertexInputSet(int mask, int[] vecSize, int[] baseType) {
        final VertexInputSetKey key = new VertexInputSetKey(mask, vecSize.clone(), baseType.clone());
        if (vertexInputSetIds.containsKey(key)) return vertexInputSetIds.getInt(key);
        final int id = nextVertexInputSetId++;
        vertexInputSetIds.put(key, id);
        return id;
    }

    private static void forEachAttachedShader(ProgramObject prog, IntConsumer body) {
        if (prog.vertexShader   != 0) body.accept(prog.vertexShader);
        if (prog.fragmentShader != 0) body.accept(prog.fragmentShader);
        if (prog.geometryShader != 0) body.accept(prog.geometryShader);
        if (prog.computeShader  != 0) body.accept(prog.computeShader);
    }

    public synchronized void deleteProgram(int program) {
        final ProgramObject prog = programObjects.get(program);
        if (prog == null) return;
        if (prog.nameBindings == 0) releaseProgramFinal(program);
        else prog.deletePending = true;
    }

    /** Updates the GL context binding. Each installed executable lives until its last context releases it. */
    public synchronized boolean changeCurrentProgram(ContextState state, int program) {
        ProgramObject next = programObjects.get(program);
        if (program != 0 && (next == null || !next.linked)) {
            if (state.programUseError == GL11.GL_NO_ERROR)
                state.programUseError = next == null && !isShader(program) ? GL11.GL_INVALID_VALUE : GL11.GL_INVALID_OPERATION;
            return false;
        }
        ProgramObject previous = state.boundProgramObj;
        if (previous == next && state.boundProgram == program) return false;
        if (next != null) {
            next.nameBindings++;
            next.executableBindings++;
        }
        if (previous != null) {
            int previousId = state.boundProgram;
            ProgramObject owner = programObjects.get(previousId);
            owner.nameBindings--;
            previous.executableBindings--;
            if (previous != owner && previous.executableBindings == 0) releaseProgramGpuResources(previous);
            if (owner.nameBindings == 0 && owner.deletePending) releaseProgramFinal(previousId);
            else if (previous == owner && previous.executableBindings == 0 && !previous.linked)
                releaseProgramGpuResources(previous);
        }
        state.boundProgram = program;
        state.boundProgramObj = next;
        return true;
    }

    public boolean isLinked(int program) {
        final ProgramObject prog = programObjects.get(program);
        return prog != null && prog.linked;
    }

    public String getProgramInfoLog(int program) {
        final ProgramObject prog = programObjects.get(program);
        return prog != null ? prog.infoLog : "";
    }

    public boolean isShader(int id)  { return shaderObjects.containsKey(id); }
    public boolean isProgram(int id) { return programObjects.containsKey(id); }

    public int getAttachedShaderCount(int program) {
        final ProgramObject prog = programObjects.get(program);
        if (prog == null) return 0;
        final int[] n = { 0 };
        forEachAttachedShader(prog, s -> n[0]++);
        return n[0];
    }

    public void getAttachedShaders(int program, IntBuffer count, IntBuffer shaders) {
        final ProgramObject prog = programObjects.get(program);
        final int[] n = { 0 };
        if (prog != null && shaders != null) {
            forEachAttachedShader(prog, s -> {
                if (shaders.remaining() > n[0]) shaders.put(shaders.position() + n[0]++, s);
            });
        }
        if (count != null && count.remaining() > 0) count.put(count.position(), n[0]);
    }

    public ProgramObject getProgram(int program) {
        return programObjects.get(program);
    }

    public long createSDLShader(ByteBuffer spirv, int stage, int numSamplers, int numUniformBuffers, int numStorageBuffers, int numStorageTextures) {
        return createSDLShader(spirv, false, stage, numSamplers, numUniformBuffers, numStorageBuffers, numStorageTextures);
    }

    public long createSDLShader(ByteBuffer spirv, boolean dxil, int stage, int numSamplers, int numUniformBuffers,
                                int numStorageBuffers, int numStorageTextures) {
        final int shaderType = glShaderTypeForSdlStage(stage);
        final ByteBuffer shaderSpirv = shaderType == GL20.GL_FRAGMENT_SHADER && GLSMConfig.sdlGpuInitializeFragmentOutputs
            ? FragmentOutputInitializer.initialize(spirv) : spirv;
        CrossCompiled cc = null;
        ByteBuffer split = shaderSpirv;
        try (var stack = stackPush()) {
            int integerSamplers = IntegerSampledImages.bindings(shaderSpirv);
            split = IntegerSampledImages.split(shaderSpirv, integerSamplers, stage == SDL_GPU_SHADERSTAGE_VERTEX ? 0 : 2,
                numSamplers + numStorageTextures);
            cc = crossCompile(split, shaderType, dxil);
            final SDL_GPUShaderCreateInfo ci = SDL_GPUShaderCreateInfo.calloc(stack)
                .code(cc.code())
                .entrypoint(stack.ASCII(cc.entrypoint()))
                .format(cc.targetFormat())
                .stage(stage)
                .num_samplers(numSamplers)
                .num_uniform_buffers(numUniformBuffers)
                .num_storage_buffers(numStorageBuffers)
                .num_storage_textures(numStorageTextures + Integer.bitCount(integerSamplers));

            LOG.debug("Creating SDL shader: stage={} samplers={} ubos={} ssbos={} storTex={} fmt=0x{} entry={} code=[pos={} lim={} rem={}]",
                stage, numSamplers, numUniformBuffers, numStorageBuffers, numStorageTextures,
                Integer.toHexString(cc.targetFormat()), cc.entrypoint(),
                cc.code().position(), cc.code().limit(), cc.code().remaining());

            final long handle = SDL_CreateGPUShader(device.getDevice(), ci);
            if (handle == 0) {
                LOG.error("Failed to create SDL GPU shader: {}", SDLError.SDL_GetError());
            }
            return handle;
        } finally {
            if (cc != null && cc.ownsCode()) memFree(cc.code());
            if (split != shaderSpirv) memFree(split);
            if (shaderSpirv != spirv) memFree(shaderSpirv);
        }
    }

    private record CrossCompiled(int targetFormat, ByteBuffer code, String entrypoint, boolean ownsCode) {}

    private CrossCompiled crossCompile(ByteBuffer spirv, int glShaderType, boolean dxil) {
        if (device.supportsSpirv()) {
            return new CrossCompiled(SDL_GPU_SHADERFORMAT_SPIRV, spirv, "main", false);
        }
        if (device.supportsMsl()) {
            final CrossCompileCache.Output out = MslCrossCompile.compile(spirv, glShaderType, device.metalTextureAtomics());
            return new CrossCompiled(SDL_GPU_SHADERFORMAT_MSL, out.code(), out.entrypoint(), true);
        }
        if (dxil || DxbcCrossCompile.requiresAdvancedTextures(spirv)) {
            if (!device.supportsDxil()) throw new UnsupportedOperationException("D3D12 texture sampling requires DXIL Shader Model 6.7");
            final var out = DxbcCrossCompile.compileAdvancedTextures(spirv, glShaderType);
            return new CrossCompiled(SDL_GPU_SHADERFORMAT_DXIL, out.code(), out.entrypoint(), true);
        }
        if (device.supportsDxbc()) {
            final CrossCompileCache.Output out = DxbcCrossCompile.compile(spirv, glShaderType);
            return new CrossCompiled(SDL_GPU_SHADERFORMAT_DXBC, out.code(), out.entrypoint(), true);
        }
        if (device.supportsDxil()) {
            throw new UnsupportedOperationException("SPIR-V -> DXIL cross-compilation not yet implemented");
        }
        throw new RuntimeException("No supported shader format available");
    }

    private static int glShaderTypeForSdlStage(int sdlStage) {
        if (sdlStage == SDL_GPU_SHADERSTAGE_VERTEX) return GL20.GL_VERTEX_SHADER;
        if (sdlStage == SDL_GPU_SHADERSTAGE_FRAGMENT) return GL20.GL_FRAGMENT_SHADER;
        throw new IllegalArgumentException("Unsupported SDL_GPU shader stage: " + sdlStage);
    }

    public int getUniformLocation(int program, String name) {
        final ProgramObject prog = programObjects.get(program);
        if (prog == null || !prog.linked) return -1;
        final int exact = prog.nameToLocation.getInt(name);
        if (exact != -1) return exact;
        final int index = UniformNames.arrayIndex(name);
        if (index < 0) return -1;
        final int base = prog.nameToLocation.getInt(name.substring(0, name.lastIndexOf('[')));
        if (base < 0 || base >= prog.uniformSlotCount || index >= prog.arrayLenBySlot[base]) return -1;
        return base + index;
    }

    public static GraphicsBindingMap remapSpirvForSDLGPU(ByteBuffer spirv, int shaderType) {
        final boolean isVertex = (shaderType == GL20.GL_VERTEX_SHADER);
        final boolean isFragment = (shaderType == GL20.GL_FRAGMENT_SHADER);
        if (!isVertex && !isFragment) return GraphicsBindingMap.EMPTY;
        return SpirvPatcher.remap(spirv, GRAPHICS_POLICY, shaderType);
    }

    private static final class GraphicsBindingPolicy implements BindingPolicy<GraphicsBindingMap> {
        @Override
        public BindingAssignment<GraphicsBindingMap> assign(long compiler, long resources, MemoryStack stack, int shaderType) {
            final boolean isVertex = (shaderType == GL20.GL_VERTEX_SHADER);
            final int resourceSet = isVertex ? 0 : 2;
            final int uboSet = isVertex ? 1 : 3;

            final Int2IntOpenHashMap idToNewSet = new Int2IntOpenHashMap();
            final Int2IntOpenHashMap idToNewBinding = new Int2IntOpenHashMap();
            final IntArrayList roStorageTextureGlSlots = new IntArrayList();
            final IntArrayList rwStorageTextureGlSlots = new IntArrayList();
            final IntArrayList roSsboGlSlots = new IntArrayList();

            int n = 0;
            n = collectResourceIds(resources, Spvc.SPVC_RESOURCE_TYPE_SAMPLED_IMAGE, idToNewSet, idToNewBinding, resourceSet, n, stack);
            n = collectGraphicsStorageImages(resources, compiler, idToNewSet, idToNewBinding, resourceSet, n, roStorageTextureGlSlots, rwStorageTextureGlSlots, stack);
            n = collectComputeBindings(resources, compiler, Spvc.SPVC_RESOURCE_TYPE_STORAGE_BUFFER, idToNewSet, idToNewBinding, roSsboGlSlots, resourceSet, n, stack);
            collectResourceIds(resources, Spvc.SPVC_RESOURCE_TYPE_UNIFORM_BUFFER, idToNewSet, idToNewBinding, uboSet, 0, stack);
            warnOnSeparateSamplers(resources, stack, isVertex ? "vertex" : "fragment");

            if (idToNewSet.isEmpty()) return new BindingAssignment<>(idToNewSet, idToNewBinding, GraphicsBindingMap.EMPTY);
            LOG.debug("Remapped {} SPIR-V resources for {} shader (resourceSet={}, uboSet={})", idToNewSet.size(), isVertex ? "vertex" : "fragment", resourceSet, uboSet);
            return new BindingAssignment<>(idToNewSet, idToNewBinding,
                new GraphicsBindingMap(roStorageTextureGlSlots.toIntArray(), rwStorageTextureGlSlots.toIntArray(), roSsboGlSlots.toIntArray()));
        }

        @Override
        public GraphicsBindingMap emptyMap() {
            return GraphicsBindingMap.EMPTY;
        }
    }

    private static void warnOnSeparateSamplers(long resources, MemoryStack stack, String stage) {
        if (SpirvReflector.countResources(resources, Spvc.SPVC_RESOURCE_TYPE_SEPARATE_SAMPLERS, stack) > 0) warnSeparateSampler(stage);
    }

    private static void warnSeparateSampler(String stage) {
        LOG.error("{} shader declares a separate sampler; SDL_GPU cannot bind one and its descriptor will be left unremapped", stage);
    }

    private static int collectGraphicsStorageImages(long resources, long compiler, Int2IntOpenHashMap idToNewSet, Int2IntOpenHashMap idToNewBinding, int targetSet, int nextBinding, IntArrayList roOut, IntArrayList rwOut, MemoryStack stack) {
        final int[] next = { nextBinding };
        SpirvReflector.forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_SEPARATE_IMAGE, stack, (j, res) -> {
            final int spvId = res.id();
            roOut.add(Spvc.spvc_compiler_get_decoration(compiler, spvId, Spv.SpvDecorationBinding));
            idToNewSet.put(spvId, targetSet);
            idToNewBinding.put(spvId, next[0]++);
        });
        SpirvReflector.forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_STORAGE_IMAGE, stack, (j, res) -> {
            final int spvId = res.id();
            final int oldBinding = Spvc.spvc_compiler_get_decoration(compiler, spvId, Spv.SpvDecorationBinding);
            idToNewSet.put(spvId, targetSet);
            idToNewBinding.put(spvId, next[0]++);
            if (Spvc.spvc_compiler_has_decoration(compiler, spvId, Spv.SpvDecorationNonWritable)) {
                roOut.add(oldBinding);
            } else {
                rwOut.add(oldBinding);
            }
        });
        return next[0];
    }

    public void compileShader(int shader) {
        final ShaderObject obj = shaderObjects.get(shader);
        if (obj == null) return;

        final SpirvCompiler.Result r;
        final boolean alreadyRemapped;
        if (obj.spirvFuture != null) {
            if (obj.queuedCompile != null) {
                obj.queuedCompile.run();
                obj.queuedCompile = null;
            }
            final AsyncCompile compiled = obj.spirvFuture.join();
            obj.spirvFuture = null;
            r = compiled.result();
            if (compiled.graphicsBindingMap() != null) obj.graphicsBindingMap = compiled.graphicsBindingMap();
            if (compiled.reflection() != null) obj.reflection = compiled.reflection();
            alreadyRemapped = true;
        } else {
            r = SpirvCompiler.compile(obj.pending.source(), ShaderTransform.shaderKindFor(obj.type), "shader" + shader, TRANSFORM_OPTIONS.compileOptions());
            alreadyRemapped = false;
        }
        if (r.spirv() == null) {
            obj.infoLog = r.error() == null ? "(no error)" : r.error();
            obj.compiled = false;
            LOG.error("Shader {} compilation failed: {} (dump={})", shader, obj.infoLog, r.dumpPath());
            return;
        }
        if (obj.spirv != null && obj.spirv != r.spirv()) memFree(obj.spirv);
        obj.spirv = r.spirv();
        if (!alreadyRemapped && ShaderTransform.isGraphics(obj.type)) {
            obj.graphicsBindingMap = remapSpirvForSDLGPU(obj.spirv, obj.type);
            obj.reflection = reflectStage(obj.spirv, obj.isVertex(), obj.pending.explicitVsInputs());
        }
        obj.source = obj.pending.source();
        obj.boolUniforms = obj.pending.boolUniforms();
        obj.uniformDefaults = obj.pending.uniformDefaults();
        obj.compiled = true;
        obj.compiledOriginalSource = obj.originalSource;
        obj.infoLog = "";
    }

    private static void collectComputeUbos(long resources, long compiler, Int2IntOpenHashMap idToNewSet, Int2IntOpenHashMap idToNewBinding, IntArrayList glSlotsOut, BooleanArrayList isDefaultOut, IntArrayList sizesOut, MemoryStack stack) {
        final int[] next = { 0 };
        final PointerBuffer pSize = stack.pointers(0);
        SpirvReflector.forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_UNIFORM_BUFFER, stack, (j, res) -> {
            final int spvId = res.id();
            final int oldBinding = Spvc.spvc_compiler_get_decoration(compiler, spvId, Spv.SpvDecorationBinding);
            idToNewSet.put(spvId, 2);
            idToNewBinding.put(spvId, next[0]++);
            glSlotsOut.add(oldBinding);
            final String resName = res.nameString();
            final String typeName = Spvc.spvc_compiler_get_name(compiler, res.base_type_id());
            isDefaultOut.add((resName != null && resName.endsWith("DefaultUniformBlock")) || (typeName != null && typeName.endsWith("DefaultUniformBlock")));
            int size = 0;
            final long typeHandle = Spvc.spvc_compiler_get_type_handle(compiler, res.base_type_id());
            if (Spvc.spvc_compiler_get_declared_struct_size(compiler, typeHandle, pSize) == Spvc.SPVC_SUCCESS) {
                size = (int) pSize.get(0);
            }
            sizesOut.add(size);
        });
    }

    @FunctionalInterface
    private interface ReadOnlyClassifier { boolean isReadOnly(long compiler, int spvId, MemoryStack stack); }

    private static int collectComputeBindings(long resources, long compiler, int resourceType, Int2IntOpenHashMap idToNewSet, Int2IntOpenHashMap idToNewBinding, IntArrayList glSlotsOut, int targetSet, int nextBinding, MemoryStack stack) {
        return collectComputeBindings(resources, compiler, resourceType, idToNewSet, idToNewBinding, glSlotsOut, targetSet, nextBinding, stack, null);
    }

    private static int collectComputeBindings(long resources, long compiler, int resourceType, Int2IntOpenHashMap idToNewSet, Int2IntOpenHashMap idToNewBinding, IntArrayList glSlotsOut, int targetSet, int nextBinding, MemoryStack stack, List<String> namesOut) {
        final int[] next = { nextBinding };
        SpirvReflector.forEachResource(resources, resourceType, stack, (j, res) -> {
            final int spvId = res.id();
            final int oldBinding = Spvc.spvc_compiler_get_decoration(compiler, spvId, Spv.SpvDecorationBinding);
            idToNewSet.put(spvId, targetSet);
            idToNewBinding.put(spvId, next[0]++);
            glSlotsOut.add(oldBinding);
            if (namesOut != null) namesOut.add(res.nameString());
        });
        return next[0];
    }

    private static void applyInitialTextureUnits(String source, ComputeBindingMap map) {
        if (map.samplerNames().length + map.roStorageTextureNames().length + map.rwStorageTextureNames().length == 0) return;
        final Set<String> explicit = explicitTextureBindings(source);
        resetImplicitUnits(map.samplerGlSlots(), map.samplerNames(), explicit);
        resetImplicitUnits(map.roStorageTextureGlSlots(), map.roStorageTextureNames(), explicit);
        resetImplicitUnits(map.rwStorageTextureGlSlots(), map.rwStorageTextureNames(), explicit);
    }

    private static Set<String> explicitTextureBindings(String source) {
        final Set<String> explicit = new ObjectOpenHashSet<>();
        for (var external : GlslTransformUtils.parseFullQuiet(source).external_declaration()) {
            if (external.declaration() == null) continue;
            final var list = external.declaration().init_declarator_list();
            if (list == null || list.single_declaration() == null) continue;
            final var type = list.single_declaration().fully_specified_type();
            if (type == null || type.type_qualifier() == null) continue;
            for (var qualifier : type.type_qualifier().single_type_qualifier()) {
                if (qualifier.layout_qualifier() == null) continue;
                for (var layout : qualifier.layout_qualifier().layout_qualifier_id_list().layout_qualifier_id()) {
                    if (layout.IDENTIFIER() == null || !"binding".equals(layout.IDENTIFIER().getText())) continue;
                    for (var declaration : ShaderIndex.declarators(list)) {
                        if (declaration.IDENTIFIER() != null) explicit.add(declaration.IDENTIFIER().getText());
                    }
                }
            }
        }
        return explicit;
    }

    private static void applyGraphicsImageUnits(ProgramObject prog, String source, List<String> names, int[] bindings) {
        if (names.isEmpty()) return;
        // shaderc assigns descriptor slots even to images that start on GL unit zero.
        final Set<String> explicit = explicitTextureBindings(source);
        for (int i = 0; i < names.size(); i++) {
            final String name = names.get(i);
            if (explicit.contains(name) && prog.allImageNames.contains(name)) prog.imageTextureUnits.put(name, bindings[i]);
        }
    }

    private static void resetImplicitUnits(int[] slots, String[] names, Set<String> explicit) {
        for (int i = 0; i < slots.length; i++) if (!explicit.contains(names[i])) slots[i] = 0;
    }

    private static String computeBindingError(ComputeBindingMap map) {
        if (map == ComputeBindingMap.EMPTY) return "Compute resource reflection failed";
        final int[][] slots = {map.samplerGlSlots(), map.roStorageTextureGlSlots(), map.rwStorageTextureGlSlots(),
            map.roSsboGlSlots(), map.rwSsboGlSlots(), map.uboGlSlots()};
        final String[] names = {"samplers", "readonly images", "writable images", "readonly SSBOs", "writable SSBOs", "UBOs"};
        final int[] limits = {ContextState.MAX_SAMPLERS, ContextState.MAX_IMAGE_UNITS, ContextState.MAX_IMAGE_UNITS,
            ContextState.MAX_STORAGE_BUFFERS_PER_STAGE, ContextState.MAX_STORAGE_BUFFERS_PER_STAGE, 4};
        for (int i = 0; i < slots.length; i++) {
            if (slots[i].length > limits[i]) return slots[i].length + " " + names[i] + " exceed SDL limit " + limits[i];
            if (i >= 3) {
                for (int slot : slots[i]) {
                    if (slot < 0 || slot >= ContextState.MAX_INDEXED_BUFFERS) return names[i] + " binding out of range: " + slot;
                }
            }
        }
        return null;
    }

    private record StorageSplitOut(IntArrayList glSlots, List<String> names, IntArrayList glFormats, IntArrayList glTargets) {
        static StorageSplitOut slotsOnly(IntArrayList glSlots) {
            return new StorageSplitOut(glSlots, null, null, null);
        }

        void add(long compiler, SpvcReflectedResource res, int oldBinding) {
            glSlots.add(oldBinding);
            if (names == null) return;
            names.add(res.nameString());
            final long imageType = Spvc.spvc_compiler_get_type_handle(compiler, res.base_type_id());
            int glFormat = SpvImageFormatMap.glInternalFormat(Spvc.spvc_type_get_image_storage_format(imageType));
            if (glFormat == 0) {
                final long sampled = Spvc.spvc_compiler_get_type_handle(compiler, Spvc.spvc_type_get_image_sampled_type(imageType));
                glFormat = SpvImageFormatMap.glFormatForSampledType(Spvc.spvc_type_get_basetype(sampled));
            }
            glFormats.add(glFormat);
            glTargets.add(SpvImageFormatMap.glTextureTarget(
                Spvc.spvc_type_get_image_dimension(imageType), Spvc.spvc_type_get_image_arrayed(imageType)));
        }
    }

    private static int[] collectComputeStorageSplit(long resources, long compiler, int resourceType, Int2IntOpenHashMap idToNewSet, Int2IntOpenHashMap idToNewBinding, StorageSplitOut ro, StorageSplitOut rw, int set0Binding, int set1Binding, MemoryStack stack, ReadOnlyClassifier classifier) {
        final int[] split = { set0Binding, set1Binding };
        SpirvReflector.forEachResource(resources, resourceType, stack, (j, res) -> {
            final int spvId = res.id();
            final int oldBinding = Spvc.spvc_compiler_get_decoration(compiler, spvId, Spv.SpvDecorationBinding);
            if (classifier.isReadOnly(compiler, spvId, stack)) {
                idToNewSet.put(spvId, 0);
                idToNewBinding.put(spvId, split[0]++);
                ro.add(compiler, res, oldBinding);
            } else {
                idToNewSet.put(spvId, 1);
                idToNewBinding.put(spvId, split[1]++);
                rw.add(compiler, res, oldBinding);
            }
        });
        return split;
    }

    private static int collectResourceIds(long resources, int resourceType, Int2IntOpenHashMap idToNewSet,
                                          Int2IntOpenHashMap idToNewBinding, int targetSet, int nextBinding, MemoryStack stack) {
        final int[] next = { nextBinding };
        SpirvReflector.forEachResource(resources, resourceType, stack, (index, resource) -> {
            idToNewSet.put(resource.id(), targetSet);
            idToNewBinding.put(resource.id(), next[0]++);
        });
        return next[0];
    }

    private static ByteBuffer copyBuffer(ByteBuffer src) {
        final ByteBuffer copy = memAlloc(src.remaining());
        copy.put(src.duplicate());
        copy.flip();
        return copy;
    }

    public void deleteShader(int shader) {
        final ShaderObject obj = shaderObjects.get(shader);
        if (obj == null) return;
        if (obj.attachCount > 0) {
            obj.deletePending = true;
            return;
        }
        shaderObjects.remove(shader);
        discardSpirvFuture(obj);
        if (obj.spirv != null) memFree(obj.spirv);
    }

    public static final class ShaderObject {
        private String originalSource = "";
        private String compiledOriginalSource = "";
        public final int type;
        public String source = "";
        public ByteBuffer spirv;
        public boolean compiled;
        public String infoLog = "";
        public boolean deletePending;
        public int attachCount;
        public CompletableFuture<AsyncCompile> spirvFuture;
        QueuedCompile queuedCompile;
        public StageReflection reflection = StageReflection.EMPTY;
        public GraphicsBindingMap graphicsBindingMap = GraphicsBindingMap.EMPTY;
        public Set<String> boolUniforms = Set.of();
        private Map<String, int[]> uniformDefaults = Map.of();
        // glShaderSource can replace the source while links still use the last successful compilation.
        private Transformed pending = new Transformed("", Set.of(), Map.of(), Set.of());

        public ShaderObject(int type) {
            this.type = type;
        }

        public boolean isVertex() {
            return type == GL20.GL_VERTEX_SHADER;
        }

        public boolean isFragment() {
            return type == GL20.GL_FRAGMENT_SHADER;
        }

        public boolean isGeometry() {
            return type == GL32.GL_GEOMETRY_SHADER;
        }

        public boolean isCompute() {
            return type == GL43.GL_COMPUTE_SHADER;
        }
    }

    public record ComputeBindingMap(
        int[] samplerGlSlots,
        int[] roStorageTextureGlSlots,
        int[] rwStorageTextureGlSlots,
        int[] roSsboGlSlots,
        int[] rwSsboGlSlots,
        int[] uboGlSlots,
        String[] samplerNames,
        String[] roStorageTextureNames,
        String[] rwStorageTextureNames,
        boolean[] uboIsDefaultBlock,
        int[] uboSizes,
        int[] roStorageTextureFormats,
        int[] rwStorageTextureFormats,
        int[] roStorageTextureTargets,
        int[] rwStorageTextureTargets
    ) {
        public static final ComputeBindingMap EMPTY = new ComputeBindingMap(
            new int[0], new int[0], new int[0], new int[0], new int[0], new int[0],
            new String[0], new String[0], new String[0],
            new boolean[0], new int[0],
            new int[0], new int[0], new int[0], new int[0]);
    }

    public record GraphicsBindingMap(int[] roStorageTextureGlSlots, int[] rwStorageTextureGlSlots, int[] roSsboGlSlots) {
        public static final GraphicsBindingMap EMPTY = new GraphicsBindingMap(new int[0], new int[0], new int[0]);
    }

    public static StageReflection reflectStage(ByteBuffer spirv, boolean isVertex) {
        return SpirvReflector.reflect(spirv, isVertex, DEFAULT_UBO_BINDING);
    }

    private static StageReflection reflectStage(ByteBuffer spirv, boolean isVertex, Set<String> explicitInputs) {
        return SpirvReflector.reflect(spirv, isVertex, DEFAULT_UBO_BINDING, explicitInputs);
    }

    public synchronized void linkProgram(int program) {
        final ProgramObject prog = programObjects.get(program);
        if (prog == null) return;
        if (prog.executableBindings == 0 || (prog.geometry == null && prog.geometryShader == 0)) {
            linkProgram(program, prog);
            return;
        }

        // Link separately so failures after any of the three internal links preserve the installed uniforms and handles.
        ProgramObject candidate = new ProgramObject();
        candidate.vertexShader = prog.vertexShader;
        candidate.geometryShader = prog.geometryShader;
        candidate.fragmentShader = prog.fragmentShader;
        candidate.computeShader = prog.computeShader;
        candidate.attribLocationBindings.putAll(prog.attribLocationBindings);
        boolean published = false;
        try {
            linkProgram(program, candidate);
            if (!candidate.linked) {
                prog.infoLog = candidate.infoLog;
                prog.linked = false;
                return;
            }
            candidate.deletePending = prog.deletePending;
            candidate.nameBindings = prog.nameBindings;
            candidate.vertexWriteReplay = prog.vertexWriteReplay;
            programObjects.put(program, candidate);
            published = true;
        } finally {
            if (!published) releaseProgramGpuResources(candidate);
        }
    }

    private void linkProgram(int program, ProgramObject prog) {
        if (prog.computeShader != 0 && prog.geometryShader != 0) {
            releaseProgramGpuResources(prog);
            prog.linked = false;
            prog.infoLog = "Compute and geometry shaders cannot be linked in the same program";
            return;
        }
        if (prog.computeShader != 0 && prog.vertexShader == 0 && prog.fragmentShader == 0) {
            linkComputeProgram(program, prog);
            return;
        }

        final ShaderObject vs = shaderObjects.get(prog.vertexShader);
        final ShaderObject fs = shaderObjects.get(prog.fragmentShader);
        final ShaderObject gs = prog.geometryShader != 0 ? shaderObjects.get(prog.geometryShader) : null;

        final boolean vertexBad = vs == null || !vs.compiled;
        final boolean fragmentBad = fs == null || !fs.compiled;
        if (vertexBad || fragmentBad) {
            if (gs != null || prog.geometry != null) releaseProgramGpuResources(prog);
            prog.linked = false;
            prog.infoLog = !fragmentBad ? stageLinkError("Vertex", vs) : !vertexBad ? stageLinkError("Fragment", fs) : stageLinkError("Vertex", vs) + "; " + stageLinkError("Fragment", fs);
            return;
        }

        if (gs != null && !gs.compiled) {
            releaseProgramGpuResources(prog);
            prog.linked = false;
            prog.infoLog = "Geometry shader not compiled: " + gs.infoLog;
            return;
        }

        final Map<String, int[]> defaults = new LinkedHashMap<>();
        for (ShaderObject stage : new ShaderObject[]{vs, gs, fs}) {
            if (stage == null) continue;
            final String conflict = UniformDefaults.mergeOrConflict(defaults, stage.uniformDefaults);
            if (conflict != null) {
                prog.linked = false;
                prog.infoLog = conflict;
                LOG.error("Program {}: {}. Rejecting link.", program, conflict);
                return;
            }
        }

        releaseProgramGpuResources(prog);
        prog.resetUniformLayout();
        prog.uniformDefaults = defaults;
        if (gs != null) {
            linkGeometryProgram(program, prog, vs, gs, fs);
            return;
        }
        try {
            ProgramLinker.applyUboMembers(prog, vs.reflection, true);
            ProgramLinker.applyUboMembers(prog, fs.reflection, false);
            ProgramLinker.applyBlockMembers(prog, vs.reflection);
            ProgramLinker.applyBlockMembers(prog, fs.reflection);
        } catch (UniformDeclarationConflict conflict) {
            failUniformLink(program, prog, conflict);
            return;
        }

        prog.vertexSpirv = copyBuffer(vs.spirv);
        prog.fragmentSpirv = copyBuffer(fs.spirv);
        prog.vertexSource = vs.source;
        prog.fragmentSource = fs.source;
        prog.vertexReflection = vs.reflection;
        prog.maxFragOutputLocation = fs.reflection.maxOutputLocation();
        dumpLinkedSource(program, vs.source, fs.source);

        SpirvPatcher.applyVaryingMatch(prog.fragmentSpirv, vs.reflection, fs.reflection);
        try {
            ProgramLinker.applyAttribLocationsAndInputMask(prog, vs.reflection);
        } catch (IllegalArgumentException conflict) {
            prog.linked = false;
            prog.infoLog = conflict.getMessage();
            LOG.error("Program {}: {}", program, prog.infoLog);
            return;
        }
        prog.vertexInputSetId = internVertexInputSet(prog.vertexInputMask, prog.vertexInputVecSize, prog.vertexInputBaseType);

        prog.vertexResources = vs.reflection.counts();
        prog.fragmentResources = fs.reflection.counts();
        prog.vertexIntegerSamplers = IntegerSampledImages.bindings(prog.vertexSpirv);
        prog.fragmentIntegerSamplers = IntegerSampledImages.bindings(prog.fragmentSpirv);
        prog.vertexGraphicsBindingMap = vs.graphicsBindingMap;
        prog.fragmentGraphicsBindingMap = fs.graphicsBindingMap;
        prog.vertexSamplerNames = vs.reflection.samplerNames();
        prog.fragmentSamplerNames = fs.reflection.samplerNames();
        prog.samplerUnitsDirty = true;
        prog.allSamplerNames.clear();
        prog.allSamplerNames.addAll(prog.vertexSamplerNames);
        prog.allSamplerNames.addAll(prog.fragmentSamplerNames);
        prog.allImageNames.clear();
        prog.hasReadMovedSamplers = false;
        ProgramLinker.applyStageImages(prog, vs.reflection, true);
        ProgramLinker.applyStageImages(prog, fs.reflection, false);
        prog.imageTextureUnits.clear();
        prog.boolUniforms.clear();
        prog.boolUniforms.addAll(vs.boolUniforms);
        prog.boolUniforms.addAll(fs.boolUniforms);
        LOG.debug("Program {} resources: VS={} FS={} vsSamplers={} fsSamplers={}", program,
            prog.vertexResources, prog.fragmentResources, prog.vertexSamplerNames, prog.fragmentSamplerNames);
        if (prog.vertexGraphicsBindingMap.rwStorageTextureGlSlots().length > 0
            || prog.fragmentGraphicsBindingMap.rwStorageTextureGlSlots().length > 0) {
            LOG.error("Program {} has a graphics-stage RW storage image (SDL_GPU unsupported); ensure RwImageStoreExtractor stripped it. Rejecting link.", program);
            prog.linked = false;
            prog.infoLog = "graphics-stage RW storage image present";
            return;
        }
        applyGraphicsImageUnits(prog, prog.vertexSource, prog.vertexImageNames, prog.vertexGraphicsBindingMap.roStorageTextureGlSlots());
        applyGraphicsImageUnits(prog, prog.fragmentSource, prog.fragmentImageNames, prog.fragmentGraphicsBindingMap.roStorageTextureGlSlots());
        String overBudget = slotBudgetError("vertex", prog.vertexResources, prog.vertexImageIsMovedSampler, prog.vertexIntegerSamplers);
        if (overBudget == null)
            overBudget = slotBudgetError("fragment", prog.fragmentResources, prog.fragmentImageIsMovedSampler, prog.fragmentIntegerSamplers);
        if (overBudget != null) {
            LOG.error("Program {}: {}. Rejecting link.", program, overBudget);
            releaseProgramGpuResources(prog);
            prog.linked = false;
            prog.infoLog = overBudget;
            return;
        }

        ProgramLinker.registerExtraNames(prog, vs.reflection);
        ProgramLinker.registerExtraNames(prog, fs.reflection);

        ProgramLinker.registerSamplerLocations(prog, vs.reflection, fs.reflection);
        for (final String name : prog.allImageNames) ProgramLinker.ensureLocation(prog, name);
        ProgramLinker.registerMovedSamplerLocations(prog, prog.vertexImageNames, prog.vertexMovedSamplerRead);
        ProgramLinker.registerMovedSamplerLocations(prog, prog.fragmentImageNames, prog.fragmentMovedSamplerRead);

        prog.buildUniformSlotArrays();
        prog.advancedD3DTextures = device.supportsDxbc() && (DxbcCrossCompile.requiresAdvancedTextures(prog.vertexSpirv)
            || DxbcCrossCompile.requiresAdvancedTextures(prog.fragmentSpirv));
        prog.linked = true;
        prog.infoLog = "";
    }

    private void linkGeometryProgram(int program, ProgramObject prog, ShaderObject vs, ShaderObject gs, ShaderObject fs) {
        try {
            prog.vertexSpirv = copyBuffer(vs.spirv);
            ProgramLinker.applyAttribLocationsAndInputMask(prog, vs.reflection);
            memFree(prog.vertexSpirv);
            prog.vertexSpirv = null;
            prog.vertexInputSetId = internVertexInputSet(prog.vertexInputMask, prog.vertexInputVecSize, prog.vertexInputBaseType);
            String vertexSource = vs.compiledOriginalSource;
            String geometrySource = gs.compiledOriginalSource;
            String fragmentSource = preprocessed(fs.compiledOriginalSource, fs.type);
            var bindings = geometryBindings(gs, fs);
            int[] vertexSlots = freeStorageBindings(new IntOpenHashSet(vs.graphicsBindingMap.roSsboGlSlots()), 3, "Vertex compute");
            var vertexBindings = new GeometryVertexCompiler.Bindings(0, vertexSlots[0], 0, vertexSlots[1], 0, vertexSlots[2]);
            prog.geometry = new GeometryProgram(this, prog, vertexSource, geometrySource, fragmentSource, bindings, vertexBindings);
            prog.vertexSource = vertexSource;
            prog.vertexReflection = vs.reflection;
            prog.fragmentSource = fragmentSource;
            prog.maxFragOutputLocation = getProgram(prog.geometry.rasterProgram()).maxFragOutputLocation;
            prog.allSamplerNames.clear();
            prog.allImageNames.clear();
            prog.imageTextureUnits.clear();
            prog.boolUniforms.clear();
            prog.boolUniforms.addAll(vs.boolUniforms);
            prog.boolUniforms.addAll(gs.boolUniforms);
            prog.boolUniforms.addAll(fs.boolUniforms);
            mergeGeometryUniforms(prog, getProgram(prog.geometry.vertexComputeProgram()), false);
            mergeGeometryUniforms(prog, getProgram(prog.geometry.computeProgram()), true);
            mergeGeometryUniforms(prog, getProgram(prog.geometry.rasterProgram()), false);
            prog.buildUniformSlotArrays();
            prog.geometry.linkUniforms();
            if (!prog.allImageNames.isEmpty() || !prog.allSamplerNames.isEmpty()) {
                prog.geometry.linkOpaqueUniforms(preprocessed(vertexSource, vs.type),
                    preprocessed(geometrySource, gs.type), fragmentSource);
            }
            prog.linked = true;
            prog.infoLog = "";
        } catch (RuntimeException failure) {
            releaseProgramGpuResources(prog);
            prog.resetUniformLayout();
            prog.linked = false;
            prog.infoLog = "Geometry program link failed: " + failure.getMessage();
            LOG.error("Program {}: {}", program, prog.infoLog, failure);
        }
    }

    private static GeometryShaderCompiler.Bindings geometryBindings(ShaderObject gs, ShaderObject fs) {
        var used = new IntOpenHashSet();
        boolean reflected = SpirvReflector.withSpvc(gs.spirv, false, (compiler, resources, stack) -> {
            SpirvReflector.forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_STORAGE_BUFFER, stack, (i, resource) ->
                used.add(Spvc.spvc_compiler_get_decoration(compiler, resource.id(), Spv.SpvDecorationBinding)));
            return true;
        });
        if (!reflected) throw new IllegalArgumentException("Geometry SSBO reflection failed");
        int[] free = freeStorageBindings(used, 3, "Geometry compute");
        int[] raster = freeStorageBindings(new IntOpenHashSet(fs.graphicsBindingMap.roSsboGlSlots()), 1, "Geometry raster");
        return new GeometryShaderCompiler.Bindings(0, free[0], 0, free[1], 0, free[2], 0, raster[0]);
    }

    private static int[] freeStorageBindings(IntOpenHashSet used, int required, String stage) {
        int[] free = new int[required];
        int count = 0;
        for (int slot = ContextState.MAX_INDEXED_BUFFERS - 1; slot >= 0 && count < free.length; slot--)
            if (!used.contains(slot)) free[count++] = slot;
        if (count != required) throw new IllegalArgumentException(stage + " needs " + required + " free SSBO binding points");
        return free;
    }

    private static void mergeGeometryUniforms(ProgramObject owner, ProgramObject stage, boolean geometryCompute) {
        owner.boolUniforms.addAll(stage.boolUniforms);
        for (var it = FastutilIterators.fastIterator(stage.nameToLocation); it.hasNext();) {
            var entry = it.next();
            String name = entry.getKey();
            if (geometryCompute && owner.geometry.isDispatchUniform(name)) continue;
            int slot = entry.getIntValue();
            boolean sampler = stage.allSamplerNames.contains(name);
            boolean image = stage.allImageNames.contains(name);
            int existing = owner.nameToLocation.getInt(name);
            if (existing >= 0 && (owner.allSamplerNames.contains(name) != sampler || owner.allImageNames.contains(name) != image))
                throw new IllegalArgumentException("Conflicting geometry uniform types for " + name);
            var info = stage.memberInfo(slot);
            if (info == null) {
                if (sampler) owner.allSamplerNames.add(name);
                if (image) owner.allImageNames.add(name);
                ProgramLinker.ensureLocation(owner, name);
                continue;
            }
            // The GL program stores one value per name. Each executable marshals it into its own block.
            var member = new UboMember(name, 0, info.size(), info.arrayStride(), info.vectorSize(),
                info.columns(), info.baseType(), info.arrayLen());
            int location = ProgramLinker.ensureLocation(owner, member);
            if (existing >= 0) continue;
            int offset = owner.fragmentUboSize;
            var aggregate = new UniformMemberInfo(offset, info.size(), info.arrayStride(), false,
                info.vectorSize(), info.columns(), info.baseType(), info.arrayLen());
            owner.fragmentUboSize = Math.addExact(offset, (info.size() + 15) & ~15);
            owner.locationToMemberInfo.put(location, aggregate);
            owner.fragmentMemberInfo.put(location, aggregate);
        }
    }

    public void releaseProgramFinal(int program) {
        final ProgramObject prog = programObjects.remove(program);
        if (prog == null) return;
        releaseProgramGpuResources(prog);
        forEachAttachedShader(prog, this::releaseShaderAttachment);
    }

    public void shutdown() {
        for (int id : programObjects.keySet().toIntArray()) releaseProgramFinal(id);
        for (ShaderObject obj : shaderObjects.values()) {
            discardSpirvFuture(obj);
            if (obj.spirv != null) memFree(obj.spirv);
        }
        shaderObjects.clear();
    }

    public static UniformMemberInfo getMemberInfo(ProgramObject prog, int location, boolean vertex) {
        if (vertex) {
            final UniformMemberInfo vi = prog.vertexMemberInfo.get(location);
            if (vi != null) return vi;
        } else {
            final UniformMemberInfo fi = prog.fragmentMemberInfo.get(location);
            if (fi != null) return fi;
        }
        final UniformMemberInfo info = prog.locationToMemberInfo.get(location);
        return (info != null && info.isVertex() == vertex) ? info : null;
    }

    public static final class VertexVariant {
        public ByteBuffer spirv;
        public long sdlShader;
        public int inputMask;
        public final int[] inputVecSize = new int[ContextState.MAX_VERTEX_ATTRIBS];
        public final int[] inputBaseType = new int[ContextState.MAX_VERTEX_ATTRIBS];
    }

    public static final class ProgramObject extends LinkedProgram {
        /** Total context bindings for this GL name, including contexts still using a previous executable. */
        private int nameBindings;
        private int executableBindings;
        public GeometryProgram geometry;
        public ComputeBindingMap computeBindingMap = ComputeBindingMap.EMPTY;
        public ComputeImageAccess computeImageAccess;
        private Object2LongOpenHashMap<List<ComputeImageAccess.Alias>> computeAliasPipelines;
        private LinkedHashMap<StoragePipelineKey, Long> storageAliasPipelines;
        public GraphicsBindingMap vertexGraphicsBindingMap = GraphicsBindingMap.EMPTY;
        public GraphicsBindingMap fragmentGraphicsBindingMap = GraphicsBindingMap.EMPTY;
        public ResourceCounts computeResources = ResourceCounts.EMPTY;
        public ResourceCounts fragmentResources = ResourceCounts.EMPTY;
        public ResourceCounts vertexResources = ResourceCounts.EMPTY;
        public int externalUboBinding = -1;
        public boolean deletePending;
        public String vertexSource = "";
        public int maxFragOutputLocation = -1;
        public StageReflection vertexReflection = StageReflection.EMPTY;
        public final Long2ObjectOpenHashMap<VertexVariant> vertexVariants = new Long2ObjectOpenHashMap<>();
        public final LongOpenHashSet vertexVariantFailed = new LongOpenHashSet();
        public String fragmentSource = "";
        public final Long2ObjectOpenHashMap<LogicOpVariant> logicOpVariants = new Long2ObjectOpenHashMap<>();

        public int[] vertexSamplerUnits = EMPTY_UNITS;
        public int[] fragmentSamplerUnits = EMPTY_UNITS;
        public int[] vertexMovedSamplerUnits = EMPTY_UNITS;
        public int[] fragmentMovedSamplerUnits = EMPTY_UNITS;
        public boolean samplerUnitsDirty = true;
        public int samplerUnitsGeneration;

        Map<String, int[]> uniformDefaults = Map.of();

        public int computeShader;
        public int fragmentShader;
        public int geometryShader;
        public int vertexInputSetId;
        public int vertexShader;
        public long sdlComputePipeline;
        public VertexWriteReplayer.Replay vertexWriteReplay;
        public boolean advancedD3DTextures;
        public int vertexIntegerSamplers, fragmentIntegerSamplers, computeIntegerSamplers;
        /** Signed sampler slots belong to the linked module and are reused by every compute dispatch. */
        public int computeSignedIntegerSamplers;
        public long sdlFragmentShader;
        public long sdlVertexShader;
        public long lastComputeCb;
        public long lastComputeFrame;
        public long[] lastComputeUboHash;

        public ProgramObject() {
            super(ContextState.MAX_VERTEX_ATTRIBS);
        }

        @Override
        public void resetUniformLayout() {
            super.resetUniformLayout();
            uniformDefaults = Map.of();
            externalUboBinding = -1;
            lastComputeCb = 0;
        }
    }
}

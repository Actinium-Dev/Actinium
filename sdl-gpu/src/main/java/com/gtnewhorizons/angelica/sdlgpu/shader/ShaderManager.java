package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizon.gtnhlib.util.FastutilIterators;
import com.gtnewhorizons.angelica.config.SystemProperties;
import com.gtnewhorizons.angelica.glsm.debug.capture.ShaderCapture;
import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.backend.BackendOptions;
import com.gtnewhorizons.angelica.glsm.debug.GLSMDebug;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMConfig;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.hooks.PerFrameUniformBlock;
import com.gtnewhorizons.angelica.glsm.hooks.PerFrameUniformBlock.Member;
import com.gtnewhorizons.angelica.glsm.shader.FragmentDepthMinimum;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess;
import com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO;
import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.glsm.shader.UniformDefaults;
import com.gtnewhorizons.angelica.glsm.texture.StorageImageReads;
import com.gtnewhorizons.angelica.glsm.threading.AngelicaWorkers;
import com.gtnewhorizons.angelica.sdlgpu.SDLGPUGate;
import com.gtnewhorizons.angelica.sdlgpu.compute.VertexWriteReplayer;
import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.sampler.SamplerLookup;
import com.gtnewhorizons.angelica.sdlgpu.shader.UniformBlockBindings.Block;
import com.gtnewhorizons.angelica.sdlgpu.shader.UniformBlockBindings.Fields;
import com.gtnewhorizons.angelica.sdlgpu.shader.UniformBlockBindings.Stage;
import com.gtnewhorizons.angelica.sdlgpu.shader.cross.CrossCompileCache;
import com.gtnewhorizons.angelica.sdlgpu.shader.cross.CrossCompileUtil;
import com.gtnewhorizons.angelica.sdlgpu.shader.dxbc.DxbcCrossCompile;
import com.gtnewhorizons.angelica.sdlgpu.shader.geometry.GeometryProgram;
import com.gtnewhorizons.angelica.sdlgpu.shader.geometry.GeometryShaderCompiler;
import com.gtnewhorizons.angelica.sdlgpu.shader.geometry.GeometryVertexCompiler;
import com.gtnewhorizons.angelica.sdlgpu.shader.geometry.TessellationShaderCompiler;
import com.gtnewhorizons.angelica.sdlgpu.shader.msl.MslCrossCompile;
import com.gtnewhorizons.angelica.spirv.link.BindingAssignment;
import com.gtnewhorizons.angelica.spirv.link.BindingPolicy;
import com.gtnewhorizons.angelica.spirv.link.LinkedProgram;
import com.gtnewhorizons.angelica.spirv.link.ProgramLinker;
import com.gtnewhorizons.angelica.spirv.link.ProgramLinker.UniformDeclarationConflict;
import com.gtnewhorizons.angelica.spirv.link.StageProgram;
import com.gtnewhorizons.angelica.spirv.link.UniformMemberInfo;
import com.gtnewhorizons.angelica.spirv.link.UniformNames;
import com.gtnewhorizons.angelica.spirv.patch.SpirvPatcher;
import com.gtnewhorizons.angelica.spirv.prewarm.PrewarmCache;
import com.gtnewhorizons.angelica.spirv.prewarm.PrewarmCache.SourceKey;
import com.gtnewhorizons.angelica.spirv.reflect.ResourceCounts;
import com.gtnewhorizons.angelica.spirv.reflect.SpirvReflector;
import com.gtnewhorizons.angelica.spirv.reflect.SpvImageFormatMap;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflection;
import com.gtnewhorizons.angelica.spirv.reflect.StageVariable;
import com.gtnewhorizons.angelica.spirv.reflect.UboMember;
import com.gtnewhorizons.angelica.spirv.transform.OpaqueArrays;
import com.gtnewhorizons.angelica.spirv.transform.PrecisePositionChain;
import com.gtnewhorizons.angelica.spirv.transform.SamplerOverflow;
import com.gtnewhorizons.angelica.spirv.transform.ShaderTransform;
import com.gtnewhorizons.angelica.spirv.transform.BufferSamplers;
import com.gtnewhorizons.angelica.spirv.transform.ShaderTransform.Transformed;
import com.gtnewhorizons.angelica.spirv.transform.TransformOptions;
import com.gtnewhorizons.angelica.spirv.transform.UscaledRetype;
import com.gtnewhorizons.angelica.spirv.transform.VertexDrawParameters;
import com.gtnewhorizons.angelica.spirv.util.SpirvWords;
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
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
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

/** Compiles GLSL for SDL backends and tracks GL shader and program names. */
public final class ShaderManager {

    private static final Logger LOG = LogManager.getLogger("Actinium-SDLGPU");
    private static final int DEFAULT_UBO_BINDING = SpirvReflector.GLSL_DEFAULT_UNIFORM_BLOCK;
    private static final BindingPolicy<GraphicsBindingMap> GRAPHICS_POLICY = new GraphicsBindingPolicy();
    private static final BindingPolicy<ComputeBindingMap> COMPUTE_POLICY = new ComputeBindingPolicy();

    private final Device device;
    private Consumer<ProgramObject> uniformReleaseListener;

    public void setUniformReleaseListener(Consumer<ProgramObject> listener) { this.uniformReleaseListener = listener; }

    // ARB_shader_objects queries and deletes both object types by name alone.
    private int nextShaderOrProgramId = 1;
    private final Int2ObjectOpenHashMap<ShaderObject> shaderObjects = new Int2ObjectOpenHashMap<>();
    // Publish every table update through the volatile reference for lock-free draw lookups.
    private volatile ProgramObject[] programObjects = new ProgramObject[256];
    private final Set<ProgramObject> retiredExecutables = new HashSet<>();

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
        GRAPHICS_POLICY, TRANSFORM_OPTIONS, DEFAULT_UBO_BINDING, ShaderManager::compileModule, new PrewarmStore());
    private static final int TRANSFORM_CACHE_MAX = 256;
    private static final Object2ObjectLinkedOpenHashMap<SourceKey, Transformed> TRANSFORM_CACHE = new Object2ObjectLinkedOpenHashMap<>();

    public static void clearPrewarmCache() {
        PREWARM_CACHE.clear();
        synchronized (TRANSFORM_CACHE) { TRANSFORM_CACHE.clear(); }
    }

    static ShaderDiskCache.Key stageKey(Transformed source, int glShaderType, boolean positionChain) {
        return stageKey(source.source(), glShaderType, positionChain, source.explicitVsInputs());
    }

    static ShaderDiskCache.Key stageKey(String source, int glShaderType, boolean positionChain, Set<String> explicitInputs) {
        final String namespace = glShaderType == GL20.GL_FRAGMENT_SHADER ? "sdl-stage-v5" : "sdl-stage-v4";
        final ShaderDiskCache.Key key = ShaderDiskCache.key(namespace).str(SpirvCompiler.toolchainId()).str(CrossCompileUtil.spvcId())
            .str(source).i(glShaderType);
        if (glShaderType == GL20.GL_VERTEX_SHADER) {
            key.b(positionChain).i(explicitInputs.size());
            explicitInputs.stream().sorted().forEach(key::str);
        }
        return key;
    }

    static ShaderDiskCache.Key prewarmKey(String source, int glShaderType, PerFrameUniformBlock perFrame,
                                          PerFrameUniformBlock perPass, boolean positionChain) {
        return prewarmKey(new SourceKey(source, glShaderType, perFrame, perPass, positionChain,
            relativeInstanceId(SDLGPUGate.device(), glShaderType)));
    }

    static ShaderDiskCache.Key prewarmKey(SourceKey inputs) {
        final String namespace = switch (inputs.glShaderType()) {
            case GL20.GL_VERTEX_SHADER -> "sdl-prewarm-v3";
            case GL20.GL_FRAGMENT_SHADER -> "sdl-prewarm-v4";
            default -> "sdl-prewarm-v2";
        };
        final ShaderDiskCache.Key key = ShaderDiskCache.key(namespace).str(SpirvCompiler.toolchainId()).str(CrossCompileUtil.spvcId());
        appendTransformInputs(key, inputs);
        return inputs.glShaderType() == GL20.GL_VERTEX_SHADER ? key.b(inputs.positionChain()) : key;
    }

    static ShaderDiskCache.Key transformDiskKey(String source, int glShaderType, PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass) {
        return transformDiskKey(new SourceKey(source, glShaderType, perFrame, perPass, false,
            relativeInstanceId(SDLGPUGate.device(), glShaderType)));
    }

    static ShaderDiskCache.Key transformDiskKey(SourceKey inputs) {
        final String namespace = switch (inputs.glShaderType()) {
            case GL20.GL_VERTEX_SHADER -> "sdl-vertex-transform-v4";
            case GL43.GL_COMPUTE_SHADER -> "sdl-compute-transform-v3";
            default -> "sdl-transform-v2";
        };
        return appendTransformInputs(ShaderDiskCache.key(namespace), inputs);
    }

    private static ShaderDiskCache.Key appendTransformInputs(ShaderDiskCache.Key key, SourceKey inputs) {
        key.str(inputs.source()).i(inputs.glShaderType());
        if (inputs.source().contains("samplerBuffer")) key.str("buffer-samplers-v2");
        if (inputs.glShaderType() == GL20.GL_VERTEX_SHADER) {
            key.b(inputs.precisePosition());
            if (inputs.relativeInstanceId()) key.str("draw-parameters-v2");
        }
        appendBlock(key, inputs.perFrame());
        appendBlock(key, inputs.perPass());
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

    private static boolean positionChain(Device device, int glShaderType) {
        return glShaderType == GL20.GL_VERTEX_SHADER && BackendOptions.precisePosition() && device.isVulkan();
    }

    private static boolean relativeInstanceId(Device device, int glShaderType) {
        return glShaderType == GL20.GL_VERTEX_SHADER && device.hasShaderDrawParameters();
    }

    private static SourceKey sourceKey(Device device, String source, int glShaderType) {
        return new SourceKey(source, glShaderType, GLSMHooks.perFrameUniformBlock, GLSMHooks.perPassUniformBlock,
            positionChain(device, glShaderType), relativeInstanceId(device, glShaderType));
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
        public ShaderDiskCache.Key prewarmKey(SourceKey key) {
            return ShaderManager.prewarmKey(key);
        }

        @Override
        public PrewarmCache.Stage<GraphicsBindingMap> load(ShaderDiskCache.Key key, int glShaderType) {
            final ShaderStageSerializer.Stage stage = loadStage(key);
            if (stage == null) return null;
            if (reflected(glShaderType)) warnSeparateSamplerOnHit(stage.reflection(), glShaderType);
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

    public synchronized int createShader(int type) {
        final ShaderType stage = ShaderTransform.shaderTypeFor(type);
        final int id = nextShaderOrProgramId++;
        shaderObjects.put(id, new ShaderObject(stage));
        return id;
    }

    public void shaderSource(int shader, CharSequence source) {
        final int type = getShaderType(shader);
        if (type == 0) return;
        final Runnable barrier = GLSMHooks.uniformBlockBarrier;
        if (barrier != null && !AngelicaWorkers.isWorkerThread()) barrier.run();

        String raw = source.toString();
        if (raw.endsWith("\0")) raw = raw.substring(0, raw.length() - 1);
        final SourceKey key = sourceKey(device, raw, type);
        final PrewarmCache.Stage<GraphicsBindingMap> hit = PREWARM_CACHE.lookup(key);
        final Transformed transformed;
        if (hit != null) {
            final Set<String> explicit = new ObjectOpenHashSet<>();
            for (StageVariable input : hit.reflection().inputs()) if (input.explicit()) explicit.add(input.name());
            transformed = new Transformed(hit.source(), hit.boolUniforms(), hit.uniformDefaults(), explicit);
        } else {
            transformed = transformSource(key, shader);
        }
        UniformDefaults.warnNotEvaluated(LOG, shader, transformed.uniformDefaults());

        synchronized (this) {
            final ShaderObject obj = shaderObjects.get(shader);
            if (obj == null) return;
            discardPending(obj);
            obj.originalSource = raw;
            obj.source = transformed;
            if (hit != null) {
                obj.pending = new QueuedCompile(() -> fromCache(hit.spirv(), hit.bindingMap(), hit.reflection()));
            } else {
                obj.pending = new QueuedCompile(() -> compileStage(transformed, type, shader, key.positionChain()));
                AngelicaWorkers.run(obj.pending);
            }
        }
    }

    private static Transformed transformSource(SourceKey key, int shader) {
        Transformed transformed;
        synchronized (TRANSFORM_CACHE) {
            transformed = TRANSFORM_CACHE.getAndMoveToFirst(key);
        }
        if (transformed != null) return transformed;

        final ShaderDiskCache.Key diskKey = ShaderDiskCache.isEnabled() ? transformDiskKey(key) : null;
        if (diskKey != null) transformed = loadTransform(diskKey);
        if (transformed == null) {
            transformed = ShaderTransform.transformOrNull(TRANSFORM_OPTIONS, key.source(), key.glShaderType(), "shader" + shader,
                key.perFrame(), key.perPass(), key.relativeInstanceId());
            if (transformed == null) transformed = new Transformed(key.source(), Set.of(), Map.of(), Set.of());
            else if (diskKey != null) ShaderDiskCache.put(diskKey, ShaderStageSerializer.encodeTransform(transformed));
        }
        ShaderCacheIO.lruPut(TRANSFORM_CACHE, key, transformed, TRANSFORM_CACHE_MAX);
        return transformed;
    }

    private static final class QueuedCompile implements Runnable {
        private final AtomicBoolean claimed = new AtomicBoolean();
        private final Supplier<CompiledStage> work;
        final CompletableFuture<CompiledStage> result = new CompletableFuture<>();

        QueuedCompile(Supplier<CompiledStage> work) {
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

    private static CompiledStage fromCache(byte[] spirv, GraphicsBindingMap bindingMap, StageReflection reflection) {
        final var result = new SpirvCompiler.Result(ShaderCacheIO.toNative(spirv), null, null);
        return new CompiledStage(result, bindingMap, reflection);
    }

    private static CompiledStage compileStage(Transformed source, int type, int shader, boolean positionChain) {
        final ShaderDiskCache.Key diskKey = reflected(type) && ShaderDiskCache.isEnabled() ? stageKey(source, type, positionChain) : null;
        if (diskKey != null) {
            final ShaderStageSerializer.Stage stored = loadStage(diskKey);
            if (stored != null) {
                warnSeparateSamplerOnHit(stored.reflection(), type);
                return fromCache(stored.spirv(), stored.bindingMap(), stored.reflection());
            }
        }
        final CompiledStage stage = compileAndReflect(source, type, "shader" + shader, diskKey == null, positionChain);
        if (diskKey != null && stage.reflection() != StageReflection.EMPTY) {
            final ByteBuffer spirv = stage.result().spirv();
            try {
                // Different initializers can produce identical transformed GLSL and share this binary.
                final var binary = new ShaderStageSerializer.Stage(ShaderCacheIO.toHeap(spirv), stage.reflection(),
                    stage.graphicsBindingMap(), Set.of(), Map.of(), null);
                ShaderDiskCache.put(diskKey, ShaderStageSerializer.encode(binary));
            } catch (RuntimeException | Error failure) {
                memFree(spirv);
                throw failure;
            }
        }
        return stage;
    }

    static SpirvCompiler.Result compileModule(String source, int type, String label, boolean spirvDiskCache, boolean positionChain) {
        var result = OpaqueArrays.compile(source, ShaderTransform.shaderKindFor(type), label, TRANSFORM_OPTIONS, spirvDiskCache);
        return StorageBufferArrays.lower(PrecisePositionChain.apply(result, positionChain));
    }

    private static CompiledStage compileAndReflect(Transformed source, int type, String label,
                                                   boolean spirvDiskCache, boolean positionChain) {
        final var result = compileModule(source.source(), type, label, spirvDiskCache, positionChain);
        final ByteBuffer spirv = result.spirv();
        if (spirv == null || !reflected(type)) return new CompiledStage(result, GraphicsBindingMap.EMPTY, StageReflection.EMPTY);
        try {
            final GraphicsBindingMap bindings = remapSpirvForSDLGPU(spirv, type);
            final StageReflection reflection = SpirvReflector.reflectStage(spirv, ShaderTransform.shaderTypeFor(type), DEFAULT_UBO_BINDING, source.explicitVsInputs());
            return new CompiledStage(result, bindings, reflection);
        } catch (RuntimeException | Error failure) {
            memFree(spirv);
            throw failure;
        }
    }

    private static boolean reflected(int type) {
        return TRANSFORM_OPTIONS.reflectedStages().contains(ShaderTransform.shaderTypeFor(type));
    }

    public static Transformed applyPrewarmTransformsFull(String source, int glShaderType,
                                                         PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass) {
        return applyPrewarmTransformsFull(source, null, 0, glShaderType, perFrame, perPass);
    }

    public static Transformed applyPrewarmTransformsFull(String source, GLSLParser.Translation_unitContext bodyTree, int headerLen,
                                                         int glShaderType, PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass) {
        return ShaderTransform.applyPrewarmTransformsFull(TRANSFORM_OPTIONS, source, bodyTree, headerLen, glShaderType, perFrame,
            perPass, relativeInstanceId(SDLGPUGate.device(), glShaderType));
    }

    private static String preprocessed(String source, int glShaderType) {
        return ShaderTransform.preprocessed(TRANSFORM_OPTIONS, source, glShaderType);
    }

    public static void prewarmSpirv(String source, int glShaderType) {
        prewarmSpirv(source, null, 0, glShaderType);
    }

    public static void prewarmSpirv(String source, GLSLParser.Translation_unitContext bodyTree, int headerLen, int glShaderType) {
        PREWARM_CACHE.prewarm(sourceKey(SDLGPUGate.device(), source, glShaderType), bodyTree, headerLen);
    }

    public static ComputeBindingMap remapSpirvForComputeSDLGPU(ByteBuffer spirv) {
        return SpirvPatcher.remap(spirv, COMPUTE_POLICY, GL43.GL_COMPUTE_SHADER);
    }

    private record ComputeModule(ByteBuffer spirv, ComputeBindingMap bindings) {}

    /** Consumes a private module. Aliases of one GL slot share a writable descriptor for every dispatch. */
    private static ComputeModule linkComputeModule(int program, ByteBuffer module) {
        try {
            var map = remapSpirvForComputeSDLGPU(module);
            var shared = ComputeStorageAliases.sharedSlots(map);
            if (shared != null) {
                if (GLSMDebug.isEnabled()) {
                    LOG.info("[IrisStorage] program={} sharedSlots={} blocks={} descriptors={}", program,
                        shared.ranges.stream().map(ComputeStorageAliases.Range::slot).toList(),
                        map.roSsboGlSlots().length + map.rwSsboGlSlots().length, shared.readers.length + shared.writers.length);
                }
                map = new ComputeBindingMap(map.samplerGlSlots(), map.roStorageTextureGlSlots(), map.rwStorageTextureGlSlots(),
                    shared.readers, shared.writers, map.ubos(), map.samplerNames(), map.roStorageTextureNames(),
                    map.rwStorageTextureNames(), map.roStorageTextureFormats(), map.rwStorageTextureFormats(),
                    map.roStorageTextureTargets(), map.rwStorageTextureTargets());
                ByteBuffer merged = shared.specialize(module);
                memFree(module);
                module = merged;
            }
            return new ComputeModule(module, map);
        } catch (RuntimeException | Error failure) {
            memFree(module);
            throw failure;
        }
    }

    private static final class ComputeBindingPolicy implements BindingPolicy<ComputeBindingMap> {
        @Override
        public void prepareModule(ByteBuffer spirv) {
            CrossCompileUtil.keepFunctionSignatures(spirv);
        }

        @Override
        public BindingAssignment<ComputeBindingMap> assign(long compiler, long resources, MemoryStack stack, int glShaderType) {
            final Int2IntOpenHashMap idToNewSet = new Int2IntOpenHashMap();
            final Int2IntOpenHashMap idToNewBinding = new Int2IntOpenHashMap();
            final IntArrayList samplerSlots = new IntArrayList();
            final IntArrayList roTexSlots = new IntArrayList();
            final IntArrayList rwTexSlots = new IntArrayList();
            final IntArrayList roBufSlots = new IntArrayList();
            final IntArrayList rwBufSlots = new IntArrayList();

            final List<String> samplerNames = new ObjectArrayList<>();
            final List<String> roTexNames = new ObjectArrayList<>();
            final List<String> rwTexNames = new ObjectArrayList<>();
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
            final Block[] blocks = collectUbos(resources, compiler, idToNewSet, idToNewBinding, 2, stack);
            warnOnSeparateSamplers(resources, stack, "compute");

            return new BindingAssignment<>(idToNewSet, idToNewBinding, new ComputeBindingMap(
                samplerSlots.toIntArray(),
                roTexSlots.toIntArray(),
                rwTexSlots.toIntArray(),
                roBufSlots.toIntArray(),
                rwBufSlots.toIntArray(),
                Stage.link(blocks),
                samplerNames.toArray(new String[0]),
                roTexNames.toArray(new String[0]),
                rwTexNames.toArray(new String[0]),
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
        final ShaderObject obj = shaderObjects.get(shader);
        if (--obj.attachCount == 0 && obj.deletePending) freeShader(shader, obj);
    }

    private void freeShader(int shader, ShaderObject obj) {
        shaderObjects.remove(shader);
        discardPending(obj);
        memFree(obj.spirv);
        obj.spirv = null;
    }

    private static void discardPending(ShaderObject obj) {
        final QueuedCompile pending = obj.pending;
        obj.pending = null;
        if (pending != null && !pending.cancel()) {
            pending.result.whenComplete((stage, failure) -> {
                if (failure != null) LOG.error("Discarded shader compilation failed", failure);
                else memFree(stage.result().spirv());
            });
        }
    }

    private record CompiledStage(SpirvCompiler.Result result, GraphicsBindingMap graphicsBindingMap, StageReflection reflection) {}

    public synchronized boolean isCompiled(int shader) {
        final ShaderObject obj = shaderObjects.get(shader);
        return obj != null && obj.compiledSource != null;
    }

    public synchronized boolean isShaderDeletePending(int shader) {
        final ShaderObject obj = shaderObjects.get(shader);
        return obj != null && obj.deletePending;
    }

    public synchronized String getShaderInfoLog(int shader) {
        final ShaderObject obj = shaderObjects.get(shader);
        return obj != null ? obj.infoLog : "";
    }

    public synchronized int getShaderType(int shader) {
        final ShaderObject obj = shaderObjects.get(shader);
        return obj != null ? obj.stage.id : 0;
    }

    public synchronized String getShaderSource(int shader) {
        final ShaderObject obj = shaderObjects.get(shader);
        return obj != null ? obj.originalSource : "";
    }

    public synchronized int createProgram() {
        final int id = nextShaderOrProgramId++;
        setProgram(id, new ProgramObject());
        return id;
    }

    private void setProgram(int id, ProgramObject program) {
        ProgramObject[] table = programObjects;
        if (id >= table.length) table = Arrays.copyOf(table, Math.max(id + 1, table.length * 2));
        table[id] = program;
        programObjects = table;
    }

    public synchronized void attachShader(int program, int shader) {
        final ProgramObject prog = getProgram(program);
        final ShaderObject obj = shaderObjects.get(shader);
        if (prog == null || obj == null || prog.attachedShaders.contains(shader)) return;
        prog.attachedShaders.add(shader);
        obj.attachCount++;
    }

    public synchronized void detachShader(int program, int shader) {
        final ProgramObject prog = getProgram(program);
        if (prog != null && prog.attachedShaders.rem(shader)) releaseShaderAttachment(shader);
    }

    private static String stageLinkError(String stage, ShaderObject obj) {
        return stage + (obj == null ? " shader missing" : " shader not compiled");
    }

    private static @Nullable String slotBudgetError(String stage, ResourceCounts counts, boolean[] movedSamplers, int integerSamplers) {
        if (counts.numUBOs() > UniformBlockBindings.MAX_PER_STAGE) {
            return stage + " shader needs " + counts.numUBOs() + " uniform buffers but SDL_GPU binds at most "
                + UniformBlockBindings.MAX_PER_STAGE + " per stage";
        }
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

    // Workgroup OpVariable initializers require shaderZeroInitializeWorkgroupMemory even when shaderc accepts the syntax.
    static boolean requiresWorkgroupInitialization(ByteBuffer module) {
        IntBuffer words = module.asIntBuffer();
        for (int i = SpirvWords.HEADER_WORDS; i < words.limit(); i = SpirvWords.next(words, i)) {
            int opcode = SpirvWords.opcode(words, i);
            if (opcode == Spv.SpvOpFunction) break;
            if (opcode == Spv.SpvOpVariable && SpirvWords.length(words.get(i)) > 4
                && words.get(i + 3) == Spv.SpvStorageClassWorkgroup) return true;
        }
        return false;
    }

    private void linkComputeProgram(int program, ProgramObject prog, ShaderObject cs) {
        if (cs.compiledSource == null) {
            prog.infoLog = "Compute shader not compiled";
            return;
        }

        if (device.isVulkan() && !device.hasZeroInitializeWorkgroupMemory() && requiresWorkgroupInitialization(cs.spirv)) {
            prog.infoLog = "Shared initializers require Vulkan shaderZeroInitializeWorkgroupMemory";
            LOG.error("Compute program {}: {}", program, prog.infoLog);
            return;
        }

        var linked = linkComputeModule(program, copyBuffer(cs.spirv));
        prog.computeSpirv = prog.compute.spirv = linked.spirv();
        prog.computeBindingMap = linked.bindings();
        prog.computeSamplerTargets = SamplerLookup.samplerTargets(prog.computeSpirv);
        final ComputeBindingMap bindings = prog.computeBindingMap;
        prog.emulateWorkgroupCount = "direct3d12".equals(device.getDriverName()) && DxbcCrossCompile.usesWorkgroupCount(prog.computeSpirv);
        prog.computeIntegerSamplers = IntegerSampledImages.bindings(prog.computeSpirv);
        prog.computeSignedIntegerSamplers = prog.computeIntegerSamplers == 0
            ? 0 : IntegerSampledImages.signedBindings(prog.computeSpirv);
        final Set<String> explicit = applyComputeBindings(prog, cs.compiledSource.source(), bindings);
        String bindingError = bindings.roStorageTextureNames().length + Integer.bitCount(prog.computeIntegerSamplers) > ContextState.MAX_IMAGE_UNITS
            ? "Compute integer samplers and readonly images exceed SDL texture slots " + ContextState.MAX_IMAGE_UNITS
            : computeBindingError(bindings, prog.emulateWorkgroupCount);
        if (bindingError == null) bindingError = prog.uniformBlocks.resolve(prog);
        if (bindingError != null) {
            prog.infoLog = bindingError;
            LOG.error("Compute program {}: {}", program, bindingError);
            return;
        }

        final StageReflection refl = SpirvReflector.reflectStage(prog.compute.spirv, ShaderType.COMPUTE, bindings.ubos().defaultSlot());
        prog.computeResources = refl.counts();

        prog.samplerUnitsDirty = true;
        prog.uniformDefaults = cs.compiledSource.uniformDefaults();
        try {
            ProgramLinker.linkCompute(prog, refl, cs.compiledSource.boolUniforms());
            BufferSampler.link(prog);
            if (prog.bufferSamplers != null) prog.buildUniformSlotArrays();
        } catch (UniformDeclarationConflict conflict) {
            failUniformLink(program, prog, conflict);
            return;
        }

        bindingError = initialUnits(prog, refl, explicit, refl.samplerNames(), bindings.samplerGlSlots(), true);
        if (bindingError == null)
            bindingError = initialUnits(prog, refl, explicit, Arrays.asList(bindings.roStorageTextureNames()),
                bindings.roStorageTextureGlSlots(), false);
        if (bindingError == null)
            bindingError = initialUnits(prog, refl, explicit, Arrays.asList(bindings.rwStorageTextureNames()),
                bindings.rwStorageTextureGlSlots(), false);
        if (bindingError != null) {
            prog.infoLog = bindingError;
            LOG.error("Compute program {}: {}", program, bindingError);
            return;
        }

        prog.computeImageAccess = new ComputeImageAccess(prog.computeSpirv,
            bindings.samplerNames().length + bindings.roStorageTextureNames().length, bindings.rwStorageTextureNames().length);
        if (device.supportsDxbc()) prog.computeLengths = StorageArrayLengths.compute(prog.computeSpirv, bindings);
        prog.sdlComputePipeline = createComputePipeline(prog.computeSpirv, bindings, prog.emulateWorkgroupCount);
        prog.linked = prog.sdlComputePipeline != 0;
        prog.infoLog = prog.linked ? "" : "Compute pipeline creation failed: " + SDLError.SDL_GetError();
        if (prog.linked) prog.computeSource = cs.compiledSource.source();
        else LOG.error("Compute program {}: {}", program, prog.infoLog);
    }

    public synchronized ComputeAliasVariant getOrBuildComputeAliasVariant(int program, ProgramObject prog,
            int[] imageBySampler, int samplers, int[] formatByImage, int images) {
        final List<ComputeAliasVariant> variants = prog.computeAliasVariants;
        for (int i = 0; i < variants.size(); i++) {
            final ComputeAliasVariant v = variants.get(i);
            if (v.matches(imageBySampler, samplers, formatByImage, images)) return v;
        }
        final ComputeAliasVariant built = new ComputeAliasVariant(imageBySampler, samplers, formatByImage, images);
        buildComputeAliasVariant(program, prog, built);
        variants.add(built);
        return built;
    }

    private void buildComputeAliasVariant(int program, ProgramObject prog, ComputeAliasVariant v) {
        final ComputeBindingMap base = prog.computeBindingMap;
        final List<ComputeSamplerAliasRewrite.Alias> aliases = new ObjectArrayList<>();
        int first = -1;
        for (int i = 0; i < v.imageBySampler.length; i++) {
            final int j = v.imageBySampler[i];
            if (j < 0) continue;
            if (first < 0) first = i;
            final String sampler = base.samplerNames()[i];
            final String format = StorageImageReads.formatQualifier(v.formatByImage[j]);
            if (format == null) {
                warnComputeAlias(program, prog, i, "its texture's format 0x" + Integer.toHexString(v.formatByImage[j]) + " has no GLSL image format");
                return;
            }
            aliases.add(new ComputeSamplerAliasRewrite.Alias(sampler, base.rwStorageTextureNames()[j], format));
        }
        if (first < 0) throw new IllegalArgumentException("A compute alias variant requires an aliased sampler");
        final String preprocessed = SpirvCompiler.preprocess(prog.computeSource, Shaderc.shaderc_compute_shader, "alias" + program, SpirvCompiler.Options.vulkanForced460Core());
        if (preprocessed == null) {
            warnComputeAlias(program, prog, first, "the compute source failed to preprocess");
            return;
        }
        var expansion = OpaqueArrays.expandCompute(preprocessed, "alias" + program, TRANSFORM_OPTIONS);
        if (!expansion.uniforms().isEmpty()) {
            aliases.replaceAll(alias -> new ComputeSamplerAliasRewrite.Alias(expansion.identifier(alias.sampler()),
                expansion.identifier(alias.image()), alias.format()));
        }
        final ComputeSamplerAliasRewrite.Result rewritten = ComputeSamplerAliasRewrite.rewrite(expansion.source(), aliases);
        if (rewritten.source() == null) {
            String sampler = expansion.uniforms().getOrDefault(rewritten.sampler(), rewritten.sampler());
            final int failed = Arrays.asList(base.samplerNames()).indexOf(sampler);
            warnComputeAlias(program, prog, failed >= 0 ? failed : first, rewritten.reason());
            return;
        }
        if (SystemProperties.dumpShaders()) {
            ShaderCapture.source("sdl:" + program, "compute_alias_variant",
                () -> Map.of("program", program, "compute", rewritten.source(), "aliases", aliases.toString()));
        }
        final SpirvCompiler.Result r = expansion.restore(
            compileModule(rewritten.source(), GL43.GL_COMPUTE_SHADER, "alias" + program, true, false));
        if (r.spirv() == null) {
            warnComputeAlias(program, prog, first, "the rewritten shader failed to compile: " + r.error());
            return;
        }
        var linked = linkComputeModule(program, r.spirv());
        try {
            final ComputeBindingMap map = aliasBindingMap(base, linked.bindings(), v.imageBySampler);
            if (map == null) {
                warnComputeAlias(program, prog, first, "the rewritten shader binds resources other than the original minus its aliased samplers");
                return;
            }
            v.computeIntegerSamplers = IntegerSampledImages.bindings(linked.spirv());
            v.computeSamplerTargets = SamplerLookup.samplerTargets(linked.spirv());
            if (v.computeIntegerSamplers != 0) v.computeSignedIntegerSamplers = IntegerSampledImages.signedBindings(linked.spirv());
            final long pipeline = createComputePipeline(linked.spirv(), map, prog.emulateWorkgroupCount);
            if (pipeline == 0) {
                warnComputeAlias(program, prog, first, "its pipeline creation failed: " + SDLError.SDL_GetError());
                return;
            }
            v.pipeline = pipeline;
            v.bindingMap = map;
            LOG.debug("Compute program {} reads {} through the read-write images bound to the same textures", program, aliases);
        } finally {
            memFree(linked.spirv());
        }
    }

    static @Nullable ComputeBindingMap aliasBindingMap(ComputeBindingMap base, ComputeBindingMap compiled, int[] imageBySampler) {
        int aliased = 0;
        for (int j : imageBySampler) if (j >= 0) aliased++;
        final int[] samplerSlots = baseSlotsByName(base.samplerNames(), base.samplerGlSlots(), compiled.samplerNames(), imageBySampler);
        final int[] roSlots = baseSlotsByName(base.roStorageTextureNames(), base.roStorageTextureGlSlots(), compiled.roStorageTextureNames(), null);
        final int[] rwSlots = baseSlotsByName(base.rwStorageTextureNames(), base.rwStorageTextureGlSlots(), compiled.rwStorageTextureNames(), null);
        if (samplerSlots == null || roSlots == null || rwSlots == null
                || compiled.samplerNames().length != base.samplerNames().length - aliased
                || compiled.roStorageTextureNames().length != base.roStorageTextureNames().length
                || compiled.rwStorageTextureNames().length != base.rwStorageTextureNames().length
                || !Arrays.equals(compiled.roSsboGlSlots(), base.roSsboGlSlots())
                || !Arrays.equals(compiled.rwSsboGlSlots(), base.rwSsboGlSlots())
                || !Arrays.equals(compiled.ubos().blocks(), base.ubos().blocks())) {
            return null;
        }
        return new ComputeBindingMap(samplerSlots, roSlots, rwSlots, compiled.roSsboGlSlots(), compiled.rwSsboGlSlots(), base.ubos(),
            compiled.samplerNames(), compiled.roStorageTextureNames(), compiled.rwStorageTextureNames(),
            compiled.roStorageTextureFormats(), compiled.rwStorageTextureFormats(), compiled.roStorageTextureTargets(), compiled.rwStorageTextureTargets());
    }

    private static int @Nullable [] baseSlotsByName(String[] baseNames, int[] baseSlots, String[] names, int @Nullable [] excluded) {
        final int[] slots = new int[names.length];
        for (int i = 0; i < names.length; i++) {
            int k = 0;
            while (k < baseNames.length && !baseNames[k].equals(names[i])) k++;
            if (k == baseNames.length || excluded != null && excluded[k] >= 0) return null;
            slots[i] = baseSlots[k];
        }
        return slots;
    }

    private static void warnComputeAlias(int program, ProgramObject prog, int sampler, String reason) {
        if (prog.computeAliasWarned == null) prog.computeAliasWarned = new IntOpenHashSet();
        if (!prog.computeAliasWarned.add(sampler)) return;
        LOG.warn("Compute program {} could not rewrite sampler '{}' as a storage image read because {}",
            program, prog.computeBindingMap.samplerNames()[sampler], reason);
    }

    public long computePipeline(ProgramObject prog, List<ComputeImageAccess.Alias> aliases) {
        if (aliases.isEmpty()) return prog.sdlComputePipeline;
        if (prog.computeAliasPipelines == null) prog.computeAliasPipelines = new Object2LongOpenHashMap<>();
        if (prog.computeAliasPipelines.containsKey(aliases)) return prog.computeAliasPipelines.getLong(aliases);
        long pipeline = 0;
        try {
            final ByteBuffer module = prog.computeImageAccess.specialize(prog.computeSpirv, aliases);
            try {
                pipeline = createComputePipeline(module, prog.computeBindingMap, prog.emulateWorkgroupCount);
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

    private record StoragePipelineKey(List<ComputeStorageAliases.Range> ranges, List<ComputeImageAccess.Alias> images,
                                      int emptySlots) {}

    /** Specializes SSBO lengths and shared writable views together with live image reads. */
    public void bindStoragePipeline(long pass, ProgramObject prog, ComputeStorageAliases storage,
                                    List<ComputeImageAccess.Alias> images, int emptySlots) {
        var key = new StoragePipelineKey(storage == null ? List.of() : storage.ranges, List.copyOf(images), emptySlots);
        synchronized (prog) {
            var variants = prog.storageAliasPipelines;
            if (variants == null) variants = prog.storageAliasPipelines = new LinkedHashMap<>(16, .75f, true);
            Long pipeline = variants.get(key);
            if (pipeline == null) {
                ByteBuffer lengths = emptySlots == 0 ? prog.computeSpirv : prog.computeLengths.specialize(prog.computeSpirv, emptySlots);
                ByteBuffer imageModule = lengths;
                ByteBuffer storageModule = null;
                try {
                    if (!images.isEmpty()) imageModule = prog.computeImageAccess.specialize(lengths, images);
                    if (storage == null) {
                        pipeline = createComputePipeline(imageModule, prog.computeBindingMap, prog.emulateWorkgroupCount);
                    } else {
                        storageModule = storage.specialize(imageModule);
                        pipeline = createComputePipeline(storageModule, prog.computeBindingMap, prog.emulateWorkgroupCount,
                            storage.readers.length, storage.writers.length);
                    }
                } finally {
                    if (storageModule != null) memFree(storageModule);
                    if (imageModule != lengths) memFree(imageModule);
                    if (lengths != prog.computeSpirv) memFree(lengths);
                }
                if (pipeline == 0) throw new IllegalStateException("Compute storage pipeline: " + SDLError.SDL_GetError());
                // Draw offsets and lengths may change every frame.
                if (variants.size() == 32) SDL_ReleaseGPUComputePipeline(device.getDevice(), variants.pollFirstEntry().getValue());
                variants.put(key, pipeline);
            }
            SDL_BindGPUComputePipeline(pass, pipeline);
        }
    }

    private long createComputePipeline(ByteBuffer module, ComputeBindingMap bindings, boolean workgroupCount) {
        return createComputePipeline(module, bindings, workgroupCount, bindings.roSsboGlSlots().length, bindings.rwSsboGlSlots().length);
    }

    private long createComputePipeline(ByteBuffer module, ComputeBindingMap bindings, boolean workgroupCount, int readers, int writers) {
        final int[] localSize = SpirvPatcher.parseLocalSize(module);
        int integerSamplers = IntegerSampledImages.bindings(module);
        final ByteBuffer images = StorageImageFormats.lower(module, bindings.rwStorageTextureFormats());
        ByteBuffer split = images;
        CrossCompiled cc = null;
        try (var stack = stackPush()) {
            split = IntegerSampledImages.split(images, integerSamplers, 0,
                bindings.samplerNames().length + bindings.roStorageTextureNames().length);
            cc = crossCompile(split, GL43.GL_COMPUTE_SHADER, false);
            final SDL_GPUComputePipelineCreateInfo ci = SDL_GPUComputePipelineCreateInfo.calloc(stack)
                .code(cc.code())
                .entrypoint(stack.ASCII(cc.entrypoint()))
                .format(cc.targetFormat())
                .num_samplers(bindings.samplerNames().length)
                .num_readonly_storage_textures(bindings.roStorageTextureNames().length + Integer.bitCount(integerSamplers))
                .num_readonly_storage_buffers(workgroupCount ? readers + 1 : readers)
                .num_readwrite_storage_textures(bindings.rwStorageTextureNames().length)
                .num_readwrite_storage_buffers(writers)
                .num_uniform_buffers(bindings.ubos().slots().length + (workgroupCount ? 1 : 0))
                .threadcount_x(localSize[0]).threadcount_y(localSize[1]).threadcount_z(localSize[2]);
            return SDL_CreateGPUComputePipeline(device.getDevice(), ci);
        } finally {
            if (cc != null && cc.ownsCode()) memFree(cc.code());
            if (split != images) memFree(split);
            if (images != module) memFree(images);
        }

    }

    private static void failUniformLink(int program, ProgramObject prog, UniformDeclarationConflict conflict) {
        prog.infoLog = conflict.getMessage();
        LOG.error("Program {}: {}. Rejecting link.", program, prog.infoLog);
    }

    public VertexVariant getOrBuildVertexVariant(int program, ProgramObject prog, long key, List<UscaledRetype.Attrib> attribs) {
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

    static ShaderDiskCache.Key variantKey(String vertexSource, List<UscaledRetype.Attrib> attribs, boolean positionChain) {
        final ShaderDiskCache.Key key = ShaderDiskCache.key("sdl-vertex-variant").str(SpirvCompiler.toolchainId()).str(CrossCompileUtil.spvcId())
            .str(vertexSource).b(positionChain).i(attribs.size());
        for (UscaledRetype.Attrib a : attribs) {
            key.str(a.name()).i(a.location()).i(a.declVecSize()).i(a.boundVecSize()).i(a.signed() ? 1 : 0);
        }
        return key;
    }

    private VertexVariant buildVertexVariant(int program, ProgramObject prog, List<UscaledRetype.Attrib> attribs) {
        final boolean positionChain = positionChain(device, GL20.GL_VERTEX_SHADER);
        final ShaderDiskCache.Key diskKey = ShaderDiskCache.isEnabled() ? variantKey(prog.vertexSource, attribs, positionChain) : null;
        final ShaderStageSerializer.Stage cached = diskKey != null ? loadStage(diskKey) : null;
        final ShaderStageSerializer.Stage stage = cached != null ? cached : compileVertexVariant(program, prog.vertexSource, attribs, diskKey, positionChain);
        if (stage == null) return null;

        final StageReflection refl = stage.reflection();
        if (!Arrays.equals(stage.bindingMap().blocks(), prog.vertexGraphicsBindingMap.blocks())) {
            LOG.error("Vertex attribute conversion for program {} changed the uniform block layout", program);
            return null;
        }
        if (!sameVaryingLayout(prog.vertexReflection.outputs(), refl.outputs())) {
            LOG.error("Vertex attribute conversion: program {} variant changed VS output locations; the fragment stage is patched against the base layout. Falling back to normalized coercion.", program);
            return null;
        }
        final VertexVariant v = new VertexVariant();
        v.spirv = ShaderCacheIO.toNative(stage.spirv());

        final Object2IntOpenHashMap<String> bindings = new Object2IntOpenHashMap<>(prog.resolvedAttribLocations);
        bindings.defaultReturnValue(-1);
        for (UscaledRetype.Attrib a : attribs) {
            bindings.put(GlslVulkanPreprocess.sourceName(a.name() + UscaledRetype.SUFFIX), a.location());
        }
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
        if (device.supportsDxbc()) v.spirv = D3DVertexOutputs.link(v.spirv, refl, prog.fragment);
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

    private static ShaderStageSerializer.Stage compileVertexVariant(int program, String vertexSource, List<UscaledRetype.Attrib> attribs, ShaderDiskCache.Key diskKey, boolean positionChain) {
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
        final SpirvCompiler.Result r = compileModule(src, GL20.GL_VERTEX_SHADER, "variant" + program, true, positionChain);
        if (r.spirv() == null) {
            LOG.warn("Vertex attribute conversion: program {} variant failed to compile ({}); falling back to normalized coercion, values will be scaled", program, r.error());
            return null;
        }
        try {
            final GraphicsBindingMap bindings = remapSpirvForSDLGPU(r.spirv(), GL20.GL_VERTEX_SHADER);
            final StageReflection refl = reflectStage(r.spirv(), true);
            final var stage = new ShaderStageSerializer.Stage(ShaderCacheIO.toHeap(r.spirv()), refl, bindings,
                Set.of(), Map.of(), src);
            if (diskKey != null && refl != StageReflection.EMPTY) {
                ShaderDiskCache.put(diskKey, ShaderStageSerializer.encode(stage));
            }
            return stage;
        } finally {
            memFree(r.spirv());
        }
    }

    public LogicOpVariant getOrBuildLogicOpVariant(int program, ProgramObject prog, long key) {
        return fragmentVariant(program, prog, key, 0);
    }

    public long packedOutputShader(int program, ProgramObject prog, int slots) {
        // Logic operations occupy the low 36 bits, with zero reserved for an unmodified output.
        return fragmentVariant(program, prog, 0L, slots).sdlShader;
    }

    private record StorageShaderKey(long shader, int emptySlots) {}

    /** Applies the length correction to the shader selected for the current vertex layout or attachment format. */
    public long storageLengthShader(ProgramObject prog, boolean vertex, long shader, int emptySlots) {
        StorageArrayLengths lengths = vertex ? prog.vertexLengths : prog.fragmentLengths;
        emptySlots &= lengths.slots();
        if (emptySlots == 0) return shader;
        var key = new StorageShaderKey(shader, emptySlots);
        if (prog.storageLengthShaders == null) prog.storageLengthShaders = new Object2LongOpenHashMap<>();
        long cached = prog.storageLengthShaders.getLong(key);
        if (cached != 0) return cached;

        ResourceCounts counts = vertex ? prog.vertexResources : prog.fragmentResources;
        int samplers = counts.numSamplers();
        ByteBuffer module = vertex ? prog.vertexSpirv : prog.fragmentSpirv;
        if (vertex && shader != prog.sdlVertexShader) {
            module = prog.vertexVariants.values().stream().filter(v -> v.sdlShader == shader).findFirst().orElseThrow().spirv;
            lengths = StorageArrayLengths.graphics(module, prog.vertexGraphicsBindingMap, samplers);
        } else if (!vertex && shader != prog.sdlFragmentShader) {
            var variant = prog.fragmentVariants.values().stream().filter(v -> v.sdlShader == shader).findFirst().orElseThrow();
            module = variant.spirv;
            samplers = variant.numSamplers;
            lengths = StorageArrayLengths.graphics(module, prog.fragmentGraphicsBindingMap, samplers);
        }
        ByteBuffer corrected = lengths.specialize(module, emptySlots);
        try {
            long result = createSDLShader(corrected, prog.advancedD3DTextures,
                vertex ? SDL_GPU_SHADERSTAGE_VERTEX : SDL_GPU_SHADERSTAGE_FRAGMENT, samplers, counts.numUBOs(),
                counts.numStorageBuffers(), counts.numStorageTextures());
            if (result == 0) throw new IllegalStateException("SSBO length shader: " + SDLError.SDL_GetError());
            prog.storageLengthShaders.put(key, result);
            return result;
        } finally {
            memFree(corrected);
        }
    }

    private LogicOpVariant fragmentVariant(int program, ProgramObject prog, long logicOp, int packedSlots) {
        if (prog == null || !prog.linked || prog.fragmentSource.isEmpty()) {
            throw new IllegalStateException("Fragment variant: program " + program + " is not a linked graphics program");
        }
        final long key = logicOp | (long) packedSlots << (4 + 4 * LogicOpLowering.MAX_LOCATIONS);
        final LogicOpVariant hit = prog.fragmentVariants.get(key);
        if (hit != null) return hit;
        final LogicOpVariant built = buildFragmentVariant(program, prog, key, packedSlots);
        prog.fragmentVariants.put(key, built);
        return built;
    }

    private LogicOpVariant buildFragmentVariant(int program, ProgramObject prog, long key, int packedSlots) {
        final String label = (packedSlots == 0 ? "logicop" : "rgb10_a2ui") + program;
        final String preprocessed = SpirvCompiler.preprocess(prog.fragmentSource, Shaderc.shaderc_fragment_shader, label, TRANSFORM_OPTIONS.compileOptions());
        if (preprocessed == null) throw new IllegalStateException("Fragment variant: program " + program + " fragment preprocessing failed");
        final String src = packedSlots == 0 ? LogicOpLowering.lower(preprocessed, key, program)
            : LogicOpLowering.clampPackedOutputs(preprocessed, prog.fragment.reflection.outputs(), packedSlots);
        if (SystemProperties.dumpShaders()) dumpLogicOpSource(program, key, src);
        final SpirvCompiler.Result r = compileModule(src, GL20.GL_FRAGMENT_SHADER, label, true, false);
        if (r.spirv() == null) throw new IllegalStateException("Fragment variant: program " + program + " failed to compile: " + r.error());
        try {
            final GraphicsBindingMap bindingMap = remapSpirvForSDLGPU(r.spirv(), GL20.GL_FRAGMENT_SHADER);
            final StageReflection refl = reflectStage(r.spirv(), false);
            final ResourceCounts base = prog.fragmentResources;
            final ResourceCounts counts = refl.counts();
            if (counts.numUBOs() != base.numUBOs() || counts.numStorageBuffers() != base.numStorageBuffers() || counts.numStorageTextures() != base.numStorageTextures()
                    || !Arrays.equals(bindingMap.blocks(), prog.fragmentGraphicsBindingMap.blocks())
                    || !Arrays.equals(bindingMap.roStorageTextureGlSlots(), prog.fragmentGraphicsBindingMap.roStorageTextureGlSlots())
                    || !Arrays.equals(bindingMap.roSsboGlSlots(), prog.fragmentGraphicsBindingMap.roSsboGlSlots())) {
                throw new IllegalStateException("Fragment variant: program " + program + " variant resources " + counts + " differ from base " + base);
            }
            final List<String> names = refl.samplerNames();
            final List<String> baseNames = prog.fragmentSamplerNames;
            final int extra = names.size() - baseNames.size();
            if (extra < 0 || (packedSlots != 0 && extra != 0) || !names.subList(0, baseNames.size()).equals(baseNames)) {
                throw new IllegalStateException("Fragment variant: program " + program + " sampler order " + names + " does not extend base " + baseNames);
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
            SpirvPatcher.applyVaryingMatch(r.spirv(), ProgramLinker.lastPreRasterStage(prog).reflection, refl);
            final long shader = createSDLShader(r.spirv(), prog.advancedD3DTextures, SDL_GPU_SHADERSTAGE_FRAGMENT, counts.numSamplers(), counts.numUBOs(), counts.numStorageBuffers(), counts.numStorageTextures());
            if (shader == 0) throw new IllegalStateException("Fragment variant: program " + program + " shader creation failed: " + SDLError.SDL_GetError());
            final LogicOpVariant v = new LogicOpVariant();
            v.sdlShader = shader;
            if (prog.fragmentLengths.slots() != 0) v.spirv = copyBuffer(r.spirv());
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

    private static boolean sameVaryingLayout(List<StageVariable> base, List<StageVariable> variant) {
        if (base.size() != variant.size()) return false;
        for (StageVariable b : base) {
            boolean matched = false;
            for (StageVariable v : variant) {
                if (b.name().equals(v.name())) {
                    if (b.location() != v.location() || b.locationCount() != v.locationCount() || b.patch() != v.patch()) return false;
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
        for (VertexVariant v : prog.vertexVariants.values()) {
            if (v.sdlShader != 0) SDL_ReleaseGPUShader(device.getDevice(), v.sdlShader);
            if (v.spirv != null) memFree(v.spirv);
        }
        prog.vertexVariants.clear();
        prog.vertexVariantFailed.clear();
        for (LogicOpVariant v : prog.fragmentVariants.values()) {
            if (v.sdlShader != 0) SDL_ReleaseGPUShader(device.getDevice(), v.sdlShader);
            if (v.spirv != null) memFree(v.spirv);
        }
        prog.fragmentVariants.clear();
        if (prog.storageLengthShaders != null) {
            for (long shader : prog.storageLengthShaders.values()) SDL_ReleaseGPUShader(device.getDevice(), shader);
            prog.storageLengthShaders = null;
        }
        if (prog.sdlVertexShader   != 0) { SDL_ReleaseGPUShader(device.getDevice(), prog.sdlVertexShader);   prog.sdlVertexShader   = 0; }
        if (prog.sdlFragmentShader != 0) { SDL_ReleaseGPUShader(device.getDevice(), prog.sdlFragmentShader); prog.sdlFragmentShader = 0; }
        if (prog.sdlComputePipeline != 0) { SDL_ReleaseGPUComputePipeline(device.getDevice(), prog.sdlComputePipeline); prog.sdlComputePipeline = 0; }
        for (ComputeAliasVariant variant : prog.computeAliasVariants) {
            if (variant.pipeline != 0) SDL_ReleaseGPUComputePipeline(device.getDevice(), variant.pipeline);
        }
        prog.computeAliasVariants.clear();
        prog.computeAliasWarned = null;
        prog.computeSource = "";
        if (prog.computeAliasPipelines != null) {
            for (long variant : prog.computeAliasPipelines.values()) if (variant != 0) SDL_ReleaseGPUComputePipeline(device.getDevice(), variant);
            prog.computeAliasPipelines = null;
        }
        if (prog.storageAliasPipelines != null) {
            for (long variant : prog.storageAliasPipelines.values()) SDL_ReleaseGPUComputePipeline(device.getDevice(), variant);
            prog.storageAliasPipelines = null;
        }
        for (StageProgram stage : prog.stages) {
            if (stage.spirv == null) continue;
            memFree(stage.spirv);
            stage.spirv = null;
        }
        prog.vertexSpirv = prog.fragmentSpirv = prog.computeSpirv = null;
        prog.vertexLengths = prog.fragmentLengths = prog.computeLengths = StorageArrayLengths.NONE;
        if (uniformReleaseListener != null) uniformReleaseListener.accept(prog);
    }

    private int internVertexInputSet(int mask, int[] vecSize, int[] baseType) {
        final VertexInputSetKey key = new VertexInputSetKey(mask, vecSize.clone(), baseType.clone());
        if (vertexInputSetIds.containsKey(key)) return vertexInputSetIds.getInt(key);
        final int id = nextVertexInputSetId++;
        vertexInputSetIds.put(key, id);
        return id;
    }

    public synchronized void deleteProgram(int program) {
        final ProgramObject prog = getProgram(program);
        if (prog == null) return;
        if (prog.nameBindings == 0) releaseProgramFinal(program);
        else prog.deletePending = true;
    }

    /** Updates the GL context binding. Each installed executable lives until its last context releases it. */
    public synchronized boolean changeCurrentProgram(ContextState state, int program) {
        ProgramObject next = getProgram(program);
        final int error = programUseError(program, next);
        if (error != GL11.GL_NO_ERROR) {
            state.recordError(error);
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
            ProgramObject owner = getProgram(previousId);
            owner.nameBindings--;
            previous.executableBindings--;
            if (previous != owner && previous.executableBindings == 0) {
                retiredExecutables.remove(previous);
                releaseProgramGpuResources(previous);
            }
            if (owner.nameBindings == 0 && owner.deletePending) releaseProgramFinal(previousId);
        }
        if (next != null && next.linkCount > 1) state.invalidateProgramBindings();
        state.boundProgram = program;
        state.boundProgramObj = next;
        return true;
    }

    public synchronized int programUseError(int program) {
        return programUseError(program, getProgram(program));
    }

    private int programUseError(int program, ProgramObject object) {
        if (program == 0 || (object != null && object.linked)) return GL11.GL_NO_ERROR;
        return object == null && !isShader(program) ? GL11.GL_INVALID_VALUE : GL11.GL_INVALID_OPERATION;
    }

    public boolean isLinked(int program) {
        final ProgramObject prog = getProgram(program);
        return prog != null && prog.linked;
    }

    public String getProgramInfoLog(int program) {
        final ProgramObject prog = getProgram(program);
        return prog != null ? prog.infoLog : "";
    }

    public synchronized boolean isShader(int id) { return shaderObjects.containsKey(id); }
    public boolean isProgram(int id) { return getProgram(id) != null; }

    public synchronized int getAttachedShaderCount(int program) {
        final ProgramObject prog = getProgram(program);
        return prog != null ? prog.attachedShaders.size() : 0;
    }

    public synchronized void getAttachedShaders(int program, IntBuffer count, IntBuffer shaders) {
        final ProgramObject prog = getProgram(program);
        int written = 0;
        if (prog != null && shaders != null) {
            written = Math.min(shaders.remaining(), prog.attachedShaders.size());
            for (int i = 0; i < written; i++) shaders.put(shaders.position() + i, prog.attachedShaders.getInt(i));
        }
        if (count != null && count.hasRemaining()) count.put(count.position(), written);
    }

    public ProgramObject getProgram(int program) {
        final ProgramObject[] table = programObjects;
        return program >= 0 && program < table.length ? table[program] : null;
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
        final ProgramObject prog = getProgram(program);
        if (prog == null || !prog.linked) return -1;
        final String target = GlslVulkanPreprocess.targetName(name);
        final int exact = prog.nameToLocation.getInt(target);
        if (exact != -1) return exact;
        int first = prog.splitOpaqueLocation(target);
        if (first >= 0) return first;
        final int index = UniformNames.arrayIndex(name);
        if (index < 0) return -1;
        final String array = name.substring(0, name.lastIndexOf('['));
        final int base = prog.nameToLocation.getInt(GlslVulkanPreprocess.targetName(array));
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
        public void prepareModule(ByteBuffer spirv) {
            CrossCompileUtil.keepFunctionSignatures(spirv);
        }

        @Override
        public BindingAssignment<GraphicsBindingMap> assign(long compiler, long resources, MemoryStack stack, int shaderType) {
            final boolean isVertex = (shaderType == GL20.GL_VERTEX_SHADER);
            final int resourceSet = isVertex ? 0 : 2;
            final int uboSet = isVertex ? 1 : 3;

            final Int2IntOpenHashMap idToNewSet = new Int2IntOpenHashMap();
            final Int2IntOpenHashMap idToNewBinding = new Int2IntOpenHashMap();
            final IntArrayList samplerGlSlots = new IntArrayList();
            final IntArrayList roStorageTextureGlSlots = new IntArrayList();
            final IntArrayList rwStorageTextureGlSlots = new IntArrayList();
            final IntArrayList roSsboGlSlots = new IntArrayList();

            int n = 0;
            n = collectComputeBindings(resources, compiler, Spvc.SPVC_RESOURCE_TYPE_SAMPLED_IMAGE,
                idToNewSet, idToNewBinding, samplerGlSlots, resourceSet, n, stack);
            n = collectGraphicsStorageImages(resources, compiler, idToNewSet, idToNewBinding, resourceSet, n, roStorageTextureGlSlots, rwStorageTextureGlSlots, stack);
            n = collectComputeBindings(resources, compiler, Spvc.SPVC_RESOURCE_TYPE_STORAGE_BUFFER, idToNewSet, idToNewBinding, roSsboGlSlots, resourceSet, n, stack);
            final Block[] blocks = collectUbos(resources, compiler, idToNewSet, idToNewBinding, uboSet, stack);
            warnOnSeparateSamplers(resources, stack, isVertex ? "vertex" : "fragment");

            if (idToNewSet.isEmpty()) return new BindingAssignment<>(idToNewSet, idToNewBinding, GraphicsBindingMap.EMPTY);
            LOG.debug("Remapped {} SPIR-V resources for {} shader (resourceSet={}, uboSet={})", idToNewSet.size(), isVertex ? "vertex" : "fragment", resourceSet, uboSet);
            return new BindingAssignment<>(idToNewSet, idToNewBinding,
                new GraphicsBindingMap(samplerGlSlots.toIntArray(), roStorageTextureGlSlots.toIntArray(),
                    rwStorageTextureGlSlots.toIntArray(), roSsboGlSlots.toIntArray(), blocks));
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

    public synchronized void compileShader(int shader) {
        final ShaderObject obj = shaderObjects.get(shader);
        if (obj == null) return;
        obj.compiledSource = null;
        memFree(obj.spirv);
        obj.spirv = null;
        final QueuedCompile pending = obj.pending;
        obj.pending = null;
        final CompiledStage compiled;
        if (pending != null) {
            pending.run();
            compiled = pending.result.join();
        } else {
            compiled = compileStage(obj.source, obj.stage.id, shader, positionChain(device, obj.stage.id));
        }
        final SpirvCompiler.Result result = compiled.result();
        if (result.spirv() == null) {
            obj.infoLog = result.error() == null ? "(no error)" : result.error();
            LOG.error("Shader {} compilation failed: {} (dump={})", shader, obj.infoLog, result.dumpPath());
            return;
        }
        obj.spirv = result.spirv();
        obj.graphicsBindingMap = compiled.graphicsBindingMap();
        obj.reflection = compiled.reflection();
        obj.compiledOriginalSource = obj.originalSource;
        obj.compiledSource = obj.source;
        obj.infoLog = "";
    }

    private static Block[] collectUbos(long resources, long compiler, Int2IntOpenHashMap sets,
                                       Int2IntOpenHashMap bindings, int set, MemoryStack stack) {
        int count = SpirvReflector.countResources(resources, Spvc.SPVC_RESOURCE_TYPE_UNIFORM_BUFFER, stack);
        if (count == 0) return Block.EMPTY;
        var blocks = new Block[count];
        final PointerBuffer pSize = stack.pointers(0);
        SpirvReflector.forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_UNIFORM_BUFFER, stack, (index, res) -> {
            int id = res.id();
            sets.put(id, set);
            bindings.put(id, index);
            String name = Spvc.spvc_compiler_get_name(compiler, res.base_type_id());
            int binding = SpirvReflector.GLSL_DEFAULT_BLOCK_NAME.equals(name) ? 0
                : Spvc.spvc_compiler_get_decoration(compiler, id, Spv.SpvDecorationBinding);
            long type = Spvc.spvc_compiler_get_type_handle(compiler, res.base_type_id());
            if (Spvc.spvc_compiler_get_declared_struct_size(compiler, type, pSize) != Spvc.SPVC_SUCCESS) {
                throw new IllegalArgumentException("Cannot determine uniform block size for " + name);
            }
            String layout = SpirvReflector.GLSL_DEFAULT_BLOCK_NAME.equals(name) ? "" : Block.layout(compiler, type);
            blocks[index] = new Block(name, binding, Math.toIntExact(pSize.get(0)), layout);
        });
        return blocks;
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

    private static Set<String> applyComputeBindings(ProgramObject prog, String source, ComputeBindingMap map) {
        if (map.samplerNames().length + map.roStorageTextureNames().length + map.rwStorageTextureNames().length == 0
            && !map.ubos().hasNamedBlocks()) return Set.of();
        final Set<String> explicit = explicitBindings(source, prog.uniformBlocks, map.ubos());
        resetImplicitUnits(map.samplerGlSlots(), map.samplerNames(), explicit);
        resetImplicitUnits(map.roStorageTextureGlSlots(), map.roStorageTextureNames(), explicit);
        resetImplicitUnits(map.rwStorageTextureGlSlots(), map.rwStorageTextureNames(), explicit);
        return explicit;
    }

    private static Set<String> explicitBindings(String source, UniformBlockBindings blocks, Stage stage) {
        final Set<String> explicit = new ObjectOpenHashSet<>();
        Map<String, Fields> structures = stage.hasNamedBlocks() ? new LinkedHashMap<>() : Map.of();
        Map<String, Fields> declarations = stage.hasNamedBlocks() ? new LinkedHashMap<>() : Map.of();
        for (var external : GlslTransformUtils.parseFullQuiet(source).external_declaration()) {
            if (external.declaration() == null) continue;
            var declaration = external.declaration();
            var list = declaration.init_declarator_list();
            var qualifiers = declaration.type_qualifier();
            if (list != null && list.single_declaration() != null) {
                var type = list.single_declaration().fully_specified_type();
                if (type == null) continue;
                if (stage.hasNamedBlocks()) {
                    var structure = type.type_specifier().type_specifier_nonarray().struct_specifier();
                    if (structure != null && structure.IDENTIFIER() != null)
                        structures.put(structure.IDENTIFIER().getText(),
                            Fields.read(structure.struct_declaration_list(), false, structures));
                }
                qualifiers = type.type_qualifier();
            }
            if (qualifiers == null || !ShaderIndex.hasStorageQualifier(qualifiers, "uniform")) continue;
            if (stage.hasNamedBlocks() && declaration.struct_declaration_list() != null) {
                declarations.put(declaration.IDENTIFIER(0).getText(), Fields.read(
                    declaration.struct_declaration_list(), declaration.IDENTIFIER().size() == 1, structures));
            }
            for (var qualifier : qualifiers.single_type_qualifier()) {
                if (qualifier.layout_qualifier() == null) continue;
                for (var layout : qualifier.layout_qualifier().layout_qualifier_id_list().layout_qualifier_id()) {
                    if (layout.IDENTIFIER() == null || !"binding".equals(layout.IDENTIFIER().getText())) continue;
                    if (declaration.struct_declaration_list() != null) {
                        explicit.add(declaration.IDENTIFIER(0).getText());
                    } else if (list != null) {
                        for (var item : ShaderIndex.declarators(list)) {
                            if (item.IDENTIFIER() != null) explicit.add(item.IDENTIFIER().getText());
                        }
                    }
                }
            }
        }
        blocks.add(stage, explicit, declarations);
        return explicit;
    }

    private static @Nullable String applyGraphicsBindings(ProgramObject prog, String source, StageReflection stage,
                                                         GraphicsBindingMap map, Stage blocks) {
        final List<String> names = stage.storageImageNames();
        if (!blocks.hasNamedBlocks() && ((names.isEmpty() && stage.samplerNames().isEmpty()) || !source.contains("binding"))) return null;
        final Set<String> explicit = explicitBindings(source, prog.uniformBlocks, blocks);
        String error = initialUnits(prog, stage, explicit, stage.samplerNames(), map.samplerGlSlots(), true);
        return error != null ? error : initialUnits(prog, stage, explicit, names, map.roStorageTextureGlSlots(), false);
    }

    // Shaderc assigns descriptor slots even to uniforms that default to unit zero in GL.
    private static @Nullable String initialUnits(ProgramObject prog, StageReflection stage, Set<String> explicit,
                                                List<String> names, int[] units, boolean samplers) {
        if (explicit.isEmpty()) return null;
        for (int i = 0; i < names.size(); i++) {
            String resource = names.get(i);
            if (!explicitBinding(explicit, resource) || !stage.activeOpaque(resource)) continue;
            boolean sampler = samplers || SamplerOverflow.isMoved(resource);
            String name = SamplerOverflow.originalName(resource);
            String kind = sampler ? "Sampler" : "Image";
            int unit = units[i];
            if (unit < 0 || unit >= (sampler ? ContextState.MAX_TEXTURE_UNITS : ContextState.MAX_IMAGE_UNITS))
                return kind + " '" + GlslVulkanPreprocess.sourceName(name) + "' binding out of range: " + unit;
            var assigned = sampler ? prog.samplerTextureUnits : prog.imageTextureUnits;
            int previous = assigned.getInt(name);
            if (previous >= 0 && previous != unit)
                return kind + " '" + GlslVulkanPreprocess.sourceName(name) + "' has conflicting bindings " + previous + " and " + unit;
            assigned.put(name, unit);
        }
        return null;
    }

    private static String opaqueUniform(String name) {
        int start = name.indexOf('[');
        return start < 0 || name.indexOf('.') >= 0 ? name : name.substring(0, start);
    }

    private static boolean explicitBinding(Set<String> explicit, String resource) {
        String name = opaqueUniform(resource);
        return explicit.contains(name) || SamplerOverflow.isMoved(name) && explicit.contains(SamplerOverflow.originalName(name));
    }

    private static void resetImplicitUnits(int[] slots, String[] names, Set<String> explicit) {
        for (int i = 0; i < slots.length; i++) if (!explicitBinding(explicit, names[i])) slots[i] = 0;
    }

    private static String computeBindingError(ComputeBindingMap map, boolean workgroupCount) {
        if (map == ComputeBindingMap.EMPTY) return "Compute resource reflection failed";
        if (workgroupCount && (map.roSsboGlSlots().length >= ContextState.MAX_STORAGE_BUFFERS_PER_STAGE
            || map.ubos().slots().length >= UniformBlockBindings.MAX_PER_STAGE))
            return "D3D12 gl_NumWorkGroups requires one available readonly storage buffer and one uniform buffer";
        final int[][] slots = {map.samplerGlSlots(), map.roStorageTextureGlSlots(), map.rwStorageTextureGlSlots(),
            map.roSsboGlSlots(), map.rwSsboGlSlots(), map.ubos().slots()};
        final String[] names = {"samplers", "readonly images", "writable images", "readonly SSBOs", "writable SSBOs", "UBOs"};
        final int[] limits = {ContextState.MAX_SAMPLERS, ContextState.MAX_IMAGE_UNITS, ContextState.MAX_IMAGE_UNITS,
            ContextState.MAX_STORAGE_BUFFERS_PER_STAGE, ContextState.MAX_STORAGE_BUFFERS_PER_STAGE, UniformBlockBindings.MAX_PER_STAGE};
        for (int i = 0; i < slots.length; i++) {
            if (slots[i].length > limits[i]) return slots[i].length + " " + names[i] + " exceed SDL limit " + limits[i];
            if (i == 3 || i == 4) {
                for (int slot : slots[i]) {
                    if (i == 3 && slot >= BufferSamplers.FIRST_BINDING && slot < BufferSamplers.FIRST_BINDING + limits[i]) continue;
                    if (slot < 0 || slot >= ContextState.MAX_INDEXED_BUFFERS) return names[i] + " binding out of range: " + slot;
                }
            }
        }
        return map.ubos().sizeError();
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

    private static ByteBuffer copyBuffer(ByteBuffer src) {
        final ByteBuffer copy = memAlloc(src.remaining());
        copy.put(src.duplicate());
        copy.flip();
        return copy;
    }

    public synchronized void deleteShader(int shader) {
        final ShaderObject obj = shaderObjects.get(shader);
        if (obj == null) return;
        if (obj.attachCount > 0) obj.deletePending = true;
        else freeShader(shader, obj);
    }

    private static final class ShaderObject {
        final ShaderType stage;
        String originalSource = "";
        Transformed source = new Transformed("", Set.of(), Map.of(), Set.of());
        QueuedCompile pending;
        // Geometry lowering needs the original GLSL, while variants use the transformed source of the same compile.
        String compiledOriginalSource = "";
        Transformed compiledSource;
        ByteBuffer spirv;
        StageReflection reflection = StageReflection.EMPTY;
        GraphicsBindingMap graphicsBindingMap = GraphicsBindingMap.EMPTY;
        String infoLog = "";
        boolean deletePending;
        int attachCount;

        ShaderObject(ShaderType stage) {
            this.stage = stage;
        }
    }

    public record ComputeBindingMap(
        int[] samplerGlSlots,
        int[] roStorageTextureGlSlots,
        int[] rwStorageTextureGlSlots,
        int[] roSsboGlSlots,
        int[] rwSsboGlSlots,
        Stage ubos,
        String[] samplerNames,
        String[] roStorageTextureNames,
        String[] rwStorageTextureNames,
        int[] roStorageTextureFormats,
        int[] rwStorageTextureFormats,
        int[] roStorageTextureTargets,
        int[] rwStorageTextureTargets
    ) {
        public static final ComputeBindingMap EMPTY = new ComputeBindingMap(
            new int[0], new int[0], new int[0], new int[0], new int[0], Stage.EMPTY,
            new String[0], new String[0], new String[0],
            new int[0], new int[0], new int[0], new int[0]);
    }

    public record GraphicsBindingMap(int[] samplerGlSlots, int[] roStorageTextureGlSlots, int[] rwStorageTextureGlSlots,
                                     int[] roSsboGlSlots, Block[] blocks) {
        public static final GraphicsBindingMap EMPTY = new GraphicsBindingMap(new int[0], new int[0], new int[0], new int[0], Block.EMPTY);
    }

    public static StageReflection reflectStage(ByteBuffer spirv, boolean isVertex) {
        return SpirvReflector.reflect(spirv, isVertex, DEFAULT_UBO_BINDING);
    }

    public synchronized void linkProgram(int program) {
        final ProgramObject owner = getProgram(program);
        if (owner == null) return;
        // Each relink has its own resource layout. Other contexts may still draw with an earlier executable.
        final ProgramObject target = owner.linkCount == 0 ? owner : new ProgramObject();
        target.linkCount = owner.linkCount + 1;
        if (target != owner) {
            target.attribLocationBindings.putAll(owner.attribLocationBindings);
            if (owner.vertexWriteReplay != null) target.vertexWriteReplay = owner.vertexWriteReplay.forRelink();
        }
        try {
            linkProgram(program, target, owner.attachedShaders);
        } finally {
            if (!target.linked) releaseProgramGpuResources(target);
        }
        if (target != owner) {
            target.deletePending = owner.deletePending;
            target.nameBindings = owner.nameBindings;
            target.attachedShaders.addAll(owner.attachedShaders);
            owner.attachedShaders.clear();
        }
        setProgram(program, target);
        if (target != owner && owner.linked) {
            if (owner.executableBindings == 0) releaseProgramGpuResources(owner);
            else retiredExecutables.add(owner);
        }
    }

    private void linkProgram(int program, ProgramObject prog, IntArrayList attached) {
        final var stages = new EnumMap<ShaderType, ShaderObject>(ShaderType.class);
        for (int i = 0; i < attached.size(); i++) {
            final ShaderObject shader = shaderObjects.get(attached.getInt(i));
            if (stages.put(shader.stage, shader) != null) {
                prog.infoLog = "More than one " + shader.stage.name().toLowerCase(Locale.ROOT) + " shader is attached";
                return;
            }
        }
        final ShaderObject cs = stages.get(ShaderType.COMPUTE);
        if (cs != null) {
            if (stages.size() != 1) {
                prog.infoLog = "Compute and graphics shaders cannot be linked in the same program";
                return;
            }
            linkComputeProgram(program, prog, cs);
            return;
        }
        final ShaderObject vs = stages.get(ShaderType.VERTEX);
        final ShaderObject fs = stages.get(ShaderType.FRAGMENT);
        final ShaderObject gs = stages.get(ShaderType.GEOMETRY);
        final ShaderObject control = stages.get(ShaderType.TESSELATION_CONTROL);
        final ShaderObject evaluation = stages.get(ShaderType.TESSELATION_EVAL);

        final boolean vertexBad = vs == null || vs.compiledSource == null;
        final boolean fragmentBad = fs == null || fs.compiledSource == null;
        if (vertexBad || fragmentBad) {
            prog.infoLog = !fragmentBad ? stageLinkError("Vertex", vs) : !vertexBad ? stageLinkError("Fragment", fs) : stageLinkError("Vertex", vs) + "; " + stageLinkError("Fragment", fs);
            return;
        }

        if (control != null && evaluation == null) {
            prog.infoLog = "Tessellation control requires an evaluation shader";
            return;
        }

        final Map<String, int[]> defaults = new LinkedHashMap<>();
        for (ShaderObject stage : stages.values()) {
            if (stage.compiledSource == null) {
                prog.infoLog = stageLinkError(stage.stage.name(), stage);
                return;
            }
            final String conflict = UniformDefaults.mergeOrConflict(defaults, stage.compiledSource.uniformDefaults());
            if (conflict != null) {
                prog.infoLog = conflict;
                LOG.error("Program {}: {}. Rejecting link.", program, conflict);
                return;
            }
        }

        prog.uniformDefaults = defaults;
        boolean depthMinimum = gs == null && evaluation == null
            && fs.graphicsBindingMap.rwStorageTextureGlSlots().length == 1
            && fs.compiledOriginalSource.contains("imageAtomicMin");
        if (gs != null || evaluation != null || depthMinimum || VertexStorage.writes(vs.spirv, vs.graphicsBindingMap)) {
            linkGeometryProgram(program, prog, vs, control, evaluation, gs, fs, depthMinimum);
            return;
        }
        try {
            String drawUniform = device.hasShaderDrawParameters() && !vs.reflection.uboMembers().isEmpty()
                ? VertexDrawParameters.uniformName(vs.compiledOriginalSource) : null;
            prog.drawParametersOffset = ProgramLinker.applyUboMembers(prog, vs.reflection, ShaderType.VERTEX,
                drawUniform, vs.compiledSource.boolUniforms());
            ProgramLinker.applyUboMembers(prog, fs.reflection, ShaderType.FRAGMENT, null, fs.compiledSource.boolUniforms());
            ProgramLinker.applyBlockMembers(prog, vs.reflection);
            ProgramLinker.applyBlockMembers(prog, fs.reflection);
        } catch (UniformDeclarationConflict conflict) {
            failUniformLink(program, prog, conflict);
            return;
        }

        prog.vertexSpirv = prog.vertex.spirv = copyBuffer(vs.spirv);
        prog.fragmentSpirv = prog.fragment.spirv = copyBuffer(fs.spirv);
        prog.vertex.applyReflection(vs.reflection);
        prog.fragment.applyReflection(fs.reflection);
        prog.vertexSource = vs.compiledSource.source();
        prog.fragmentSource = fs.compiledSource.source();
        prog.vertexReflection = vs.reflection;
        prog.maxFragOutputLocation = fs.reflection.maxOutputLocation();
        dumpLinkedSource(program, prog.vertexSource, prog.fragmentSource);

        ProgramLinker.linkVaryings(prog);
        try {
            ProgramLinker.applyAttribLocationsAndInputMask(prog, vs.reflection);
        } catch (IllegalArgumentException conflict) {
            prog.infoLog = conflict.getMessage();
            LOG.error("Program {}: {}", program, prog.infoLog);
            return;
        }
        if (device.supportsDxbc()) {
            prog.vertexSpirv = prog.vertex.spirv = D3DVertexOutputs.link(prog.vertexSpirv, vs.reflection, prog.fragment);
        }
        prog.vertexInputSetId = internVertexInputSet(prog.vertexInputMask, prog.vertexInputVecSize, prog.vertexInputBaseType);

        prog.vertexResources = prog.vertex.resources;
        prog.fragmentResources = prog.fragment.resources;
        prog.vertexIntegerSamplers = IntegerSampledImages.bindings(prog.vertexSpirv);
        prog.fragmentIntegerSamplers = IntegerSampledImages.bindings(prog.fragmentSpirv);
        prog.vertexGraphicsBindingMap = vs.graphicsBindingMap;
        prog.fragmentGraphicsBindingMap = fs.graphicsBindingMap;
        if (device.supportsDxbc()) {
            prog.vertexLengths = StorageArrayLengths.graphics(prog.vertexSpirv, vs.graphicsBindingMap, prog.vertexResources.numSamplers());
            prog.fragmentLengths = StorageArrayLengths.graphics(prog.fragmentSpirv, fs.graphicsBindingMap, prog.fragmentResources.numSamplers());
        }
        prog.vertexBlocks = Stage.link(vs.graphicsBindingMap.blocks());
        prog.fragmentBlocks = Stage.link(fs.graphicsBindingMap.blocks());
        prog.vertexSamplerNames = prog.vertex.samplerNames;
        prog.fragmentSamplerNames = prog.fragment.samplerNames;
        prog.allSamplerNames.clear();
        prog.allImageNames.clear();
        prog.hasReadMovedSamplers = false;
        ProgramLinker.applyStageImages(prog, vs.reflection, ShaderType.VERTEX);
        ProgramLinker.applyStageImages(prog, fs.reflection, ShaderType.FRAGMENT);
        prog.imageTextureUnits.clear();
        LOG.debug("Program {} resources: VS={} FS={} vsSamplers={} fsSamplers={}", program,
            prog.vertexResources, prog.fragmentResources, prog.vertexSamplerNames, prog.fragmentSamplerNames);
        if (prog.vertexGraphicsBindingMap.rwStorageTextureGlSlots().length > 0
            || prog.fragmentGraphicsBindingMap.rwStorageTextureGlSlots().length > 0) {
            LOG.error("Program {} has a graphics-stage RW storage image (SDL_GPU unsupported); ensure RwImageStoreExtractor stripped it. Rejecting link.", program);
            prog.infoLog = "graphics-stage RW storage image present";
            return;
        }
        String linkError = applyGraphicsBindings(prog, prog.vertexSource, vs.reflection, prog.vertexGraphicsBindingMap, prog.vertexBlocks);
        if (linkError == null)
            linkError = applyGraphicsBindings(prog, prog.fragmentSource, fs.reflection, prog.fragmentGraphicsBindingMap, prog.fragmentBlocks);
        if (linkError == null)
            linkError = slotBudgetError("vertex", prog.vertexResources, prog.vertexImageIsMovedSampler, prog.vertexIntegerSamplers);
        if (linkError == null)
            linkError = slotBudgetError("fragment", prog.fragmentResources, prog.fragmentImageIsMovedSampler, prog.fragmentIntegerSamplers);
        if (linkError == null) linkError = prog.vertexBlocks.sizeError();
        if (linkError == null) linkError = prog.fragmentBlocks.sizeError();
        if (linkError == null) linkError = prog.uniformBlocks.resolve(prog);
        if (linkError == null) linkError = linkUniformDeclarations(prog, vs, fs);
        if (linkError != null) {
            LOG.error("Program {}: {}. Rejecting link.", program, linkError);
            prog.infoLog = linkError;
            return;
        }

        ProgramLinker.registerExtraNames(prog, vs.reflection);
        ProgramLinker.registerExtraNames(prog, fs.reflection);

        ProgramLinker.registerOpaqueLocations(prog);
        BufferSampler.link(prog);

        prog.buildUniformSlotArrays();
        prog.advancedD3DTextures = device.supportsDxbc() && (DxbcCrossCompile.requiresAdvancedTextures(prog.vertexSpirv)
            || DxbcCrossCompile.requiresAdvancedTextures(prog.fragmentSpirv));
        prog.linked = true;
        prog.infoLog = "";
    }

    private String linkUniformDeclarations(ProgramObject prog, ShaderObject... stages) {
        if (prog.vertexWriteReplay != null) {
            try {
                final String error = prog.vertexWriteReplay.linkUniforms(this, prog);
                if (error != null) return error;
            } catch (UniformDeclarationConflict conflict) {
                return conflict.getMessage();
            }
        }
        var structures = new HashMap<String, String>();
        var opaque = new HashMap<String, String>();
        for (var stage : stages) {
            if (stage == null) continue;
            var reflection = prog.stages[stage.stage.ordinal()].reflection;
            for (var declaration : reflection.declarations()) {
                String name = declaration.name();
                String type = declaration.type();
                if (declaration.structure()) {
                    // Shaderc lowers booleans to uint even in fields the current stage does not read.
                    String prefix = name + ".";
                    var flags = stage.compiledSource.boolUniforms().stream().filter(field -> field.startsWith(prefix)).sorted().toList();
                    if (!flags.isEmpty()) type += flags;
                } else {
                    if (declaration.singleElementArray()) type += "[1]";
                    String root = opaqueUniform(name);
                    if (!root.equals(name)) {
                        for (int size : reflection.opaqueDimensions(root)) type += "[" + size + "]";
                        name = root;
                    }
                    int location = prog.nameToLocation.getInt(name);
                    if (location >= 0 && (prog.locationToMemberInfo.containsKey(location) || prog.anyBlockMemberInfo(location) != null))
                        return "Uniform '" + GlslVulkanPreprocess.sourceName(name) + "' is also declared as " + type;
                    String base = LinkedProgram.splitOpaqueBase(name);
                    if (base != null) name = base;
                }
                String previous = (declaration.structure() ? structures : opaque).putIfAbsent(name, type);
                if (previous != null && !previous.equals(type))
                    return "Uniform '" + GlslVulkanPreprocess.sourceName(name) + "' has conflicting declarations: " + previous + " versus " + type;
            }
        }
        return null;
    }

    private void linkGeometryProgram(int program, ProgramObject prog, ShaderObject vs, ShaderObject control,
                                     ShaderObject evaluation, ShaderObject gs, ShaderObject fs, boolean depthMinimum) {
        try {
            prog.vertex.spirv = copyBuffer(vs.spirv);
            ProgramLinker.applyAttribLocationsAndInputMask(prog, vs.reflection);
            memFree(prog.vertex.spirv);
            prog.vertex.spirv = null;
            prog.vertex.applyReflection(vs.reflection);
            for (ShaderObject stage : new ShaderObject[]{control, evaluation, gs}) {
                if (stage == null) continue;
                prog.stages[stage.stage.ordinal()].applyReflection(
                    SpirvReflector.reflectStage(stage.spirv, stage.stage, DEFAULT_UBO_BINDING));
            }
            prog.vertexInputSetId = internVertexInputSet(prog.vertexInputMask, prog.vertexInputVecSize, prog.vertexInputBaseType);
            String vertexSource = vs.compiledOriginalSource;
            String geometrySource = gs == null ? null : gs.compiledOriginalSource;
            String fragmentSource = preprocessed(fs.compiledOriginalSource, fs.stage.id);
            var minimum = depthMinimum ? FragmentDepthMinimum.split(fragmentSource) : null;
            if (depthMinimum && minimum == null)
                throw new IllegalArgumentException("Unsupported fragment image atomic reduction");
            var bindings = geometryBindings(gs, fs);
            int[] vertexSlots = freeStorageBindings(new IntOpenHashSet(vs.graphicsBindingMap.roSsboGlSlots()), 3, "Vertex compute");
            var vertexBindings = new GeometryVertexCompiler.Bindings(0, vertexSlots[0], 0, vertexSlots[1], 0, vertexSlots[2]);
            TessellationShaderCompiler.Bindings patchBindings = null;
            TessellationShaderCompiler.Plan tessellation = null;
            if (evaluation != null) {
                var used = new IntOpenHashSet();
                if (control != null) collectStorageBindings(control, used);
                collectStorageBindings(evaluation, used);
                int[] slots = freeStorageBindings(used, 4, "Tessellation compute");
                patchBindings = new TessellationShaderCompiler.Bindings(slots[0], slots[1], slots[2], slots[3]);
                tessellation = TessellationShaderCompiler.compile(vertexSource, control == null ? null : control.compiledOriginalSource,
                    evaluation.compiledOriginalSource, geometrySource, fragmentSource, patchBindings, bindings);
            }
            prog.geometry = new GeometryProgram(this, prog, vertexSource, geometrySource,
                minimum == null ? fragmentSource : minimum.colorSource(), bindings,
                vertexBindings, tessellation, patchBindings, minimum);
            prog.vertexSource = vertexSource;
            prog.vertexReflection = vs.reflection;
            prog.fragmentSource = fragmentSource;
            final ProgramObject raster = getProgram(prog.geometry.rasterProgram());
            prog.fragment.applyReflection(minimum == null ? raster.fragment.reflection : fs.reflection);
            prog.maxFragOutputLocation = raster.maxFragOutputLocation;
            mergeGeometryUniforms(prog, getProgram(prog.geometry.vertexComputeProgram()), false);
            if (control != null) mergeGeometryUniforms(prog, getProgram(prog.geometry.controlProgram()), false);
            if (evaluation != null) mergeGeometryUniforms(prog, getProgram(prog.geometry.evaluationProgram()), false);
            if (gs != null) mergeGeometryUniforms(prog, getProgram(prog.geometry.computeProgram()), true);
            mergeGeometryUniforms(prog, raster, prog.geometry.vertexOnly());
            if (minimum != null) {
                mergeGeometryUniforms(prog, getProgram(prog.geometry.minimumProgram()), false);
                String image = prog.geometry.minimumImage();
                prog.allImageNames.add(image);
                ProgramLinker.ensureLocation(prog, image);
            }
            String blockError = prog.uniformBlocks.resolve(prog);
            if (blockError == null) blockError = linkUniformDeclarations(prog, vs, control, evaluation, gs, fs);
            if (blockError != null) throw new IllegalArgumentException(blockError);
            prog.buildUniformSlotArrays();
            prog.geometry.linkUniforms();
            if (!prog.allImageNames.isEmpty() || !prog.allSamplerNames.isEmpty()) {
                for (ShaderObject stage : new ShaderObject[]{vs, control, evaluation, gs}) {
                    if (stage != null) prog.geometry.linkOpaqueBindings(preprocessed(stage.compiledOriginalSource, stage.stage.id),
                        prog.stages[stage.stage.ordinal()].reflection);
                }
                prog.geometry.linkOpaqueBindings(fragmentSource, prog.fragment.reflection);
            }
            prog.linked = true;
            prog.infoLog = "";
        } catch (RuntimeException failure) {
            prog.infoLog = "Geometry program link failed: " + failure.getMessage();
            LOG.error("Program {}: {}", program, prog.infoLog, failure);
        }
    }

    private static void collectStorageBindings(ShaderObject stage, IntOpenHashSet used) {
        boolean reflected = SpirvReflector.withSpvc(stage.spirv, false, (compiler, resources, stack) -> {
            SpirvReflector.forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_STORAGE_BUFFER, stack, (i, resource) ->
                used.add(Spvc.spvc_compiler_get_decoration(compiler, resource.id(), Spv.SpvDecorationBinding)));
            return true;
        });
        if (!reflected) throw new IllegalArgumentException("SSBO reflection failed for " + stage.stage);
    }

    private static GeometryShaderCompiler.Bindings geometryBindings(ShaderObject gs, ShaderObject fs) {
        var used = new IntOpenHashSet();
        if (gs != null) collectStorageBindings(gs, used);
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

    private static void mergeGeometryUniforms(ProgramObject owner, ProgramObject stage, boolean hasDispatchUniforms) {
        owner.uniformBlocks.include(stage.uniformBlocks);
        for (var it = FastutilIterators.fastIterator(stage.nameToLocation); it.hasNext();) {
            var entry = it.next();
            String name = entry.getKey();
            if (hasDispatchUniforms && owner.geometry.isDispatchUniform(name)) continue;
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
            owner.fragmentUboSize = owner.fragment.uboSize = Math.addExact(offset, (info.size() + 15) & ~15);
            owner.locationToMemberInfo.put(location, aggregate);
            owner.fragmentMemberInfo.put(location, aggregate);
        }
    }

    public synchronized void releaseProgramFinal(int program) {
        final ProgramObject prog = getProgram(program);
        if (prog == null) return;
        setProgram(program, null);
        for (int i = 0; i < prog.attachedShaders.size(); i++) releaseShaderAttachment(prog.attachedShaders.getInt(i));
        prog.attachedShaders.clear();
        releaseProgramGpuResources(prog);
    }

    public synchronized void shutdown() {
        for (ProgramObject retired : retiredExecutables) releaseProgramGpuResources(retired);
        retiredExecutables.clear();
        for (int id = 1; id < programObjects.length; id++) {
            if (programObjects[id] != null) releaseProgramFinal(id);
        }
        for (int id : shaderObjects.keySet().toIntArray()) freeShader(id, shaderObjects.get(id));
    }

    public static UniformMemberInfo getMemberInfo(ProgramObject prog, int location, boolean vertex) {
        if (vertex) {
            final UniformMemberInfo vi = prog.vertexMemberInfo.get(location);
            if (vi != null) return vi;
        } else {
            final UniformMemberInfo fi = prog.secondUniformStage().memberInfo.get(location);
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

    public record UniformEntry(String name, int glType, int arrayLen) {}

    public static final class ComputeAliasVariant {
        public final int[] imageBySampler;
        public final int[] formatByImage;
        public long pipeline;
        public int computeIntegerSamplers;
        public int computeSignedIntegerSamplers;
        public int[] computeSamplerTargets = ProgramObject.EMPTY_UNITS;
        public ComputeBindingMap bindingMap = ComputeBindingMap.EMPTY;

        ComputeAliasVariant(int[] imageBySampler, int samplers, int[] formatByImage, int images) {
            this.imageBySampler = Arrays.copyOf(imageBySampler, samplers);
            this.formatByImage = Arrays.copyOf(formatByImage, images);
        }

        boolean matches(int[] imageBySampler, int samplers, int[] formatByImage, int images) {
            return Arrays.equals(this.imageBySampler, 0, this.imageBySampler.length, imageBySampler, 0, samplers)
                && Arrays.equals(this.formatByImage, 0, this.formatByImage.length, formatByImage, 0, images);
        }
    }

    public static final class ProgramObject extends LinkedProgram {
        public BufferSampler[][] bufferSamplers;
        private final IntArrayList attachedShaders = new IntArrayList();
        public volatile List<UniformEntry> uniformEntries;
        private int linkCount;

        public int linkGeneration() {
            return linkCount;
        }

        /** Total context bindings for this GL name, including contexts still using a previous executable. */
        private int nameBindings;
        private int executableBindings;
        public GeometryProgram geometry;
        private String computeSource = "";
        private IntOpenHashSet computeAliasWarned;
        public final List<ComputeAliasVariant> computeAliasVariants = new ObjectArrayList<>(0);
        public ComputeBindingMap computeBindingMap = ComputeBindingMap.EMPTY;
        public boolean emulateWorkgroupCount;
        public int[] computeSamplerTargets = EMPTY_UNITS;
        public ComputeImageAccess computeImageAccess;
        private Object2LongOpenHashMap<List<ComputeImageAccess.Alias>> computeAliasPipelines;
        private LinkedHashMap<StoragePipelineKey, Long> storageAliasPipelines;
        private StorageArrayLengths computeLengths = StorageArrayLengths.NONE;
        private StorageArrayLengths vertexLengths = StorageArrayLengths.NONE;
        private StorageArrayLengths fragmentLengths = StorageArrayLengths.NONE;
        private Object2LongOpenHashMap<StorageShaderKey> storageLengthShaders;

        public int graphicsLengthSlots() { return vertexLengths.slots() | fragmentLengths.slots(); }
        public int computeLengthSlots() { return computeLengths.slots(); }

        public GraphicsBindingMap vertexGraphicsBindingMap = GraphicsBindingMap.EMPTY;
        public GraphicsBindingMap fragmentGraphicsBindingMap = GraphicsBindingMap.EMPTY;
        public ResourceCounts computeResources = ResourceCounts.EMPTY;
        public ResourceCounts fragmentResources = ResourceCounts.EMPTY;
        public ResourceCounts vertexResources = ResourceCounts.EMPTY;
        public final UniformBlockBindings uniformBlocks = new UniformBlockBindings();
        public Stage vertexBlocks = Stage.EMPTY;
        public Stage fragmentBlocks = Stage.EMPTY;
        public int drawParametersOffset = -1;
        public volatile boolean deletePending;
        public String vertexSource = "";
        public int maxFragOutputLocation = -1;
        public StageReflection vertexReflection = StageReflection.EMPTY;
        public final Long2ObjectOpenHashMap<VertexVariant> vertexVariants = new Long2ObjectOpenHashMap<>();
        public final LongOpenHashSet vertexVariantFailed = new LongOpenHashSet();
        public String fragmentSource = "";
        private final Long2ObjectOpenHashMap<LogicOpVariant> fragmentVariants = new Long2ObjectOpenHashMap<>();

        public int[] vertexSamplerUnits = EMPTY_UNITS;
        public int[] fragmentSamplerUnits = EMPTY_UNITS;
        public int[] vertexMovedSamplerUnits = EMPTY_UNITS;
        public int[] fragmentMovedSamplerUnits = EMPTY_UNITS;
        public boolean samplerUnitsDirty = true;
        public int samplerUnitsGeneration;

        Map<String, int[]> uniformDefaults = Map.of();

        public int vertexInputSetId;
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

        public boolean hasFlatFragmentInputs() {
            return (geometry == null || geometry.vertexOnly()) && fragment.reflection.hasFlatInputs();
        }

        public ProgramObject() {
            super(ContextState.MAX_VERTEX_ATTRIBS);
        }
    }
}

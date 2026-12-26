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
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.Edit;
import com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO;
import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.glsm.shader.UniformDefaults;
import com.gtnewhorizons.angelica.glsm.texture.StorageImageReads;
import com.gtnewhorizons.angelica.glsm.threading.AngelicaWorkers;
import com.gtnewhorizons.angelica.sdlgpu.SDLGPUGate;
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
import it.unimi.dsi.fastutil.booleans.BooleanArrayList;
import it.unimi.dsi.fastutil.ints.AbstractIntComparator;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntArrays;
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
import org.lwjgl.opengl.GL30;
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
import java.util.Collections;
import java.util.HashSet;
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

/** Compiles GLSL for SDL backends and tracks GL shader and program names. */
public final class ShaderManager {

    private static final Logger LOG = LogManager.getLogger("Actinium-SDLGPU");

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

    private static PrewarmTransformResult transform(String source, int headerLen, GLSLParser.Translation_unitContext tree, int glShaderType, String debugName, PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass) {
        final String body = source.substring(headerLen);
        final ShaderIndex index = new ShaderIndex(tree, body);
        final List<Edit> edits = new ObjectArrayList<>();
        if (isGraphics(glShaderType)) {
            PerFrameBlockInjector.collectEdits(index, perFrame, perPass, edits);
        }
        final GlslVulkanPreprocess.Metadata meta = GlslVulkanPreprocess.collectEdits(index, glShaderType, debugName, true, edits);
        if (glShaderType == GL20.GL_VERTEX_SHADER) {
            // At the same insertion point, gl_PerVertex must precede precise gl_Position.
            ClipDistanceDeclaration.collectEdits(index, edits);
            if (!ClipZRemap.collectEdits(tree, edits)) {
                LOG.warn("No main() found in vertex shader '{}'; its clip-space depth stays in OpenGL's -1..1 range", debugName);
            }
        }
        final List<TextureDeclarations.Declaration> textureDeclarations = TextureDeclarations.collect(index);
        final Set<String> strippedSamplers = SamplerStripper.collectEdits(index, textureDeclarations, edits);
        final boolean compute = glShaderType == GL43.GL_COMPUTE_SHADER;
        final boolean movedSamplers = (compute || isGraphics(glShaderType))
            && SamplerOverflow.collectEdits(index, textureDeclarations, strippedSamplers, compute, debugName, edits);
        if (glShaderType == GL20.GL_FRAGMENT_SHADER) {
            DerivativeHoisting.collectEdits(index, edits);
        }
        final boolean needsSamplerless = meta.needsSamplerless() || movedSamplers;
        if (headerLen == 0) {
            if (movedSamplers && !meta.needsSamplerless()) GlslVulkanPreprocess.addSamplerlessExtension(index, edits);
            return new PrewarmTransformResult(GlslVulkanPreprocess.applyEdits(source, edits), meta);
        }
        if (edits.isEmpty() && !needsSamplerless) {
            return new PrewarmTransformResult(source, meta);
        }
        String header = source.substring(0, headerLen);
        if (needsSamplerless) {
            final int nl = header.indexOf('\n');
            header = header.substring(0, nl) + "\n" + GlslVulkanPreprocess.SAMPLERLESS_EXTENSION + header.substring(nl);
        }
        return new PrewarmTransformResult(header + GlslVulkanPreprocess.applyEdits(body, edits), meta);
    }

    private record SourceKey(String source, int glShaderType, PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass,
                             boolean precisePosition, boolean positionChain) {
        SourceKey(String source, int glShaderType, PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass, boolean positionChain) {
            this(source, glShaderType, perFrame, perPass, glShaderType == GL20.GL_VERTEX_SHADER && BackendOptions.precisePosition(), positionChain);
        }
    }
    private static final int PREWARM_CACHE_MAX = 256;
    private static final Object2ObjectLinkedOpenHashMap<SourceKey, ShaderStageSerializer.Stage> PREWARM_CACHE = new Object2ObjectLinkedOpenHashMap<>();

    private static final int TRANSFORM_CACHE_MAX = 256;
    private static final Object2ObjectLinkedOpenHashMap<SourceKey, PrewarmTransformResult> TRANSFORM_CACHE = new Object2ObjectLinkedOpenHashMap<>();

    public static void clearPrewarmCache() {
        synchronized (PREWARM_CACHE) { PREWARM_CACHE.clear(); }
        synchronized (TRANSFORM_CACHE) { TRANSFORM_CACHE.clear(); }
    }

    static ShaderDiskCache.Key stageKey(String source, int glShaderType, boolean positionChain) {
        final String namespace = glShaderType == GL20.GL_FRAGMENT_SHADER ? "sdl-stage-v3" : "sdl-stage-v2";
        final ShaderDiskCache.Key key = ShaderDiskCache.key(namespace).str(SpirvCompiler.toolchainId()).str(CrossCompileUtil.spvcId())
            .str(source).i(glShaderType);
        return glShaderType == GL20.GL_VERTEX_SHADER ? key.b(positionChain) : key;
    }

    static ShaderDiskCache.Key prewarmKey(String source, int glShaderType, PerFrameUniformBlock perFrame,
                                          PerFrameUniformBlock perPass, boolean positionChain) {
        final String namespace = glShaderType == GL20.GL_FRAGMENT_SHADER ? "sdl-prewarm-v3" : "sdl-prewarm-v2";
        final ShaderDiskCache.Key key = ShaderDiskCache.key(namespace).str(SpirvCompiler.toolchainId()).str(CrossCompileUtil.spvcId());
        appendTransformInputs(key, source, glShaderType, perFrame, perPass);
        return glShaderType == GL20.GL_VERTEX_SHADER ? key.b(positionChain) : key;
    }

    static ShaderDiskCache.Key transformDiskKey(String source, int glShaderType, PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass) {
        final String namespace = switch (glShaderType) {
            case GL20.GL_VERTEX_SHADER -> "sdl-vertex-transform-v3";
            case GL43.GL_COMPUTE_SHADER -> "sdl-compute-transform-v3";
            default -> "sdl-transform-v2";
        };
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

    private static boolean positionChain(Device device, int glShaderType) {
        return glShaderType == GL20.GL_VERTEX_SHADER && BackendOptions.precisePosition() && device.isVulkan();
    }

    // Remapping and reflection record word offsets that must include the new decorations.
    private static SpirvCompiler.Result chainPosition(SpirvCompiler.Result result, boolean positionChain) {
        if (!positionChain || result.spirv() == null) return result;
        return new SpirvCompiler.Result(PrecisePositionChain.apply(result.spirv()), result.error(), result.dumpPath());
    }

    private static boolean isGraphics(int glShaderType) {
        return glShaderType == GL20.GL_VERTEX_SHADER || glShaderType == GL20.GL_FRAGMENT_SHADER;
    }

    private static ShaderStageSerializer.Stage loadStage(ShaderDiskCache.Key key) {
        final byte[] payload = ShaderDiskCache.get(key);
        return payload == null ? null : ShaderStageSerializer.decode(payload);
    }

    private static PrewarmTransformResult loadTransform(ShaderDiskCache.Key key) {
        final byte[] payload = ShaderDiskCache.get(key);
        return payload == null ? null : ShaderStageSerializer.decodeTransform(payload);
    }

    private static void warnSeparateSamplerOnHit(StageReflection reflection, int glShaderType) {
        if (!reflection.extraUniformNames().isEmpty()) {
            warnSeparateSampler(glShaderType == GL20.GL_VERTEX_SHADER ? "vertex" : "fragment");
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

        final boolean positionChain = positionChain(device, obj.type);
        final PerFrameUniformBlock perFrame = GLSMHooks.perFrameUniformBlock;
        final PerFrameUniformBlock perPass = GLSMHooks.perPassUniformBlock;
        final SourceKey transformKey = new SourceKey(raw, obj.type, perFrame, perPass, positionChain);
        final ShaderStageSerializer.Stage hit;
        synchronized (PREWARM_CACHE) {
            hit = PREWARM_CACHE.getAndMoveToFirst(transformKey);
        }
        if (hit != null) {
            final Set<String> explicit = new ObjectOpenHashSet<>();
            for (VsInput input : hit.reflection().vsInputs()) if (input.explicit()) explicit.add(input.name());
            obj.pending = new PrewarmTransformResult(hit.source(), hit.boolUniforms(), hit.uniformDefaults(), explicit);
            UniformDefaults.warnNotEvaluated(LOG, shader, hit.uniformDefaults());
            final SpirvCompiler.Result result = new SpirvCompiler.Result(ShaderCacheIO.toNative(hit.spirv()), null, null);
            obj.spirvFuture = CompletableFuture.completedFuture(new AsyncCompile(result, hit.bindingMap(), hit.reflection()));
            return;
        }

        PrewarmTransformResult transformed;
        synchronized (TRANSFORM_CACHE) {
            transformed = TRANSFORM_CACHE.getAndMoveToFirst(transformKey);
        }
        if (transformed == null) {
            final ShaderDiskCache.Key diskKey = ShaderDiskCache.isEnabled() ? transformDiskKey(raw, obj.type, perFrame, perPass) : null;
            if (diskKey != null) transformed = loadTransform(diskKey);
            if (transformed == null) {
                transformed = transformOrNull(raw, obj.type, "shader" + shader, perFrame, perPass);
                if (transformed == null) transformed = new PrewarmTransformResult(raw, Set.of(), Map.of(), Set.of());
                else if (diskKey != null) ShaderDiskCache.put(diskKey, ShaderStageSerializer.encodeTransform(transformed));
            }
            ShaderCacheIO.lruPut(TRANSFORM_CACHE, transformKey, transformed, TRANSFORM_CACHE_MAX);
        }
        obj.pending = transformed;
        UniformDefaults.warnNotEvaluated(LOG, shader, transformed.uniformDefaults());

        final int shaderKind = shaderKindFor(obj);
        final int glType = obj.type;
        final String finalSrc = transformed.source();
        final Set<String> explicitInputs = transformed.explicitVsInputs();
        final QueuedCompile compile = new QueuedCompile(() -> compileStageAsync(finalSrc, shaderKind, glType, shader, explicitInputs, positionChain));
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

    private static AsyncCompile compileStageAsync(String src, int shaderKind, int glType, int shader, Set<String> explicitInputs, boolean positionChain) {
        final boolean graphics = isGraphics(glType);
        final ShaderDiskCache.Key diskKey = graphics && ShaderDiskCache.isEnabled() ? stageKey(src, glType, positionChain) : null;
        if (diskKey != null) {
            final ShaderStageSerializer.Stage d = loadStage(diskKey);
            if (d != null) {
                warnSeparateSamplerOnHit(d.reflection(), glType);
                return new AsyncCompile(new SpirvCompiler.Result(ShaderCacheIO.toNative(d.spirv()), null, null), d.bindingMap(), d.reflection());
            }
        }
        final SpirvCompiler.Result r = chainPosition(SpirvCompiler.compile(src, shaderKind, "shader" + shader, SpirvCompiler.Options.vulkanForced460Core(), diskKey == null), positionChain);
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

    private static int shaderKindFor(ShaderObject obj) {
        return shaderKindFor(obj.type);
    }

    static int shaderKindFor(int glShaderType) {
        if (glShaderType == GL20.GL_VERTEX_SHADER) return Shaderc.shaderc_vertex_shader;
        if (glShaderType == GL32.GL_GEOMETRY_SHADER) return Shaderc.shaderc_geometry_shader;
        if (glShaderType == GL43.GL_COMPUTE_SHADER) return Shaderc.shaderc_compute_shader;
        return Shaderc.shaderc_fragment_shader;
    }

    public record PrewarmTransformResult(String source, Set<String> boolUniforms, Map<String, int[]> uniformDefaults,
                                         Set<String> explicitVsInputs) {
        private PrewarmTransformResult(String source, GlslVulkanPreprocess.Metadata meta) {
            this(source, meta.boolUniforms(), meta.uniformDefaults(), meta.explicitVsInputs());
        }
    }

    public static PrewarmTransformResult applyPrewarmTransformsFull(String transformedSource, int glShaderType, PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass) {
        final PrewarmTransformResult r = transformOrNull(transformedSource, glShaderType, "prewarm", perFrame, perPass);
        return r != null ? r : new PrewarmTransformResult(transformedSource, Set.of(), Map.of(), Set.of());
    }

    private static PrewarmTransformResult transformOrNull(String transformedSource, int glShaderType, String debugName, PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass) {
        final String source = preprocessed(transformedSource, glShaderType);
        final GLSLParser.Translation_unitContext root;
        try {
            root = GlslTransformUtils.parseFullQuiet(source);
        } catch (Exception e) {
            LOG.warn("glsl-transformation-lib parse failed for '{}': {}", debugName, e.getMessage());
            return null;
        }
        return transform(source, 0, root, glShaderType, debugName, perFrame, perPass);
    }

    static String preprocessed(String source, int glShaderType) {
        final String preprocessed = SpirvCompiler.preprocess(source, shaderKindFor(glShaderType), "transform", SpirvCompiler.Options.vulkanForced460Core());
        return preprocessed != null ? preprocessed : source;
    }

    public static PrewarmTransformResult applyPrewarmTransformsFull(String finalSource, GLSLParser.Translation_unitContext bodyTree, int headerLen, int glShaderType, PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass) {
        return transform(finalSource, headerLen, bodyTree, glShaderType, "prewarm", perFrame, perPass);
    }

    private static void applyStageImages(ProgramObject prog, StageReflection stage, boolean vertex) {
        final List<String> reflected = stage.storageImageNames();
        final List<String> names = new ObjectArrayList<>(reflected.size());
        final boolean[] moved = new boolean[reflected.size()];
        final boolean[] read = new boolean[reflected.size()];
        for (int i = 0; i < reflected.size(); i++) {
            final String name = reflected.get(i);
            if (SamplerOverflow.isMoved(name)) {
                final String original = SamplerOverflow.originalName(name);
                names.add(original);
                moved[i] = true;
                read[i] = !stage.unusedSamplerNames().contains(name);
                prog.hasReadMovedSamplers |= read[i];
                prog.allSamplerNames.add(original);
            } else {
                names.add(name);
                prog.allImageNames.add(name);
            }
        }
        if (vertex) {
            prog.vertexImageNames = names;
            prog.vertexImageIsMovedSampler = moved;
            prog.vertexMovedSamplerRead = read;
        } else {
            prog.fragmentImageNames = names;
            prog.fragmentImageIsMovedSampler = moved;
            prog.fragmentMovedSamplerRead = read;
        }
    }

    public static void prewarmSpirv(String transformedSource, int glShaderType) {
        prewarmSpirv(transformedSource, null, 0, glShaderType);
    }

    public static void prewarmSpirv(String transformedSource, GLSLParser.Translation_unitContext bodyTree, int headerLen, int glShaderType) {
        if (glShaderType != GL20.GL_VERTEX_SHADER && glShaderType != GL20.GL_FRAGMENT_SHADER
            && glShaderType != GL43.GL_COMPUTE_SHADER && glShaderType != GL32.GL_GEOMETRY_SHADER) {
            return;
        }

        final PerFrameUniformBlock perFrame = GLSMHooks.perFrameUniformBlock;
        final PerFrameUniformBlock perPass = GLSMHooks.perPassUniformBlock;
        final boolean positionChain = positionChain(SDLGPUGate.device(), glShaderType);
        final SourceKey key = new SourceKey(transformedSource, glShaderType, perFrame, perPass, positionChain);
        synchronized (PREWARM_CACHE) {
            if (PREWARM_CACHE.containsKey(key)) return;
        }

        final boolean graphics = isGraphics(glShaderType);
        final ShaderDiskCache.Key diskKey = ShaderDiskCache.isEnabled() ? prewarmKey(transformedSource, glShaderType, perFrame, perPass, positionChain) : null;
        if (diskKey != null) {
            final ShaderStageSerializer.Stage d = loadStage(diskKey);
            if (d != null) {
                if (graphics) warnSeparateSamplerOnHit(d.reflection(), glShaderType);
                final var stage = graphics ? d : new ShaderStageSerializer.Stage(d.spirv(), StageReflection.EMPTY,
                    GraphicsBindingMap.EMPTY, d.boolUniforms(), d.uniformDefaults(), d.source());
                ShaderCacheIO.lruPut(PREWARM_CACHE, key, stage, PREWARM_CACHE_MAX);
                return;
            }
        }

        final PrewarmTransformResult pre = bodyTree != null
            ? applyPrewarmTransformsFull(transformedSource, bodyTree, headerLen, glShaderType, perFrame, perPass)
            : applyPrewarmTransformsFull(transformedSource, glShaderType, perFrame, perPass);

        final SpirvCompiler.Result r = chainPosition(SpirvCompiler.compile(pre.source(), shaderKindFor(glShaderType), "prewarm", SpirvCompiler.Options.vulkanForced460Core(), diskKey == null), positionChain);
        if (r.spirv() == null) return;

        try {
            final GraphicsBindingMap graphicsBindingMap = graphics ? remapSpirvForSDLGPU(r.spirv(), glShaderType) : GraphicsBindingMap.EMPTY;
            final StageReflection reflection = graphics ? reflectStage(r.spirv(), glShaderType == GL20.GL_VERTEX_SHADER, pre.explicitVsInputs()) : StageReflection.EMPTY;

            final var stage = new ShaderStageSerializer.Stage(ShaderCacheIO.toHeap(r.spirv()), reflection, graphicsBindingMap,
                pre.boolUniforms(), pre.uniformDefaults(), pre.source());
            ShaderCacheIO.lruPut(PREWARM_CACHE, key, stage, PREWARM_CACHE_MAX);
            if (diskKey != null && (!graphics || reflection != StageReflection.EMPTY)) {
                ShaderDiskCache.put(diskKey, ShaderStageSerializer.encode(stage));
            }
        } finally {
            memFree(r.spirv());
        }
    }

    private static void applyVaryingMatch(ByteBuffer fragmentSpirv, StageReflection vs, StageReflection fs) {
        if (vs.vsOutputs().isEmpty() || fs.fsInputs().isEmpty() || fragmentSpirv == null) return;
        final Object2IntMap<String> vsOutLocs = new Object2IntOpenHashMap<>(vs.vsOutputs().size() * 2);
        for (VsOutput o : vs.vsOutputs()) vsOutLocs.put(o.name(), o.originalLocation());
        final IntBuffer fsBuf = fragmentSpirv.asIntBuffer();
        for (FsInput fi : fs.fsInputs()) {
            if (!vsOutLocs.containsKey(fi.name())) continue;
            final int vsLoc = vsOutLocs.getInt(fi.name());
            if (vsLoc == fi.originalLocation()) continue;
            if (fsBuf.get(fi.binaryOffset()) != fi.originalLocation()) {
                LOG.error("applyVaryingMatch: SPIR-V binary offset sanity check failed for '{}' (expected {}, got {})", fi.name(), fi.originalLocation(), fsBuf.get(fi.binaryOffset()));
                continue;
            }
            fsBuf.put(fi.binaryOffset(), vsLoc);
        }
    }

    public static ComputeBindingMap remapSpirvForComputeSDLGPU(ByteBuffer spirv) {
        CrossCompileUtil.keepFunctionSignatures(spirv);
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

        final ComputeBindingMap err = withSpvc(spirv, ComputeBindingMap.EMPTY, (compiler, resources, stack) -> {
            int s0 = 0, s1 = 0;
            s0 = collectComputeBindings(resources, compiler, Spvc.SPVC_RESOURCE_TYPE_SAMPLED_IMAGE, idToNewSet, idToNewBinding, samplerSlots, 0, s0, stack, samplerNames);
            final int[] sepSplit = collectComputeStorageSplit(resources, compiler, Spvc.SPVC_RESOURCE_TYPE_SEPARATE_IMAGE, idToNewSet, idToNewBinding, roTex, rwTex, s0, s1, stack, (c, id, st) -> true);
            s0 = sepSplit[0];
            s1 = sepSplit[1];
            final int[] imgSplit = collectComputeStorageSplit(resources, compiler, Spvc.SPVC_RESOURCE_TYPE_STORAGE_IMAGE, idToNewSet, idToNewBinding, roTex, rwTex, s0, s1, stack, (c, id, st) -> Spvc.spvc_compiler_has_decoration(c, id, Spv.SpvDecorationNonWritable));
            s0 = imgSplit[0];
            s1 = imgSplit[1];
            final int[] bufSplit = collectComputeStorageSplit(resources, compiler, Spvc.SPVC_RESOURCE_TYPE_STORAGE_BUFFER, idToNewSet, idToNewBinding, StorageSplitOut.slotsOnly(roBufSlots), StorageSplitOut.slotsOnly(rwBufSlots), s0, s1, stack, CrossCompileUtil::isStorageBufferReadOnly);
            collectComputeUbos(resources, compiler, idToNewSet, idToNewBinding, uboSlots, uboDefault, uboSizes, stack);
            warnOnSeparateSamplers(resources, stack, "compute");
            return null;
        });
        if (err != null) return err;

        if (!idToNewSet.isEmpty()) {
            patchSpirvDecorations(spirv.asIntBuffer(), idToNewSet, idToNewBinding);
        }

        return new ComputeBindingMap(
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
            rwTexTargets.toIntArray());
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

    private static StageReflection reflectStageImpl(long compiler, long resources, MemoryStack stack, boolean isVertex, Set<String> explicitInputs) {
        final int numUBOs = countResourceTypeStatic(resources, Spvc.SPVC_RESOURCE_TYPE_UNIFORM_BUFFER, stack);
        final int[] roRwBuf = CrossCompileUtil.countStorageBuffersSplit(resources, compiler, stack);
        final int[] roRwImg = CrossCompileUtil.countStorageImagesSplit(resources, compiler, stack);
        final int numStorageBuffers = roRwBuf[0] + roRwBuf[1];
        final int numStorageTextures = roRwImg[0] + roRwImg[1];

        final IntArrayList samplerBindings = new IntArrayList();
        final ObjectArrayList<String> samplerNamesRaw = new ObjectArrayList<>();
        collectSamplerEntries(resources, compiler, Spvc.SPVC_RESOURCE_TYPE_SAMPLED_IMAGE, samplerNamesRaw, samplerBindings, stack);
        final int sCount = samplerBindings.size();
        final int[] perm = new int[sCount];
        for (int i = 0; i < sCount; i++) perm[i] = i;
        IntArrays.quickSort(perm, new AbstractIntComparator() {
            @Override
            public int compare(int a, int b) {
                return Integer.compare(samplerBindings.getInt(a), samplerBindings.getInt(b));
            }
        });
        final List<String> samplerNames = new ObjectArrayList<>(sCount);
        final Object[] samplerNamesRawArray = samplerNamesRaw.elements();
        for (int p : perm) samplerNames.add(((String) samplerNamesRawArray[p]));

        final List<String> extraNames = new ObjectArrayList<>();
        collectResourceNames(resources, compiler, Spvc.SPVC_RESOURCE_TYPE_SEPARATE_SAMPLERS, extraNames, stack);

        final IntArrayList storageImageBindings = new IntArrayList();
        final ObjectArrayList<String> storageImageNamesRaw = new ObjectArrayList<>();
        collectSamplerEntries(resources, compiler, Spvc.SPVC_RESOURCE_TYPE_SEPARATE_IMAGE, storageImageNamesRaw, storageImageBindings, stack);
        collectSamplerEntries(resources, compiler, Spvc.SPVC_RESOURCE_TYPE_STORAGE_IMAGE, storageImageNamesRaw, storageImageBindings, stack);
        final int siCount = storageImageBindings.size();
        final int[] siPerm = new int[siCount];
        for (int i = 0; i < siCount; i++) siPerm[i] = i;
        IntArrays.quickSort(siPerm, new AbstractIntComparator() {
            @Override
            public int compare(int a, int b) {
                return Integer.compare(storageImageBindings.getInt(a), storageImageBindings.getInt(b));
            }
        });
        final List<String> storageImageNames = new ObjectArrayList<>(siCount);
        final Object[] storageImageNamesRawArray = storageImageNamesRaw.elements();
        for (int p : siPerm) storageImageNames.add(((String) storageImageNamesRawArray[p]));

        int uboSize = 0;
        final List<UboMember> uboMembers = new ObjectArrayList<>();
        final IntBuffer pOffset = stack.ints(0);
        final IntBuffer pStride = stack.ints(0);
        final PointerBuffer pSize = stack.pointers(0);
        final PointerBuffer pUboList = stack.pointers(0);
        final PointerBuffer pUboCount = stack.pointers(0);
        if (Spvc.spvc_resources_get_resource_list_for_type(resources, Spvc.SPVC_RESOURCE_TYPE_UNIFORM_BUFFER, pUboList, pUboCount) == Spvc.SPVC_SUCCESS) {
            final int uboCount = (int) pUboCount.get(0);
            if (uboCount > 0) {
                final SpvcReflectedResource.Buffer ubos = SpvcReflectedResource.create(pUboList.get(0), uboCount);
                for (int i = 0; i < uboCount; i++) {
                    final SpvcReflectedResource ubo = ubos.get(i);
                    final int uboBinding = Spvc.spvc_compiler_get_decoration(compiler, ubo.id(), Spv.SpvDecorationBinding);
                    if (uboBinding != 0) continue;
                    final long baseTypeHandle = Spvc.spvc_compiler_get_type_handle(compiler, ubo.base_type_id());
                    if (Spvc.spvc_compiler_get_declared_struct_size(compiler, baseTypeHandle, pSize) == Spvc.SPVC_SUCCESS) {
                        uboSize = (int) pSize.get(0);
                    }
                    final int memberCount = Spvc.spvc_type_get_num_member_types(Spvc.spvc_compiler_get_type_handle(compiler, ubo.type_id()));
                    for (int m = 0; m < memberCount; m++) {
                        final UboMember member = reflectMember(compiler, ubo.base_type_id(), baseTypeHandle, m, pOffset, pStride, pSize);
                        if (member != null) uboMembers.add(member);
                    }
                }
            }
        }

        final BlockReflection[] blocks = BlockReflection.emptyBlocks();
        final PointerBuffer pSsboList = stack.pointers(0);
        final PointerBuffer pSsboCount = stack.pointers(0);
        if (Spvc.spvc_resources_get_resource_list_for_type(resources, Spvc.SPVC_RESOURCE_TYPE_STORAGE_BUFFER, pSsboList, pSsboCount) == Spvc.SPVC_SUCCESS) {
            final int ssboCount = (int) pSsboCount.get(0);
            if (ssboCount > 0) {
                final SpvcReflectedResource.Buffer ssbos = SpvcReflectedResource.create(pSsboList.get(0), ssboCount);
                for (int i = 0; i < ssboCount; i++) {
                    final SpvcReflectedResource ssbo = ssbos.get(i);
                    final String blockName = Spvc.spvc_compiler_get_name(compiler, ssbo.base_type_id());
                    final int b = blockIndexForName(blockName);
                    if (b < 0) continue;
                    int blockSize = 0;
                    final long baseTypeHandle = Spvc.spvc_compiler_get_type_handle(compiler, ssbo.base_type_id());
                    if (Spvc.spvc_compiler_get_declared_struct_size(compiler, baseTypeHandle, pSize) == Spvc.SPVC_SUCCESS) {
                        blockSize = (int) pSize.get(0);
                    }
                    final int blockBinding = Spvc.spvc_compiler_get_decoration(compiler, ssbo.id(), Spv.SpvDecorationBinding);
                    final boolean readOnly = CrossCompileUtil.isStorageBufferReadOnly(compiler, ssbo.id(), stack);
                    final List<UboMember> blockMembers = new ObjectArrayList<>();
                    collectBlockMembers(compiler, ssbo, baseTypeHandle, pOffset, pStride, pSize, blockMembers);
                    blocks[b] = new BlockReflection(blockSize, blockBinding, blockMembers, readOnly);
                }
            }
        }

        final List<VsInput> vsInputs = new ObjectArrayList<>();
        final List<VsOutput> vsOutputs = new ObjectArrayList<>();
        final List<FsInput> fsInputs = new ObjectArrayList<>();
        int maxOutputLocation = -1;
        final IntBuffer pBinaryOffset = stack.ints(0);

        final PointerBuffer pInList = stack.pointers(0);
        final PointerBuffer pInCount = stack.pointers(0);
        if (isVertex) {
            if (Spvc.spvc_resources_get_resource_list_for_type(resources, Spvc.SPVC_RESOURCE_TYPE_STAGE_INPUT, pInList, pInCount) == Spvc.SPVC_SUCCESS) {
                final int n = (int) pInCount.get(0);
                if (n > 0) {
                    final IntOpenHashSet activeIds = activeStageInputs(compiler, stack);
                    final SpvcReflectedResource.Buffer items = SpvcReflectedResource.create(pInList.get(0), n);
                    for (int i = 0; i < n; i++) {
                        final SpvcReflectedResource it = items.get(i);
                        final String name = it.nameString();
                        if (name == null || name.isEmpty()) continue;
                        final int loc = Spvc.spvc_compiler_get_decoration(compiler, it.id(), Spv.SpvDecorationLocation);
                        final long typeHandle = Spvc.spvc_compiler_get_type_handle(compiler, it.type_id());
                        final int vecSize = Spvc.spvc_type_get_vector_size(typeHandle);
                        final int baseType = Spvc.spvc_type_get_basetype(typeHandle);
                        if (!Spvc.spvc_compiler_get_binary_offset_for_decoration(compiler, it.id(), Spv.SpvDecorationLocation, pBinaryOffset))
                            continue;
                        int slots = 0;
                        if (activeIds.contains(it.id())) {
                            slots = Spvc.spvc_type_get_columns(typeHandle) * ((vecSize * Spvc.spvc_type_get_bit_width(typeHandle) + 127) / 128);
                            for (int dim = 0; dim < Spvc.spvc_type_get_num_array_dimensions(typeHandle); dim++) {
                                final long elements = Integer.toUnsignedLong(Spvc.spvc_type_get_array_dimension(typeHandle, dim));
                                slots = (int) Math.min(Integer.MAX_VALUE, slots * elements);
                            }
                        }
                        vsInputs.add(new VsInput(name, pBinaryOffset.get(0), loc, vecSize, baseType, slots, explicitInputs.contains(name)));
                    }
                }
            }
            final PointerBuffer pOutList = stack.pointers(0);
            final PointerBuffer pOutCount = stack.pointers(0);
            if (Spvc.spvc_resources_get_resource_list_for_type(resources, Spvc.SPVC_RESOURCE_TYPE_STAGE_OUTPUT, pOutList, pOutCount) == Spvc.SPVC_SUCCESS) {
                final int n = (int) pOutCount.get(0);
                if (n > 0) {
                    final SpvcReflectedResource.Buffer items = SpvcReflectedResource.create(pOutList.get(0), n);
                    for (int i = 0; i < n; i++) {
                        final SpvcReflectedResource it = items.get(i);
                        final String name = it.nameString();
                        if (name == null || name.isEmpty()) continue;
                        final int loc = Spvc.spvc_compiler_get_decoration(compiler, it.id(), Spv.SpvDecorationLocation);
                        vsOutputs.add(new VsOutput(name, loc));
                    }
                }
            }
        } else {
            if (Spvc.spvc_resources_get_resource_list_for_type(resources, Spvc.SPVC_RESOURCE_TYPE_STAGE_INPUT, pInList, pInCount) == Spvc.SPVC_SUCCESS) {
                final int n = (int) pInCount.get(0);
                if (n > 0) {
                    final IntOpenHashSet activeIds = activeStageInputs(compiler, stack);
                    final SpvcReflectedResource.Buffer items = SpvcReflectedResource.create(pInList.get(0), n);
                    for (int i = 0; i < n; i++) {
                        final SpvcReflectedResource it = items.get(i);
                        if (!activeIds.contains(it.id())) continue;
                        final String name = it.nameString();
                        if (name == null || name.isEmpty()) continue;
                        final int loc = Spvc.spvc_compiler_get_decoration(compiler, it.id(), Spv.SpvDecorationLocation);
                        if (!Spvc.spvc_compiler_get_binary_offset_for_decoration(compiler, it.id(), Spv.SpvDecorationLocation, pBinaryOffset))
                            continue;
                        fsInputs.add(new FsInput(name, pBinaryOffset.get(0), loc));
                    }
                }
            }
            final PointerBuffer pFsOutList = stack.pointers(0);
            final PointerBuffer pFsOutCount = stack.pointers(0);
            if (Spvc.spvc_resources_get_resource_list_for_type(resources, Spvc.SPVC_RESOURCE_TYPE_STAGE_OUTPUT, pFsOutList, pFsOutCount) == Spvc.SPVC_SUCCESS) {
                final int n = (int) pFsOutCount.get(0);
                if (n > 0) {
                    final SpvcReflectedResource.Buffer items = SpvcReflectedResource.create(pFsOutList.get(0), n);
                    for (int i = 0; i < n; i++) {
                        maxOutputLocation = Math.max(maxOutputLocation,
                            Spvc.spvc_compiler_get_decoration(compiler, items.get(i).id(), Spv.SpvDecorationLocation));
                    }
                }
            }
        }

        return new StageReflection(
            new ResourceCounts(samplerNames.size(), numUBOs, numStorageBuffers, numStorageTextures),
            samplerNames,
            unusedSamplerNames(compiler, resources, stack),
            extraNames,
            storageImageNames,
            uboSize,
            uboMembers,
            vsInputs,
            vsOutputs,
            fsInputs,
            maxOutputLocation,
            roRwBuf[0], roRwBuf[1],
            roRwImg[0], roRwImg[1],
            blocks);
    }

    private static IntOpenHashSet activeStageInputs(long compiler, MemoryStack stack) {
        final PointerBuffer active = stack.mallocPointer(1);
        final PointerBuffer resources = stack.mallocPointer(1);
        if (Spvc.spvc_compiler_get_active_interface_variables(compiler, active) != Spvc.SPVC_SUCCESS
            || Spvc.spvc_compiler_create_shader_resources_for_active_variables(compiler, resources, active.get(0)) != Spvc.SPVC_SUCCESS) {
            throw new IllegalStateException("Could not reflect active shader inputs");
        }
        final IntOpenHashSet ids = new IntOpenHashSet();
        forEachResource(resources.get(0), Spvc.SPVC_RESOURCE_TYPE_STAGE_INPUT, stack, (index, input) -> ids.add(input.id()));
        return ids;
    }

    private static List<String> unusedSamplerNames(long compiler, long resources, MemoryStack stack) {
        final PointerBuffer pActive = stack.mallocPointer(1);
        final PointerBuffer pActiveResources = stack.mallocPointer(1);
        if (Spvc.spvc_compiler_get_active_interface_variables(compiler, pActive) != Spvc.SPVC_SUCCESS
            || Spvc.spvc_compiler_create_shader_resources_for_active_variables(compiler, pActiveResources, pActive.get(0)) != Spvc.SPVC_SUCCESS) {
            return List.of();
        }
        final IntOpenHashSet active = new IntOpenHashSet();
        forEachResource(pActiveResources.get(0), Spvc.SPVC_RESOURCE_TYPE_SAMPLED_IMAGE, stack, (i, r) -> active.add(r.id()));
        forEachResource(pActiveResources.get(0), Spvc.SPVC_RESOURCE_TYPE_SEPARATE_IMAGE, stack, (i, r) -> active.add(r.id()));
        final List<String> unused = new ObjectArrayList<>();
        forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_SAMPLED_IMAGE, stack, (i, r) -> {
            if (active.contains(r.id())) return;
            final String name = Spvc.spvc_compiler_get_name(compiler, r.id());
            if (name != null && !name.isEmpty()) unused.add(name);
        });
        forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_SEPARATE_IMAGE, stack, (i, r) -> {
            if (active.contains(r.id())) return;
            final String name = Spvc.spvc_compiler_get_name(compiler, r.id());
            if (name != null && SamplerOverflow.isMoved(name)) unused.add(name);
        });
        return unused;
    }

    private static void registerMovedSamplerLocations(ProgramObject prog, List<String> imageNames, boolean[] read) {
        for (int i = 0; i < read.length; i++) {
            if (read[i]) ensureLocation(prog, imageNames.get(i));
        }
    }

    private static @Nullable String slotBudgetError(String stage, ResourceCounts counts, boolean[] movedSamplers, int integerSamplers) {
        if (counts.numSamplers() > SamplerOverflow.SAMPLER_SLOTS) {
            int moved = 0;
            for (boolean m : movedSamplers) if (m) moved++;
            final String limit = "Too many " + stage + " shader texture samplers (" + counts.numSamplers() + ", maximum " + SamplerOverflow.SAMPLER_SLOTS + ")";
            return moved == 0 ? limit : limit + ", even after moving " + moved + " that are only read through texelFetch/textureSize to texture slots";
        }
        int storageTextures = counts.numStorageTextures() + Integer.bitCount(integerSamplers);
        if (storageTextures > SamplerOverflow.TEXTURE_SLOTS) {
            return stage + " shader needs " + storageTextures + " read-only texture slots but SDL_GPU binds at most "
                + SamplerOverflow.TEXTURE_SLOTS + " per stage";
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
        final ResourceCounts counts = refl.counts();
        prog.computeResources = counts;

        prog.vertexSamplerNames = List.of();
        prog.fragmentSamplerNames = refl.samplerNames();
        prog.samplerUnitsDirty = true;
        prog.allSamplerNames.clear();
        prog.allSamplerNames.addAll(refl.samplerNames());
        prog.vertexImageNames = List.of();
        prog.vertexImageIsMovedSampler = ProgramObject.NO_FLAGS;
        prog.vertexMovedSamplerRead = ProgramObject.NO_FLAGS;
        prog.allImageNames.clear();
        prog.hasReadMovedSamplers = false;
        applyStageImages(prog, refl, false);
        prog.imageTextureUnits.clear();
        prog.boolUniforms.clear();
        prog.boolUniforms.addAll(cs.boolUniforms);
        prog.uniformDefaults = cs.uniformDefaults;

        try {
            applyUboMembers(prog, refl, false);
        } catch (UniformDeclarationConflict conflict) {
            releaseProgramGpuResources(prog);
            failUniformLink(program, prog, conflict);
            return;
        }
        registerExtraNames(prog, refl);
        registerSamplerLocations(prog, refl);
        registerMovedSamplerLocations(prog, prog.fragmentImageNames, prog.fragmentMovedSamplerRead);
        for (final String name : prog.allImageNames) ensureLocation(prog, name);
        prog.buildUniformSlotArrays();

        prog.computeImageAccess = new ComputeImageAccess(prog.computeSpirv,
            bindings.samplerNames().length + bindings.roStorageTextureNames().length, bindings.rwStorageTextureNames().length);
        prog.sdlComputePipeline = createComputePipeline(prog.computeSpirv, bindings);
        prog.linked = prog.sdlComputePipeline != 0;
        prog.infoLog = prog.linked ? "" : "Compute pipeline creation failed: " + SDLError.SDL_GetError();
        if (prog.linked) prog.computeSource = cs.source;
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
        final ComputeSamplerAliasRewrite.Result rewritten = ComputeSamplerAliasRewrite.rewrite(preprocessed, aliases);
        if (rewritten.source() == null) {
            final int failed = Arrays.asList(base.samplerNames()).indexOf(rewritten.sampler());
            warnComputeAlias(program, prog, failed >= 0 ? failed : first, rewritten.reason());
            return;
        }
        if (SystemProperties.dumpShaders()) {
            ShaderCapture.source("sdl:" + program, "compute_alias_variant",
                () -> Map.of("program", program, "compute", rewritten.source(), "aliases", aliases.toString()));
        }
        final SpirvCompiler.Result r = SpirvCompiler.compile(rewritten.source(), Shaderc.shaderc_compute_shader, "alias" + program, SpirvCompiler.Options.vulkanForced460Core());
        if (r.spirv() == null) {
            warnComputeAlias(program, prog, first, "the rewritten shader failed to compile: " + r.error());
            return;
        }
        try {
            final ComputeBindingMap map = aliasBindingMap(base, remapSpirvForComputeSDLGPU(r.spirv()), v.imageBySampler);
            if (map == null) {
                warnComputeAlias(program, prog, first, "the rewritten shader binds resources other than the original minus its aliased samplers");
                return;
            }
            v.computeIntegerSamplers = IntegerSampledImages.bindings(r.spirv());
            if (v.computeIntegerSamplers != 0) v.computeSignedIntegerSamplers = IntegerSampledImages.signedBindings(r.spirv());
            final long pipeline = createComputePipeline(r.spirv(), map);
            if (pipeline == 0) {
                warnComputeAlias(program, prog, first, "its pipeline creation failed: " + SDLError.SDL_GetError());
                return;
            }
            v.pipeline = pipeline;
            v.bindingMap = map;
            LOG.debug("Compute program {} reads {} through the read-write images bound to the same textures", program, aliases);
        } finally {
            memFree(r.spirv());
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
                || !Arrays.equals(compiled.uboIsDefaultBlock(), base.uboIsDefaultBlock())
                || !Arrays.equals(compiled.uboSizes(), base.uboSizes())) {
            return null;
        }
        for (int i = 0; i < base.uboGlSlots().length; i++) {
            if (!base.uboIsDefaultBlock()[i] && base.uboGlSlots()[i] != compiled.uboGlSlots()[i]) return null;
        }
        return new ComputeBindingMap(samplerSlots, roSlots, rwSlots, compiled.roSsboGlSlots(), compiled.rwSsboGlSlots(), compiled.uboGlSlots(),
            compiled.samplerNames(), compiled.roStorageTextureNames(), compiled.rwStorageTextureNames(), compiled.uboIsDefaultBlock(), compiled.uboSizes(),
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
        final int[] localSize = CrossCompileUtil.parseLocalSize(module);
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

    private static final class UniformDeclarationConflict extends RuntimeException {
        private UniformDeclarationConflict(String name, UniformMemberInfo previous, UboMember member) {
            super("Uniform '" + name + "' has conflicting declarations: "
                + describe(previous.baseType(), previous.vectorSize(), previous.columns(),
                    previous.arrayStride() > 0 ? previous.arrayLen() : 0)
                + " versus " + describe(member.baseType(), member.vectorSize(), member.columns(),
                    member.arrayStride() > 0 ? member.arrayLen() : 0));
        }

        private static String describe(int baseType, int rows, int columns, int arrayLen) {
            return "base type " + baseType + ", " + rows + "x" + columns
                + (arrayLen > 0 ? " array[" + arrayLen + "]" : " non-array");
        }
    }

    static void applyUboMembers(ProgramObject prog, StageReflection refl, boolean isVertex) {
        if (refl.uboSize() > 0) {
            if (isVertex) prog.vertexUboSize = refl.uboSize();
            else prog.fragmentUboSize = refl.uboSize();
        }
        for (UboMember m : refl.uboMembers()) {
            final int loc = ensureLocation(prog, m);
            final UniformMemberInfo info = new UniformMemberInfo(
                m.offset(), m.size(), m.arrayStride(), isVertex,
                m.vectorSize(), m.columns(), m.baseType(), m.arrayLen()
            );
            prog.locationToMemberInfo.put(loc, info);
            if (isVertex) prog.vertexMemberInfo.put(loc, info);
            else prog.fragmentMemberInfo.put(loc, info);
        }
    }

    static void applyBlockMembers(ProgramObject prog, StageReflection refl) {
        for (int b = 0; b < BLOCK_COUNT; b++) {
            final BlockReflection block = refl.blocks()[b];
            if (block.members().isEmpty()) continue;
            prog.blockSize[b] = Math.max(prog.blockSize[b], block.size());
            prog.blockBinding[b] = block.binding();
            for (UboMember m : block.members()) {
                final int loc = ensureLocation(prog, m);
                if (prog.blockMemberInfo[b].containsKey(loc)) continue;
                prog.blockMemberInfo[b].put(loc, new UniformMemberInfo(
                    m.offset(), m.size(), m.arrayStride(), false,
                    m.vectorSize(), m.columns(), m.baseType(), m.arrayLen()));
            }
        }
    }

    private static void registerExtraNames(ProgramObject prog, StageReflection refl) {
        for (String name : refl.extraUniformNames()) ensureLocation(prog, name);
    }

    private static int ensureLocation(ProgramObject prog, String name) {
        final int existing = prog.nameToLocation.getInt(name);
        return existing == -1 ? allocateLocations(prog, name, 0) : existing;
    }

    private static int ensureLocation(ProgramObject prog, UboMember member) {
        final int arrayLen = member.arrayStride() > 0 ? member.arrayLen() : 0;
        final int existing = prog.nameToLocation.getInt(member.name());
        if (existing == -1) return allocateLocations(prog, member.name(), arrayLen);

        UniformMemberInfo previous = prog.locationToMemberInfo.get(existing);
        if (previous == null) previous = prog.anyBlockMemberInfo(existing);
        if (prog.arrayLenByLocation.get(existing) != arrayLen || previous.baseType() != member.baseType()
            || previous.vectorSize() != member.vectorSize() || previous.columns() != member.columns()) {
            throw new UniformDeclarationConflict(member.name(), previous, member);
        }
        return existing;
    }

    private static int allocateLocations(ProgramObject prog, String name, int arrayLen) {
        final int loc = prog.nextUniformLocation;
        prog.nextUniformLocation += Math.max(1, arrayLen);
        prog.nameToLocation.put(name, loc);
        prog.locationToName.put(loc, name);
        for (int i = 1; i < arrayLen; i++) prog.locationToName.put(loc + i, name + "[" + i + "]");
        if (arrayLen > 0) prog.arrayLenByLocation.put(loc, arrayLen);
        return loc;
    }

    private static void registerSamplerLocations(ProgramObject prog, StageReflection... stages) {
        final Set<String> read = new ObjectOpenHashSet<>();
        for (StageReflection stage : stages) {
            for (String name : stage.samplerNames()) {
                if (!stage.unusedSamplerNames().contains(name)) read.add(name);
            }
        }
        for (String name : prog.allSamplerNames) {
            if (read.contains(name)) ensureLocation(prog, name);
        }
    }

    static void applyAttribLocationsAndInputMask(ProgramObject prog, StageReflection vs) {
        prog.resolvedAttribLocations.clear();
        prog.activeAttribNames = null;
        prog.vertexInputMask = patchAttribLocations(prog.vertexSpirv, vs, prog.attribLocationBindings,
            prog.vertexInputVecSize, prog.vertexInputBaseType, prog.vertexInputName, prog.resolvedAttribLocations);
    }

    private static int patchAttribLocations(ByteBuffer spirv, StageReflection vs, Object2IntMap<String> bindings,
                                           int[] vecSizes, int[] baseTypes, String[] names, Object2IntMap<String> resolved) {
        final List<VsInput> inputs = vs.vsInputs();
        final int[] locations = new int[inputs.size()];
        final IntArrayList unbound = new IntArrayList();
        final IntOpenHashSet inactive = new IntOpenHashSet();
        final IntBuffer words = spirv.asIntBuffer();
        int occupied = 0;
        long required = 0;
        for (VsInput input : inputs) required += input.slots();
        for (int i = 0; i < inputs.size(); i++) {
            final VsInput input = inputs.get(i);
            if (input.slots() == 0) {
                inactive.add(words.get(input.binaryOffset() - 2));
                continue;
            }
            final int location = input.explicit() ? input.originalLocation() : bindings.getOrDefault(input.name(), -1);
            if (location == -1) {
                unbound.add(i);
                continue;
            }
            final int mask = slotMask(location, input.slots(), vecSizes.length);
            if (mask == 0 || (occupied & mask) != 0) throw vertexLayoutError(inputs, bindings, required, vecSizes.length);
            occupied |= mask;
            locations[i] = location;
        }
        if (required > vecSizes.length || !unbound.isEmpty()
            && !placeVertexInputs(inputs, unbound, 0, occupied, vecSizes.length, locations, new IntOpenHashSet())) {
            throw vertexLayoutError(inputs, bindings, required, vecSizes.length);
        }

        Arrays.fill(vecSizes, 0);
        Arrays.fill(baseTypes, 0);
        if (names != null) Arrays.fill(names, null);
        int mask = 0;
        for (int i = 0; i < inputs.size(); i++) {
            final VsInput input = inputs.get(i);
            if (input.slots() == 0) continue;
            final int location = locations[i];
            final int end = location + input.slots();
            words.put(input.binaryOffset(), location);
            if (resolved != null) resolved.put(input.name(), location);
            mask |= slotMask(location, input.slots(), vecSizes.length);
            Arrays.fill(vecSizes, location, end, input.vecSize());
            Arrays.fill(baseTypes, location, end, input.baseType());
            if (names != null) Arrays.fill(names, location, end, input.name());
        }
        if (!inactive.isEmpty()) removeInactiveInputs(spirv, Spv.SpvExecutionModelVertex, inactive);
        return mask;
    }

    private static int slotMask(int location, int slots, int limit) {
        return location < 0 || slots > limit - location ? 0 : ((1 << slots) - 1) << location;
    }

    private static boolean placeVertexInputs(List<VsInput> inputs, IntArrayList unbound, int next, int occupied,
                                             int limit, int[] locations, IntOpenHashSet visited) {
        if (next == unbound.size()) return true;
        if (!visited.add(occupied)) return false;
        final int index = unbound.getInt(next);
        final VsInput input = inputs.get(index);
        for (int candidate = -1; candidate <= limit - input.slots(); candidate++) {
            final int location = candidate < 0 ? input.originalLocation() : candidate;
            if (candidate >= 0 && location == input.originalLocation()) continue;
            final int mask = slotMask(location, input.slots(), limit);
            if (mask == 0 || (occupied & mask) != 0) continue;
            locations[index] = location;
            if (placeVertexInputs(inputs, unbound, next + 1, occupied | mask, limit, locations, visited)) return true;
        }
        return false;
    }

    private static IllegalArgumentException vertexLayoutError(List<VsInput> inputs, Object2IntMap<String> bindings, long required, int limit) {
        final List<String> active = new ObjectArrayList<>();
        for (VsInput input : inputs) {
            if (input.slots() == 0) continue;
            final int location = input.explicit() ? input.originalLocation() : bindings.getOrDefault(input.name(), -1);
            active.add(input.name() + "[" + input.slots() + "]" + (location < 0 ? "" : " at " + location));
        }
        return new IllegalArgumentException("Cannot place active vertex inputs " + active + " (" + required + " slots required, " + limit + " available)");
    }

    // shaderc keeps unused declarations in the entry point, where they can alias a linked input.
    private static void removeInactiveInputs(ByteBuffer spirv, int executionModel, IntOpenHashSet inactive) {
        final IntBuffer words = spirv.asIntBuffer();
        for (int offset = 5; offset < words.limit(); ) {
            final int instruction = words.get(offset);
            final int end = offset + (instruction >>> 16);
            if ((instruction & 0xffff) == Spv.SpvOpEntryPoint && words.get(offset + 1) == executionModel) {
                int nameEnd = offset + 3;
                while ((words.get(nameEnd) & 0xff000000) != 0) nameEnd++;
                final int firstId = nameEnd + 1;
                int dest = firstId;
                for (int i = firstId; i < end; i++) {
                    final int id = words.get(i);
                    if (!inactive.contains(id)) words.put(dest++, id);
                }
                words.put(offset, ((dest - offset) << 16) | Spv.SpvOpEntryPoint);
                words.position(dest).put(words.slice(end, words.limit() - end));
                spirv.limit(words.position() * Integer.BYTES);
                return;
            }
            offset = end;
        }
        throw new IllegalArgumentException("Missing SPIR-V entry point for execution model " + executionModel);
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
            v.inputMask = patchAttribLocations(v.spirv, refl, bindings, v.inputVecSize, v.inputBaseType, null, null);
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

    private static ShaderStageSerializer.Stage compileVertexVariant(int program, String vertexSource, List<UscaledRetype.Attrib> attribs, ShaderDiskCache.Key diskKey, boolean positionChain) {
        final String preprocessed = SpirvCompiler.preprocess(vertexSource, Shaderc.shaderc_vertex_shader, "variant" + program, SpirvCompiler.Options.vulkanForced460Core());
        if (preprocessed == null) {
            LOG.warn("Vertex attribute conversion: program {} preprocessing failed; falling back to normalized coercion, values will be scaled", program);
            return null;
        }
        final String src = UscaledRetype.retype(preprocessed, attribs);
        if (src == null) {
            LOG.warn("Vertex attribute conversion: program {} source rewrite failed for {}; falling back to normalized coercion, values will be scaled", program, attribs);
            return null;
        }
        final SpirvCompiler.Result r = chainPosition(SpirvCompiler.compile(src, Shaderc.shaderc_vertex_shader, "variant" + program, SpirvCompiler.Options.vulkanForced460Core()), positionChain);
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
        final String preprocessed = SpirvCompiler.preprocess(prog.fragmentSource, Shaderc.shaderc_fragment_shader, "logicop" + program, SpirvCompiler.Options.vulkanForced460Core());
        if (preprocessed == null) throw new IllegalStateException("glLogicOp variant: program " + program + " fragment preprocessing failed");
        final String src = LogicOpLowering.lower(preprocessed, key, program);
        if (SystemProperties.dumpShaders()) dumpLogicOpSource(program, key, src);
        final SpirvCompiler.Result r = SpirvCompiler.compile(src, Shaderc.shaderc_fragment_shader, "logicop" + program, SpirvCompiler.Options.vulkanForced460Core());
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
            applyVaryingMatch(r.spirv(), prog.vertexReflection, refl);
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
        for (ComputeAliasVariant variant : prog.computeAliasVariants) {
            if (variant.pipeline != 0) SDL_ReleaseGPUComputePipeline(dev, variant.pipeline);
        }
        prog.computeAliasVariants.clear();
        prog.computeAliasWarned = null;
        prog.computeSource = "";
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

    public record ResourceCounts(int numSamplers, int numUBOs, int numStorageBuffers, int numStorageTextures) {
        public static final ResourceCounts EMPTY = new ResourceCounts(0, 0, 0, 0);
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

        CrossCompileUtil.keepFunctionSignatures(spirv);
        final int resourceSet = isVertex ? 0 : 2;
        final int uboSet = isVertex ? 1 : 3;

        final Int2IntOpenHashMap idToNewSet = new Int2IntOpenHashMap();
        final Int2IntOpenHashMap idToNewBinding = new Int2IntOpenHashMap();
        final IntArrayList roStorageTextureGlSlots = new IntArrayList();
        final IntArrayList rwStorageTextureGlSlots = new IntArrayList();
        final IntArrayList roSsboGlSlots = new IntArrayList();

        withSpvc(spirv, null, (compiler, resources, stack) -> {
            if (isFragment) {
                final IntOpenHashSet inactive = new IntOpenHashSet();
                forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_STAGE_INPUT, stack, (index, input) -> inactive.add(input.id()));
                if (!inactive.isEmpty()) {
                    inactive.removeAll(activeStageInputs(compiler, stack));
                    if (!inactive.isEmpty()) removeInactiveInputs(spirv, Spv.SpvExecutionModelFragment, inactive);
                }
            }
            int n = 0;
            n = collectResourceIds(resources, compiler, Spvc.SPVC_RESOURCE_TYPE_SAMPLED_IMAGE,    idToNewSet, idToNewBinding, resourceSet, n, stack);
            n = collectGraphicsStorageImages(resources, compiler, idToNewSet, idToNewBinding, resourceSet, n, roStorageTextureGlSlots, rwStorageTextureGlSlots, stack);
            n = collectComputeBindings(resources, compiler, Spvc.SPVC_RESOURCE_TYPE_STORAGE_BUFFER, idToNewSet, idToNewBinding, roSsboGlSlots, resourceSet, n, stack);
            collectResourceIds(resources, compiler, Spvc.SPVC_RESOURCE_TYPE_UNIFORM_BUFFER, idToNewSet, idToNewBinding, uboSet, 0, stack);
            warnOnSeparateSamplers(resources, stack, isVertex ? "vertex" : "fragment");
            return null;
        });

        if (idToNewSet.isEmpty()) return GraphicsBindingMap.EMPTY;
        patchSpirvDecorations(spirv.asIntBuffer(), idToNewSet, idToNewBinding);
        LOG.debug("Remapped {} SPIR-V resources for {} shader (resourceSet={}, uboSet={})", idToNewSet.size(), isVertex ? "vertex" : "fragment", resourceSet, uboSet);
        return new GraphicsBindingMap(roStorageTextureGlSlots.toIntArray(), rwStorageTextureGlSlots.toIntArray(), roSsboGlSlots.toIntArray());
    }

    private static void warnOnSeparateSamplers(long resources, MemoryStack stack, String stage) {
        if (CrossCompileUtil.countResources(resources, Spvc.SPVC_RESOURCE_TYPE_SEPARATE_SAMPLERS, stack) > 0) warnSeparateSampler(stage);
    }

    private static void warnSeparateSampler(String stage) {
        LOG.error("{} shader declares a separate sampler; SDL_GPU cannot bind one and its descriptor will be left unremapped", stage);
    }

    private static int collectGraphicsStorageImages(long resources, long compiler, Int2IntOpenHashMap idToNewSet, Int2IntOpenHashMap idToNewBinding, int targetSet, int nextBinding, IntArrayList roOut, IntArrayList rwOut, MemoryStack stack) {
        final int[] next = { nextBinding };
        forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_SEPARATE_IMAGE, stack, (j, res) -> {
            final int spvId = res.id();
            roOut.add(Spvc.spvc_compiler_get_decoration(compiler, spvId, Spv.SpvDecorationBinding));
            idToNewSet.put(spvId, targetSet);
            idToNewBinding.put(spvId, next[0]++);
        });
        forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_STORAGE_IMAGE, stack, (j, res) -> {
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
            r = chainPosition(SpirvCompiler.compile(obj.pending.source(), shaderKindFor(obj), "shader" + shader, SpirvCompiler.Options.vulkanForced460Core()), positionChain(device, obj.type));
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
        if (!alreadyRemapped && isGraphics(obj.type)) {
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
        forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_UNIFORM_BUFFER, stack, (j, res) -> {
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
    private interface SpvcBody<T> { T run(long compiler, long resources, MemoryStack stack); }

    private static <T> T withSpvc(ByteBuffer spirv, T onError, SpvcBody<T> body) {
        try (var stack = stackPush()) {
            final PointerBuffer pContext = stack.pointers(0);
            if (Spvc.spvc_context_create(pContext) != Spvc.SPVC_SUCCESS) {
                LOG.error("SPIRV-Cross: spvc_context_create failed");
                return onError;
            }
            final long ctx = pContext.get(0);
            try {
                final IntBuffer spirvWords = spirv.asIntBuffer();
                final PointerBuffer pParsedIR = stack.pointers(0);
                if (Spvc.spvc_context_parse_spirv(ctx, spirvWords, spirvWords.remaining(), pParsedIR) != Spvc.SPVC_SUCCESS) {
                    LOG.error("SPIRV-Cross: parse_spirv failed");
                    return onError;
                }
                final PointerBuffer pCompiler = stack.pointers(0);
                if (Spvc.spvc_context_create_compiler(ctx, Spvc.SPVC_BACKEND_GLSL, pParsedIR.get(0), Spvc.SPVC_CAPTURE_MODE_TAKE_OWNERSHIP, pCompiler) != Spvc.SPVC_SUCCESS) {
                    LOG.error("SPIRV-Cross: create_compiler failed");
                    return onError;
                }
                final long compiler = pCompiler.get(0);
                final PointerBuffer pResources = stack.pointers(0);
                if (Spvc.spvc_compiler_create_shader_resources(compiler, pResources) != Spvc.SPVC_SUCCESS) {
                    LOG.error("SPIRV-Cross: create_shader_resources failed");
                    return onError;
                }
                return body.run(compiler, pResources.get(0), stack);
            } finally {
                Spvc.spvc_context_destroy(ctx);
            }
        }
    }

    private static void patchSpirvDecorations(IntBuffer words, Int2IntOpenHashMap idToNewSet, Int2IntOpenHashMap idToNewBinding) {
        final int wordCount = words.limit();
        int i = 5; // skip header
        while (i < wordCount) {
            final int word0 = words.get(i);
            final int opcode = word0 & 0xFFFF;
            final int instrLen = (word0 >>> 16) & 0xFFFF;
            if (instrLen == 0) break; // malformed
            if (opcode == 71 && instrLen >= 4) { // OpDecorate
                final int targetId = words.get(i + 1);
                if (idToNewSet.containsKey(targetId)) {
                    final int decoration = words.get(i + 2);
                    if (decoration == Spv.SpvDecorationBinding) {
                        words.put(i + 3, idToNewBinding.get(targetId));
                    } else if (decoration == Spv.SpvDecorationDescriptorSet) {
                        words.put(i + 3, idToNewSet.get(targetId));
                    }
                }
            }
            i += instrLen;
        }
    }

    @FunctionalInterface
    private interface ResourceConsumer { void accept(int index, SpvcReflectedResource res); }

    @FunctionalInterface
    private interface ReadOnlyClassifier { boolean isReadOnly(long compiler, int spvId, MemoryStack stack); }

    private static void forEachResource(long resources, int type, MemoryStack stack, ResourceConsumer body) {
        final PointerBuffer pList = stack.pointers(0);
        final PointerBuffer pCount = stack.pointers(0);
        if (Spvc.spvc_resources_get_resource_list_for_type(resources, type, pList, pCount) != Spvc.SPVC_SUCCESS) return;
        final int count = (int) pCount.get(0);
        if (count == 0) return;
        final SpvcReflectedResource.Buffer list = SpvcReflectedResource.create(pList.get(0), count);
        for (int j = 0; j < count; j++) body.accept(j, list.get(j));
    }

    private static int collectComputeBindings(long resources, long compiler, int resourceType, Int2IntOpenHashMap idToNewSet, Int2IntOpenHashMap idToNewBinding, IntArrayList glSlotsOut, int targetSet, int nextBinding, MemoryStack stack) {
        return collectComputeBindings(resources, compiler, resourceType, idToNewSet, idToNewBinding, glSlotsOut, targetSet, nextBinding, stack, null);
    }

    private static int collectComputeBindings(long resources, long compiler, int resourceType, Int2IntOpenHashMap idToNewSet, Int2IntOpenHashMap idToNewBinding, IntArrayList glSlotsOut, int targetSet, int nextBinding, MemoryStack stack, List<String> namesOut) {
        final int[] next = { nextBinding };
        forEachResource(resources, resourceType, stack, (j, res) -> {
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
        forEachResource(resources, resourceType, stack, (j, res) -> {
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

    private static int collectResourceIds(long resources, long compiler, int resourceType, Int2IntOpenHashMap idToNewSet, Int2IntOpenHashMap idToNewBinding, int targetSet, int nextBinding, MemoryStack stack) {
        final PointerBuffer pList = stack.pointers(0);
        final PointerBuffer pCount = stack.pointers(0);
        if (Spvc.spvc_resources_get_resource_list_for_type(resources, resourceType, pList, pCount) != Spvc.SPVC_SUCCESS) return nextBinding;
        final int count = (int) pCount.get(0);
        if (count == 0) return nextBinding;
        final SpvcReflectedResource.Buffer list = SpvcReflectedResource.create(pList.get(0), count);
        int next = nextBinding;
        for (int j = 0; j < count; j++) {
            final int spvId = list.get(j).id();
            idToNewSet.put(spvId, targetSet);
            idToNewBinding.put(spvId, next++);
        }
        return next;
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
        private PrewarmTransformResult pending = new PrewarmTransformResult("", Set.of(), Map.of(), Set.of());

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

    public record UniformMemberInfo(
        int offset, int size, int arrayStride, boolean isVertex,
        int vectorSize, int columns, int baseType, int arrayLen
    ) {
        public int wordsPerElement() {
            return vectorSize * columns * (baseType == Spvc.SPVC_BASETYPE_FP64 ? 2 : 1);
        }

        public UniformMemberInfo element(int i) {
            return new UniformMemberInfo(offset + i * arrayStride, size - i * arrayStride, arrayStride, isVertex,
                vectorSize, columns, baseType, arrayLen - i);
        }
    }

    public record UboMember(
        String name, int offset, int size, int arrayStride,
        int vectorSize, int columns, int baseType, int arrayLen
    ) {}

    public record VsInput(String name, int binaryOffset, int originalLocation, int vecSize, int baseType, int slots, boolean explicit) {}

    public record VsOutput(String name, int originalLocation) {}

    public record FsInput(String name, int binaryOffset, int originalLocation) {}

    public record StageReflection(
        ResourceCounts counts,
        List<String> samplerNames,      // SAMPLED_IMAGE, sorted by binding (post-remap)
        List<String> unusedSamplerNames, // declared samplers the entry point never reads
        List<String> extraUniformNames, // SEPARATE_SAMPLERS - registered in nameToLocation only
        List<String> storageImageNames, // SEPARATE_IMAGE + STORAGE_IMAGE (RO + RW), sorted by binding (post-remap)
        int uboSize,                    // binding-0 UBO total size in bytes; 0 if absent
        List<UboMember> uboMembers,     // members of the binding-0 UBO
        List<VsInput> vsInputs,         // VS only (FS leaves empty); binary offset for in-place patch
        List<VsOutput> vsOutputs,       // VS only (FS leaves empty); for varying matching
        List<FsInput> fsInputs,         // FS only (VS leaves empty); for varying matching
        int maxOutputLocation,          // FS only; highest fragment output location, -1 if none
        int numReadonlyStorageBuffers,
        int numReadwriteStorageBuffers,
        int numReadonlyStorageTextures,
        int numReadwriteStorageTextures,
        BlockReflection[] blocks
    ) {
        public static final StageReflection EMPTY = new StageReflection(
            ResourceCounts.EMPTY, List.of(), List.of(), List.of(), List.of(), 0, List.of(), List.of(), List.of(), List.of(),
            -1, 0, 0, 0, 0, BlockReflection.emptyBlocks());
    }

   public record BlockReflection(int size, int binding, List<UboMember> members, boolean readOnly) {
        public static final BlockReflection EMPTY = new BlockReflection(0, -1, List.of(), false);

        public static BlockReflection[] emptyBlocks() {
            return new BlockReflection[] { EMPTY, EMPTY };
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
        return reflectStage(spirv, isVertex, Set.of());
    }

    private static StageReflection reflectStage(ByteBuffer spirv, boolean isVertex, Set<String> explicitInputs) {
        if (spirv == null) return StageReflection.EMPTY;
        return withSpvc(spirv, StageReflection.EMPTY,
            (compiler, resources, stack) -> reflectStageImpl(compiler, resources, stack, isVertex, explicitInputs));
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
            applyUboMembers(prog, vs.reflection, true);
            applyUboMembers(prog, fs.reflection, false);
            applyBlockMembers(prog, vs.reflection);
            applyBlockMembers(prog, fs.reflection);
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

        applyVaryingMatch(prog.fragmentSpirv, vs.reflection, fs.reflection);
        try {
            applyAttribLocationsAndInputMask(prog, vs.reflection);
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
        applyStageImages(prog, vs.reflection, true);
        applyStageImages(prog, fs.reflection, false);
        prog.imageTextureUnits.clear();
        applyGraphicsImageUnits(prog, prog.vertexSource, prog.vertexImageNames, prog.vertexGraphicsBindingMap.roStorageTextureGlSlots());
        applyGraphicsImageUnits(prog, prog.fragmentSource, prog.fragmentImageNames, prog.fragmentGraphicsBindingMap.roStorageTextureGlSlots());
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

        registerExtraNames(prog, vs.reflection);
        registerExtraNames(prog, fs.reflection);

        registerSamplerLocations(prog, vs.reflection, fs.reflection);
        for (final String name : prog.allImageNames) ensureLocation(prog, name);
        registerMovedSamplerLocations(prog, prog.vertexImageNames, prog.vertexMovedSamplerRead);
        registerMovedSamplerLocations(prog, prog.fragmentImageNames, prog.fragmentMovedSamplerRead);

        prog.buildUniformSlotArrays();
        prog.advancedD3DTextures = device.supportsDxbc() && (DxbcCrossCompile.requiresAdvancedTextures(prog.vertexSpirv)
            || DxbcCrossCompile.requiresAdvancedTextures(prog.fragmentSpirv));
        prog.linked = true;
        prog.infoLog = "";
    }

    private void linkGeometryProgram(int program, ProgramObject prog, ShaderObject vs, ShaderObject gs, ShaderObject fs) {
        try {
            prog.vertexSpirv = copyBuffer(vs.spirv);
            applyAttribLocationsAndInputMask(prog, vs.reflection);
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
        boolean reflected = withSpvc(gs.spirv, false, (compiler, resources, stack) -> {
            forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_STORAGE_BUFFER, stack, (i, resource) ->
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
                ensureLocation(owner, name);
                continue;
            }
            // The GL program stores one value per name. Each executable marshals it into its own block.
            var member = new UboMember(name, 0, info.size(), info.arrayStride(), info.vectorSize(),
                info.columns(), info.baseType(), info.arrayLen());
            int location = ensureLocation(owner, member);
            if (existing >= 0) continue;
            int offset = owner.fragmentUboSize;
            var aggregate = new UniformMemberInfo(offset, info.size(), info.arrayStride(), false,
                info.vectorSize(), info.columns(), info.baseType(), info.arrayLen());
            owner.fragmentUboSize = Math.addExact(offset, (info.size() + 15) & ~15);
            owner.locationToMemberInfo.put(location, aggregate);
            owner.fragmentMemberInfo.put(location, aggregate);
        }
    }

    public static final String PER_FRAME_BLOCK_NAME = "AngelicaPerFrame";

    public static final int PER_FRAME_BLOCK_BINDING = 15;

    public static final String PER_PASS_BLOCK_NAME = "AngelicaPerPass";

    public static final int PER_PASS_BLOCK_BINDING = 14;

    public static final int BLOCK_PER_FRAME = 0;
    public static final int BLOCK_PER_PASS = 1;
    public static final int BLOCK_COUNT = 2;
    public static final String[] BLOCK_NAMES = { PER_FRAME_BLOCK_NAME, PER_PASS_BLOCK_NAME };
    public static final int[] BLOCK_BINDINGS = { PER_FRAME_BLOCK_BINDING, PER_PASS_BLOCK_BINDING };

    public static int blockIndexForName(String name) {
        if (PER_FRAME_BLOCK_NAME.equals(name)) return BLOCK_PER_FRAME;
        if (PER_PASS_BLOCK_NAME.equals(name)) return BLOCK_PER_PASS;
        return -1;
    }

    private static void collectBlockMembers(long compiler, SpvcReflectedResource block, long baseTypeHandle, IntBuffer pOffset, IntBuffer pStride, PointerBuffer pSize, List<UboMember> out) {
        final int memberCount = Spvc.spvc_type_get_num_member_types(Spvc.spvc_compiler_get_type_handle(compiler, block.type_id()));
        for (int m = 0; m < memberCount; m++) {
            final UboMember member = reflectMember(compiler, block.base_type_id(), baseTypeHandle, m, pOffset, pStride, pSize);
            if (member != null) out.add(member);
        }
    }

    private static UboMember reflectMember(long compiler, int baseTypeId, long baseTypeHandle, int m, IntBuffer pOffset, IntBuffer pStride, PointerBuffer pSize) {
        final String memberName = Spvc.spvc_compiler_get_member_name(compiler, baseTypeId, m);
        if (memberName == null || memberName.isEmpty()) return null;
        int memberOffset = 0;
        if (Spvc.spvc_compiler_type_struct_member_offset(compiler, baseTypeHandle, m, pOffset) == Spvc.SPVC_SUCCESS) {
            memberOffset = pOffset.get(0);
        }
        int memberSize = 0;
        if (Spvc.spvc_compiler_get_declared_struct_member_size(compiler, baseTypeHandle, m, pSize) == Spvc.SPVC_SUCCESS) {
            memberSize = (int) pSize.get(0);
        }
        final long memberTypeHandle = Spvc.spvc_compiler_get_type_handle(compiler, Spvc.spvc_type_get_member_type(baseTypeHandle, m));
        int memberArrayStride = 0;
        if (Spvc.spvc_type_get_num_array_dimensions(memberTypeHandle) > 0
            && Spvc.spvc_compiler_type_struct_member_array_stride(compiler, baseTypeHandle, m, pStride) == Spvc.SPVC_SUCCESS) {
            memberArrayStride = pStride.get(0);
        }
        return new UboMember(memberName, memberOffset, memberSize, memberArrayStride,
            Spvc.spvc_type_get_vector_size(memberTypeHandle),
            Spvc.spvc_type_get_columns(memberTypeHandle),
            Spvc.spvc_type_get_basetype(memberTypeHandle),
            (memberArrayStride > 0) ? Math.max(1, memberSize / memberArrayStride) : 1);
    }

    private static int countResourceTypeStatic(long resources, int resourceType, MemoryStack stack) {
        final PointerBuffer pList = stack.pointers(0);
        final PointerBuffer pCount = stack.pointers(0);
        if (Spvc.spvc_resources_get_resource_list_for_type(resources, resourceType, pList, pCount) != Spvc.SPVC_SUCCESS) {
            return 0;
        }
        return (int) pCount.get(0);
    }

    private static void collectSamplerEntries(long resources, long compiler, int resourceType, List<String> namesOut, IntArrayList bindingsOut, MemoryStack stack) {
        forEachResource(resources, resourceType, stack, (i, r) -> {
            final String name = Spvc.spvc_compiler_get_name(compiler, r.id());
            final int binding = Spvc.spvc_compiler_get_decoration(compiler, r.id(), Spv.SpvDecorationBinding);
            namesOut.add(name != null ? name : ("sampler_" + i));
            bindingsOut.add(binding);
        });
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

    private static void collectResourceNames(long resources, long compiler, int resourceType, List<String> out, MemoryStack stack) {
        forEachResource(resources, resourceType, stack, (i, r) -> {
            final String name = r.nameString();
            if (name != null && !name.isEmpty()) out.add(name);
        });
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

    public static final class ComputeAliasVariant {
        public final int[] imageBySampler;
        public final int[] formatByImage;
        public long pipeline;
        public int computeIntegerSamplers;
        public int computeSignedIntegerSamplers;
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

    public static final class ProgramObject {
        /** Total context bindings for this GL name, including contexts still using a previous executable. */
        private int nameBindings;
        private int executableBindings;
        public GeometryProgram geometry;
        public ByteBuffer computeSpirv;
        private String computeSource = "";
        private IntOpenHashSet computeAliasWarned;
        public final List<ComputeAliasVariant> computeAliasVariants = new ObjectArrayList<>(0);
        public ByteBuffer fragmentSpirv;
        public ByteBuffer geometrySpirv;
        public ByteBuffer vertexSpirv;
        public ComputeBindingMap computeBindingMap = ComputeBindingMap.EMPTY;
        public ComputeImageAccess computeImageAccess;
        private Object2LongOpenHashMap<List<ComputeImageAccess.Alias>> computeAliasPipelines;
        private LinkedHashMap<StoragePipelineKey, Long> storageAliasPipelines;
        public GraphicsBindingMap vertexGraphicsBindingMap = GraphicsBindingMap.EMPTY;
        public GraphicsBindingMap fragmentGraphicsBindingMap = GraphicsBindingMap.EMPTY;
        public List<String> fragmentSamplerNames = List.of();
        public List<String> vertexSamplerNames = List.of();
        public List<String> fragmentImageNames = List.of();
        public List<String> vertexImageNames = List.of();
        public boolean[] fragmentImageIsMovedSampler = NO_FLAGS;
        public boolean[] vertexImageIsMovedSampler = NO_FLAGS;
        public boolean[] fragmentMovedSamplerRead = NO_FLAGS;
        public boolean[] vertexMovedSamplerRead = NO_FLAGS;
        public boolean hasReadMovedSamplers;
        public final HashSet<String> allImageNames = new HashSet<>();
        public ResourceCounts computeResources = ResourceCounts.EMPTY;
        public ResourceCounts fragmentResources = ResourceCounts.EMPTY;
        public ResourceCounts vertexResources = ResourceCounts.EMPTY;
        public String infoLog = "";
        public int externalUboBinding = -1;
        public boolean deletePending;
        public boolean linked;
        public final Int2ObjectOpenHashMap<String> locationToName = new Int2ObjectOpenHashMap<>();
        public final Int2ObjectOpenHashMap<UniformMemberInfo> fragmentMemberInfo = new Int2ObjectOpenHashMap<>();
        public final Int2ObjectOpenHashMap<UniformMemberInfo> locationToMemberInfo = new Int2ObjectOpenHashMap<>();
        public final Int2ObjectOpenHashMap<UniformMemberInfo> vertexMemberInfo = new Int2ObjectOpenHashMap<>();

        @SuppressWarnings("unchecked")
        public final Int2ObjectOpenHashMap<UniformMemberInfo>[] blockMemberInfo = new Int2ObjectOpenHashMap[] { new Int2ObjectOpenHashMap<>(), new Int2ObjectOpenHashMap<>() };
        public final UniformMemberInfo[][] blockInfoBySlot = { EMPTY_INFO, EMPTY_INFO };
        public final int[] blockSize = new int[BLOCK_COUNT];
        public final int[] blockBinding = { -1, -1 };

        public UniformMemberInfo anyBlockMemberInfo(int loc) {
            final UniformMemberInfo m = blockMemberInfo[BLOCK_PER_FRAME].get(loc);
            return m != null ? m : blockMemberInfo[BLOCK_PER_PASS].get(loc);
        }

        public UniformMemberInfo memberInfo(int slot) {
            for (int b = 0; b < BLOCK_COUNT; b++) {
                final UniformMemberInfo info = blockInfoBySlot[b][slot];
                if (info != null) return info;
            }
            final UniformMemberInfo vs = vsInfoBySlot[slot];
            return vs != null ? vs : fsInfoBySlot[slot];
        }

        private static final UniformMemberInfo[] EMPTY_INFO = new UniformMemberInfo[0];

        public UniformMemberInfo[] vsInfoBySlot;
        public UniformMemberInfo[] fsInfoBySlot;
        public int uniformSlotCount;
        private final Int2IntOpenHashMap arrayLenByLocation = new Int2IntOpenHashMap();
        public int[] arrayIndexBySlot = EMPTY_UNITS;
        public int[] arrayLenBySlot = EMPTY_UNITS;
        public final int[] vertexInputBaseType = new int[ContextState.MAX_VERTEX_ATTRIBS];
        public final int[] vertexInputVecSize = new int[ContextState.MAX_VERTEX_ATTRIBS];
        public final String[] vertexInputName = new String[ContextState.MAX_VERTEX_ATTRIBS];
        public String vertexSource = "";
        public int maxFragOutputLocation = -1;
        public StageReflection vertexReflection = StageReflection.EMPTY;
        public final Long2ObjectOpenHashMap<VertexVariant> vertexVariants = new Long2ObjectOpenHashMap<>();
        public final LongOpenHashSet vertexVariantFailed = new LongOpenHashSet();
        public String fragmentSource = "";
        public final Long2ObjectOpenHashMap<LogicOpVariant> logicOpVariants = new Long2ObjectOpenHashMap<>();
        public final Object2IntOpenHashMap<String> attribLocationBindings = newLocMap();
        public final Object2IntOpenHashMap<String> resolvedAttribLocations = newLocMap();
        public final Object2IntOpenHashMap<String> nameToLocation = newLocMap();
        public final Object2IntOpenHashMap<String> samplerTextureUnits = newLocMap();
        public final Object2IntOpenHashMap<String> imageTextureUnits = newLocMap();

        public int[] vertexSamplerUnits = EMPTY_UNITS;
        public int[] fragmentSamplerUnits = EMPTY_UNITS;
        public int[] vertexMovedSamplerUnits = EMPTY_UNITS;
        public int[] fragmentMovedSamplerUnits = EMPTY_UNITS;
        public boolean samplerUnitsDirty = true;
        public int samplerUnitsGeneration;

        public static final byte LOCATION_KIND_PLAIN = 0;
        public static final byte LOCATION_KIND_SAMPLER = 1;
        public static final byte LOCATION_KIND_IMAGE = 2;

        public byte[] locationKind = EMPTY_KIND;
        public String[] locationName = EMPTY_NAMES;
        public int[] locationSamplerUnit = EMPTY_UNITS;

        private static final int[] EMPTY_UNITS = new int[0];
        private static final boolean[] NO_FLAGS = new boolean[0];
        private static final byte[] EMPTY_KIND = new byte[0];
        private static final String[] EMPTY_NAMES = new String[0];

        private static Object2IntOpenHashMap<String> newLocMap() {
            final Object2IntOpenHashMap<String> m = new Object2IntOpenHashMap<>();
            m.defaultReturnValue(-1);
            return m;
        }
        public final HashSet<String> allSamplerNames = new HashSet<>();
        public final HashSet<String> boolUniforms = new HashSet<>();
        Map<String, int[]> uniformDefaults = Map.of();
        public List<String> activeUniformNames;
        public List<String> activeAttribNames;

        public List<String> getActiveUniformNames() {
            if (activeUniformNames == null) {
                activeUniformNames = new ObjectArrayList<>(nameToLocation.keySet());
                Collections.sort(activeUniformNames);
            }
            return activeUniformNames;
        }
        public List<String> getActiveAttribNames() {
            if (activeAttribNames == null) {
                activeAttribNames = new ObjectArrayList<>(linked ? resolvedAttribLocations.keySet() : attribLocationBindings.keySet());
                Collections.sort(activeAttribNames);
            }
            return activeAttribNames;
        }

        public int getAttribGlType(String name) {
            final int loc = resolvedAttribLocations.getInt(name);
            if (loc < 0 || loc >= vertexInputVecSize.length) return GL20.GL_FLOAT_VEC4;
            final int vec = Math.max(1, vertexInputVecSize[loc]);
            final int base = vertexInputBaseType[loc];
            if (base == Spvc.SPVC_BASETYPE_INT32) {
                return switch (vec) {
                    case 1 -> GL11.GL_INT;
                    case 2 -> GL20.GL_INT_VEC2;
                    case 3 -> GL20.GL_INT_VEC3;
                    default -> GL20.GL_INT_VEC4;
                };
            }
            if (base == Spvc.SPVC_BASETYPE_UINT32) {
                return switch (vec) {
                    case 1 -> GL11.GL_UNSIGNED_INT;
                    case 2 -> GL30.GL_UNSIGNED_INT_VEC2;
                    case 3 -> GL30.GL_UNSIGNED_INT_VEC3;
                    default -> GL30.GL_UNSIGNED_INT_VEC4;
                };
            }
            return switch (vec) {
                case 1 -> GL11.GL_FLOAT;
                case 2 -> GL20.GL_FLOAT_VEC2;
                case 3 -> GL20.GL_FLOAT_VEC3;
                default -> GL20.GL_FLOAT_VEC4;
            };
        }
        public int computeShader;
        public int fragmentShader;
        public int fragmentUboSize;
        public int geometryShader;
        public int nextUniformLocation = 0;
        public int vertexInputMask;
        public int vertexInputSetId;
        public int vertexShader;
        public int vertexUboSize;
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

        private void resetUniformLayout() {
            uniformDefaults = Map.of();
            externalUboBinding = -1;
            lastComputeCb = 0;
            nextUniformLocation = 0;
            uniformSlotCount = 0;
            vertexUboSize = 0;
            fragmentUboSize = 0;
            activeUniformNames = null;
            activeAttribNames = null;
            nameToLocation.clear();
            locationToName.clear();
            locationToMemberInfo.clear();
            arrayLenByLocation.clear();
            vertexMemberInfo.clear();
            fragmentMemberInfo.clear();
            samplerTextureUnits.clear();
            for (int b = 0; b < BLOCK_COUNT; b++) {
                blockSize[b] = 0;
                blockBinding[b] = -1;
                blockMemberInfo[b].clear();
            }
        }

        public void buildUniformSlotArrays() {
            final int n = nextUniformLocation;
            uniformSlotCount = n;
            vsInfoBySlot = new UniformMemberInfo[n];
            fsInfoBySlot = new UniformMemberInfo[n];
            locationKind = new byte[n];
            locationName = new String[n];
            locationSamplerUnit = new int[n];
            Arrays.fill(locationSamplerUnit, -1);
            for (int loc = 0; loc < n; loc++) {
                final String name = locationToName.get(loc);
                locationName[loc] = name;
                if (name != null && allSamplerNames.contains(name)) {
                    locationKind[loc] = LOCATION_KIND_SAMPLER;
                } else if (name != null && allImageNames.contains(name)) {
                    locationKind[loc] = LOCATION_KIND_IMAGE;
                } else {
                    locationKind[loc] = LOCATION_KIND_PLAIN;
                }
            }
            arrayIndexBySlot = new int[n];
            arrayLenBySlot = new int[n];
            for (var it = FastutilIterators.fastIterator(arrayLenByLocation); it.hasNext(); ) {
                final var e = it.next();
                final int base = e.getIntKey();
                final int len = e.getIntValue();
                for (int i = 0; i < len; i++) {
                    arrayLenBySlot[base + i] = len;
                    arrayIndexBySlot[base + i] = i;
                }
            }
            for (int b = 0; b < BLOCK_COUNT; b++) {
                blockInfoBySlot[b] = new UniformMemberInfo[n];
                for (var it = FastutilIterators.fastIterator(blockMemberInfo[b]); it.hasNext(); ) {
                    final var e = it.next();
                    fillSlots(blockInfoBySlot[b], e.getIntKey(), e.getValue());
                }
            }
            for (var it = FastutilIterators.fastIterator(vertexMemberInfo); it.hasNext(); ) {
                final var e = it.next();
                fillSlots(vsInfoBySlot, e.getIntKey(), e.getValue());
            }
            for (var it = FastutilIterators.fastIterator(fragmentMemberInfo); it.hasNext(); ) {
                final var e = it.next();
                fillSlots(fsInfoBySlot, e.getIntKey(), e.getValue());
            }
        }

        private void fillSlots(UniformMemberInfo[] bySlot, int base, UniformMemberInfo info) {
            final int n = bySlot.length;
            if (base < 0 || base >= n) return;
            bySlot[base] = info;
            final int len = arrayLenBySlot[base];
            for (int i = 1; i < len; i++) bySlot[base + i] = info.element(i);
        }
    }
}

package com.gtnewhorizons.angelica.spirv.prewarm;

import com.gtnewhorizons.angelica.glsm.backend.BackendOptions;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.hooks.PerFrameUniformBlock;
import com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO;
import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.spirv.link.BindingPolicy;
import com.gtnewhorizons.angelica.spirv.patch.SpirvPatcher;
import com.gtnewhorizons.angelica.spirv.reflect.SpirvReflector;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflection;
import com.gtnewhorizons.angelica.spirv.transform.PrecisePositionChain;
import com.gtnewhorizons.angelica.spirv.transform.ShaderTransform;
import com.gtnewhorizons.angelica.spirv.transform.TransformOptions;
import it.unimi.dsi.fastutil.objects.Object2ObjectLinkedOpenHashMap;
import org.lwjgl.opengl.GL20;
import org.taumc.glsl.grammar.GLSLParser;

import java.nio.ByteBuffer;
import java.util.Map;
import java.util.Set;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;

public final class PrewarmCache<M> {

    /** Shares backend-specific module transforms with the runtime compiler. */
    @FunctionalInterface
    public interface Compiler {
        /** Returns an owned module ready for binding assignment, or a compilation diagnostic. */
        SpirvCompiler.Result compile(String source, int glShaderType, String label, boolean diskCache, boolean positionChain);
    }

    public record Compiled<M>(SpirvCompiler.Result result, M bindingMap, StageReflection reflection) {}

    public record Stage<M>(byte[] spirv, StageReflection reflection, M bindingMap, Set<String> boolUniforms,
                           Map<String, int[]> uniformDefaults, String source) {}

    /** Keeps the disk format and binding map specific to the backend. */
    public interface Store<M> {
        /** Identifies all source transforms and the toolchain used to compile a stage. */
        ShaderDiskCache.Key prewarmKey(SourceKey key);

        /** Returns a decoded stage or null when the backend needs to compile it. */
        Stage<M> load(ShaderDiskCache.Key key, int glShaderType);

        /** Persists the compiled module together with its source and binding metadata. */
        void save(ShaderDiskCache.Key key, Stage<M> stage);
    }

    public record SourceKey(String source, int glShaderType, PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass,
                            boolean precisePosition, boolean positionChain, boolean relativeInstanceId) {
        public SourceKey(String source, int glShaderType, PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass,
                         boolean positionChain, boolean relativeInstanceId) {
            this(source, glShaderType, perFrame, perPass, glShaderType == GL20.GL_VERTEX_SHADER && BackendOptions.precisePosition(),
                positionChain, relativeInstanceId);
        }
    }

    private static final int PREWARM_CACHE_MAX = 256;

    private final Object2ObjectLinkedOpenHashMap<SourceKey, Stage<M>> cache = new Object2ObjectLinkedOpenHashMap<>();
    private final BindingPolicy<M> policy;
    private final TransformOptions options;
    private final int defaultUboBinding;
    private final Compiler compiler;
    private final Store<M> store;

    public PrewarmCache(BindingPolicy<M> policy, TransformOptions options, int defaultUboBinding, Compiler compiler, Store<M> store) {
        this.policy = policy;
        this.options = options;
        this.defaultUboBinding = defaultUboBinding;
        this.compiler = compiler;
        this.store = store;
    }

    public PrewarmCache(BindingPolicy<M> policy, TransformOptions options, int defaultUboBinding, StageStore<M> store) {
        this(policy, options, defaultUboBinding, (source, type, name, disk, chain) -> PrecisePositionChain.apply(
            SpirvCompiler.compile(source, ShaderTransform.shaderKindFor(type), name, options.compileOptions(), disk), chain), store);
    }

    public TransformOptions options() {
        return options;
    }

    public void prewarm(String source, GLSLParser.Translation_unitContext bodyTree, int headerLen, int glShaderType) {
        final SourceKey key = new SourceKey(source, glShaderType, GLSMHooks.perFrameUniformBlock, GLSMHooks.perPassUniformBlock,
            glShaderType == GL20.GL_VERTEX_SHADER && BackendOptions.precisePosition(), false);
        prewarm(key, bodyTree, headerLen);
    }

    public Compiled<M> compileAndReflect(String source, int type, String name, boolean positionChain, boolean diskCache) {
        return compileAndReflect(source, type, name, positionChain, diskCache, Set.of());
    }

    private Compiled<M> compileAndReflect(String source, int type, String name, boolean positionChain,
                                         boolean diskCache, Set<String> explicitInputs) {
        final ShaderType stage = ShaderTransform.shaderTypeFor(type);
        final SpirvCompiler.Result result = compiler.compile(source, type, name, diskCache, positionChain);
        final ByteBuffer spirv = result.spirv();
        if (spirv == null || !options.reflectedStages().contains(stage)) {
            return new Compiled<>(result, policy.emptyMap(), StageReflection.EMPTY);
        }
        try {
            final M bindings = SpirvPatcher.remap(spirv, policy.forStage(spirv, source), type);
            return new Compiled<>(result, bindings, SpirvReflector.reflectStage(spirv, stage, defaultUboBinding, explicitInputs, policy.preserveDeclarations()));
        } catch (Throwable error) {
            memFree(spirv);
            throw error;
        }
    }

    public void clear() {
        synchronized (cache) { cache.clear(); }
    }

    /** Returns the shared heap entry. Callers must copy its SPIR-V bytes before patching them. */
    public Stage<M> lookup(SourceKey key) {
        synchronized (cache) {
            return cache.getAndMoveToFirst(key);
        }
    }

    public void prewarm(SourceKey key, GLSLParser.Translation_unitContext bodyTree, int headerLen) {
        final int glShaderType = key.glShaderType();
        final ShaderType shaderType = ShaderTransform.shaderTypeFor(glShaderType);
        if (!options.prewarmedStages().contains(shaderType)) return;
        final boolean reflected = options.reflectedStages().contains(shaderType);

        synchronized (cache) {
            if (cache.containsKey(key)) return;
        }

        final ShaderDiskCache.Key diskKey = ShaderDiskCache.isEnabled() ? store.prewarmKey(key) : null;
        if (diskKey != null) {
            final Stage<M> cached = store.load(diskKey, glShaderType);
            if (cached != null) {
                final Stage<M> stage = reflected ? cached : new Stage<>(cached.spirv(), StageReflection.EMPTY, policy.emptyMap(),
                    cached.boolUniforms(), cached.uniformDefaults(), cached.source());
                ShaderCacheIO.lruPut(cache, key, stage, PREWARM_CACHE_MAX);
                return;
            }
        }

        final ShaderTransform.Transformed transformed = ShaderTransform.applyPrewarmTransformsFull(options, key.source(), bodyTree,
            headerLen, glShaderType, key.perFrame(), key.perPass(), key.relativeInstanceId());
        final Compiled<M> compiled = compileAndReflect(transformed.source(), glShaderType, "prewarm", key.positionChain(),
            diskKey == null, transformed.explicitVsInputs());
        final ByteBuffer spirv = compiled.result().spirv();
        if (spirv == null) return;

        try {
            final M bindingMap = compiled.bindingMap();
            final StageReflection reflection = compiled.reflection();
            final Stage<M> stage = new Stage<>(ShaderCacheIO.toHeap(spirv), reflection, bindingMap,
                transformed.boolUniforms(), transformed.uniformDefaults(), transformed.source());
            ShaderCacheIO.lruPut(cache, key, stage, PREWARM_CACHE_MAX);
            if (diskKey != null && (!reflected || reflection != StageReflection.EMPTY)) store.save(diskKey, stage);
        } finally {
            memFree(spirv);
        }
    }
}

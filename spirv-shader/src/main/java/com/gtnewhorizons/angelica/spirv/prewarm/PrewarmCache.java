package com.gtnewhorizons.angelica.spirv.prewarm;

import com.gtnewhorizons.angelica.glsm.backend.BackendOptions;
import com.gtnewhorizons.angelica.glsm.hooks.PerFrameUniformBlock;
import com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO;
import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.spirv.link.BindingPolicy;
import com.gtnewhorizons.angelica.spirv.patch.SpirvPatcher;
import com.gtnewhorizons.angelica.spirv.reflect.SpirvReflector;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflection;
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
        final SpirvCompiler.Result result = compiler.compile(transformed.source(), glShaderType, "prewarm", diskKey == null, key.positionChain());
        final ByteBuffer spirv = result.spirv();
        if (spirv == null) return;

        try {
            final M bindingMap = reflected ? SpirvPatcher.remap(spirv, policy, glShaderType) : policy.emptyMap();
            final StageReflection reflection = reflected
                ? SpirvReflector.reflectStage(spirv, shaderType, defaultUboBinding, transformed.explicitVsInputs())
                : StageReflection.EMPTY;
            final Stage<M> stage = new Stage<>(ShaderCacheIO.toHeap(spirv), reflection, bindingMap,
                transformed.boolUniforms(), transformed.uniformDefaults(), transformed.source());
            ShaderCacheIO.lruPut(cache, key, stage, PREWARM_CACHE_MAX);
            if (diskKey != null && (!reflected || reflection != StageReflection.EMPTY)) store.save(diskKey, stage);
        } finally {
            memFree(spirv);
        }
    }
}

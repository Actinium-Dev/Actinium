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

    public record Stage<M>(byte[] spirv, StageReflection reflection, M bindingMap, Set<String> boolUniforms,
                           Map<String, int[]> uniformDefaults, String source) {}

    /** Keeps the disk format and binding map specific to the backend. */
    public interface Store<M> {
        /** Identifies the source, uniform layouts, toolchain and position mode used to compile a stage. */
        ShaderDiskCache.Key prewarmKey(String source, int glShaderType, PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass,
                                      boolean positionChain);

        /** Returns a decoded stage or null when the backend needs to compile it. */
        Stage<M> load(ShaderDiskCache.Key key, int glShaderType);

        /** Persists the compiled module together with its source and binding metadata. */
        void save(ShaderDiskCache.Key key, Stage<M> stage);
    }

    public record SourceKey(String source, int glShaderType, PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass,
                            boolean precisePosition, boolean positionChain) {
        public SourceKey(String source, int glShaderType, PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass,
                         boolean positionChain) {
            this(source, glShaderType, perFrame, perPass, glShaderType == GL20.GL_VERTEX_SHADER && BackendOptions.precisePosition(), positionChain);
        }
    }

    private static final int PREWARM_CACHE_MAX = 256;

    private final Object2ObjectLinkedOpenHashMap<SourceKey, Stage<M>> cache = new Object2ObjectLinkedOpenHashMap<>();
    private final BindingPolicy<M> policy;
    private final TransformOptions options;
    private final int defaultUboBinding;
    private final Store<M> store;

    public PrewarmCache(BindingPolicy<M> policy, TransformOptions options, int defaultUboBinding, Store<M> store) {
        this.policy = policy;
        this.options = options;
        this.defaultUboBinding = defaultUboBinding;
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

    public void prewarm(String source, GLSLParser.Translation_unitContext bodyTree, int headerLen, int glShaderType,
                        boolean positionChain) {
        final ShaderType shaderType = ShaderTransform.shaderTypeFor(glShaderType);
        if (!options.prewarmedStages().contains(shaderType)) return;
        final boolean reflected = options.reflectedStages().contains(shaderType);

        final PerFrameUniformBlock perFrame = GLSMHooks.perFrameUniformBlock;
        final PerFrameUniformBlock perPass = GLSMHooks.perPassUniformBlock;
        final SourceKey key = new SourceKey(source, glShaderType, perFrame, perPass,
            shaderType == options.clipZStage() && options.clipZRemap() && BackendOptions.precisePosition(), positionChain);
        synchronized (cache) {
            if (cache.containsKey(key)) return;
        }

        final ShaderDiskCache.Key diskKey = ShaderDiskCache.isEnabled()
            ? store.prewarmKey(source, glShaderType, perFrame, perPass, positionChain) : null;
        if (diskKey != null) {
            final Stage<M> cached = store.load(diskKey, glShaderType);
            if (cached != null) {
                final Stage<M> stage = reflected ? cached : new Stage<>(cached.spirv(), StageReflection.EMPTY, policy.emptyMap(),
                    cached.boolUniforms(), cached.uniformDefaults(), cached.source());
                ShaderCacheIO.lruPut(cache, key, stage, PREWARM_CACHE_MAX);
                return;
            }
        }

        final ShaderTransform.Transformed transformed = bodyTree != null
            ? ShaderTransform.applyPrewarmTransformsFull(options, source, bodyTree, headerLen, glShaderType, perFrame, perPass)
            : ShaderTransform.applyPrewarmTransformsFull(options, source, glShaderType, perFrame, perPass);
        final SpirvCompiler.Result result = PrecisePositionChain.apply(SpirvCompiler.compile(transformed.source(),
            ShaderTransform.shaderKindFor(glShaderType), "prewarm", options.compileOptions(), diskKey == null), positionChain);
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

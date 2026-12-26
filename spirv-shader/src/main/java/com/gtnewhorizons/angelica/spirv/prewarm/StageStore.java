package com.gtnewhorizons.angelica.spirv.prewarm;

import com.gtnewhorizons.angelica.glsm.backend.BackendOptions;
import com.gtnewhorizons.angelica.glsm.hooks.PerFrameUniformBlock;
import com.gtnewhorizons.angelica.glsm.hooks.PerFrameUniformBlock.Member;
import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.spirv.prewarm.PrewarmCache.Stage;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflectionCodec;
import com.gtnewhorizons.angelica.spirv.transform.ShaderTransform.Transformed;
import com.gtnewhorizons.angelica.spirv.transform.TransformOptions;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL20;

import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Set;

import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.readBytes;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.readIntsByName;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.readStr;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.readStrSet;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.writeBytes;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.writeIntsByName;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.writeSortedStrs;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.writeStr;

/** Shares transform and SPIR-V payloads while leaving resource binding layouts to each backend. */
public abstract class StageStore<M> {

    private final String layerPrefix;
    private final int formatVersion;
    private final String options;

    protected StageStore(String layerPrefix, int formatVersion, TransformOptions options) {
        this.layerPrefix = layerPrefix;
        this.formatVersion = formatVersion;
        this.options = ShaderDiskCache.key("transform-options")
            .b(options.samplerlessReadonlyImages()).b(options.clipZRemap()).b(options.stripUnusedSamplers())
            .i(options.samplerSlots()).i(options.textureSlots()).b(options.hoistDerivatives()).str(options.compileOptions().toString())
            .i(options.clipZStage().id)
            .sortedStrs(options.injectedStages().stream().map(Enum::name).toList())
            .sortedStrs(options.reflectedStages().stream().map(Enum::name).toList())
            .sortedStrs(options.prewarmedStages().stream().map(Enum::name).toList()).hex();
    }

    protected abstract void writeBindings(DataOutputStream out, M bindings) throws IOException;

    protected abstract M readBindings(ByteBuffer in);

    public boolean positionChain(int glShaderType) {
        return glShaderType == GL20.GL_VERTEX_SHADER && BackendOptions.precisePosition();
    }

    public final ShaderDiskCache.Key prewarmKey(String source, int glShaderType, PerFrameUniformBlock perFrame,
                                                PerFrameUniformBlock perPass, boolean positionChain) {
        final var key = compiled("prewarm", source, glShaderType);
        if (glShaderType == GL20.GL_VERTEX_SHADER) key.b(BackendOptions.precisePosition()).b(positionChain);
        return appendBlocks(key, perFrame, perPass);
    }

    public final ShaderDiskCache.Key stageKey(Transformed source, int glShaderType, boolean positionChain) {
        return stageKey(source.source(), glShaderType, positionChain, source.explicitVsInputs());
    }

    public final ShaderDiskCache.Key stageKey(String source, int glShaderType, boolean positionChain, Set<String> explicitInputs) {
        final var key = compiled("stage", source, glShaderType);
        // Explicit locations affect reflection even when the compiler receives identical GLSL.
        if (glShaderType == GL20.GL_VERTEX_SHADER) key.b(positionChain).sortedStrs(explicitInputs);
        return key;
    }

    public final ShaderDiskCache.Key transformKey(String source, int glShaderType, PerFrameUniformBlock perFrame,
                                                  PerFrameUniformBlock perPass) {
        final var key = key("transform", source, glShaderType);
        if (glShaderType == GL20.GL_VERTEX_SHADER) key.b(BackendOptions.precisePosition());
        return appendBlocks(key, perFrame, perPass);
    }

    protected final ShaderDiskCache.Key compiled(String layer, String source, int glShaderType) {
        return key(layer, source, glShaderType).str(StorePayloads.spvcId());
    }

    private ShaderDiskCache.Key key(String layer, String source, int glShaderType) {
        return ShaderDiskCache.key(layerPrefix + "-" + layer).i(formatVersion).str(SpirvCompiler.toolchainId())
            .str(options).str(source).i(glShaderType);
    }

    private static ShaderDiskCache.Key appendBlocks(ShaderDiskCache.Key key, PerFrameUniformBlock... blocks) {
        for (PerFrameUniformBlock block : blocks) {
            key.i(block == null ? -1 : block.members().size());
            if (block != null) for (Member m : block.members()) key.str(m.name()).str(m.type().name());
        }
        return key;
    }

    public @Nullable Stage<M> load(ShaderDiskCache.Key key, int glShaderType) {
        final byte[] payload = ShaderDiskCache.get(key);
        return payload == null ? null : decode(payload);
    }

    public final void save(ShaderDiskCache.Key key, Stage<M> stage) {
        ShaderDiskCache.put(key, encode(stage));
    }

    public final @Nullable Transformed loadTransform(ShaderDiskCache.Key key) {
        final byte[] payload = ShaderDiskCache.get(key);
        return payload == null ? null : decodeTransform(payload);
    }

    public final void saveTransform(ShaderDiskCache.Key key, Transformed transformed) {
        ShaderDiskCache.put(key, encodeTransform(transformed));
    }

    final byte[] encode(Stage<M> stage) {
        final String source = stage.source();
        return StorePayloads.encode(stage.spirv().length + (source == null ? 0 : source.length()) + 4096, out -> {
            out.writeInt(formatVersion);
            writeBytes(out, stage.spirv());
            StageReflectionCodec.write(out, stage.reflection());
            writeBindings(out, stage.bindingMap());
            writeSortedStrs(out, stage.boolUniforms());
            writeIntsByName(out, stage.uniformDefaults());
            writeStr(out, source);
        });
    }

    final @Nullable Stage<M> decode(byte[] data) {
        return StorePayloads.decode(data, in -> in.getInt() == formatVersion
            ? new Stage<>(readBytes(in), StageReflectionCodec.read(in), readBindings(in),
                readStrSet(in), readIntsByName(in), readStr(in)) : null);
    }

    final byte[] encodeTransform(Transformed transformed) {
        return StorePayloads.encode(transformed.source().length() + 256, out -> {
            out.writeInt(formatVersion);
            writeStr(out, transformed.source());
            writeSortedStrs(out, transformed.boolUniforms());
            writeIntsByName(out, transformed.uniformDefaults());
            writeSortedStrs(out, transformed.explicitVsInputs());
        });
    }

    final @Nullable Transformed decodeTransform(byte[] data) {
        return StorePayloads.decode(data, in -> in.getInt() == formatVersion
            ? new Transformed(readStr(in), readStrSet(in), readIntsByName(in), readStrSet(in)) : null);
    }
}

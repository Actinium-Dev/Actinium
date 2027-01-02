package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager.GraphicsBindingMap;
import com.gtnewhorizons.angelica.sdlgpu.shader.UniformBlockBindings.Block;
import com.gtnewhorizons.angelica.spirv.transform.ShaderTransform.Transformed;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflection;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflectionCodec;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.util.Map;
import java.util.Set;

import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.readBytes;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.readCount;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.readInts;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.readIntsByName;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.readStr;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.readStrSet;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.writeBytes;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.writeInts;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.writeIntsByName;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.writeSortedStrs;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.writeStr;

final class ShaderStageSerializer {
    private static final Logger LOG = LogManager.getLogger("Actinium-SDLGPU");
    private static final int STAGE_VERSION = 23;
    private static final int TRANSFORM_VERSION = 14;

    record Stage(byte[] spirv, StageReflection reflection, GraphicsBindingMap bindingMap, Set<String> boolUniforms,
                 Map<String, int[]> uniformDefaults, String source) {}

    private ShaderStageSerializer() {}

    static byte[] encode(Stage stage) {
        final String source = stage.source();
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream(stage.spirv().length + (source == null ? 0 : source.length()) + 4096);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(STAGE_VERSION);
            writeBytes(out, stage.spirv());
            StageReflectionCodec.write(out, stage.reflection());
            final GraphicsBindingMap bindingMap = stage.bindingMap();
            writeInts(out, bindingMap.samplerGlSlots());
            writeInts(out, bindingMap.roStorageTextureGlSlots());
            writeInts(out, bindingMap.rwStorageTextureGlSlots());
            writeInts(out, bindingMap.roSsboGlSlots());
            out.writeInt(bindingMap.blocks().length);
            for (Block block : bindingMap.blocks()) {
                writeStr(out, block.name());
                out.writeInt(block.binding());
                out.writeInt(block.size());
                writeStr(out, block.layout());
            }
            writeSortedStrs(out, stage.boolUniforms());
            writeIntsByName(out, stage.uniformDefaults());
            writeStr(out, source);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    static Stage decode(byte[] data) {
        try {
            final ByteBuffer in = ByteBuffer.wrap(data);
            if (in.getInt() != STAGE_VERSION) return null;
            final byte[] spirv = readBytes(in);
            final StageReflection reflection = StageReflectionCodec.read(in);
            final GraphicsBindingMap bindingMap = new GraphicsBindingMap(readInts(in), readInts(in), readInts(in), readInts(in), readBlocks(in));
            final Set<String> bools = readStrSet(in);
            return new Stage(spirv, reflection, bindingMap, bools, readIntsByName(in), readStr(in));
        } catch (RuntimeException e) {
            LOG.warn("Invalid cached SDL GPU shader stage; recompiling the source", e);
            return null;
        }
    }

    private static Block[] readBlocks(ByteBuffer in) {
        int count = readCount(in);
        if (count == 0) return Block.EMPTY;
        var blocks = new Block[count];
        for (int i = 0; i < count; i++) blocks[i] = new Block(readStr(in), in.getInt(), in.getInt(), readStr(in));
        return blocks;
    }

    static byte[] encodeTransform(Transformed transform) {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream(transform.source().length() + 256);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(TRANSFORM_VERSION);
            writeStr(out, transform.source());
            writeSortedStrs(out, transform.boolUniforms());
            writeIntsByName(out, transform.uniformDefaults());
            writeSortedStrs(out, transform.explicitVsInputs());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    static Transformed decodeTransform(byte[] data) {
        try {
            final ByteBuffer in = ByteBuffer.wrap(data);
            if (in.getInt() != TRANSFORM_VERSION) return null;
            final String source = readStr(in);
            final Set<String> bools = readStrSet(in);
            return new Transformed(source, bools, readIntsByName(in), readStrSet(in));
        } catch (RuntimeException e) {
            LOG.warn("Invalid cached SDL GPU shader transformation; transforming the source again", e);
            return null;
        }
    }
}

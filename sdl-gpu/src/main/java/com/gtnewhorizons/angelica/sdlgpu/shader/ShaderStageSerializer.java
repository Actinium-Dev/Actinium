package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager.GraphicsBindingMap;
import com.gtnewhorizons.angelica.sdlgpu.shader.UniformBlockBindings.Block;
import com.gtnewhorizons.angelica.spirv.transform.ShaderTransform.Transformed;
import com.gtnewhorizons.angelica.spirv.reflect.BlockReflection;
import com.gtnewhorizons.angelica.spirv.reflect.ResourceCounts;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflection;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflection.UniformDeclaration;
import com.gtnewhorizons.angelica.spirv.reflect.StageVariable;
import com.gtnewhorizons.angelica.spirv.reflect.UboMember;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.util.List;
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
    private static final int STAGE_VERSION = 18;
    private static final int TRANSFORM_VERSION = 12;

    record Stage(byte[] spirv, StageReflection reflection, GraphicsBindingMap bindingMap, Set<String> boolUniforms,
                 Map<String, int[]> uniformDefaults, String source) {}

    private interface Reader<T> {
        T read(ByteBuffer in);
    }

    private interface Writer<T> {
        void write(DataOutputStream out, T value) throws IOException;
    }

    private ShaderStageSerializer() {}

    static byte[] encode(Stage stage) {
        final String source = stage.source();
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream(stage.spirv().length + (source == null ? 0 : source.length()) + 4096);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(STAGE_VERSION);
            writeBytes(out, stage.spirv());
            writeReflection(out, stage.reflection());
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
            final StageReflection reflection = readReflection(in);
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

    private static void writeReflection(DataOutputStream out, StageReflection r) throws IOException {
        out.writeInt(r.counts().numSamplers());
        out.writeInt(r.counts().numUBOs());
        out.writeInt(r.counts().numStorageBuffers());
        out.writeInt(r.counts().numStorageTextures());
        writeStrList(out, r.samplerNames());
        writeStrList(out, r.unusedOpaqueNames());
        writeStrList(out, r.extraUniformNames());
        writeStrList(out, r.storageImageNames());
        out.writeInt(r.uboSize());
        writeList(out, r.uboMembers(), ShaderStageSerializer::writeMember);
        writeList(out, r.declarations(), (stream, declaration) -> {
            writeStr(stream, declaration.name());
            writeStr(stream, declaration.type());
            stream.writeBoolean(declaration.structure());
            stream.writeBoolean(declaration.singleElementArray());
        });
        writeList(out, r.inputs(), ShaderStageSerializer::writeVariable);
        writeList(out, r.outputs(), ShaderStageSerializer::writeVariable);
        out.writeBoolean(r.hasFlatInputs());
        out.writeInt(r.maxOutputLocation());
        out.writeInt(r.numReadonlyStorageBuffers());
        out.writeInt(r.numReadwriteStorageBuffers());
        out.writeInt(r.numReadonlyStorageTextures());
        out.writeInt(r.numReadwriteStorageTextures());
        out.writeInt(r.blocks().length);
        for (BlockReflection b : r.blocks()) {
            out.writeInt(b.size());
            out.writeInt(b.binding());
            writeList(out, b.members(), ShaderStageSerializer::writeMember);
            out.writeBoolean(b.readOnly());
        }
    }

    private static StageReflection readReflection(ByteBuffer in) {
        final ResourceCounts counts = new ResourceCounts(in.getInt(), in.getInt(), in.getInt(), in.getInt());
        final List<String> samplerNames = readStrList(in);
        final List<String> unusedOpaqueNames = readStrList(in);
        final List<String> extraNames = readStrList(in);
        final List<String> storageImageNames = readStrList(in);
        final int uboSize = in.getInt();
        final List<UboMember> uboMembers = readList(in, ShaderStageSerializer::readMember);
        final var declarations = readList(in, data -> new UniformDeclaration(readStr(data), readStr(data),
            data.get() != 0, data.get() != 0));
        final List<StageVariable> inputs = readList(in, ShaderStageSerializer::readVariable);
        final List<StageVariable> outputs = readList(in, ShaderStageSerializer::readVariable);
        final boolean hasFlatInputs = in.get() != 0;
        final int maxOutputLocation = in.getInt();
        final int roBuf = in.getInt();
        final int rwBuf = in.getInt();
        final int roTex = in.getInt();
        final int rwTex = in.getInt();
        final int blockCount = readCount(in);
        final BlockReflection[] blocks = new BlockReflection[blockCount];
        for (int b = 0; b < blockCount; b++) {
            blocks[b] = new BlockReflection(in.getInt(), in.getInt(), readList(in, ShaderStageSerializer::readMember), in.get() != 0);
        }
        return new StageReflection(counts, samplerNames, unusedOpaqueNames, extraNames, storageImageNames, uboSize, uboMembers, inputs, outputs,
            maxOutputLocation, roBuf, rwBuf, roTex, rwTex, blocks, hasFlatInputs, declarations);
    }

    private static void writeVariable(DataOutputStream out, StageVariable v) throws IOException {
        writeStr(out, v.name());
        out.writeInt(v.location());
        out.writeInt(v.locationCount());
        out.writeInt(v.binaryOffset());
        out.writeBoolean(v.patch());
        out.writeInt(v.vecSize());
        out.writeInt(v.baseType());
        out.writeBoolean(v.explicit());
        out.writeBoolean(v.active());
    }

    private static StageVariable readVariable(ByteBuffer in) {
        return new StageVariable(readStr(in), in.getInt(), in.getInt(), in.getInt(), in.get() != 0,
            in.getInt(), in.getInt(), in.get() != 0, in.get() != 0);
    }

    private static void writeMember(DataOutputStream out, UboMember m) throws IOException {
        writeStr(out, m.name());
        out.writeInt(m.offset());
        out.writeInt(m.size());
        out.writeInt(m.arrayStride());
        out.writeInt(m.vectorSize());
        out.writeInt(m.columns());
        out.writeInt(m.baseType());
        out.writeInt(m.arrayLen());
    }

    private static UboMember readMember(ByteBuffer in) {
        return new UboMember(readStr(in), in.getInt(), in.getInt(), in.getInt(), in.getInt(), in.getInt(), in.getInt(), in.getInt());
    }

    private static <T> void writeList(DataOutputStream out, List<T> list, Writer<T> writer) throws IOException {
        out.writeInt(list.size());
        final var size = list.size();
        final Object[] array = list instanceof ObjectArrayList<T> arrayList ? arrayList.elements() : null;
        for (int i = 0; i < size; i++) {
            @SuppressWarnings("unchecked")
            T element = array == null ? list.get(i) : (T) array[i];
            writer.write(out, element);
        }
    }

    private static <T> List<T> readList(ByteBuffer in, Reader<T> reader) {
        final int n = readCount(in);
        final List<T> out = new ObjectArrayList<>(n);
        for (int i = 0; i < n; i++) out.add(reader.read(in));
        return out;
    }

    private static void writeStrList(DataOutputStream out, List<String> list) throws IOException {
        writeList(out, list, ShaderCacheIO::writeStr);
    }

    private static List<String> readStrList(ByteBuffer in) {
        return readList(in, ShaderCacheIO::readStr);
    }
}

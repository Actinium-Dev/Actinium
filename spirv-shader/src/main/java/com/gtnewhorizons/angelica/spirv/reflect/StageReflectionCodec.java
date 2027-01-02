package com.gtnewhorizons.angelica.spirv.reflect;

import com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflection.UniformDeclaration;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;

import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.List;

import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.readCount;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.readStr;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO.writeStr;

public final class StageReflectionCodec {
    private StageReflectionCodec() {}

    /** Decodes a single entry from the stage payload. */
    private interface Reader<T> {
        /** Advances the payload to the next entry. */
        T read(ByteBuffer in);
    }

    /** Encodes a single entry in a stage payload. */
    private interface Writer<T> {
        /** Writes the entry without its list length. */
        void write(DataOutputStream out, T value) throws IOException;
    }

    public static void write(DataOutputStream out, StageReflection r) throws IOException {
        out.writeInt(r.counts().numSamplers());
        out.writeInt(r.counts().numUBOs());
        out.writeInt(r.counts().numStorageBuffers());
        out.writeInt(r.counts().numStorageTextures());
        writeStrList(out, r.samplerNames());
        writeStrList(out, r.unusedOpaqueNames());
        writeStrList(out, r.extraUniformNames());
        writeStrList(out, r.storageImageNames());
        out.writeInt(r.uboSize());
        writeList(out, r.uboMembers(), StageReflectionCodec::writeMember);
        writeList(out, r.declarations(), (stream, declaration) -> {
            writeStr(stream, declaration.name());
            writeStr(stream, declaration.type());
            stream.writeBoolean(declaration.structure());
            stream.writeBoolean(declaration.singleElementArray());
        });
        writeList(out, r.inputs(), StageReflectionCodec::writeVariable);
        writeList(out, r.outputs(), StageReflectionCodec::writeVariable);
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
            writeList(out, b.members(), StageReflectionCodec::writeMember);
            out.writeBoolean(b.readOnly());
        }
    }

    public static StageReflection read(ByteBuffer in) {
        final ResourceCounts counts = new ResourceCounts(in.getInt(), in.getInt(), in.getInt(), in.getInt());
        final List<String> samplerNames = readStrList(in);
        final List<String> unusedOpaqueNames = readStrList(in);
        final List<String> extraNames = readStrList(in);
        final List<String> storageImageNames = readStrList(in);
        final int uboSize = in.getInt();
        final List<UboMember> uboMembers = readList(in, StageReflectionCodec::readMember);
        final var declarations = readList(in, data -> new UniformDeclaration(readStr(data), readStr(data),
            data.get() != 0, data.get() != 0));
        final List<StageVariable> inputs = readList(in, StageReflectionCodec::readVariable);
        final List<StageVariable> outputs = readList(in, StageReflectionCodec::readVariable);
        final boolean hasFlatInputs = in.get() != 0;
        final int maxOutputLocation = in.getInt();
        final int roBuf = in.getInt();
        final int rwBuf = in.getInt();
        final int roTex = in.getInt();
        final int rwTex = in.getInt();
        final int blockCount = readCount(in);
        final BlockReflection[] blocks = new BlockReflection[blockCount];
        for (int b = 0; b < blockCount; b++) {
            blocks[b] = new BlockReflection(in.getInt(), in.getInt(), readList(in, StageReflectionCodec::readMember), in.get() != 0);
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

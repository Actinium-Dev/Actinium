package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.Hashing;
import com.gtnewhorizons.angelica.sdlgpu.resource.TextureBuffer;
import com.gtnewhorizons.angelica.spirv.link.UniformMemberInfo;
import com.gtnewhorizons.angelica.spirv.uniform.Std140Writer;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.Arrays;

public final class UniformStaging {
    public ByteBuffer vsUniformBuf;
    public FloatBuffer vsUniformFb;
    public ByteBuffer fsUniformBuf;
    public FloatBuffer fsUniformFb;
    public boolean vsUniformDirty;
    public boolean fsUniformDirty;
    public float[][] uniformDataBySlot;
    public long[] uniformValueHashBySlot;
    private float[][] arrayScratchBySlot;

    public float[] arrayScratch(int location, int length) {
        if (arrayScratchBySlot == null) arrayScratchBySlot = new float[uniformDataBySlot.length][];
        float[] scratch = arrayScratchBySlot[location];
        if (scratch == null || scratch.length != length) {
            scratch = new float[length];
            arrayScratchBySlot[location] = scratch;
        }
        return scratch;
    }

    public void allocate(ShaderManager.ProgramObject prog) {
        if (prog.vertexUboSize > 0) {
            vsUniformBuf = MemoryUtilities.memCalloc(prog.vertexUboSize);
            vsUniformFb = vsUniformBuf.asFloatBuffer();
        }
        if (prog.fragmentUboSize > 0) {
            fsUniformBuf = MemoryUtilities.memCalloc(prog.fragmentUboSize);
            fsUniformFb = fsUniformBuf.asFloatBuffer();
        }
        uniformDataBySlot = new float[prog.uniformSlotCount][];
        uniformValueHashBySlot = new long[prog.uniformSlotCount];
        for (var entry : prog.uniformDefaults.entrySet()) {
            applyDefault(prog, prog.nameToLocation.getInt(entry.getKey()), entry.getValue());
        }
    }

    public void setTextureBuffer(ShaderManager.ProgramObject program, int location, TextureBuffer view, long bytes) {
        int width = view == null ? 0 : view.width(bytes);
        int format = view == null ? 0 : view.format();
        long signature = ((long) format << 32) | width;
        if (uniformValueHashBySlot[location] == signature || memberForWords(program, location, 4) == null) return;
        // Geometry programs may lend their own uniform arrays to this executable.
        float[] data = arrayScratch(location, 4);
        if (view == null) Arrays.fill(data, 0f);
        else view.writeParameters(width, data);
        uniformDataBySlot[location] = data;
        uniformValueHashBySlot[location] = signature;
        writeStages(program, location, data, true);
    }

    private static UniformMemberInfo memberForWords(ShaderManager.ProgramObject prog, int slot, int count) {
        if (slot < 0 || slot >= prog.uniformSlotCount || prog.anyBlockMemberInfo(slot) != null) return null;
        final var info = prog.memberInfo(slot);
        return info != null && count == info.wordsPerElement() * info.arrayLen() ? info : null;
    }

    private void applyDefault(ShaderManager.ProgramObject prog, int slot, int[] words) {
        final var info = memberForWords(prog, slot, words.length);
        if (info == null) return;
        final float[] data = new float[words.length];
        for (int i = 0; i < words.length; i++) data[i] = Float.intBitsToFloat(words[i]);
        uniformDataBySlot[slot] = data;
        if (info.arrayStride() > 0) {
            long hash = Hashing.emptyUniformArray(info.arrayLen());
            for (int i = 0; i < words.length; i++) hash ^= Hashing.arrayHashTerm(i, words[i]);
            uniformValueHashBySlot[slot] = hash;
        } else {
            uniformValueHashBySlot[slot] = Hashing.uniformValue(data);
        }
        writeStages(prog, slot, data, false);
    }

    private void writeStages(ShaderManager.ProgramObject prog, int slot, float[] data, boolean dirty) {
        final var vs = prog.vsInfoBySlot[slot];
        final var fs = prog.fsInfoBySlot[slot];
        if (vs != null) {
            Std140Writer.write(vsUniformFb, vs, data, vs.arrayLen());
            vsUniformDirty |= dirty;
        }
        if (fs != null) {
            Std140Writer.write(fsUniformFb, fs, data, fs.arrayLen());
            fsUniformDirty |= dirty;
        }
    }

    public void free() {
        if (vsUniformBuf != null) { MemoryUtilities.memFree(vsUniformBuf); vsUniformBuf = null; vsUniformFb = null; }
        if (fsUniformBuf != null) { MemoryUtilities.memFree(fsUniformBuf); fsUniformBuf = null; fsUniformFb = null; }
    }
}

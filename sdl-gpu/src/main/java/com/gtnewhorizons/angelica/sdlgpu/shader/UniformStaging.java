package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.Hashing;
import com.gtnewhorizons.angelica.sdlgpu.resource.TextureBuffer;
import com.gtnewhorizons.angelica.spirv.uniform.Std140Writer;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;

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
        if (uniformValueHashBySlot[location] == signature) return;
        applyDefault(program, location, view == null ? new int[4] : view.parameters(bytes));
        uniformValueHashBySlot[location] = signature;
        vsUniformDirty = fsUniformDirty = true;
    }

    private void applyDefault(ShaderManager.ProgramObject prog, int slot, int[] words) {
        if (slot < 0 || slot >= prog.uniformSlotCount || prog.anyBlockMemberInfo(slot) != null) return;
        final var info = prog.memberInfo(slot);
        if (info == null || words.length != info.wordsPerElement() * info.arrayLen()) return;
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
        final var vs = prog.vertex.infoBySlot[slot];
        final var fs = prog.secondUniformStage().infoBySlot[slot];
        if (vs != null) Std140Writer.write(vsUniformFb, vs, data, vs.arrayLen());
        if (fs != null) Std140Writer.write(fsUniformFb, fs, data, fs.arrayLen());
    }

    public void free() {
        if (vsUniformBuf != null) { MemoryUtilities.memFree(vsUniformBuf); vsUniformBuf = null; vsUniformFb = null; }
        if (fsUniformBuf != null) { MemoryUtilities.memFree(fsUniformBuf); fsUniformBuf = null; fsUniformFb = null; }
    }
}

package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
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
    }

    public void free() {
        if (vsUniformBuf != null) { MemoryUtilities.memFree(vsUniformBuf); vsUniformBuf = null; vsUniformFb = null; }
        if (fsUniformBuf != null) { MemoryUtilities.memFree(fsUniformBuf); fsUniformBuf = null; fsUniformFb = null; }
    }
}

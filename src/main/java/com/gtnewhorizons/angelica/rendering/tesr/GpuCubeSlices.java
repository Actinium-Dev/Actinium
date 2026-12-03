package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizons.angelica.rendering.tesr.RetainedTesrGroups.TexRun;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;

/** Retains backend tokens and source ranges for every capacity fragment of a texture run. */
final class GpuCubeSlices {
    static final class Slice {
        TexRun run;
        TexRun segment;
        int firstPart, firstCube;
        int parts, cubes;
        long token;
        int epoch, buffer;
        boolean replayed;
    }

    private final ObjectArrayList<Slice> pool = new ObjectArrayList<>();
    private int size;

    Slice append() {
        if (size == pool.size()) pool.add(new Slice());
        return pool.get(size++);
    }

    Slice get(int index) { return pool.get(index); }
    int size() { return size; }
    void clear() { size = 0; }
}

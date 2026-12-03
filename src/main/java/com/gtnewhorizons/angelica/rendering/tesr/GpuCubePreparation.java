package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizons.angelica.glsm.streaming.GpuCubeInstances;
import com.gtnewhorizons.angelica.glsm.streaming.GpuCubeLayout;
import com.gtnewhorizons.angelica.rendering.tesr.RetainedTesrGroups.InstanceColumns;
import com.gtnewhorizons.angelica.rendering.tesr.RetainedTesrGroups.TexRun;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;

/** Prepares adjacent ordered runs until input or expanded output requires a new storage generation. */
final class GpuCubePreparation {
    private final GpuCubeInputs inputs = new GpuCubeInputs();
    private final ObjectArrayList<GpuCubeSlices.Slice> pending = new ObjectArrayList<>();
    private InstanceColumns columns;
    private int runIndex, runEnd;
    private long pass;
    private boolean replay;
    private boolean started;
    private TexRun run;
    private boolean preparedThisBatch;
    long prepares, preparedBytes, draws, replayedDraws;

    void begin(InstanceColumns columns, int firstRun, int endRun, long pass, boolean replay) {
        this.columns = columns;
        runIndex = firstRun;
        runEnd = endRun;
        this.pass = pass;
        this.replay = replay;
        started = false;
        run = null;
    }

    boolean prepare(GpuCubeInstances backend) {
        while (runIndex < runEnd) {
            if (!started) {
                run = columns.runs.get(runIndex);
                if (replay && run.uploadGpu && run.uploadPass == pass && canReplay(backend, run.gpuSlices)) {
                    for (int index = 0; index < run.gpuSlices.size(); index++) {
                        final GpuCubeSlices.Slice slice = run.gpuSlices.get(index);
                        slice.replayed = true;
                        pending.add(slice);
                    }
                    runIndex++;
                    continue;
                }
                if (run.gpuSlices == null) run.gpuSlices = new GpuCubeSlices();
                run.gpuSlices.clear();
                inputs.begin(columns, run);
                started = true;
            }
            if (!preparedThisBatch && !pending.isEmpty()) return true;
            final int available = backend.availableInputBytes();
            final int output = backend.availableCubes();
            final int minimum = backend.inputBytes(1, 1);
            final int inputBudget = available < minimum && pending.isEmpty() ? backend.inputCapacityBytes() : available;
            final int cubeBudget = output == 0 && pending.isEmpty() ? backend.maxCubes() : output;
            if (inputBudget < minimum || cubeBudget <= 0) return !pending.isEmpty();
            final GpuCubeSlices.Slice slice = run.gpuSlices.append();
            if (!inputs.prepareNext(backend, inputBudget, cubeBudget, slice)) {
                throw new IllegalStateException("GPU cube storage cannot hold one part and one cube reference");
            }
            pending.add(slice);
            preparedThisBatch = true;
            prepares++;
            preparedBytes += (long) slice.parts * GpuCubeLayout.PART_STRIDE + (long) slice.cubes * GpuCubeLayout.REFERENCE_STRIDE;
            run.uploadGpu = true;
            run.uploadPass = pass;
            if (!inputs.hasRemaining()) {
                started = false;
                runIndex++;
            }
        }
        return !pending.isEmpty();
    }

    private static boolean canReplay(GpuCubeInstances backend, GpuCubeSlices slices) {
        if (slices == null || slices.size() == 0) return false;
        for (int index = 0; index < slices.size(); index++) {
            final GpuCubeSlices.Slice slice = slices.get(index);
            if (!backend.canReplay(slice.token, slice.epoch, slice.buffer)) return false;
        }
        return true;
    }

    int size() { return pending.size(); }
    GpuCubeSlices.Slice get(int index) { return pending.get(index); }

    void finish(GpuCubeInstances backend) {
        backend.finishDraws();
        pending.clear();
        preparedThisBatch = false;
    }

    void destroy() {
        pending.clear();
        columns = null;
        run = null;
        inputs.destroy();
    }
}

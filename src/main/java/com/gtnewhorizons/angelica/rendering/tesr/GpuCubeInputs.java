package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizons.angelica.glsm.ffp.CubeParams;
import com.gtnewhorizons.angelica.glsm.streaming.GpuCubeInputWriter;
import com.gtnewhorizons.angelica.glsm.streaming.GpuCubeInstances;
import com.gtnewhorizons.angelica.glsm.streaming.GpuCubeLayout;
import com.gtnewhorizons.angelica.glsm.streaming.ModelPoseSource;
import com.gtnewhorizons.angelica.rendering.tesr.RetainedTesrGroups.InstanceColumns;
import com.gtnewhorizons.angelica.rendering.tesr.RetainedTesrGroups.TexRun;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memPutInt;

/** Writes the selected ranges into their backend-owned upload reservation. */
final class GpuCubeInputs implements GpuCubeInputWriter {
    private GpuCubeInstances backend;
    private InstanceColumns columns;
    private TexRun run;
    private TexRun cursorSegment;
    private int cursorPart, cursorCube;
    private int remainingParts, remainingCubes;
    private GpuCubeSlices.Slice slice;
    private final GpuCubeSlices.Slice complete = new GpuCubeSlices.Slice();

    long prepare(GpuCubeInstances backend, InstanceColumns columns, TexRun run) {
        begin(columns, run);
        try {
            if (!prepareNext(backend, backend.inputCapacityBytes(), backend.maxCubes(), complete)) {
                throw new IllegalArgumentException("Cube run requires capacity fragments");
            }
            if (hasRemaining()) throw new IllegalArgumentException("Cube run requires capacity fragments");
            return complete.token;
        } finally {
            clear();
        }
    }

    void begin(InstanceColumns columns, TexRun run) {
        this.columns = run.source != null ? run.source : columns;
        this.run = run;
        cursorSegment = run;
        cursorPart = run.start;
        cursorCube = 0;
        remainingParts = run.parts;
        remainingCubes = run.instances;
    }

    boolean hasRemaining() { return remainingCubes > 0; }

    boolean prepareNext(GpuCubeInstances backend, int inputBytes, int cubeLimit, GpuCubeSlices.Slice destination) {
        if (!hasRemaining() || cubeLimit <= 0) return false;
        normalizeCursor();
        final int firstBytes = backend.inputBytes(1, 0);
        if ((long) firstBytes + GpuCubeLayout.REFERENCE_STRIDE > inputBytes) return false;
        destination.run = run;
        destination.segment = cursorSegment;
        destination.firstPart = cursorPart;
        destination.firstCube = cursorCube;
        int parts = 0, cubes = 0;
        final long compactBytes = (long) remainingParts * GpuCubeLayout.PART_STRIDE
            + (long) remainingCubes * GpuCubeLayout.REFERENCE_STRIDE;
        if (remainingCubes <= cubeLimit && compactBytes <= inputBytes
            && backend.inputBytes(remainingParts, remainingCubes) <= inputBytes) {
            parts = remainingParts;
            cubes = remainingCubes;
            remainingParts = remainingCubes = 0;
            cursorSegment = null;
        } else {
            while (remainingCubes > 0 && cubes < cubeLimit) {
                normalizeCursor();
                final int available = columns.cubes.get(cursorPart).length - cursorCube;
                if (available == 0) {
                    cursorPart++;
                    cursorCube = 0;
                    remainingParts--;
                    continue;
                }
                final int partBytes = backend.inputBytes(parts + 1, 0);
                final int references = (inputBytes - partBytes) / GpuCubeLayout.REFERENCE_STRIDE - cubes;
                final int count = Math.min(available, Math.min(cubeLimit - cubes, references));
                if (count <= 0) break;
                parts++;
                cubes += count;
                remainingCubes -= count;
                cursorCube += count;
                if (count < available) break;
                cursorPart++;
                cursorCube = 0;
                remainingParts--;
            }
        }
        if (cubes == 0) return false;
        destination.parts = parts;
        destination.cubes = cubes;
        destination.replayed = false;
        this.backend = backend;
        slice = destination;
        try {
            destination.token = backend.prepare(parts, cubes, this);
            destination.epoch = backend.epoch();
            destination.buffer = backend.bufferId();
        } finally {
            this.backend = null;
            slice = null;
        }
        return true;
    }

    private void normalizeCursor() {
        while (cursorSegment != null && cursorPart >= cursorSegment.end) {
            cursorSegment = cursorSegment.next;
            if (cursorSegment != null) cursorPart = cursorSegment.start;
            cursorCube = 0;
        }
    }

    @Override
    public ModelPoseSource poseSource() {
        return columns.compact == null ? null : columns.compact.poseSource();
    }

    @Override
    public void write(long partAddress, long referenceAddress) {
        final boolean overrideColor = run.source != null;
        int partIndex = 0, references = slice.cubes;
        TexRun segment = slice.segment;
        int part = slice.firstPart, firstCube = slice.firstCube;
        while (references > 0) {
            while (part >= segment.end) {
                segment = segment.next;
                part = segment.start;
            }
            final CubeParams[] cubes = columns.cubes.get(part);
            final int firstDescriptor;
            if (!overrideColor && columns.compact != null && columns.compact.contains(part)) {
                columns.compact.copyPart(partAddress, part);
                firstDescriptor = columns.compact.descriptor(part);
            } else {
                final EntityTextureAtlas.Slot slot = overrideColor ? null : columns.atlasSlot(part);
                final EntityTextureAtlas.Slot region = slot != null ? slot : EntityTextureAtlas.Slot.WHOLE_TEXTURE;
                final GpuCubeGeometry geometry = columns.geometry(part);
                firstDescriptor = geometry != null ? geometry.descriptor(backend, slot)
                    : backend.register(cubes, slot, region.u, region.v, region.w, region.h);
                GpuCubeLayout.writePart(partAddress,
                    columns.matrices, part * 16, columns.lights.getInt(part),
                    overrideColor ? run.color : columns.colors.getInt(part), columns.overlays.getInt(part),
                    columns.infos.getLong(part), columns.scales.getFloat(part));
            }
            partAddress += GpuCubeLayout.PART_STRIDE;
            final int count = Math.min(references, cubes.length - firstCube);
            for (int cube = firstCube; cube < firstCube + count; cube++) {
                memPutInt(referenceAddress, partIndex);
                memPutInt(referenceAddress + 4, firstDescriptor + cube);
                referenceAddress += GpuCubeLayout.REFERENCE_STRIDE;
            }
            references -= count;
            partIndex++;
            part++;
            firstCube = 0;
        }
    }

    long allocatedBytes() {
        return 0;
    }

    void destroy() {
        clear();
    }

    private void clear() {
        backend = null;
        columns = null;
        run = null;
        cursorSegment = null;
        slice = null;
    }
}

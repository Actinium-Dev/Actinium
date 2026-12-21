package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.ffp.CubeParams;
import com.gtnewhorizons.angelica.glsm.ffp.Instancing;
import com.gtnewhorizons.angelica.glsm.streaming.GpuCubeDescriptors;
import com.gtnewhorizons.angelica.glsm.streaming.GpuCubeInputWriter;
import com.gtnewhorizons.angelica.glsm.streaming.GpuCubeInstances;
import com.gtnewhorizons.angelica.glsm.streaming.GpuCubeLayout;
import com.gtnewhorizons.angelica.rendering.tesr.RetainedTesrGroups.InstanceColumns;
import com.gtnewhorizons.angelica.rendering.tesr.RetainedTesrGroups.TexRun;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GpuCubePreparationTest {
    @Test
    void oversizedPartsKeepReferenceOrderAcrossGenerationsAndReplay() {
        final InstanceColumns columns = columns(53, 3, 7);
        final GpuCubePreparation preparation = new GpuCubePreparation();
        final BoundedBackend backend = new BoundedBackend(256);
        try {
            final List<Integer> expected = new ArrayList<>();
            int descriptor = 0;
            for (int part = 0; part < columns.cubes.size(); part++) {
                for (int cube = 0; cube < columns.cubes.get(part).length; cube++) expected.add((part + 1) * 1000 + descriptor++);
            }
            preparation.begin(columns, 0, columns.runs.size(), 1, false);
            assertEquals(expected, consume(preparation, backend));
            assertTrue(backend.prepares > columns.runs.size());
            assertTrue(columns.runs.get(0).gpuSlices.size() >= 3);
            preparation.begin(columns, 0, columns.runs.size(), 1, true);
            assertEquals(expected, consume(preparation, backend));
        } finally {
            preparation.destroy();
            backend.destroy();
        }
    }

    @Test
    void adjacentRunsPrepareTogetherAndTheirOpaqueTokensReplayWithoutUploading() {
        final InstanceColumns columns = columns(2, 3, 4);
        final GpuCubePreparation preparation = new GpuCubePreparation();
        final BoundedBackend backend = new BoundedBackend(4096);
        try {
            preparation.begin(columns, 0, columns.runs.size(), 1, false);
            assertTrue(preparation.prepare(backend));
            assertEquals(columns.runs.size(), backend.prepares);
            assertEquals(0, backend.draws);
            assertEquals(columns.runs.size(), preparation.size());
            for (int index = preparation.size() - 1; index >= 0; index--) backend.draw(preparation.get(index));
            preparation.finish(backend);
            final int prepared = backend.prepares;
            preparation.begin(columns, 0, columns.runs.size(), 1, true);
            assertEquals(List.of(1000, 1001, 2002, 2003, 2004, 3005, 3006, 3007, 3008), consume(preparation, backend));
            assertEquals(prepared, backend.prepares);
        } finally {
            preparation.destroy();
            backend.destroy();
        }
    }

    private static List<Integer> consume(GpuCubePreparation preparation, BoundedBackend backend) {
        final List<Integer> result = new ArrayList<>();
        while (preparation.prepare(backend)) {
            for (int index = 0; index < preparation.size(); index++) {
                for (int value : backend.draw(preparation.get(index))) result.add(value);
            }
            preparation.finish(backend);
        }
        return result;
    }

    private static InstanceColumns columns(int... cubeCounts) {
        final InstanceColumns columns = new InstanceColumns();
        for (int part = 0; part < cubeCounts.length; part++) {
            final CubeParams[] cubes = new CubeParams[cubeCounts[part]];
            for (int cube = 0; cube < cubes.length; cube++) cubes[cube] = new CubeParams(0, 0, 0, 1, 1, 1, 0, 0, .125F, .125F, .125F, .125F);
            columns.addCubes(null, cubes, 1, new Matrix4f(), 0, part + 1, 0, 0, null);
            final TexRun run = new TexRun();
            run.start = part;
            run.end = part + 1;
            run.parts = 1;
            run.instances = cubes.length;
            columns.runs.add(run);
        }
        return columns;
    }

    private static final class BoundedBackend implements GpuCubeInstances {
        private record Record(int epoch, int[] colors) {}
        private final int capacity;
        private final GpuCubeDescriptors descriptors = new GpuCubeDescriptors();
        private final Long2ObjectOpenHashMap<Record> records = new Long2ObjectOpenHashMap<>();
        private int position, epoch, queued, prepares, draws;
        private long token = 31;

        private BoundedBackend(int capacity) { this.capacity = capacity; }
        @Override public Instancing instancing() { return Instancing.SHARED_CUBE; }
        @Override public int inputCapacityBytes() { return capacity; }
        @Override public int availableInputBytes() { return Math.max(0, capacity - (position + 79) / 80 * 80); }
        @Override public int register(CubeParams[] cubes, Object region, float u, float v, float w, float h) {
            return descriptors.register(cubes, region, u, v, w, h);
        }
        @Override public void retire(CubeParams[] cubes, Object region) { descriptors.retire(cubes, region); }
        @Override public long prepare(int partCount, int cubeCount, GpuCubeInputWriter writer) {
            final int bytes = inputBytes(partCount, cubeCount);
            if (availableInputBytes() < bytes) {
                assertEquals(0, queued, "A storage generation changed before its prepared draws");
                position = 0;
                epoch++;
            }
            assertTrue(bytes <= capacity);
            final ByteBuffer input = MemoryUtilities.memAlloc(bytes);
            try {
                writer.write(MemoryUtilities.memAddress(input), MemoryUtilities.memAddress(input) + (long) partCount * GpuCubeLayout.PART_STRIDE);
                final int[] colors = new int[cubeCount];
                for (int cube = 0; cube < cubeCount; cube++) {
                    final int part = input.getInt(partCount * GpuCubeLayout.PART_STRIDE + cube * GpuCubeLayout.REFERENCE_STRIDE);
                    colors[cube] = input.getInt(part * GpuCubeLayout.PART_STRIDE + 48) * 1000
                        + input.getInt(partCount * GpuCubeLayout.PART_STRIDE + cube * GpuCubeLayout.REFERENCE_STRIDE + 4);
                }
                token += 37;
                records.put(token, new Record(epoch, colors));
                position = (position + 79) / 80 * 80 + bytes;
                prepares++;
                queued++;
                return token;
            } finally {
                MemoryUtilities.memFree(input);
            }
        }
        int[] draw(GpuCubeSlices.Slice slice) {
            bind(slice.token);
            assertEquals(slice.cubes, records.get(slice.token).colors.length);
            draws++;
            return records.get(slice.token).colors;
        }
        @Override public void bind(long token) { assertEquals(epoch, records.get(token).epoch); }
        @Override public void unbind() {}
        @Override public boolean canReplay(long token, int preparedEpoch, int buffer) { return preparedEpoch == epoch; }
        @Override public void finishDraws() { queued = 0; }
        @Override public long prepare(ByteBuffer parts, int partCount, ByteBuffer references, int cubeCount) { throw new AssertionError("direct writer expected"); }
        @Override public int epoch() { return epoch; }
        @Override public int bufferId() { return 7; }
        @Override public long allocatedBytes() { return 0; }
        @Override public void invalidateDescriptors() { descriptors.invalidate(); }
        @Override public void endFrame() { epoch++; position = 0; }
        @Override public void destroy() { descriptors.destroy(); }
    }
}

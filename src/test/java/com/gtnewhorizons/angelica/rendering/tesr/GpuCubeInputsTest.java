package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizons.angelica.glsm.ffp.CubeInstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.CubeParams;
import com.gtnewhorizons.angelica.glsm.ffp.InstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.Instancing;
import com.gtnewhorizons.angelica.glsm.streaming.GpuCubeDescriptors;
import com.gtnewhorizons.angelica.glsm.streaming.GpuCubeInstances;
import com.gtnewhorizons.angelica.glsm.streaming.GpuCubeInputWriter;
import com.gtnewhorizons.angelica.glsm.streaming.GpuCubeLayout;
import com.gtnewhorizons.angelica.rendering.tesr.RetainedTesrGroups.InstanceColumns;
import com.gtnewhorizons.angelica.rendering.tesr.RetainedTesrGroups.TexRun;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAlloc;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GpuCubeInputsTest {
    @Test
    void segmentedGatherPreservesCubeOutputAndSharesPartPoses() {
        final InstanceColumns columns = new InstanceColumns();
        final CubeParams[] geometry = cubes();
        final EntityTextureAtlas.Slot region = new EntityTextureAtlas.Slot(null, 83, 51, 64, 32);
        for (int part = 0; part < 4; part++) {
            columns.addCubes(null, geometry, 0.0625F + part * 0.01F,
                new Matrix4f().translation(part, -part, 2).rotateXYZ(0.1F * part, -0.2F, 0.3F).scale(0.5F, 1.2F, 0.7F),
                0x00A00070 + part, 0xFFABCD12 + part, 0x1000000 * part,
                InstancedAttribs.packEntityInfo(part, part + 1, -1), part % 2 == 0 ? region : null);
        }
        final TexRun run = range(2, 4);
        run.next = range(0, 2);
        run.parts = 4;
        run.instances = geometry.length * run.parts;
        verify(columns, run);
    }

    @Test
    void compactAndColumnPartsKeepTheirOwnFieldsWithoutMaterializingCompactMatrices() {
        final InstanceColumns columns = new InstanceColumns();
        final CubeParams[] cubes = cubes();
        final ExpansionOracle backend = new ExpansionOracle(cubes.length * 4);
        final GpuCubeGeometry geometry = new GpuCubeGeometry(cubes);
        final EntityTextureAtlas.Slot slot = new EntityTextureAtlas.Slot(null, 15, 27, 32, 32);
        for (int part = 0; part < 4; part++) {
            final Matrix4f pose = new Matrix4f().translation(part, 2 - part, 3).rotateXYZ(.1F, .2F, part * .3F);
            if ((part & 1) == 0) {
                columns.addCompactCubes(cubes, .0625F, pose, 0xA00070 + part, 0xFF123456 + part,
                    part << 24, InstancedAttribs.packEntityInfo(part, -1, part + 2), slot, geometry, backend);
            } else {
                columns.addCubes(null, cubes, .0625F, pose, 0xA00070 + part, 0xFF123456 + part,
                    part << 24, InstancedAttribs.packEntityInfo(part, -1, part + 2), slot);
            }
        }
        final TexRun run = range(0, 4);
        run.parts = 4;
        run.instances = cubes.length * 4;
        try {
            verify(columns, run, backend);
            assertEquals(0, columns.matrices[12]);
            assertEquals(0, columns.matrices[2 * 16 + 12]);
        } finally {
            geometry.retire();
            columns.compact.delete();
            backend.destroy();
        }
    }

    @Test
    void recoloredSourceUsesItsPoseAndWholeTextureCoordinates() {
        final InstanceColumns columns = new InstanceColumns();
        final CubeParams[] geometry = cubes();
        final EntityTextureAtlas.Slot region = new EntityTextureAtlas.Slot(null, 15, 27, 32, 32);
        columns.addCubes(null, geometry, 0.0625F, new Matrix4f().translation(2, 3, 4).rotateY(0.7F),
            0x00A00070, 0xFF456789, 0x12000000, InstancedAttribs.packEntityInfo(12, -1, 8), region);
        final TexRun run = range(0, 1);
        run.parts = 1;
        run.instances = geometry.length;
        run.source = columns;
        run.color = 0xFF998877;
        verify(new InstanceColumns(), run);
    }

    private static void verify(InstanceColumns columns, TexRun run) {
        final ExpansionOracle backend = new ExpansionOracle(run.instances);
        try {
            verify(columns, run, backend);
        } finally {
            backend.destroy();
        }
    }

    private static void verify(InstanceColumns columns, TexRun run, ExpansionOracle backend) {
        final GpuCubeInputs input = new GpuCubeInputs();
        final ByteBuffer expected = memAlloc(run.instances * CubeInstancedAttribs.STRIDE);
        try {
            final InstanceColumns source = run.source != null ? run.source : columns;
            long pointer = memAddress(expected);
            for (TexRun segment = run; segment != null; segment = segment.next) {
                pointer = source.writeCubeRange(pointer, segment.start, segment.end, run.source != null, run.color);
            }
            input.prepare(backend, columns, run);
            assertEquals(expected, backend.expanded);
            assertEquals(run.parts, backend.parts);
            assertEquals(run.instances, backend.cubes);
            assertTrue(backend.parts < backend.cubes);
            final long revision = backend.descriptors.revision();
            input.prepare(backend, columns, run);
            assertEquals(revision, backend.descriptors.revision());
            assertEquals(expected, backend.expanded);
        } finally {
            memFree(expected);
            input.destroy();
        }
    }

    private static TexRun range(int start, int end) {
        final TexRun run = new TexRun();
        run.start = start;
        run.end = end;
        return run;
    }

    private static CubeParams[] cubes() {
        return new CubeParams[] {
            CubeParams.of(64, 32, false, 4, 8, -2, -3, 1, 4, 5, 6, 0.25F),
            CubeParams.of(64, 32, true, 16, 4, 1, 2, -3, 2, 3, 4, 0)
        };
    }

    private static final class ExpansionOracle implements GpuCubeInstances {
        final GpuCubeDescriptors descriptors = new GpuCubeDescriptors();
        final ByteBuffer expanded;
        int parts, cubes;

        ExpansionOracle(int cubes) {
            expanded = memAlloc(cubes * CubeInstancedAttribs.STRIDE);
        }

        @Override
        public void retire(CubeParams[] cubes, Object regionKey) { descriptors.retire(cubes, regionKey); }

        @Override
        public Instancing instancing() { return Instancing.CUBE; }

        @Override
        public int register(CubeParams[] cubes, Object regionKey, float u, float v, float w, float h) {
            return descriptors.register(cubes, regionKey, u, v, w, h);
        }

        @Override
        public long prepare(int partCount, int cubeCount, GpuCubeInputWriter writer) {
            final ByteBuffer input = memAlloc(partCount * GpuCubeLayout.PART_STRIDE);
            final ByteBuffer refs = memAlloc(cubeCount * GpuCubeLayout.REFERENCE_STRIDE);
            try {
                writer.write(memAddress(input), memAddress(refs));
                return prepare(input, partCount, refs, cubeCount);
            } finally {
                memFree(input);
                memFree(refs);
            }
        }

        @Override
        public long prepare(ByteBuffer input, int partCount, ByteBuffer refs, int cubeCount) {
            parts = partCount;
            cubes = cubeCount;
            final ByteBuffer descriptions = descriptors.buffer();
            for (int cube = 0; cube < cubeCount; cube++) {
                final int part = refs.getInt(cube * GpuCubeLayout.REFERENCE_STRIDE) * GpuCubeLayout.PART_STRIDE;
                final int descriptor = refs.getInt(cube * GpuCubeLayout.REFERENCE_STRIDE + 4) * GpuCubeLayout.DESCRIPTOR_STRIDE;
                final int output = cube * CubeInstancedAttribs.STRIDE;
                final float scale = input.getFloat(part + GpuCubeLayout.PART_SCALE);
                final float tx = descriptions.getFloat(descriptor) * scale;
                final float ty = descriptions.getFloat(descriptor + 4) * scale;
                final float tz = descriptions.getFloat(descriptor + 8) * scale;
                final float sx = descriptions.getFloat(descriptor + 16) * scale;
                final float sy = descriptions.getFloat(descriptor + 20) * scale;
                final float sz = descriptions.getFloat(descriptor + 24) * scale;
                for (int row = 0; row < 3; row++) {
                    final int source = part + row * 16;
                    final int destination = output + row * 16;
                    final float c0 = input.getFloat(source), c1 = input.getFloat(source + 4), c2 = input.getFloat(source + 8);
                    expanded.putFloat(destination, c0 * sx).putFloat(destination + 4, c1 * sy).putFloat(destination + 8, c2 * sz);
                    expanded.putFloat(destination + 12, input.getFloat(source + 12) + c0 * tx + c1 * ty + c2 * tz);
                }
                expanded.putInt(output + 48, input.getInt(part + 48)).putInt(output + 52, input.getInt(part + 52));
                expanded.putLong(output + 56, input.getLong(part + 56));
                final int light = input.getInt(part + GpuCubeLayout.PART_LIGHT);
                expanded.putFloat(output + 64, (short) light).putFloat(output + 68, (short) (light >>> 16));
                expanded.putFloat(output + 72, descriptions.getFloat(descriptor + 48)).putFloat(output + 76, descriptions.getFloat(descriptor + 52));
                for (int uv = 0; uv < 16; uv += 4) expanded.putFloat(output + 80 + uv, descriptions.getFloat(descriptor + 32 + uv));
            }
            return 0;
        }

        @Override
        public void bind(long token) {}
        @Override
        public void unbind() {}
        @Override
        public int epoch() { return 0; }
        @Override
        public int bufferId() { return 0; }
        @Override
        public long allocatedBytes() { return descriptors.allocatedBytes() + expanded.capacity(); }
        @Override
        public void invalidateDescriptors() { descriptors.invalidate(); }
        @Override
        public void endFrame() {}
        @Override
        public void destroy() {
            descriptors.destroy();
            memFree(expanded);
        }
    }
}

package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizons.angelica.glsm.ffp.CubeInstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.CubeParams;
import com.gtnewhorizons.angelica.glsm.ffp.InstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.TemplateAtlasInstancedAttribs;
import com.gtnewhorizons.angelica.rendering.tesr.RetainedTesrGroups.InstanceColumns;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PackedInstanceRecordsTest {
    @Test
    void submittedTemplatesMatchTheColumnWriterInBucketOrder() {
        final InstanceColumns packed = new InstanceColumns();
        final InstanceColumns columns = new InstanceColumns();
        final TemplateBuffer first = template();
        final TemplateBuffer second = template();
        final ByteBuffer expected = MemoryUtil.memAlloc(4 * InstancedAttribs.STRIDE);
        final ByteBuffer actual = MemoryUtil.memAlloc(expected.capacity());
        try {
            for (int i = 0; i < 4; i++) {
                final Matrix4f pose = pose(i);
                final TemplateBuffer mesh = i % 2 == 0 ? first : second;
                packed.addPackedTemplate(mesh, pose, light(i), color(i), overlay(i), info(i));
                columns.add(mesh, pose, light(i), color(i), overlay(i), info(i));
                pose.zero();
            }
            final int[] order = {0, 2, 1, 3};
            for (int i = 0; i < order.length; i++) {
                final long offset = (long) i * InstancedAttribs.STRIDE;
                columns.writeTemplate(MemoryUtil.memAddress(expected) + offset, order[i], false, 0);
                packed.writeTemplate(MemoryUtil.memAddress(actual) + offset, order[i], false, 0);
            }
            assertEquals(expected, actual);
            assertEquals(0, packed.lights.size());
            assertEquals(0, packed.colors.size());
            assertSame(first, packed.templates.get(2));
        } finally {
            packed.packed.delete();
            MemoryUtil.memFree(actual);
            MemoryUtil.memFree(expected);
        }
    }

    @Test
    void mixedTemplateLayoutsWriteAtlasAndIdentityRectsWithoutChangingTheOriginalHead() {
        final InstanceColumns packed = new InstanceColumns();
        final InstanceColumns columns = new InstanceColumns();
        final EntityTextureAtlas.Slot slot = new EntityTextureAtlas.Slot(null, 511, 255, 256, 128);
        final ByteBuffer actual = MemoryUtil.memAlloc(2 * TemplateAtlasInstancedAttribs.STRIDE);
        final ByteBuffer expected = MemoryUtil.memAlloc(actual.capacity());
        final ByteBuffer head = MemoryUtil.memAlloc(InstancedAttribs.STRIDE + 16);
        try {
            final TemplateBuffer template = template();
            for (int i = 0; i < 2; i++) {
                final EntityTextureAtlas.Slot region = i == 0 ? slot : null;
                packed.addPackedTemplate(template, pose(i), light(i), color(i), overlay(i), info(i), region);
                columns.addTemplate(template, pose(i), light(i), color(i), overlay(i), info(i), region);
            }
            for (int i = 0; i < 2; i++) {
                packed.writeTemplateAtlas(MemoryUtil.memAddress(actual) + (long) i * TemplateAtlasInstancedAttribs.STRIDE, i, false, 0);
                columns.writeTemplateAtlas(MemoryUtil.memAddress(expected) + (long) i * TemplateAtlasInstancedAttribs.STRIDE, i, false, 0);
            }
            assertEquals(expected, actual);
            for (int i = 0; i < head.capacity(); i++) head.put(i, (byte) 0x5A);
            packed.writeTemplate(MemoryUtil.memAddress(head), 0, false, 0);
            for (int i = 0; i < InstancedAttribs.STRIDE; i++) assertEquals(expected.get(i), head.get(i));
            for (int i = InstancedAttribs.STRIDE; i < head.capacity(); i++) assertEquals((byte) 0x5A, head.get(i));
        } finally {
            packed.packed.delete();
            MemoryUtil.memFree(actual);
            MemoryUtil.memFree(expected);
            MemoryUtil.memFree(head);
        }
    }

    @Test
    void mixedCubeRecordsKeepLogicalIndicesAtlasCoordinatesAndSegmentOrder() {
        final InstanceColumns packed = new InstanceColumns();
        final InstanceColumns columns = new InstanceColumns();
        final EntityTextureAtlas.Slot slot = new EntityTextureAtlas.Slot(null, 83, 51, 64, 32);
        final ByteBuffer expected = MemoryUtil.memAlloc(10 * CubeInstancedAttribs.STRIDE);
        final ByteBuffer actual = MemoryUtil.memAlloc(expected.capacity());
        try {
            for (int i = 0; i < 4; i++) {
                final CubeParams[] cubes = cubes(i + 1);
                final Matrix4f pose = pose(i);
                final float scale = 0.0625F + i * 0.01F;
                final EntityTextureAtlas.Slot region = i % 2 == 0 ? slot : null;
                if (i == 2) {
                    packed.addCubes(null, cubes, scale, pose, light(i), color(i), overlay(i), info(i), region);
                } else {
                    packed.addPackedCubes(cubes, scale, pose, light(i), color(i), overlay(i), info(i), region);
                }
                columns.addCubes(null, cubes, scale, pose, light(i), color(i), overlay(i), info(i), region);
                pose.zero();
            }
            long expectedPtr = MemoryUtil.memAddress(expected);
            long actualPtr = MemoryUtil.memAddress(actual);
            for (int[] range : new int[][] {{3, 4}, {0, 2}, {2, 3}}) {
                expectedPtr = columns.writeCubeRange(expectedPtr, range[0], range[1], false, 0);
                actualPtr = packed.writeCubeRange(actualPtr, range[0], range[1], false, 0);
            }
            assertEquals(expected.capacity(), expectedPtr - MemoryUtil.memAddress(expected));
            assertEquals(actual.capacity(), actualPtr - MemoryUtil.memAddress(actual));
            assertEquals(expected, actual);
            assertTrue(packed.packed.contains(0));
            assertFalse(packed.packed.contains(2));
            assertEquals(columns.lights.getInt(2), packed.lights.getInt(2));
            assertEquals(columns.scales.getFloat(2), packed.scales.getFloat(2));
            assertSame(slot, packed.atlasSlot(2));
        } finally {
            packed.packed.delete();
            MemoryUtil.memFree(actual);
            MemoryUtil.memFree(expected);
        }
    }

    @Test
    void columnRangesAppendedAfterPackedPartsKeepIndependentReplayInputs() {
        final InstanceColumns destination = new InstanceColumns();
        final InstanceColumns source = new InstanceColumns();
        final InstanceColumns expected = new InstanceColumns();
        final ByteBuffer actualBytes = MemoryUtil.memAlloc(4 * InstancedAttribs.STRIDE);
        final ByteBuffer expectedBytes = MemoryUtil.memAlloc(actualBytes.capacity());
        try {
            final TemplateBuffer template = template();
            destination.addPackedTemplate(template, pose(0), light(0), color(0), overlay(0), info(0));
            for (int i = 0; i < 2; i++) source.add(template, pose(i + 1), light(i), color(i), overlay(i), info(i));
            destination.appendRange(source, 0, 1, light(3), color(3), overlay(3));
            destination.appendReplayRange(source, 1, 2, new Matrix4f().translation(0.5F, -0.25F, 1), null);
            destination.addPackedTemplate(template, pose(4), light(4), color(4), overlay(4), info(4));

            expected.add(template, pose(0), light(0), color(0), overlay(0), info(0));
            expected.appendRange(source, 0, 1, light(3), color(3), overlay(3));
            expected.appendReplayRange(source, 1, 2, new Matrix4f().translation(0.5F, -0.25F, 1), null);
            expected.add(template, pose(4), light(4), color(4), overlay(4), info(4));
            for (int i = 0; i < 4; i++) {
                destination.writeTemplate(MemoryUtil.memAddress(actualBytes) + (long) i * InstancedAttribs.STRIDE, i, false, 0);
                expected.writeTemplate(MemoryUtil.memAddress(expectedBytes) + (long) i * InstancedAttribs.STRIDE, i, false, 0);
                assertSame(template, destination.templates.get(i));
            }
            assertEquals(expectedBytes, actualBytes);
            assertFalse(destination.packed.contains(1));
            assertFalse(destination.packed.contains(2));
            assertTrue(destination.packed.contains(3));
        } finally {
            destination.packed.delete();
            MemoryUtil.memFree(actualBytes);
            MemoryUtil.memFree(expectedBytes);
        }
    }

    @Test
    void growthAndFrameReuseReplacePackedAndColumnEntriesWithoutStaleMarkers() {
        final InstanceColumns actual = new InstanceColumns();
        final InstanceColumns expected = new InstanceColumns();
        final ByteBuffer actualBytes = MemoryUtil.memAlloc(InstancedAttribs.STRIDE);
        final ByteBuffer expectedBytes = MemoryUtil.memAlloc(InstancedAttribs.STRIDE);
        try {
            final TemplateBuffer template = template();
            for (int i = 0; i < 180; i++) actual.addPackedTemplate(template, pose(i), light(i), color(i), overlay(i), info(i));
            assertTrue(actual.packed.capacity() >= 180 * InstancedAttribs.STRIDE);
            final int capacity = actual.packed.capacity();
            actual.clear();
            actual.add(template, pose(7), light(7), color(7), overlay(7), info(7));
            actual.addPackedTemplate(template, pose(8), light(8), color(8), overlay(8), info(8));
            expected.add(template, pose(8), light(8), color(8), overlay(8), info(8));
            actual.writeTemplate(MemoryUtil.memAddress(actualBytes), 1, false, 0);
            expected.writeTemplate(MemoryUtil.memAddress(expectedBytes), 0, false, 0);
            assertEquals(expectedBytes, actualBytes);
            assertFalse(actual.packed.contains(0));
            assertTrue(actual.packed.contains(1));
            assertEquals(capacity, actual.packed.capacity());
            actual.clear();
            actual.addPackedTemplate(template, pose(1), light(1), color(1), overlay(1), info(1));
            assertEquals(1, actual.size);
            assertTrue(actual.packed.contains(0));
        } finally {
            actual.packed.delete();
            MemoryUtil.memFree(actualBytes);
            MemoryUtil.memFree(expectedBytes);
        }
    }

    private static TemplateBuffer template() {
        return new TemplateBuffer(new int[0], 0, GL11.GL_TRIANGLES);
    }

    private static Matrix4f pose(int index) {
        return new Matrix4f().translation(1.2F + index, -3.5F, 2.1F)
            .rotateXYZ(0.13F + index * 0.01F, -0.21F, 0.32F).scale(-0.7F, 1.8F, 0.6F);
    }

    private static CubeParams[] cubes(int count) {
        final CubeParams[] cubes = new CubeParams[count];
        for (int i = 0; i < count; i++) cubes[i] = CubeParams.of(64, 32, i % 2 == 0, 3 + i, 2, -2, -3, -4, 3, 5, 4, 0.1F);
        return cubes;
    }

    private static int color(int index) { return 0xB45A79CD + index; }
    private static int overlay(int index) { return 0x3519CA67 + index; }
    private static int light(int index) { return (0x20 + index) << 16 | 0xA0 + index; }
    private static long info(int index) { return InstancedAttribs.packEntityInfo(11 + index, -1, 19 - index); }
}

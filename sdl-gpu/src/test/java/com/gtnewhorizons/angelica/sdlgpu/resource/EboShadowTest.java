package com.gtnewhorizons.angelica.sdlgpu.resource;

import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.EBOSplitScanner.EboSplit;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EboShadowTest {
    @Test
    void partialWritesUpdateOnlyCompleteShadowsAndInvalidateCachedSplits() {
        final Device device = new Device();
        final ResourceManager resources = new ResourceManager(device, new FrameManager(device));
        final int index = resources.genBuffer();
        final int sentinel = 0xFFFF;
        final int type = GL11.GL_UNSIGNED_SHORT;
        final ByteBuffer complete = indices(0, 1, sentinel, 2);
        final ByteBuffer output = ByteBuffer.allocate(complete.remaining()).order(ByteOrder.nativeOrder());
        resources.recordBufferSizeOnly(index, complete.remaining());
        try {
            resources.mirrorEboShadowFull(index, indices(0, 1));
            assertFalse(resources.mirrorShadowRegions(index, indices(2), Short.BYTES));
            assertFalse(resources.readEboShadow(index, 0, output));

            resources.mirrorEboShadowFull(index, complete);
            assertArrayEquals(new EboSplit[]{new EboSplit(0, 2), new EboSplit(3, 1)}, resources.getOrScanSplits(index, type, sentinel));

            assertTrue(resources.mirrorShadowRegions(index, indices(4), 2L * Short.BYTES));
            assertArrayEquals(new EboSplit[]{new EboSplit(0, 4)}, resources.getOrScanSplits(index, type, sentinel));
            assertTrue(resources.readEboShadow(index, 0, output));
            assertEquals(indices(0, 1, 4, 2), output.flip());

            resources.dropShadows(index);
            assertNull(resources.getOrScanSplits(index, type, sentinel));
            assertFalse(resources.readEboShadow(index, 0, output.clear()));
            resources.mirrorEboShadowFull(index, indices(sentinel, 1, 4, 2));
            assertArrayEquals(new EboSplit[]{new EboSplit(1, 3)}, resources.getOrScanSplits(index, type, sentinel));
        } finally {
            resources.deleteBuffer(index);
            resources.drainPendingFreeShadows();
        }
    }

    private static ByteBuffer indices(int... indices) {
        final ByteBuffer buffer = ByteBuffer.allocate(indices.length * Short.BYTES).order(ByteOrder.nativeOrder());
        for (int index : indices) buffer.putShort((short) index);
        return buffer.flip();
    }
}

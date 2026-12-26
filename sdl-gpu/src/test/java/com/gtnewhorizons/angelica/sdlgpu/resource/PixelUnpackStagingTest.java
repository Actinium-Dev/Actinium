package com.gtnewhorizons.angelica.sdlgpu.resource;

import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PixelUnpackStagingTest {
    @Test
    void partialWritesPreserveCoveredBytesAndRejectStaleOrUncoveredRanges() {
        Device device = new Device();
        ResourceManager resources = new ResourceManager(device, new FrameManager(device));
        int buffer = resources.genBuffer();
        try {
            ByteBuffer source = ByteBuffer.wrap(new byte[]{0, 1, 2, 3, 4}).position(1);
            resources.stagePixelUnpackWrite(buffer, 8, source, null);
            source.put(1, (byte) 9);
            resources.stagePixelUnpackWrite(buffer, 9, ByteBuffer.wrap(new byte[]{5, 6}), resources.takePboStaging(buffer));
            ByteBuffer result = ByteBuffer.allocate(6).position(1).limit(5);
            assertFalse(resources.readPboStaging(buffer, 7, result));
            assertFalse(resources.readPboStaging(buffer, Long.MAX_VALUE, result));
            assertTrue(resources.readPboStaging(buffer, 8, result));
            assertEquals(ByteBuffer.wrap(new byte[]{1, 5, 6, 4}), result.flip().position(1));

            resources.stagePixelUnpackWrite(buffer, 16, ByteBuffer.wrap(new byte[]{7, 8}), resources.takePboStaging(buffer));
            assertFalse(resources.readPboStaging(buffer, 16, result));
            assertFalse(resources.readPboStaging(buffer, 8, result));
            assertTrue(resources.readPboStaging(buffer, 17, result.clear().limit(1)));
            assertEquals(8, result.get(0));
            resources.dropPboStaging(buffer);
            assertFalse(resources.readPboStaging(buffer, 17, result.rewind()));
        } finally {
            resources.deleteBuffer(buffer);
        }
    }
}

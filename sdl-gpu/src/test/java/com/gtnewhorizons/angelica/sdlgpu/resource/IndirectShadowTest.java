package com.gtnewhorizons.angelica.sdlgpu.resource;

import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IndirectShadowTest {
    @Test
    void uploadedCommandRangesRemainReadableWithoutAGpuDevice() {
        final Device device = new Device();
        final ResourceManager resources = new ResourceManager(device, new FrameManager(device));
        final int buffer = resources.genBuffer();
        final ByteBuffer commands = ByteBuffer.allocate(24);
        commands.putInt(99).putInt(3).putInt(1).putInt(7).putInt(-2).putInt(0).flip().position(4);
        try {
            resources.retainIndirectShadow(buffer, commands);
            commands.putInt(4, 123);
            final ByteBuffer output = ByteBuffer.allocate(16);
            output.position(4).limit(12);
            assertTrue(resources.readIndirectShadow(buffer, 0, output));
            assertEquals(12, output.position());
            assertEquals(3, output.getInt(4));
            assertEquals(1, output.getInt(8));
            output.clear().limit(4);
            assertTrue(resources.readIndirectShadow(buffer, 12, output));
            assertEquals(-2, output.getInt(0));
            output.clear();
            assertFalse(resources.readIndirectShadow(buffer, 8, output));
            assertFalse(resources.readIndirectShadow(buffer, -1, output));
            assertEquals(0, output.position());
            assertEquals(4, commands.position());

            resources.dropIndirectShadow(buffer);
            assertFalse(resources.readIndirectShadow(buffer, 0, output));
            resources.retainIndirectShadow(buffer, commands);
            assertTrue(resources.readIndirectShadow(buffer, 0, output));
            assertEquals(123, output.getInt(0));
        } finally {
            resources.deleteBuffer(buffer);
        }
        assertFalse(resources.readIndirectShadow(buffer, 0, ByteBuffer.allocate(4)));
    }
}

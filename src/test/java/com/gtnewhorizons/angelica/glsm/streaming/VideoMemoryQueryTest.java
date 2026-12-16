package com.gtnewhorizons.angelica.glsm.streaming;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.ATIMeminfo;
import org.lwjgl.opengl.NVXGPUMemoryInfo;

import java.nio.IntBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;

class VideoMemoryQueryTest extends StubRenderBackend {
    @Override
    public void getInteger(int pname, IntBuffer values) {
        assertEquals(ATIMeminfo.GL_TEXTURE_FREE_MEMORY_ATI, pname);
        values.put(new int[]{9_000_000, 2_000_000, 8_000_000, 5_000_000});
    }

    @Override
    public int getInteger(int pname) {
        assertEquals(NVXGPUMemoryInfo.GL_GPU_MEMORY_INFO_CURRENT_AVAILABLE_VIDMEM_NVX, pname);
        return 6_000_000;
    }

    @Test
    void queriesLargestFreeBlockOrAvailableMemoryWithoutTruncatingToAnInt() {
        assertEquals(5_120_000_000L, availableVideoMemoryBytes(true, false));
        assertEquals(6_144_000_000L, availableVideoMemoryBytes(false, true));
        assertEquals(4_294_967_296L, availableVideoMemoryBytes(false, false));
    }
}

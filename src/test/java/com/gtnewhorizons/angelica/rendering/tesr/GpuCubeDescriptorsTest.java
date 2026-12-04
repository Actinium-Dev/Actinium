package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizons.angelica.glsm.ffp.CubeParams;
import com.gtnewhorizons.angelica.glsm.streaming.GpuCubeDescriptors;
import com.gtnewhorizons.angelica.glsm.streaming.GpuCubeLayout;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class GpuCubeDescriptorsTest {
    @Test
    void registrationReusesGeometryAndKeepsDifferentAtlasRegionsIndependent() {
        final GpuCubeDescriptors table = new GpuCubeDescriptors();
        final CubeParams[] geometry = { CubeParams.of(64, 32, true, 4, 8, -1, 2, 3, 4, 5, 6, 0.25F) };
        final Object region = new Object();
        try {
            final int plain = table.register(geometry, null, 0, 0, 1, 1);
            final long initialVersion = table.revision();
            assertEquals(plain, table.register(geometry, null, 0, 0, 1, 1));
            assertEquals(initialVersion, table.revision());
            final int atlas = table.register(geometry, region, 0.25F, 0.5F, 0.125F, 0.25F);
            assertNotEquals(plain, atlas);
            assertEquals(atlas, table.register(geometry, region, 0.25F, 0.5F, 0.125F, 0.25F));
            assertEquals(geometry[0].u0(), table.buffer().getFloat(plain * GpuCubeLayout.DESCRIPTOR_STRIDE + 32));
            assertEquals(0.25F + geometry[0].u0() * 0.125F,
                table.buffer().getFloat(atlas * GpuCubeLayout.DESCRIPTOR_STRIDE + 32));
            assertEquals(geometry[0].uScaleX() * 0.125F,
                table.buffer().getFloat(atlas * GpuCubeLayout.DESCRIPTOR_STRIDE + 40));
        } finally {
            table.destroy();
        }
    }

    @Test
    void growingRegistrationKeepsEarlierDescriptionsAndRestartsAfterRelease() {
        final GpuCubeDescriptors table = new GpuCubeDescriptors();
        try {
            for (int index = 0; index < 96; index++) {
                final CubeParams[] geometry = { CubeParams.of(64, 32, false, 0, 0, index, 2, 3, 2, 3, 4, 0) };
                table.register(geometry, null, 0, 0, 1, 1);
            }
            for (int index = 0; index < table.count(); index++) {
                assertEquals(index, table.buffer().getFloat(index * GpuCubeLayout.DESCRIPTOR_STRIDE));
            }
            table.destroy();
            final CubeParams[] replacement = { CubeParams.of(32, 32, false, 0, 0, 7, 8, 9, 2, 3, 4, 0) };
            final int first = table.register(replacement, null, 0, 0, 1, 1);
            assertEquals(replacement[0].minX(), table.buffer().getFloat(first * GpuCubeLayout.DESCRIPTOR_STRIDE));
            assertEquals(replacement.length, table.count());
        } finally {
            table.destroy();
        }
    }

    @Test
    void retirementDropsTheOldIndexAndReusesItsNativeStorage() {
        final GpuCubeDescriptors table = new GpuCubeDescriptors();
        final CubeParams[] retired = { CubeParams.of(32, 32, false, 0, 0, 7, 8, 9, 2, 3, 4, 0) };
        final CubeParams[] current = { CubeParams.of(32, 32, false, 0, 0, -4, 5, 6, 2, 3, 4, 0) };
        final Object slot = new Object();
        try {
            table.register(retired, slot, 0.25F, 0.5F, 0.125F, 0.25F);
            final int bytes = table.allocatedBytes();
            final long revision = table.revision();
            table.invalidate();
            assertEquals(0, table.count());
            assertEquals(bytes, table.allocatedBytes());
            assertNotEquals(revision, table.revision());
            final int activeIndex = table.register(current, null, 0, 0, 1, 1);
            final int restoredIndex = table.register(retired, slot, 0.25F, 0.5F, 0.125F, 0.25F);
            assertNotEquals(activeIndex, restoredIndex);
            assertEquals(current[0].minX(), table.buffer().getFloat(activeIndex * GpuCubeLayout.DESCRIPTOR_STRIDE));
            assertEquals(retired[0].minX(), table.buffer().getFloat(restoredIndex * GpuCubeLayout.DESCRIPTOR_STRIDE));
            assertEquals(bytes, table.allocatedBytes());
        } finally {
            table.destroy();
        }
    }

    @Test
    void retiringOneRegionKeepsLiveIndicesAndDefersRangeReuse() {
        final GpuCubeDescriptors table = new GpuCubeDescriptors();
        final CubeParams[] geometry = { CubeParams.of(32, 32, false, 0, 0, 1, 2, 3, 2, 3, 4, 0) };
        final CubeParams[] replacement = { CubeParams.of(32, 32, false, 0, 0, -4, 5, 6, 2, 3, 4, 0) };
        final Object retiredRegion = new Object();
        final Object liveRegion = new Object();
        try {
            final int old = table.register(geometry, retiredRegion, 0.1F, 0.2F, 0.3F, 0.4F);
            final int live = table.register(geometry, liveRegion, 0.2F, 0.3F, 0.4F, 0.5F);
            final float liveU = table.buffer().getFloat(live * GpuCubeLayout.DESCRIPTOR_STRIDE + 32);
            table.retire(geometry, retiredRegion);
            final int registeredAgain = table.register(geometry, retiredRegion, 0.5F, 0.4F, 0.3F, 0.2F);
            assertNotEquals(old, registeredAgain);
            assertEquals(live, table.register(geometry, liveRegion, 0.2F, 0.3F, 0.4F, 0.5F));
            assertEquals(liveU, table.buffer().getFloat(live * GpuCubeLayout.DESCRIPTOR_STRIDE + 32));
            table.collectRetired();
            final int reused = table.register(replacement, null, 0, 0, 1, 1);
            assertEquals(old, reused);
            assertEquals(registeredAgain, table.register(geometry, retiredRegion, 0.5F, 0.4F, 0.3F, 0.2F));
            assertEquals(live, table.register(geometry, liveRegion, 0.2F, 0.3F, 0.4F, 0.5F));
            assertEquals(replacement[0].minX(), table.buffer().getFloat(reused * GpuCubeLayout.DESCRIPTOR_STRIDE));
        } finally {
            table.destroy();
        }
    }
}

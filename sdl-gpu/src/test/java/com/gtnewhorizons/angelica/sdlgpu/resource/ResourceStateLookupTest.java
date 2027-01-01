package com.gtnewhorizons.angelica.sdlgpu.resource;

import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

class ResourceStateLookupTest {
    @Test
    void sharedContextGrowthAndNameReusePreserveLiveState() throws Exception {
        var device = new Device();
        var resources = new ResourceManager(device, new FrameManager(device));
        int id = resources.genTexture();
        var vao = resources.getOrCreateVao(id);
        var texture = resources.getOrCreateTexSamplerState(id);
        var sampler = resources.getOrCreateSamplerObject(id);
        assertNotSame(texture, sampler);

        ResourceManager.setSingleThreadedReads(true);
        try (var worker = Executors.newSingleThreadExecutor()) {
            var start = new CyclicBarrier(2);
            var growth = worker.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                for (int i = 1; i <= 1024; i++) {
                    resources.getOrCreateVao(id + i);
                    resources.getOrCreateTexSamplerState(id + i);
                    resources.getOrCreateSamplerObject(id + i);
                    if ((i & 1) == 0) {
                        resources.deleteVao(id + i);
                        resources.deleteSamplerObject(id + i);
                    }
                }
                return null;
            });
            start.await(5, TimeUnit.SECONDS);
            for (int i = 0; i < 1024; i++) {
                assertSame(vao, resources.getOrCreateVao(id));
                assertSame(texture, resources.getOrCreateTexSamplerState(id));
                assertSame(sampler, resources.getOrCreateSamplerObject(id));
            }
            growth.get(5, TimeUnit.SECONDS);
            resources.deleteVao(id);
            resources.deleteSamplerObject(id);
            assertNotSame(vao, resources.getOrCreateVao(id));
            assertNotSame(sampler, resources.getOrCreateSamplerObject(id));
            assertSame(texture, resources.getTexSamplerState(id));
        } finally {
            ResourceManager.setSingleThreadedReads(false);
        }
    }
}

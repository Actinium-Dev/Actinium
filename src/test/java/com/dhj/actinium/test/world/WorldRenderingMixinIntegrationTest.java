package com.dhj.actinium.test.world;

import com.dhj.actinium.test.launch.MixinProbeRunner;
import com.dhj.actinium.test.launch.WorldRenderingTweaker;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

class WorldRenderingMixinIntegrationTest {
    @Test
    void appliesWorldRenderingHooksTogetherOnForge(@TempDir Path directory) throws Exception {
        MixinProbeRunner.run(directory, WorldRenderingTweaker.class, "world-rendering-mixin.ok",
            "WorldRendering.production.json");
    }
}

package com.dhj.actinium.test.sky;

import com.dhj.actinium.test.launch.MixinProbeRunner;
import com.dhj.actinium.test.launch.SkyTweaker;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

class SkyMixinIntegrationTest {
    @Test
    void appliesSkyHooksTogetherWithIris(@TempDir Path directory) throws Exception {
        MixinProbeRunner.run(directory, SkyTweaker.class, "sky-mixin.ok", "Sky.production.json");
    }
}

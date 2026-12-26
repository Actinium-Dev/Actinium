package com.dhj.actinium.render.dynamiclights;

import com.dhj.actinium.test.launch.MixinProbeRunner;
import com.dhj.actinium.test.launch.ParticleBrightnessTweaker;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

class ParticleBrightnessIntegrationTest {
    @Test
    void inlinesTheUnwrappedWorldSample(@TempDir Path directory) throws Exception {
        MixinProbeRunner.run(directory, ParticleBrightnessTweaker.class, "particle-inlined.ok",
                "ParticleBrightness.production.json");
    }

    @Test
    void preservesTheOuterLightWrapper(@TempDir Path directory) throws Exception {
        MixinProbeRunner.run(directory, ParticleBrightnessTweaker.class, "particle-wrapped.ok",
                "ParticleBrightness.production.json", "ParticleBrightness.fixture.json");
    }
}

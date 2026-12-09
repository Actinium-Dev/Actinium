package com.dhj.actinium.render.terrain;

import com.dhj.actinium.test.launch.FluidSurfaceTweaker;
import com.dhj.actinium.test.launch.MixinProbeRunner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.nio.file.Files;

class FluidSurfaceIntegrationTest {
    @Test
    void appliesFluidHooksToActualVanillaAndForgeCalls(@TempDir Path directory) throws Exception {
        MixinProbeRunner.run(directory, FluidSurfaceTweaker.class, "fluid-surface.ok", "FluidSurface.production.json");
        System.out.print(Files.readString(directory.resolve("fluid-mesh.txt")));
    }
}

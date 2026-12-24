package com.dhj.actinium.resourcepack.ctm;

import com.dhj.actinium.test.launch.MixinProbeRunner;
import com.dhj.actinium.test.launch.ResourceReloadTweaker;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

class ResourceReloadIntegrationTest {
    @Test
    void fastMesherKeepsSpriteLessGeometryAndRegistersTheCtmReplacement(@TempDir Path directory) throws Exception {
        MixinProbeRunner.run(directory, ResourceReloadTweaker.Mesh.class, "mesh.ok",
                "ResourceReload.production.json", "ResourceReload.fixture.json", "MissingSpriteMesh.fixture.json");
    }

    @Test
    void reusesRegisteredDomainsAndModelJson(@TempDir Path directory) throws Exception {
        MixinProbeRunner.run(directory, ResourceReloadTweaker.class, "resources.ok",
                "ResourceReload.production.json", "ResourceReload.fixture.json");
    }
}

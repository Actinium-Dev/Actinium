package com.gtnewhorizons.angelica.glsm;

import it.unimi.dsi.fastutil.ints.Int2BooleanMaps;
import it.unimi.dsi.fastutil.objects.Object2ObjectMaps;
import net.coderbot.iris.postprocess.BufferFlipper;
import net.coderbot.iris.postprocess.CompositeRenderer;
import net.coderbot.iris.shaderpack.ProgramSet;
import net.coderbot.iris.shaderpack.ShaderPack;
import net.coderbot.iris.shaderpack.ShaderProperties;
import net.coderbot.iris.shaderpack.include.AbsolutePackPath;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.withSettings;

class CompositeStagesGLTest extends GLStateManagerIntegrationFixture {
    @BeforeAll
    static void initialize() {
        GLStateManager.bindDisplayContext(new Object(), context);
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("CompositeStagesGLTest");
    }

    @Test
    void emptyDeferredStageLeavesEntityOrderingIntact() {
        var programs = programs(Map.of(), ShaderProperties.empty());
        var renderer = new CompositeRenderer(programs.getPackDirectives(), programs.getDeferred(), programs.getDeferredCompute(),
            null, null, null, null, new BufferFlipper(), null, Object2ObjectMaps.emptyMap(), Int2BooleanMaps.EMPTY_MAP, null, null);
        try {
            assertFalse(renderer.hasPasses());
        } finally {
            renderer.destroy();
        }
    }

    private static ProgramSet programs(Map<String, String> sources, ShaderProperties properties) {
        return new ProgramSet(AbsolutePackPath.fromAbsolutePath("/"), path -> sources.get(path.getPathString()),
            properties, mock(ShaderPack.class, withSettings().mockMaker(MockMakers.SUBCLASS)));
    }
}

package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import net.coderbot.iris.Iris;
import net.coderbot.iris.gbuffer_overrides.matching.SpecialCondition;
import net.coderbot.iris.layer.GbufferPrograms;
import net.coderbot.iris.pipeline.PipelineManager;
import net.coderbot.iris.pipeline.WorldRenderingPhase;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.minecraft.client.renderer.entity.RenderLightningBolt;
import net.minecraft.entity.effect.EntityLightningBolt;
import net.minecraft.init.Bootstrap;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

class LightningPassGLTest extends GLStateManagerIntegrationFixture {
    @Test
    void mainViewSelectsLightningAndRestoresTheEnclosingPassOnFailure() {
        Bootstrap.register();
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.markSplashComplete("LightningPassGLTest");
        var manager = mock(PipelineManager.class);
        var pipeline = mock(WorldRenderingPipeline.class);
        when(manager.getPipelineNullable()).thenReturn(pipeline);
        var renderer = mock(RenderLightningBolt.class);
        var bolt = mock(EntityLightningBolt.class);
        var outer = GbufferPrograms.getSpecialCondition();
        var phase = GbufferPrograms.getOverridePhase();
        var failure = new IllegalStateException("Interrupted lightning draw");
        doAnswer(invocation -> {
            assertEquals(SpecialCondition.LIGHTNING, GbufferPrograms.getSpecialCondition());
            assertEquals(WorldRenderingPhase.ENTITIES, GbufferPrograms.getOverridePhase());
            throw failure;
        }).when(renderer).doRender(bolt, 0, 0, 0, 0, 0);
        try (var iris = mockStatic(Iris.class)) {
            iris.when(Iris::getPipelineManagerNullable).thenReturn(manager);
            iris.when(Iris::getPipelineManager).thenReturn(manager);
            assertSame(failure, assertThrows(IllegalStateException.class,
                () -> EntityRenderCalls.drawRenderer(renderer, bolt, 0, 0, 0, 0, 0)));
            assertSame(outer, GbufferPrograms.getSpecialCondition());
            assertSame(phase, GbufferPrograms.getOverridePhase());
        }
    }
}

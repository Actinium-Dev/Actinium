package net.coderbot.iris.pipeline;

import net.coderbot.iris.gbuffer_overrides.matching.InputAvailability;
import net.coderbot.iris.layer.RenderLayer;
import net.coderbot.iris.shaderpack.loading.ProgramId;
import net.irisshaders.iris.api.v0.IrisApi;
import net.irisshaders.iris.api.v0.IrisProgram;
import net.irisshaders.iris.api.v0.IrisShadowProgram;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RenderLayerProgramTest {
    private final DeferredWorldRenderingPipeline.PassConditions conditions =
        new DeferredWorldRenderingPipeline.PassConditions();
    private final IrisApi api = IrisApi.getInstance();

    private ProgramId selected(boolean shadow) {
        var condition = conditions.select(WorldRenderingPhase.NONE, shadow);
        var inputs = conditions.inputs(condition, InputAvailability.of(false, false));
        return DeferredWorldRenderingPipeline.gbufferProgramId(DeferredWorldRenderingPipeline.PROGRAM_IDS, condition, inputs);
    }

    @Test
    void aNestedFailureRestoresBothSelections() {
        var terrain = RenderLayer.cutout();
        var textured = RenderLayer.solid();
        api.assignPipeline(terrain, IrisProgram.TERRAIN);
        api.assignPipeline(textured, IrisProgram.TEXTURED);
        var order = new ArrayList<ProgramId>();
        Runnable match = () -> order.add(selected(false));
        var failure = new IllegalStateException("geometry failed");
        assertSame(failure, assertThrows(IllegalStateException.class, () ->
            conditions.drawLayer(terrain, false, 0, match, () ->
                conditions.drawLayer(textured, false, 0, match, () -> { throw failure; }))));
        assertEquals(List.of(ProgramId.TerrainCutout, ProgramId.Textured, ProgramId.TerrainCutout, ProgramId.Basic), order);
    }

    @Test
    void shadowAssignmentIsIndependentAndCannotBeOverwritten() {
        var layer = RenderLayer.translucent();
        api.assignPipeline(layer, IrisProgram.TERRAIN);
        var order = new ArrayList<ProgramId>();
        Runnable match = () -> order.add(selected(true));
        conditions.drawLayer(layer, true, 0, match, () -> order.add(selected(true)));
        api.assignPipelineShadow(layer, IrisShadowProgram.SHADOW_BLOCK);
        assertThrows(IllegalStateException.class, () -> api.assignPipelineShadow(layer, IrisShadowProgram.SHADOW));
        assertThrows(IllegalStateException.class, () -> api.assignPipeline(layer, IrisProgram.BASIC));
        conditions.drawLayer(layer, true, 0, match, () -> order.add(selected(false)));
        assertEquals(List.of(ProgramId.Shadow, ProgramId.ShadowBlock, ProgramId.Water, ProgramId.Shadow), order);
    }

    @Test
    void aLayerAlsoDrawsOnceBeforeThePipelineIsCreated() {
        var layer = RenderLayer.solid();
        api.assignPipeline(layer, IrisProgram.ENTITIES);
        var draws = new ArrayList<RenderLayer>();
        layer.draw(() -> draws.add(layer));
        assertEquals(List.of(layer), draws);
    }
}

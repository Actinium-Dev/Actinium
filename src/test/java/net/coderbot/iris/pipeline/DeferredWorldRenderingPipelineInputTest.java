package net.coderbot.iris.pipeline;

import net.coderbot.iris.celeritas.IrisTerrainPass;
import net.coderbot.iris.gbuffer_overrides.matching.InputAvailability;
import net.coderbot.iris.gbuffer_overrides.matching.RenderCondition;
import net.coderbot.iris.gbuffer_overrides.matching.SpecialCondition;
import net.coderbot.iris.gbuffer_overrides.state.StateTracker;
import net.coderbot.iris.shaderpack.loading.ProgramId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DeferredWorldRenderingPipelineInputTest {
    @ParameterizedTest
    @CsvSource({
        "TERRAIN_SOLID,         GBUFFER_SOLID,       SHADOW",
        "TERRAIN_CUTOUT,        GBUFFER_CUTOUT,      SHADOW_CUTOUT",
        "TERRAIN_CUTOUT_MIPPED, GBUFFER_CUTOUT,      SHADOW_CUTOUT",
        "TERRAIN_TRANSLUCENT,   GBUFFER_TRANSLUCENT, SHADOW_TRANSLUCENT",
        "TRIPWIRE,              GBUFFER_TRANSLUCENT, SHADOW_TRANSLUCENT"
    })
    void terrainLayersUseTheSameProgramsForWorldAndChunkDraws(WorldRenderingPhase phase,
                                                               IrisTerrainPass terrain, IrisTerrainPass shadow) {
        var conditions = new DeferredWorldRenderingPipeline.PassConditions();
        var inputs = new InputAvailability(true, true);
        for (IrisTerrainPass pass : new IrisTerrainPass[]{terrain, shadow}) {
            RenderCondition condition = conditions.select(phase, pass == shadow);
            assertEquals(pass.condition(), condition);
            assertEquals(pass.program(), DeferredWorldRenderingPipeline.gbufferProgramId(
                DeferredWorldRenderingPipeline.PROGRAM_IDS, condition, inputs));
        }
    }

    @ParameterizedTest
    @CsvSource({
        "TERRAIN_SOLID,,              SHADOW_SOLID,       ShadowSolid",
        "TERRAIN_CUTOUT,,             SHADOW_CUTOUT,      ShadowCutout",
        "TERRAIN_CUTOUT_MIPPED,,      SHADOW_CUTOUT,      ShadowCutout",
        "TERRAIN_TRANSLUCENT,,        SHADOW_TRANSLUCENT, ShadowWater",
        "TRIPWIRE,,                   SHADOW_TRANSLUCENT, ShadowWater",
        "ENTITIES,,                   SHADOW_ENTITIES,    ShadowEntities",
        "ENTITIES, LIGHTNING,         SHADOW_LIGHTNING,   ShadowLightning",
        "BLOCK_ENTITIES,,             SHADOW_BLOCK,       ShadowBlock",
        "BLOCK_ENTITIES, BEACON_BEAM, SHADOW_ENTITIES,    ShadowEntities"
    })
    void shadowPhasesSelectProgramsWithTextureAndLightmap(WorldRenderingPhase phase, SpecialCondition special,
                                                         RenderCondition expectedCondition, ProgramId expectedProgram) {
        RenderCondition condition = DeferredWorldRenderingPipeline.shadowCondition(phase, special);
        assertEquals(expectedCondition, condition);
        assertTrue(condition.isShadow());

        for (InputAvailability liveInputs : DeferredWorldRenderingPipeline.INPUT_AVAILABILITIES) {
            InputAvailability inputs = DeferredWorldRenderingPipeline.inputsFor(condition, liveInputs);
            assertTrue(inputs.texture);
            assertTrue(inputs.lightmap);
            assertEquals(expectedProgram, DeferredWorldRenderingPipeline.gbufferProgramId(
                DeferredWorldRenderingPipeline.PROGRAM_IDS, condition, inputs));
        }
    }

    @Test
    void overlayFollowsTheDrawingPhaseWhenAnEntityShaderIsShared() {
        var conditions = new DeferredWorldRenderingPipeline.PassConditions();
        conditions.setDeclaredTranslucency(true);
        assertTrue(conditions.hasOverlay(WorldRenderingPhase.ENTITIES, false));
        assertTrue(conditions.hasOverlay(WorldRenderingPhase.HAND_SOLID, false));
        assertFalse(conditions.hasOverlay(WorldRenderingPhase.TERRAIN_SOLID, false));
        assertTrue(conditions.hasOverlay(WorldRenderingPhase.BLOCK_ENTITIES, true));
        conditions.setSpecialCondition(SpecialCondition.BEACON_BEAM, true, 0);
        assertFalse(conditions.hasOverlay(WorldRenderingPhase.BLOCK_ENTITIES, true));
        conditions.clear();
        assertTrue(conditions.hasOverlay(WorldRenderingPhase.ENTITIES, true));
    }

    @Test
    void trackerSnapshotsSurviveSubsequentTextureAndLightmapChanges() {
        StateTracker tracker = new StateTracker();
        InputAvailability[] snapshots = new InputAvailability[4];
        for (int i = 0; i < snapshots.length; i++) {
            tracker.albedoSampler = (i & 1) != 0;
            tracker.lightmapSampler = (i & 2) != 0;
            snapshots[i] = tracker.getInputs();
        }
        for (int i = 0; i < snapshots.length; i++) {
            assertEquals(new InputAvailability((i & 1) != 0, (i & 2) != 0, true), snapshots[i]);
            assertEquals(i, snapshots[i].pack());
            assertSame(snapshots[i], InputAvailability.unpack(i | 4));
        }
    }

    @Test
    void mainLightningAlwaysUsesFullbrightPositionColorVertices() {
        for (InputAvailability liveInputs : DeferredWorldRenderingPipeline.INPUT_AVAILABILITIES) {
            var inputs = DeferredWorldRenderingPipeline.inputsFor(RenderCondition.LIGHTNING, liveInputs);
            assertFalse(inputs.texture);
            assertFalse(inputs.lightmap);
            assertTrue(inputs.color);
            assertEquals(ProgramId.Lightning, DeferredWorldRenderingPipeline.gbufferProgramId(
                DeferredWorldRenderingPipeline.PROGRAM_IDS, RenderCondition.LIGHTNING, inputs));
        }
    }

    @Test
    void nonShadowProgramsKeepLiveInputs() {
        InputAvailability liveInputs = new InputAvailability(true, false, false);

        for (RenderCondition condition : new RenderCondition[] {
                RenderCondition.ENTITIES, RenderCondition.BLOCK_ENTITIES, RenderCondition.BEACON_BEAM}) {
            assertFalse(condition.isShadow());
            assertSame(liveInputs, DeferredWorldRenderingPipeline.inputsFor(condition, liveInputs));
        }
    }
}

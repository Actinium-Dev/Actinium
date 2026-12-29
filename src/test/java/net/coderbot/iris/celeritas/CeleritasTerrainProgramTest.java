package net.coderbot.iris.celeritas;

import net.coderbot.iris.features.FeatureFlags;
import net.coderbot.iris.gl.blending.AlphaTest;
import net.coderbot.iris.gl.blending.AlphaTestFunction;
import net.coderbot.iris.gl.blending.AlphaTestOverride;
import net.coderbot.iris.gl.blending.BlendModeOverride;
import net.coderbot.iris.shaderpack.ProgramFallbackResolver;
import net.coderbot.iris.shaderpack.ProgramSet;
import net.coderbot.iris.shaderpack.ShaderPack;
import net.coderbot.iris.shaderpack.ShaderProperties;
import net.coderbot.iris.shaderpack.include.AbsolutePackPath;
import net.coderbot.iris.shaderpack.loading.ProgramId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockMakers;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class CeleritasTerrainProgramTest {
    private static final String MAIN = "void main() {}";

    @Test
    void dedicatedShadersOwnTheirDirectivesWithoutChangingWaterFallbacks() {
        ShaderProperties properties = ShaderProperties.empty();
        var solidAlpha = new AlphaTestOverride(new AlphaTest(AlphaTestFunction.GREATER, 0.25F));
        var cutoutAlpha = new AlphaTestOverride(new AlphaTest(AlphaTestFunction.LESS, 0.7F));
        properties.getAlphaTestOverrides().put("gbuffers_terrain_solid", solidAlpha);
        properties.getAlphaTestOverrides().put("shadow_cutout", cutoutAlpha);
        properties.getBlendModeOverrides().put("gbuffers_terrain", BlendModeOverride.OFF);
        ProgramSet programs = programs(properties, false, Map.ofEntries(
            Map.entry("/gbuffers_terrain.vsh", MAIN), Map.entry("/gbuffers_terrain.fsh", MAIN),
            Map.entry("/gbuffers_terrain_solid.vsh", MAIN), Map.entry("/gbuffers_terrain_solid.fsh", MAIN),
            Map.entry("/gbuffers_terrain_cutout.vsh", MAIN),
            Map.entry("/gbuffers_terrain_cutout.fsh", "const float shadowDistance = 173.0;\n" + MAIN),
            Map.entry("/shadow.vsh", MAIN), Map.entry("/shadow.fsh", MAIN),
            Map.entry("/shadow_solid.vsh", MAIN),
            Map.entry("/shadow_solid.fsh", "const int shadowMapResolution = 1536;\n" + MAIN),
            Map.entry("/shadow_cutout.vsh", MAIN), Map.entry("/shadow_cutout.fsh", MAIN)));
        var pipeline = terrain(programs);
        assertEquals("gbuffers_terrain_solid", pipeline.getPassInfo(IrisTerrainPass.GBUFFER_SOLID).sourceName());
        assertSame(solidAlpha, pipeline.getPassInfo(IrisTerrainPass.GBUFFER_SOLID).alphaTestOverride());
        assertEquals("gbuffers_terrain_cutout", pipeline.getPassInfo(IrisTerrainPass.GBUFFER_CUTOUT).sourceName());
        assertEquals("shadow_solid", pipeline.getPassInfo(IrisTerrainPass.SHADOW).sourceName());
        assertEquals("shadow_cutout", pipeline.getPassInfo(IrisTerrainPass.SHADOW_CUTOUT).sourceName());
        assertSame(cutoutAlpha, pipeline.getPassInfo(IrisTerrainPass.SHADOW_CUTOUT).alphaTestOverride());
        assertEquals("gbuffers_terrain", pipeline.getPassInfo(IrisTerrainPass.GBUFFER_TRANSLUCENT).sourceName());
        assertEquals("shadow", pipeline.getPassInfo(IrisTerrainPass.SHADOW_TRANSLUCENT).sourceName());
        assertFalse(pipeline.shouldWriteStainedGlassDepth());
        assertEquals(173.0F, programs.getPackDirectives().getShadowDirectives().getDistance());
        assertEquals(1536, programs.getPackDirectives().getShadowDirectives().getResolution());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void fragmentOnlyShadersKeepTheirDirectivesAndVertexOnlyShadersUseFallbacks(boolean withFragments) {
        ShaderProperties properties = ShaderProperties.empty();
        var alpha = new AlphaTestOverride(new AlphaTest(AlphaTestFunction.GREATER, 0.2F));
        var dedicatedAlpha = new AlphaTestOverride(new AlphaTest(AlphaTestFunction.LESS, 0.6F));
        properties.getAlphaTestOverrides().put("gbuffers_textured_lit", alpha);
        properties.getAlphaTestOverrides().put("shadow", alpha);
        properties.getAlphaTestOverrides().put("gbuffers_terrain_cutout", dedicatedAlpha);
        properties.getAlphaTestOverrides().put("shadow_solid", dedicatedAlpha);
        String extension = withFragments ? ".fsh" : ".vsh";
        ProgramSet programs = programs(properties, false, Map.of(
            "/gbuffers_terrain_solid.vsh", MAIN, "/gbuffers_terrain_cutout" + extension, MAIN,
            "/gbuffers_textured_lit.vsh", MAIN, "/gbuffers_textured_lit.fsh", MAIN,
            "/shadow_solid" + extension, MAIN, "/shadow_cutout.vsh", MAIN,
            "/shadow.vsh", MAIN, "/shadow.fsh", MAIN));
        var pipeline = terrain(programs);
        for (IrisTerrainPass pass : IrisTerrainPass.VALUES) {
            var info = pipeline.getPassInfo(pass);
            if (withFragments && (pass == IrisTerrainPass.GBUFFER_CUTOUT || pass == IrisTerrainPass.SHADOW)) {
                assertEquals(pass.isShadow() ? "shadow_solid" : "gbuffers_terrain_cutout", info.sourceName());
                assertSame(dedicatedAlpha, info.alphaTestOverride());
                continue;
            }
            assertEquals(pass.isShadow() ? "shadow" : "gbuffers_textured_lit", info.sourceName());
            assertSame(pass == IrisTerrainPass.GBUFFER_SOLID || pass == IrisTerrainPass.SHADOW
                ? AlphaTestOverride.OFF : alpha, info.alphaTestOverride());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shadowOutputsKeepAttachmentOrderWithinTheEnabledRange(boolean higherShadowColor) {
        ProgramSet programs = programs(ShaderProperties.empty(), higherShadowColor, Map.of(
            "/shadow.vsh", MAIN, "/shadow.fsh", MAIN,
            "/shadow_solid.vsh", MAIN, "/shadow_solid.fsh", "/* DRAWBUFFERS:10 */\n" + MAIN,
            "/shadow_cutout.vsh", MAIN, "/shadow_cutout.fsh", "/* RENDERTARGETS:3,1 */\n" + MAIN));
        assertArrayEquals(new int[]{0, 1}, programs.get(ProgramId.Shadow).orElseThrow().getDirectives().getDrawBuffers());
        assertArrayEquals(new int[]{1, 0}, programs.get(ProgramId.ShadowSolid).orElseThrow().getDirectives().getDrawBuffers());
        assertArrayEquals(higherShadowColor ? new int[]{3, 1} : new int[]{0, 1},
            programs.get(ProgramId.ShadowCutout).orElseThrow().getDirectives().getDrawBuffers());
    }

    private static ProgramSet programs(ShaderProperties properties, boolean higherShadowColor, Map<String, String> files) {
        var pack = mock(ShaderPack.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        when(pack.hasFeature(FeatureFlags.HIGHER_SHADOWCOLOR)).thenReturn(higherShadowColor);
        return new ProgramSet(AbsolutePackPath.fromAbsolutePath("/"), path -> files.get(path.getPathString()), properties, pack);
    }

    private static CeleritasTerrainPipeline terrain(ProgramSet programs) {
        return new CeleritasTerrainPipeline(null, null, null, null, null,
            new ProgramFallbackResolver(programs), Map.of(), pass -> null);
    }
}

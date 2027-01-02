package com.dhj.actinium.resourcepack.ctm;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Properties;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import com.dhj.actinium.render.terrain.VintageRenderPassConfigurationBuilder;
import com.dhj.actinium.render.terrain.compile.pipeline.TerrainPackGeometry;
import com.dhj.actinium.resourcepack.ResourcePackTestSupport;
import com.dhj.actinium.resourcepack.ctm.BetterGlass.Pass;
import com.dhj.actinium.resourcepack.ctm.api.client.QuadProcessor.ProcessingResult;
import com.dhj.actinium.resourcepack.ctm.client.CtmRuleTypes;
import com.dhj.actinium.resourcepack.ctm.client.processor.BaseCachingPredicates;
import com.dhj.actinium.resourcepack.item.EmissiveTestSupport;
import com.dhj.actinium.runtime.ActiniumRuntime;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkMeshFormats;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.resources.FileResourcePack;
import net.minecraft.client.resources.FolderResourcePack;
import net.minecraft.client.resources.IResourcePack;
import net.minecraft.client.resources.SimpleReloadableResourceManager;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class BetterGlassTest {
    @TempDir Path directory;

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
        CtmRuleTypes.registerLoaders();
    }

    @ParameterizedTest
    @CsvSource({"0,SOLID", "solid,SOLID", "cutout_mipped,CUTOUT_MIPPED", "cutout,CUTOUT",
            "1,TRANSLUCENT", "translucent,TRANSLUCENT", "2,BACKFACE", "backface,BACKFACE",
            "3,OVERLAY", "overlay,OVERLAY"})
    void actualResourceRuleSelectsStageWithoutDiscardingBase(String value, Pass expected) throws Exception {
        write("mcpatcher/ctm/glass/rule.properties", "method=fixed\nmatchBlocks=stone\ntiles=0\nrenderPass=" + value);
        var snapshot = load(new FolderResourcePack(directory.toFile()));
        var input = quad("minecraft:blocks/stone");
        var output = TerrainPackRules.transformQuads(snapshot, Blocks.STONE.getDefaultState(), null,
                BlockPos.ORIGIN, BlockRenderLayer.SOLID, 0, List.of(input));
        assertEquals(expected == Pass.OVERLAY ? 2 : 1, output.size());
        var replacement = output.getLast();
        assertEquals(expected, replacement.renderPass());
        assertEquals(expected.layer(), replacement.layer());
        assertEquals("minecraft:actinium_ctm/mcpatcher/ctm/glass/0", replacement.quad().getSprite().getIconName());
        if (expected == Pass.OVERLAY) {
            assertSame(input, output.getFirst().quad());
            assertTrue(replacement.appended());
            assertFalse(replacement.tinted());
        }
    }

    @ParameterizedTest
    @CsvSource({"SOLID,CUTOUT_MIPPED", "BACKFACE,BACKFACE", "OVERLAY,OVERLAY", "TRANSLUCENT,TRANSLUCENT"})
    void emissiveCompanionKeepsTheBasePassAndMasksSolidFaces(Pass pass, Pass glowPass) throws Exception {
        write("mcpatcher/ctm/glass/rule.properties", "method=fixed\nmatchBlocks=stone\ntiles=0\nrenderPass=" + pass.key());
        var snapshot = load(new FolderResourcePack(directory.toFile()));
        var input = List.of(quad("minecraft:blocks/stone"));
        var state = Blocks.STONE.getDefaultState();
        var layer = BlockRenderLayer.SOLID;
        var base = TerrainPackRules.transformQuads(snapshot, state, null, BlockPos.ORIGIN, layer, 0, input);
        var glow = new Sprite("test:glow");
        var geometry = new TerrainPackGeometry(snapshot, EmissiveTestSupport.pair(base.getLast().quad().getSprite(), glow));
        var result = geometry.transform(state, null, BlockPos.ORIGIN, layer, layer, true, null, 0, input, null);
        assertEquals(base.size() + 1, result.size());
        assertEquals(pass, result.get(base.size() - 1).renderPass());
        assertSame(glow, result.getLast().quad().getSprite());
        assertEquals(glowPass, result.getLast().renderPass());
        assertEquals(glowPass.layer(), result.getLast().layer());
    }

    @Test
    void overlayAndBaseRulesBothApplyRegardlessOfTheirRelativePriority() throws Exception {
        write("mcpatcher/ctm/glass/a.properties", "method=fixed\nmatchBlocks=stone\ntiles=overlay\nrenderPass=overlay\nweight=10");
        write("mcpatcher/ctm/glass/b.properties", "method=fixed\nmatchBlocks=stone\ntiles=base\nweight=0");
        for (int weight : List.of(10, -10)) {
            write("mcpatcher/ctm/glass/a.properties", "method=fixed\nmatchBlocks=stone\ntiles=overlay\nrenderPass=overlay\nweight=" + weight);
            var snapshot = load(new FolderResourcePack(directory.toFile()));
            var output = TerrainPackRules.transformQuads(snapshot, Blocks.STONE.getDefaultState(), null,
                    BlockPos.ORIGIN, BlockRenderLayer.SOLID, 0, List.of(quad("minecraft:blocks/stone")));
            assertEquals(2, output.size());
            assertTrue(output.getFirst().quad().getSprite().getIconName().endsWith("/base"));
            assertTrue(output.getLast().quad().getSprite().getIconName().endsWith("/overlay"));
        }
    }

    @Test
    void faceRestrictionDoesNotMoveTheOtherFacesBackToTheDefaultStage() throws Exception {
        write("mcpatcher/ctm/glass/rule.properties", "method=fixed\nmatchBlocks=stone\ntiles=0\nrenderPass=backface\nfaces=bottom");
        var snapshot = load(new FolderResourcePack(directory.toFile()));
        var input = quad("minecraft:blocks/stone");
        var output = TerrainPackRules.transformQuads(snapshot, Blocks.STONE.getDefaultState(), null,
                BlockPos.ORIGIN, BlockRenderLayer.SOLID, 0, List.of(input));
        assertSame(input, output.getFirst().quad());
        assertEquals(Pass.BACKFACE, output.getFirst().renderPass());
    }

    @Test
    void explicitStageExcludesRulesFromTheBlocksOriginalStage() throws Exception {
        write("mcpatcher/ctm/glass/default.properties", "method=fixed\nmatchBlocks=stone\ntiles=default\nweight=10");
        write("mcpatcher/ctm/glass/back.properties", "method=fixed\nmatchBlocks=stone\ntiles=back\nrenderPass=backface\nfaces=bottom");
        var snapshot = load(new FolderResourcePack(directory.toFile()));
        var input = quad("minecraft:blocks/stone");
        var output = TerrainPackRules.transformQuads(snapshot, Blocks.STONE.getDefaultState(), null,
                BlockPos.ORIGIN, BlockRenderLayer.SOLID, 0, List.of(input));
        assertEquals(1, output.size());
        assertSame(input, output.getFirst().quad());
        assertEquals(Pass.BACKFACE, output.getFirst().renderPass());
    }

    @ParameterizedTest
    @CsvSource({"<default>,false", "<skip>,true"})
    void specialOverlayTilesControlWhetherLowerPriorityRulesRun(String tile, boolean replaced) throws Exception {
        write("mcpatcher/ctm/glass/a.properties", "method=fixed\nmatchBlocks=stone\ntiles=" + tile + "\nrenderPass=overlay\nweight=10");
        write("mcpatcher/ctm/glass/b.properties", "method=fixed\nmatchBlocks=stone\ntiles=overlay\nrenderPass=overlay\nweight=0");
        var snapshot = load(new FolderResourcePack(directory.toFile()));
        var input = quad("minecraft:blocks/stone");
        var output = TerrainPackRules.transformQuads(snapshot, Blocks.STONE.getDefaultState(), null,
                BlockPos.ORIGIN, BlockRenderLayer.SOLID, 0, List.of(input));
        if (replaced) {
            assertEquals(2, output.size());
            assertSame(input, output.getFirst().quad());
            assertTrue(output.getLast().quad().getSprite().getIconName().endsWith("/overlay"));
        } else {
            assertNull(output);
        }
    }

    @Test
    void overlayKeepsNeighborsVisibleAndRetainsCullingBetweenOverlayBlocks() throws Exception {
        write("mcpatcher/ctm/glass/rule.properties", "method=fixed\nmatchBlocks=glass\ntiles=0\nrenderPass=overlay");
        var snapshot = load(new FolderResourcePack(directory.toFile()));
        var stone = Blocks.STONE.getDefaultState();
        var glass = Blocks.GLASS.getDefaultState();
        assertTrue(TerrainPackRules.renderOverlaySeam(snapshot, stone, glass));
        assertFalse(TerrainPackRules.renderOverlaySeam(snapshot, glass, glass));
        assertFalse(TerrainPackRules.renderOverlaySeam(snapshot, glass, stone));
        assertFalse(TerrainPackRules.renderOverlaySeam(snapshot, stone, stone));
        var rebuilt = snapshot.withBetterGlass(BetterGlass.Settings.DEFAULT);
        var empty = new TerrainPackRules.Snapshot(List.of(), List.of());
        assertTrue(rebuilt.usesPass(Pass.OVERLAY));
        assertFalse(empty.usesPass(Pass.OVERLAY));
        assertFalse(TerrainPackRules.renderOverlaySeam(empty, stone, glass));
        assertTrue(TerrainPackRules.renderOverlaySeam(rebuilt, stone, glass));
    }

    @Test
    void legacySettingsReadZipPriorityAndReturnToDefaultsAfterRemoval() throws Exception {
        write("mcpatcher/renderpass.properties", "blend.overlay=add\nenableColormap.overlay=true");
        Path zipFile = directory.resolve("upper.zip");
        try (var zip = new ZipOutputStream(Files.newOutputStream(zipFile))) {
            zip.putNextEntry(new ZipEntry("assets/minecraft/mcpatcher/renderpass.properties"));
            zip.write("blend.3=multiply\nbackfaceCulling.cutout=false\nbackfaceCulling.cutout_mipped=true\nbackfaceCulling.3=false"
                    .getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        try (var upper = new FileResourcePack(zipFile.toFile())) {
            var snapshot = load(new FolderResourcePack(directory.toFile()), upper);
            assertFalse(snapshot.glass().lightmap());
            assertFalse(snapshot.glass().colormap());
            assertFalse(snapshot.glass().culls(Pass.OVERLAY));
            var configuration = VintageRenderPassConfigurationBuilder.build(ChunkMeshFormats.COMPACT, true, snapshot);
            assertFalse(configuration.usesSameRenderPass(BlockRenderLayer.CUTOUT, BlockRenderLayer.CUTOUT_MIPPED));
            assertFalse(configuration.getMaterialForRenderType(BlockRenderLayer.CUTOUT).pass.allowsBlockFaceCulling());
            assertTrue(configuration.getMaterialForRenderType(BlockRenderLayer.CUTOUT_MIPPED).pass.allowsBlockFaceCulling());
        }
        Files.delete(directory.resolve("assets/minecraft/mcpatcher/renderpass.properties"));
        assertNull(load(new FolderResourcePack(directory.toFile())));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void backfaceSchedulesBeforeTransparencyAndOverlayRemainsAvailableForLateDrawing(boolean consolidated) throws Exception {
        write("mcpatcher/ctm/glass/base.properties", "method=fixed\nmatchBlocks=stone\ntiles=base\nrenderPass=backface");
        write("mcpatcher/ctm/glass/overlay.properties", "method=fixed\nmatchBlocks=stone\ntiles=overlay\nrenderPass=overlay");
        var snapshot = load(new FolderResourcePack(directory.toFile()));
        var options = ActiniumRuntime.options().performance;
        boolean previous = options.useRenderPassConsolidation;
        options.useRenderPassConsolidation = consolidated;
        try {
            var configuration = VintageRenderPassConfigurationBuilder.build(ChunkMeshFormats.COMPACT, false, snapshot);
            var backface = Pass.BACKFACE.material(configuration).pass;
            var overlay = Pass.OVERLAY.material(configuration).pass;
            assertEquals(consolidated, configuration.usesSameRenderPass(BlockRenderLayer.CUTOUT, BlockRenderLayer.CUTOUT_MIPPED));
            BlockRenderLayer executed = consolidated ? BlockRenderLayer.CUTOUT_MIPPED : BlockRenderLayer.CUTOUT;
            assertSame(backface, List.copyOf(configuration.vanillaRenderStages().get(executed)).getLast());
            assertTrue(backface.supportsFragmentDiscard());
            assertTrue(backface.writesDepth());
            assertFalse(backface.allowsBlockFaceCulling());
            assertTrue(configuration.getAllKnownRenderPasses().anyMatch(pass -> pass == overlay));
            assertFalse(configuration.vanillaRenderStages().values().stream().anyMatch(stages -> stages.contains(overlay)));
            assertFalse(overlay.writesDepth());
            assertFalse(overlay.extraDefines().containsKey("TRANSLUCENCY_SPLIT"));
        } finally {
            options.useRenderPassConsolidation = previous;
        }
    }

    @Test
    void unlitOverlaySuppressesLightingAndColormapButPreservesBaseMetadata() {
        var input = quad("test:input");
        var overlay = quad("test:overlay");
        var rule = new TerrainPackRules.Rule((q, s, w, p, a, b, seed, pass, ctx) -> {
            ctx.getExtraQuads().add(overlay);
            return ProcessingResult.STOP;
        }, new BaseCachingPredicates(null, state -> true, false), null, null, false, false, Pass.OVERLAY);
        var properties = new Properties();
        properties.setProperty("blend.overlay", "color");
        var snapshot = new TerrainPackRules.Snapshot(List.of(rule), List.of())
                .withBetterGlass(BetterGlass.Settings.parse(properties));
        var output = TerrainPackRules.transformQuads(snapshot, Blocks.STONE.getDefaultState(), null,
                BlockPos.ORIGIN, BlockRenderLayer.SOLID, 0, List.of(input));
        assertSame(input, output.getFirst().quad());
        assertNull(output.getFirst().light());
        assertTrue(output.getFirst().tinted());
        assertEquals(new TerrainPackRules.Light(15, 15), output.getLast().light());
        assertFalse(output.getLast().tinted());
    }

    @Test
    void invalidTileBasedPassAndInvalidBlendAreReportedAndExcluded() throws Exception {
        write("mcpatcher/ctm/glass/rule.properties", "method=fixed\nmatchTiles=stone\ntiles=0\nrenderPass=overlay");
        assertNull(load(new FolderResourcePack(directory.toFile())));
        assertThrows(IllegalArgumentException.class, () -> BetterGlass.Blend.parse("999999 0"));
        assertThrows(IllegalArgumentException.class, () -> BetterGlass.Blend.parse("multiplyTypo"));
        var values = new Properties();
        values.setProperty("enableColormap.overlay", "tru");
        assertThrows(IllegalArgumentException.class, () -> BetterGlass.Settings.parse(values));
    }

    private void write(String path, String content) throws Exception {
        Path file = directory.resolve("assets/minecraft/" + path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

    private static TerrainPackRules.Snapshot load(IResourcePack... packs) {
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        for (var pack : packs) manager.reloadResourcePack(pack);
        var index = ResourcePackTestSupport.index(manager, List.of(packs));
        var settings = ActiniumRuntime.options().resourcePacks;
        boolean ctm = settings.ctmModTextures;
        settings.ctmModTextures = false;
        try {
            var module = new TerrainCtmModule();
            var atlas = new TextureMap("") {
                @Override
                public TextureAtlasSprite getAtlasSprite(String name) {
                    return new Sprite(name);
                }
            };
            return module.finish(module.prepare(index), index, atlas);
        } finally {
            settings.ctmModTextures = ctm;
        }
    }

    private static BakedQuad quad(String name) {
        return new BakedQuad(new int[28], 0, EnumFacing.UP, new Sprite(name), true, DefaultVertexFormats.BLOCK);
    }

    private static final class Sprite extends TextureAtlasSprite {
        Sprite(String name) {
            super(name);
            setIconWidth(16);
            setIconHeight(16);
            initSprite(16, 16, 0, 0, false);
        }
    }
}

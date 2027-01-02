package com.dhj.actinium.resourcepack.ctm;

import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

import com.dhj.actinium.resourcepack.ctm.api.client.CachingPredicates;
import com.dhj.actinium.resourcepack.ctm.api.client.QuadProcessor.ProcessingResult;
import com.dhj.actinium.resourcepack.ctm.client.ctm.CtmCachingPredicates;
import com.dhj.actinium.resourcepack.ctm.client.ctm.CtmMcmetaParser;
import com.dhj.actinium.resourcepack.ctm.client.model.OverlayBakedQuad;
import com.dhj.actinium.resourcepack.ctm.client.processor.BaseCachingPredicates;
import com.dhj.actinium.resourcepack.ctm.client.properties.BaseCtmProperties;
import com.google.gson.JsonParser;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Blocks;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraftforge.client.ForgeHooksClient;
import net.minecraftforge.client.MinecraftForgeClient;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TerrainPackRulesTest {
    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    private static CachingPredicates baked(String property, String value, String meta) {
        var properties = new Properties();
        properties.setProperty(property, value);
        properties.setProperty("tiles", "0");
        if (meta != null) properties.setProperty("metadata", meta);
        var parsed = new BaseCtmProperties(properties, new ResourceLocation("mcpatcher/ctm/selection.properties"),
                "Selection test", 0, null, "fixed");
        parsed.init();
        return new BaseCachingPredicates.Factory<BaseCtmProperties>(true).createPredicates(parsed, ignored -> null);
    }

    private static TerrainPackRules.Rule traced(CachingPredicates selector, StringBuilder order, char marker) {
        return new TerrainPackRules.Rule((quad, texture, world, pos, appearance, state, seed, pass, ctx) -> {
            order.append(marker);
            return ProcessingResult.NEXT_PROCESSOR;
        }, selector, null, null, false);
    }

    @Test
    void bakedSelectionMergesRulesInPackOrderAndRetainsMetadataAndDuplicates() {
        var calls = new StringBuilder();
        var all = traced(new BaseCachingPredicates(null, null, false), calls, 'a');
        var stone = traced(baked("matchBlocks", "minecraft:stone", "0"), calls, 'b');
        var otherMeta = traced(baked("matchBlocks", "minecraft:stone", "1"), calls, 'x');
        var dirt = traced(baked("matchBlocks", "minecraft:dirt", null), calls, 'd');
        var tile = traced(baked("matchTiles", "minecraft:blocks/stone", null), calls, 's');
        var pack = new TerrainPackRules.Snapshot(List.of(all, stone, dirt, tile, otherMeta, all, tile), List.of());
        var input = new BakedQuad(new int[28], -1, EnumFacing.UP, new Sprite("minecraft:blocks/stone"),
                true, DefaultVertexFormats.BLOCK);
        assertNull(TerrainPackRules.transformQuads(pack, Blocks.STONE.getDefaultState(), null, BlockPos.ORIGIN,
                BlockRenderLayer.SOLID, 0, List.of(input)));
        assertEquals("absas", calls.toString());
        calls.setLength(0);
        assertNull(TerrainPackRules.transformQuads(pack, Blocks.DIRT.getDefaultState(), null, BlockPos.ORIGIN,
                BlockRenderLayer.SOLID, 0, List.of(input)));
        assertEquals("adsas", calls.toString());
    }

    @Test
    void secondPassSelectsTheReplacementSpriteFromTheCurrentSnapshot() {
        var calls = new StringBuilder();
        var before = new BakedQuad(new int[28], -1, EnumFacing.UP, new Sprite("minecraft:blocks/stone"),
                true, DefaultVertexFormats.BLOCK);
        var after = new BakedQuad(new int[28], -1, EnumFacing.UP, new Sprite("minecraft:blocks/dirt"),
                true, DefaultVertexFormats.BLOCK);
        var dirt = traced(baked("matchTiles", "minecraft:blocks/dirt", null), calls, 'd');
        var change = new TerrainPackRules.Rule((quad, texture, world, pos, appearance, state, seed, pass, ctx) -> {
            calls.append('s');
            ctx.getExtraQuads().add(after);
            return ProcessingResult.NEXT_PASS;
        }, baked("matchTiles", "minecraft:blocks/stone", null), null, null, false);
        var pack = new TerrainPackRules.Snapshot(List.of(dirt, change), List.of());
        var output = TerrainPackRules.transformQuads(pack, Blocks.STONE.getDefaultState(), null, BlockPos.ORIGIN,
                BlockRenderLayer.SOLID, 0, List.of(before));
        assertEquals("sd", calls.toString());
        assertSame(after, output.getFirst().quad());
    }

    @Test
    void repeatedSpriteChecksReuseNamesAcrossRulesAndPasses() {
        var stone = Blocks.STONE.getDefaultState();
        var dirt = Blocks.DIRT.getDefaultState();
        var tiles = Set.of(new ResourceLocation("minecraft:blocks/stone"));
        var mixed = new TerrainPackRules.Rule(null,
                new BaseCachingPredicates(tiles, state -> state == stone, true), null, null, false);
        var metadata = new TerrainPackRules.Rule(null,
                new CtmCachingPredicates(Set.of(new ResourceLocation("other:blocks/stone"))), null, null, false);
        var vanilla = new Sprite("Blocks/Stone");
        var other = new Sprite("other:blocks/stone");

        assertFalse(mixed.matches(dirt, vanilla, 0));
        assertFalse(metadata.matches(stone, vanilla, 1));
        assertEquals(0, vanilla.nameReads);
        for (int pass = 0; pass < 2; pass++) {
            assertTrue(mixed.matches(stone, vanilla, pass));
            assertFalse(metadata.matches(stone, vanilla, 0));
            assertFalse(mixed.matches(dirt, vanilla, pass));
            assertFalse(mixed.matches(stone, other, pass));
            assertFalse(metadata.matches(dirt, vanilla, 0));
            assertTrue(metadata.matches(dirt, other, 0));
        }
        assertEquals(1, vanilla.nameReads);
        assertEquals(1, other.nameReads);
        var restitched = new Sprite("Blocks/Stone");
        assertTrue(mixed.matches(stone, restitched, 0));
        assertTrue(mixed.matches(stone, restitched, 0));
        assertEquals(1, restitched.nameReads);
    }

    @Test
    void missingSpriteOnlyExcludesRulesThatRequireTilesOnFirstPass() {
        var stone = Blocks.STONE.getDefaultState();
        var tiles = Set.of(new ResourceLocation("blocks/stone"));
        var blocks = new TerrainPackRules.Rule(null,
                new BaseCachingPredicates(null, state -> state == stone, true), null, null, false);
        var any = new TerrainPackRules.Rule(null, new BaseCachingPredicates(null, null, true), null, null, false);

        assertFalse(new BaseCachingPredicates(tiles, null, true).affectsSprite(null));
        assertFalse(new CtmCachingPredicates(tiles).affectsSprite(null));
        assertTrue(blocks.matches(stone, null, 0));
        assertFalse(blocks.matches(stone, null, 1));
        assertTrue(any.matches(stone, null, 0));
        assertFalse(any.matches(stone, null, 1));
    }

    @Test
    void overlayKeepsBaseAndCarriesItsOwnLayerAndTint() {
        var sprite = new Sprite("minecraft:blocks/stone");
        var input = new BakedQuad(new int[28], -1, EnumFacing.UP, sprite, true, DefaultVertexFormats.BLOCK);
        var tint = Blocks.GRASS.getDefaultState();
        var overlay = new OverlayBakedQuad(new int[28], 1, EnumFacing.UP, sprite, true,
                DefaultVertexFormats.BLOCK, BlockRenderLayer.TRANSLUCENT, tint);
        var rule = new TerrainPackRules.Rule((quad, texture, world, pos, appearance, state, seed, pass, ctx) -> {
            ctx.getExtraQuads().add(overlay);
            return ProcessingResult.NEXT_PROCESSOR;
        }, new BaseCachingPredicates(null, null, false), null, null, false);
        var result = TerrainPackRules.transformQuads(new TerrainPackRules.Snapshot(List.of(rule), List.of()),
                Blocks.STONE.getDefaultState(), null, BlockPos.ORIGIN, BlockRenderLayer.SOLID, 0, List.of(input));

        assertEquals(2, result.size());
        assertSame(input, result.getFirst().quad());
        assertFalse(result.getFirst().appended());
        assertSame(BlockRenderLayer.SOLID, result.getFirst().layer());
        assertSame(overlay, result.getLast().quad());
        assertTrue(result.getLast().appended());
        assertSame(BlockRenderLayer.TRANSLUCENT, result.getLast().layer());
        assertSame(tint, result.getLast().tintState());
        assertEquals(overlay.getTintIndex(), result.getLast().tintIndex());
    }

    @Test
    void unmatchedRuleLeavesOriginalQuadsAvailableToCaller() {
        var input = new BakedQuad(new int[28], -1, EnumFacing.UP, new Sprite("minecraft:blocks/stone"),
                true, DefaultVertexFormats.BLOCK);
        var state = Blocks.STONE.getDefaultState();
        var rule = new TerrainPackRules.Rule((quad, texture, world, pos, appearance, block, seed, pass, ctx) -> {
            throw new AssertionError("Unmatched processor ran");
        }, new BaseCachingPredicates(null, block -> block == Blocks.DIRT.getDefaultState(), false), null, null, false);
        assertNull(TerrainPackRules.transformQuads(new TerrainPackRules.Snapshot(List.of(rule), List.of()), state,
                null, BlockPos.ORIGIN, BlockRenderLayer.SOLID, 0, List.of(input)));
    }

    @Test
    void preservesUnchangedPrefixAcrossReplacementAndDiscard() {
        var sprite = new Sprite("minecraft:blocks/stone");
        var first = new BakedQuad(new int[28], 2, EnumFacing.UP, sprite, true, DefaultVertexFormats.BLOCK);
        var second = new BakedQuad(new int[28], 3, EnumFacing.UP, sprite, true, DefaultVertexFormats.BLOCK);
        var replacement = new BakedQuad(new int[28], 4, EnumFacing.UP, sprite, true, DefaultVertexFormats.BLOCK);
        var rule = new TerrainPackRules.Rule((quad, texture, world, pos, appearance, block, seed, pass, ctx) -> {
            if (quad == second) {
                if (seed == 1) return ProcessingResult.DISCARD;
                if (seed == 2) ctx.getExtraQuads().add(replacement);
            }
            return ProcessingResult.STOP;
        }, new BaseCachingPredicates(null, null, false), null, null, false);
        var snapshot = new TerrainPackRules.Snapshot(List.of(rule), List.of());
        var state = Blocks.STONE.getDefaultState();
        var quads = List.of(first, second);
        var replaced = TerrainPackRules.transformQuads(snapshot, state, null, BlockPos.ORIGIN,
                BlockRenderLayer.SOLID, 2, quads);
        var shortened = TerrainPackRules.transformQuads(snapshot, state, null, BlockPos.ORIGIN,
                BlockRenderLayer.SOLID, 1, quads);
        var discarded = TerrainPackRules.transformQuads(snapshot, state, null, BlockPos.ORIGIN,
                BlockRenderLayer.SOLID, 1, List.of(second));
        assertNull(TerrainPackRules.transformQuads(snapshot, state, null, BlockPos.ORIGIN,
                BlockRenderLayer.SOLID, 0, quads));
        assertTrue(discarded.isEmpty());
        assertEquals(1, shortened.size());
        assertSame(first, shortened.getFirst().quad());
        assertEquals(2, replaced.size());
        assertSame(first, replaced.getFirst().quad());
        assertEquals(2, replaced.getFirst().tintIndex());
        assertSame(replacement, replaced.getLast().quad());
        assertEquals(4, replaced.getLast().tintIndex());
    }

    @Test
    void nestedTransformDoesNotReuseOuterProcessorOutput() {
        var sprite = new Sprite("minecraft:blocks/stone");
        var input = new BakedQuad(new int[28], -1, EnumFacing.UP, sprite, true, DefaultVertexFormats.BLOCK);
        var outer = new BakedQuad(new int[28], 1, EnumFacing.UP, sprite, true, DefaultVertexFormats.BLOCK);
        var inner = new BakedQuad(new int[28], 2, EnumFacing.UP, sprite, true, DefaultVertexFormats.BLOCK);
        var predicates = new BaseCachingPredicates(null, null, false);
        var innerRule = new TerrainPackRules.Rule((quad, texture, world, pos, appearance, block, seed, pass, ctx) -> {
            ctx.getExtraQuads().add(inner);
            return ProcessingResult.STOP;
        }, predicates, null, null, false);
        var nested = new TerrainPackRules.Snapshot(List.of(innerRule), List.of());
        var rule = new TerrainPackRules.Rule((quad, texture, world, pos, appearance, block, seed, pass, ctx) -> {
            ctx.getExtraQuads().add(outer);
            var result = TerrainPackRules.transformQuads(nested, block, world, pos, BlockRenderLayer.SOLID, seed, List.of(quad));
            assertSame(inner, result.getFirst().quad());
            return ProcessingResult.STOP;
        }, predicates, null, null, false);
        var result = TerrainPackRules.transformQuads(new TerrainPackRules.Snapshot(List.of(rule), List.of()),
                Blocks.STONE.getDefaultState(), null, BlockPos.ORIGIN, BlockRenderLayer.SOLID, 0, List.of(input));
        assertEquals(1, result.size());
        assertSame(outer, result.getFirst().quad());
    }

    @Test
    void nestedLayerScopesRestoreTheCallerEvenOnFailure() {
        var sprite = new Sprite("minecraft:blocks/stone");
        var input = new BakedQuad(new int[28], -1, EnumFacing.UP, sprite, true, DefaultVertexFormats.BLOCK);
        var state = Blocks.STONE.getDefaultState();
        var predicates = new BaseCachingPredicates(null, null, false);
        var inner = new TerrainPackRules.Rule((quad, texture, world, pos, appearance, block, seed, pass, ctx) -> {
            assertSame(BlockRenderLayer.TRANSLUCENT, MinecraftForgeClient.getRenderLayer());
            ForgeHooksClient.setRenderLayer(BlockRenderLayer.CUTOUT_MIPPED);
            throw new IllegalStateException("nested processor");
        }, predicates, null, null, false);
        var nested = new TerrainPackRules.Snapshot(List.of(inner), List.of());
        var outer = new TerrainPackRules.Rule((quad, texture, world, pos, appearance, block, seed, pass, ctx) -> {
            assertSame(BlockRenderLayer.CUTOUT, MinecraftForgeClient.getRenderLayer());
            assertThrows(IllegalStateException.class, () -> TerrainPackRules.transform(nested,
                    block, world, pos, BlockRenderLayer.TRANSLUCENT, BlockRenderLayer.SOLID,
                    EnumFacing.UP, seed, List.of(quad)));
            assertSame(BlockRenderLayer.CUTOUT, MinecraftForgeClient.getRenderLayer());
            return ProcessingResult.STOP;
        }, predicates, null, null, false);

        BlockRenderLayer previous = MinecraftForgeClient.getRenderLayer();
        try {
            ForgeHooksClient.setRenderLayer(BlockRenderLayer.CUTOUT);
            var snapshot = new TerrainPackRules.Snapshot(List.of(outer), List.of());
            assertNull(TerrainPackRules.transform(snapshot, state, null, BlockPos.ORIGIN,
                    BlockRenderLayer.CUTOUT, BlockRenderLayer.SOLID, EnumFacing.UP, 0, List.of(input, input)));
            assertSame(BlockRenderLayer.CUTOUT, MinecraftForgeClient.getRenderLayer());

            var failing = new TerrainPackRules.Rule((quad, texture, world, pos, appearance, block, seed, pass, ctx) -> {
                ForgeHooksClient.setRenderLayer(BlockRenderLayer.SOLID);
                throw new IllegalStateException("outer processor");
            }, predicates, null, null, false);
            assertThrows(IllegalStateException.class, () -> TerrainPackRules.transform(
                    new TerrainPackRules.Snapshot(List.of(failing), List.of()), state, null, BlockPos.ORIGIN,
                    BlockRenderLayer.CUTOUT, BlockRenderLayer.SOLID, EnumFacing.UP, 0, List.of(input)));
            assertSame(BlockRenderLayer.CUTOUT, MinecraftForgeClient.getRenderLayer());
        } finally {
            ForgeHooksClient.setRenderLayer(previous);
        }
    }

    @Test
    void betterGlassBasePassUsesTheLayerLeftByPreviousQuadCallbacks() {
        var sprite = new Sprite("minecraft:blocks/stone");
        var input = new BakedQuad(new int[28], -1, EnumFacing.UP, sprite, true, DefaultVertexFormats.BLOCK);
        var state = Blocks.STONE.getDefaultState();
        var predicates = new BaseCachingPredicates(null, candidate -> candidate == state, false);
        var calls = new StringBuilder();
        var ordinary = traced(predicates, calls, 'g');
        var base = new TerrainPackRules.Rule((quad, texture, world, pos, appearance, block, seed, pass, ctx) -> {
            calls.append('b');
            ForgeHooksClient.setRenderLayer(BlockRenderLayer.TRANSLUCENT);
            return ProcessingResult.STOP;
        }, predicates, null, null, false, false, BetterGlass.Pass.TRANSLUCENT);
        var snapshot = new TerrainPackRules.Snapshot(List.of(ordinary, base), List.of());
        BlockRenderLayer previous = MinecraftForgeClient.getRenderLayer();
        try {
            ForgeHooksClient.setRenderLayer(BlockRenderLayer.CUTOUT);
            var output = TerrainPackRules.transform(snapshot, state, null, BlockPos.ORIGIN,
                    BlockRenderLayer.CUTOUT, BlockRenderLayer.SOLID, EnumFacing.UP, 0, List.of(input, input));
            assertEquals("bgb", calls.toString());
            assertEquals(2, output.size());
            assertSame(BetterGlass.Pass.TRANSLUCENT, output.getFirst().renderPass());
            assertSame(BetterGlass.Pass.TRANSLUCENT, output.getLast().renderPass());
            assertSame(BlockRenderLayer.CUTOUT, MinecraftForgeClient.getRenderLayer());
        } finally {
            ForgeHooksClient.setRenderLayer(previous);
        }
    }

    @Test
    void bloomMetadataSurvivesWithoutAnInstalledBloomLayer() {
        var metadata = JsonParser.parseString("""
                {"ctm_version":1,"layer":"BLOOM","extra":{"emissive_fallback":true}}
                """).getAsJsonObject();
        var definition = CtmMcmetaParser.parse(new ResourceLocation("test", "blocks/glow"), metadata,
                "Test pack", 0, Map.of());
        assertTrue(definition.requestsBloom());
        assertTrue(definition.hasEmissiveFallback());
        assertEquals(List.of(BlockRenderLayer.values()).stream().filter(layer -> layer.name().equals("BLOOM"))
                .findFirst().orElse(null), definition.getLayer());
    }

    @Test
    void betterGrassReadsG5FlagsAndTextureNames() {
        Properties properties = new Properties();
        properties.setProperty("grass", "false");
        properties.setProperty("grass_path", "true");
        properties.setProperty("grass.multilayer", "true");
        properties.setProperty("texture.grass_path_side", "custom/path_side");

        var settings = BetterGrass.Settings.parse(properties);
        assertFalse(settings.enabled().get("grass"));
        assertTrue(settings.enabled().get("grass_path"));
        assertTrue(settings.multilayer());
        assertEquals(new ResourceLocation("minecraft", "custom/path_side"), settings.textures().get("grass_path_side"));
    }

    private static final class Sprite extends TextureAtlasSprite {
        private int nameReads;

        Sprite(String name) {
            super(name);
        }

        @Override
        public String getIconName() {
            nameReads++;
            return super.getIconName();
        }
    }
}

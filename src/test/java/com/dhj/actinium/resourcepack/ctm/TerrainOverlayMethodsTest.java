package com.dhj.actinium.resourcepack.ctm;

import java.nio.file.Files;
import java.io.StringReader;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.function.Function;

import com.dhj.actinium.resourcepack.ResourcePackTestSupport;
import com.dhj.actinium.resourcepack.ctm.api.client.CtmLoader;
import com.dhj.actinium.resourcepack.ctm.api.client.CtmLoaderRegistry;
import com.dhj.actinium.resourcepack.ctm.api.client.CtmProperties;
import com.dhj.actinium.resourcepack.ctm.client.CtmRuleTypes;
import com.dhj.actinium.resourcepack.ctm.client.resource.ResourceRedirectHandler;
import com.dhj.actinium.resourcepack.ctm.client.util.QuadUtil;
import com.dhj.actinium.runtime.ActiniumRuntime;
import dhj.embeddedt.embeddium.impl.util.position.SectionPos;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.resources.FolderResourcePack;
import net.minecraft.client.resources.SimpleReloadableResourceManager;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Biomes;
import net.minecraft.init.Bootstrap;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TerrainOverlayMethodsTest {
    private static final BlockPos POSITION = new BlockPos(5, 70, 8);
    private static final TextureAtlasSprite STONE = new Sprite("minecraft:blocks/stone");
    private static final String TILE_PREFIX = "minecraft:actinium_ctm/ctm/overlay/";

    @TempDir Path directory;

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
        CtmRuleTypes.registerLoaders();
    }

    @ParameterizedTest
    @CsvSource({
            "overlay_horizontal, 0-3, EAST, 0",
            "overlay_vertical, 0-3, UP, 0",
            "overlay_horizontal+vertical, 0-6, UP, 4",
            "overlay_h+v, 0-6, UP, 4",
            "overlay_vertical+horizontal, 0-6, EAST, 4",
            "overlay_v+h, 0-6, EAST, 4"
    })
    void directionMethodsKeepBaseAndChooseTheConnectedTile(String method, String tiles,
            EnumFacing neighbor, int selectedTile) {
        Properties properties = properties(method, tiles);
        var rule = rule(properties);
        BakedQuad input = southFace(1);
        int[] originalData = input.getVertexData().clone();
        var result = transform(List.of(rule), input, Set.of(POSITION.offset(neighbor)));

        assertNotNull(result);
        assertEquals(2, result.size());
        assertSame(input, result.getFirst().quad());
        assertFalse(result.getFirst().appended());
        var overlay = result.getLast();
        assertEquals(TILE_PREFIX + selectedTile, overlay.quad().getSprite().getIconName());
        assertSame(BlockRenderLayer.CUTOUT_MIPPED, overlay.layer());
        assertTrue(overlay.appended());
        assertArrayEquals(originalData, input.getVertexData());
    }

    @ParameterizedTest
    @CsvSource({"overlay_h+v, UP, EAST", "overlay_v+h, EAST, UP"})
    void combinedMethodsStopSecondaryStripsAtDiagonalConnections(String method,
            EnumFacing secondary, EnumFacing primary) {
        var rule = rule(properties(method, "0-6"));
        var neighbor = POSITION.offset(secondary);
        var result = transform(List.of(rule), southFace(1), Set.of(neighbor, neighbor.offset(primary)));
        assertEquals(TILE_PREFIX + 3, result.getLast().quad().getSprite().getIconName());

        var bothSecondary = transform(List.of(rule), southFace(1),
                Set.of(neighbor, POSITION.offset(secondary.getOpposite())));
        assertEquals(TILE_PREFIX + 5, bothSecondary.getLast().quad().getSprite().getIconName());

        var primaryConnection = transform(List.of(rule), southFace(1), Set.of(neighbor, POSITION.offset(primary)));
        assertEquals(TILE_PREFIX + 0, primaryConnection.getLast().quad().getSprite().getIconName());
    }

    @Test
    void defaultOrientationIgnoresBaseUvRotationAndExplicitOrientationApplies() {
        BakedQuad rotated = southFace(1);
        int[] vertices = rotated.getVertexData();
        int stride = rotated.getFormat().getIntegerSize();
        int offset = rotated.getFormat().getUvOffsetById(0) / 4;
        for (int vertex = 0; vertex < 4; vertex++) {
            float u = QuadUtil.getU(rotated, vertex);
            float v = QuadUtil.getV(rotated, vertex);
            vertices[vertex * stride + offset] = Float.floatToRawIntBits(v);
            vertices[vertex * stride + offset + 1] = Float.floatToRawIntBits(1 - u);
        }
        Properties properties = properties("overlay_horizontal", "0-3");
        Set<BlockPos> neighbors = Set.of(POSITION.east());
        var result = transform(List.of(rule(properties)), rotated, neighbors);
        assertEquals(TILE_PREFIX + 0, result.getLast().quad().getSprite().getIconName());
        BakedQuad overlay = result.getLast().quad();
        assertEquals(overlay.getSprite().getInterpolatedU(0), QuadUtil.getU(overlay, 0), 0.0001);
        assertEquals(overlay.getSprite().getInterpolatedV(16), QuadUtil.getV(overlay, 0), 0.0001);

        properties.setProperty("orient", "texture");
        result = transform(List.of(rule(properties)), rotated, neighbors);
        assertEquals(TILE_PREFIX + 3, result.getLast().quad().getSprite().getIconName());
    }

    @ParameterizedTest
    @CsvSource({
        "log,4,WEST,EAST", "log2,8,NORTH,SOUTH",
        "quartz_block,3,WEST,EAST", "quartz_block,4,NORTH,SOUTH",
        "log,12,UP,DOWN", "quartz_block,1,UP,DOWN"
    })
    void faceRulesFollowLegacyPillarEnds(String block, int metadata, EnumFacing top, EnumFacing bottom) {
        IBlockState state = switch (block) {
            case "log" -> Blocks.LOG.getStateFromMeta(metadata);
            case "log2" -> Blocks.LOG2.getStateFromMeta(metadata);
            default -> Blocks.QUARTZ_BLOCK.getStateFromMeta(metadata);
        };
        for (String faces : List.of("top", "bottom", "sides")) {
            Properties properties = properties("fixed", "0");
            properties.setProperty("matchBlocks", block);
            properties.setProperty("faces", faces);
            var snapshot = new TerrainPackRules.Snapshot(List.of(rule(properties)), List.of());
            for (EnumFacing face : EnumFacing.VALUES) {
                var original = southFace(1);
                var input = new BakedQuad(original.getVertexData(), -1, face, STONE, true, original.getFormat());
                var result = TerrainPackRules.transformQuads(snapshot, state, new NeighborWorld(Set.of()), POSITION,
                    BlockRenderLayer.SOLID, 0, List.of(input));
                boolean expected = switch (faces) {
                    case "top" -> face == top;
                    case "bottom" -> face == bottom;
                    default -> face != top && face != bottom;
                };
                if (expected) {
                    assertNotNull(result, faces + " " + face);
                    assertEquals(TILE_PREFIX + "0", result.getFirst().quad().getSprite().getIconName());
                } else assertNull(result, faces + " " + face);
            }
        }
    }

    @Test
    void distinctOverlayLayersAndTintsSurviveTogether() {
        Properties first = properties("overlay_horizontal", "0-3");
        first.setProperty("layer", "translucent");
        first.setProperty("tintIndex", "1");
        first.setProperty("tintBlock", "grass");
        Properties second = properties("overlay_vertical", "0-3");
        second.setProperty("layer", "cutout");
        second.setProperty("tintIndex", "2");
        second.setProperty("tintBlock", "leaves");
        var result = transform(List.of(rule(first), rule(second)), southFace(1), Set.of());

        assertEquals(3, result.size());
        assertSame(BlockRenderLayer.TRANSLUCENT, result.get(1).layer());
        assertSame(Blocks.GRASS.getDefaultState(), result.get(1).tintState());
        assertEquals(1, result.get(1).tintIndex());
        assertSame(BlockRenderLayer.CUTOUT, result.get(2).layer());
        assertSame(Blocks.LEAVES.getDefaultState(), result.get(2).tintState());
        assertEquals(2, result.get(2).tintIndex());
    }

    @ParameterizedTest
    @ValueSource(strings = {"<skip>", "<default>", "minecraft:textures/missingno"})
    void emptyOverlayTilesAllowFollowingRules(String tile) {
        var empty = rule(properties("overlay_fixed", tile));
        var visible = rule(properties("overlay_fixed", "0"));
        BakedQuad input = southFace(1);
        assertNull(transform(List.of(empty), input, Set.of()));
        var result = transform(List.of(empty, visible), input, Set.of());
        assertEquals(2, result.size());
        assertSame(input, result.getFirst().quad());
        assertEquals(TILE_PREFIX + 0, result.getLast().quad().getSprite().getIconName());
    }

    @Test
    void partialFacesAndUnmatchedConditionsDoNotEmitAnOverlay() {
        Properties properties = properties("overlay_fixed", "0");
        assertNull(transform(List.of(rule(properties)), southFace(.5f), Set.of()));
        properties.setProperty("faces", "north");
        assertNull(transform(List.of(rule(properties)), southFace(1), Set.of()));
    }

    @Test
    void resourceReloadBakesDirectionalOverlayAndReleasesRemovedRules() throws Exception {
        Path rules = directory.resolve("assets/minecraft/optifine/ctm/overlay");
        Files.createDirectories(rules);
        Path file = rules.resolve("rule.properties");
        Files.writeString(file, "method=overlay_h+v\nmatchBlocks=stone\nconnect=block\ntiles=0-6\n");
        var pack = new FolderResourcePack(directory.toFile());
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        manager.reloadResourcePack(pack);
        var index = ResourcePackTestSupport.index(manager, List.of(pack));
        var module = new TerrainCtmModule();
        var atlas = new TextureMap("") {
            @Override
            public TextureAtlasSprite getAtlasSprite(String name) {
                return new Sprite(name);
            }
        };
        var settings = ActiniumRuntime.options().resourcePacks;
        boolean ctmModTextures = settings.ctmModTextures;
        settings.ctmModTextures = false;
        try {
            var snapshot = module.finish(module.prepare(index), index, atlas);
            var result = TerrainPackRules.transformQuads(snapshot, Blocks.STONE.getDefaultState(),
                    new NeighborWorld(Set.of(POSITION.up())), POSITION, BlockRenderLayer.SOLID, 0, List.of(southFace(1)));
            assertEquals(TILE_PREFIX + 4, result.getLast().quad().getSprite().getIconName());

            Files.delete(file);
            var reloaded = ResourcePackTestSupport.index(manager, List.of(pack));
            assertTrue(module.prepare(reloaded).rules().isEmpty());
        } finally {
            settings.ctmModTextures = ctmModTextures;
        }
    }

    private static Properties properties(String method, String tiles) {
        var properties = new Properties();
        properties.setProperty("method", method);
        properties.setProperty("matchBlocks", "stone");
        properties.setProperty("connect", "block");
        properties.setProperty("tiles", tiles);
        return properties;
    }

    @ParameterizedTest
    @CsvSource({"mcpatcher,random,true", "mcpatcher,overlay_random,true", "optifine,random,false"})
    void reloadRequestsColumnSnapshotsForLegacyLinkedRules(String root, String method, boolean needsColumns) throws Exception {
        Path file = directory.resolve("assets/minecraft/" + root + "/ctm/column/rule.properties");
        Files.createDirectories(file.getParent());
        var pack = new FolderResourcePack(directory.toFile());
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        var module = new TerrainCtmModule();
        var atlas = new TextureMap("") {
            @Override public TextureAtlasSprite getAtlasSprite(String name) { return new Sprite(name); }
        };
        var settings = ActiniumRuntime.options().resourcePacks;
        boolean ctmModTextures = settings.ctmModTextures;
        settings.ctmModTextures = false;
        try {
            record Stage(String tiles, boolean linked) {}
            for (var stage : List.of(new Stage("0-2", true), new Stage("7", true), new Stage("0-2", false))) {
                Files.writeString(file, "method=" + method + "\nmatchBlocks=stone\ntiles=" + stage.tiles
                        + "\nweights=4 1 2\nlinked=" + stage.linked);
                manager.reloadResources(List.of(pack));
                var index = ResourcePackTestSupport.index(manager, List.of(pack));
                var snapshot = module.finish(module.prepare(index), index, atlas);
                assertNotNull(snapshot);
                if (stage.tiles.equals("7")) {
                    assertFalse(snapshot.usesLinkedColumns());
                    for (var pos : List.of(POSITION, POSITION.up(16))) {
                        var result = TerrainPackRules.transformQuads(snapshot, Blocks.STONE.getDefaultState(),
                                new NeighborWorld(Set.of(pos.down())), pos, BlockRenderLayer.SOLID, 0, List.of(southFace(1)));
                        assertNotNull(result);
                        assertEquals(method.equals("overlay_random") ? 2 : 1, result.size());
                        assertTrue(result.getLast().quad().getSprite().getIconName().endsWith("/ctm/column/7"));
                    }
                } else {
                    assertEquals(needsColumns && stage.linked, snapshot.usesLinkedColumns());
                }
            }
        } finally {
            settings.ctmModTextures = ctmModTextures;
        }
    }

    @Test
    void legacyHeightFiltersSelectTerrainAtTheirInclusiveLimits() {
        Properties values = properties("fixed", "0");
        values.setProperty("minHeight", "30");
        values.setProperty("maxHeight", "40");
        values.setProperty("heights", "-64,192-");
        assertHeightMatches(values, "mcpatcher", Set.of(0, 29, 30, 40, 41, 64, 192, 255));
        values.setProperty("heights", "");
        assertHeightMatches(values, "mcpatcher", Set.of(30, 40));
        values.setProperty("minHeight", "192");
        assertHeightMatches(values, "mcpatcher", Set.of());
        values.setProperty("heights", "-64,-1..0");
        assertHeightMatches(values, "optifine", Set.of(-64, -1, 0));
    }

    private static void assertHeightMatches(Properties values, String root, Set<Integer> matches) {
        var loader = CtmLoaderRegistry.get().getLoader("fixed");
        var rule = rule(loader, values, new ResourceLocation(root + "/ctm/overlay/rule.properties"));
        var snapshot = new TerrainPackRules.Snapshot(List.of(rule), List.of());
        for (int y : List.of(-64, -1, 0, 29, 30, 40, 41, 64, 65, 191, 192, 255, 256)) {
            var result = TerrainPackRules.transformQuads(snapshot, Blocks.STONE.getDefaultState(), new NeighborWorld(Set.of()),
                new BlockPos(5, y, 8), BlockRenderLayer.SOLID, 0, List.of(southFace(1)));
            if (matches.contains(y)) {
                assertNotNull(result, "y=" + y);
                String tile = root.equals("mcpatcher") ? "minecraft:actinium_ctm/mcpatcher/ctm/overlay/0" : TILE_PREFIX + "0";
                assertEquals(tile, result.getFirst().quad().getSprite().getIconName());
            } else assertNull(result, "y=" + y);
        }
    }

    @Test
    void selectsConnectedTexturesUsingLegacyBiomeNamesAndExclusions() {
        record Scenario(String root, String filter, Set<Biome> matches) {}
        Set<Biome> all = Set.of(Biomes.EXTREME_HILLS, Biomes.ICE_PLAINS, Biomes.HELL, Biomes.PLAINS);
        for (var scenario : List.of(
                new Scenario("mcpatcher", "Extreme Hills, Ice Plains", Set.of(Biomes.EXTREME_HILLS, Biomes.ICE_PLAINS)),
                new Scenario("mcpatcher", "", all),
                new Scenario("optifine", "Nether example:plains", Set.of(Biomes.HELL)),
                new Scenario("optifine", "!Nether minecraft:plains", Set.of(Biomes.EXTREME_HILLS, Biomes.ICE_PLAINS)))) {
            Properties values = properties("fixed", "0");
            values.setProperty("biomes", scenario.filter());
            var file = new ResourceLocation(scenario.root() + "/ctm/overlay/rule.properties");
            var parsed = rule(CtmLoaderRegistry.get().getLoader("fixed"), values, file);
            var snapshot = new TerrainPackRules.Snapshot(List.of(parsed), List.of());
            for (Biome biome : all) {
                var result = TerrainPackRules.transformQuads(snapshot, Blocks.STONE.getDefaultState(),
                        new NeighborWorld(Set.of(), biome), POSITION, BlockRenderLayer.SOLID, 0, List.of(southFace(1)));
                String message = scenario.filter() + " / " + biome.getBiomeName();
                if (scenario.matches().contains(biome)) {
                    assertNotNull(result, message);
                    assertTrue(result.getFirst().quad().getSprite().getIconName().endsWith("/ctm/overlay/0"), message);
                } else assertNull(result, message);
            }
        }
    }

    @Test
    void selectsNamedChestFacesUsingTheRuleDirectorySyntax() throws Exception {
        record Scenario(String root, String expression, String name, boolean match) {}
        for (var scenario : List.of(
                new Scenario("mcpatcher", "!ipattern:ore?*", "Ore Box", true),
                new Scenario("mcpatcher", "!ipattern:ore?*", "Tools", false),
                new Scenario("mcpatcher", "Line\\\\nBreak", "Line\nBreak", true),
                new Scenario("mcpatcher", "pattern:Line*Break", "Line\nBreak", true),
                new Scenario("mcpatcher", "pattern:*", null, false),
                new Scenario("optifine", "!Ore", "!Ore", true),
                new Scenario("optifine", "!Ore", "Ore", false),
                new Scenario("optifine", "regex:Ore\\\\d+", "Ore12", true))) {
            Properties values = properties("fixed", "0");
            values.load(new StringReader("matchBlocks=chest\nname=" + scenario.expression()));
            var file = new ResourceLocation(scenario.root() + "/ctm/overlay/rule.properties");
            var parsed = rule(CtmLoaderRegistry.get().getLoader("fixed"), values, file);
            var snapshot = new TerrainPackRules.Snapshot(List.of(parsed), List.of());
            var chest = new TileEntityChest();
            if (scenario.name() != null) chest.setCustomName(scenario.name());
            var result = TerrainPackRules.transformQuads(snapshot, Blocks.CHEST.getDefaultState(),
                    new NeighborWorld(Set.of(), Biomes.PLAINS, chest), POSITION, BlockRenderLayer.SOLID, 0, List.of(southFace(1)));
            if (scenario.match()) {
                assertNotNull(result, scenario.toString());
                assertTrue(result.getFirst().quad().getSprite().getIconName().endsWith("/ctm/overlay/0"));
            } else assertNull(result, scenario.toString());
        }
    }

    @Test
    void randomWeightsSelectTheConfiguredTilesAcrossPositions() {
        record Scenario(String root, String weights, Set<String> tiles) {}
        for (var scenario : List.of(
                new Scenario("mcpatcher", "0 1 0", Set.of("1")),
                new Scenario("mcpatcher", "0 0 0", Set.of("0")),
                new Scenario("mcpatcher", "0 1", Set.of("1")),
                new Scenario("mcpatcher", "0 2", Set.of("1", "2")),
                new Scenario("mcpatcher", "0-2147483647", Set.of("1", "2")),
                new Scenario("mcpatcher", "0 2147483647-2147483647 1", Set.of("1")),
                new Scenario("optifine", "0 1 0", Set.of("0", "1", "2")))) {
            var values = properties("random", "0-2");
            values.setProperty("weights", scenario.weights());
            var file = new ResourceLocation(scenario.root() + "/ctm/overlay/rule.properties");
            var parsed = rule(CtmLoaderRegistry.get().getLoader("random"), values, file);
            var snapshot = new TerrainPackRules.Snapshot(List.of(parsed), List.of());
            var world = new NeighborWorld(Set.of());
            var input = List.of(southFace(1));
            Set<String> tiles = new HashSet<>();
            for (int x = -32; x < 32; x++) {
                var result = TerrainPackRules.transformQuads(snapshot, Blocks.STONE.getDefaultState(), world,
                        POSITION.add(x, 0, 0), BlockRenderLayer.SOLID, 0, input);
                assertNotNull(result, scenario.toString());
                String icon = result.getFirst().quad().getSprite().getIconName();
                tiles.add(icon.substring(icon.lastIndexOf('/') + 1));
            }
            assertEquals(scenario.tiles(), tiles, scenario.toString());
        }
    }

    @ParameterizedTest
    @CsvSource({"mcpatcher,9,true", "mcpatcher,10,false", "mcpatcher,-1,true", "mcpatcher,x,true", "optifine,10,true"})
    void validatesRandomLoopsWhenLoadingBaseAndOverlayRules(String root, String loops, boolean accepted) {
        var file = new ResourceLocation(root + "/ctm/overlay/rule.properties");
        for (String method : List.of("random", "overlay_random")) {
            var values = properties(method, "0-2");
            values.setProperty("randomLoops", loops);
            var loader = CtmLoaderRegistry.get().getLoader(method);
            var parsed = loader.getPropertiesFactory().createProperties(values, file, "Test", 0, null, method);
            assertEquals(accepted, parsed != null, method);
        }
    }

    @ParameterizedTest
    @CsvSource({"5,70,8,none,0,8", "-13,65,29,none,2,4", "5,70,8,opposite,1,4", "5,70,8,all,9,3"})
    void selectsLegacyRandomTilesAtKnownCoordinates(int x, int y, int z, String symmetry, int loops, int tile) {
        var values = properties("random", "0-16");
        values.setProperty("symmetry", symmetry);
        values.setProperty("randomLoops", Integer.toString(loops));
        var file = new ResourceLocation("mcpatcher/ctm/overlay/rule.properties");
        var parsed = rule(CtmLoaderRegistry.get().getLoader("random"), values, file);
        var result = TerrainPackRules.transformQuads(new TerrainPackRules.Snapshot(List.of(parsed), List.of()),
                Blocks.STONE.getDefaultState(), new NeighborWorld(Set.of()), new BlockPos(x, y, z),
                BlockRenderLayer.SOLID, 0, List.of(southFace(1)));
        assertNotNull(result);
        assertEquals("minecraft:actinium_ctm/mcpatcher/ctm/overlay/" + tile, result.getFirst().quad().getSprite().getIconName());
    }

    @Test
    void linkedRandomTilesFollowTheCapturedColumnWhenItsBaseChanges() {
        var section = new SectionPos(-1, 6, 2);
        var top = new BlockPos(-3, 99, 35);
        var gap = new BlockPos(-3, 61, 35);
        Set<BlockPos> stones = new HashSet<>();
        Set<BlockPos> local = new HashSet<>();
        for (int y = 27; y <= top.getY(); y++) {
            var pos = new BlockPos(top.getX(), y, top.getZ());
            stones.add(pos);
            if (y >= section.minY()) local.add(pos);
        }
        var world = new NeighborWorld(stones);
        var values = properties("random", "0-46");
        values.setProperty("linked", "true");
        var file = new ResourceLocation("mcpatcher/ctm/overlay/rule.properties");
        var parsed = rule(CtmLoaderRegistry.get().getLoader("random"), values, file);
        var rules = new TerrainPackRules.Snapshot(List.of(parsed), List.of());
        var first = new NeighborWorld(local, Biomes.PLAINS, null, LinkedRandomColumns.capture(world, section, 0));
        String original = selectedTile(rules, first, top);
        assertEquals(selectedTile(rules, world, new BlockPos(-3, 27, 35)), original);

        stones.remove(gap);
        assertEquals(99, LinkedRandomColumns.affectedTop(world, gap, Blocks.STONE, Blocks.AIR, 255));
        var rebuilt = new NeighborWorld(local, Biomes.PLAINS, null, LinkedRandomColumns.capture(world, section, 0));
        String changed = selectedTile(rules, rebuilt, top);
        assertEquals(selectedTile(rules, world, gap.up()), changed);
        assertFalse(original.equals(changed));
        assertEquals(original, selectedTile(rules, first, top));

        stones.add(gap);
        assertEquals(99, LinkedRandomColumns.affectedTop(world, gap, Blocks.AIR, Blocks.STONE, 255));
        assertEquals(original, selectedTile(rules, world, top));
    }

    private static String selectedTile(TerrainPackRules.Snapshot rules, IBlockAccess world, BlockPos pos) {
        var result = TerrainPackRules.transformQuads(rules, Blocks.STONE.getDefaultState(), world, pos,
                BlockRenderLayer.SOLID, 0, List.of(southFace(1)));
        assertNotNull(result);
        return result.getFirst().quad().getSprite().getIconName();
    }

    @ParameterizedTest
    @CsvSource({"PaTtErN,0-14,8", "static,9,9", "sandstone,7,7", "default,0-46,0"})
    void legacyMethodNamesSelectTerrainTilesFromDirectoryPack(String method, String tiles, int expected) throws Exception {
        var file = directory.resolve("assets/minecraft/mcpatcher/ctm/overlay/rule.properties");
        Files.createDirectories(file.getParent());
        Files.writeString(file, "method=" + method + "\nmatchBlocks=stone\nconnect=block\ntiles=" + tiles
                + "\nwidth=5\nheight=3\nsymmetry=opposite");
        var pack = new FolderResourcePack(directory.toFile());
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        manager.reloadResourcePack(pack);
        var index = ResourcePackTestSupport.index(manager, List.of(pack));
        var module = new TerrainCtmModule();
        var atlas = new TextureMap("") {
            @Override public TextureAtlasSprite getAtlasSprite(String name) { return new Sprite(name); }
        };
        var settings = ActiniumRuntime.options().resourcePacks;
        boolean ctmModTextures = settings.ctmModTextures;
        settings.ctmModTextures = false;
        try {
            var snapshot = module.finish(module.prepare(index), index, atlas);
            var pos = new BlockPos(-9, 11, -6);
            var world = new NeighborWorld(method.equals("sandstone") ? Set.of(pos.up()) : Set.of());
            var result = TerrainPackRules.transformQuads(snapshot, Blocks.STONE.getDefaultState(), world, pos,
                    BlockRenderLayer.SOLID, 0, List.of(southFace(1)));
            assertNotNull(result);
            assertEquals("minecraft:actinium_ctm/mcpatcher/ctm/overlay/" + expected,
                    result.getFirst().quad().getSprite().getIconName());
        } finally {
            settings.ctmModTextures = ctmModTextures;
        }
    }

    @ParameterizedTest
    @CsvSource({
            "mcpatcher,repeat,all,DOWN,11", "mcpatcher,repeat,all,UP,1",
            "mcpatcher,repeat,all,NORTH,8", "mcpatcher,repeat,all,SOUTH,6",
            "mcpatcher,repeat,all,WEST,9", "mcpatcher,repeat,all,EAST,5",
            "mcpatcher,repeat,opposite,SOUTH,8", "mcpatcher,overlay_repeat,opposite,SOUTH,6",
            "optifine,repeat,all,SOUTH,11", "optifine,overlay_repeat,opposite,SOUTH,8"
    })
    void repeatRulesProjectTheGridUsingThePackFaceConvention(String root, String method, String symmetry,
                                                              EnumFacing face, int tile) {
        var values = properties(method, "0-14");
        values.setProperty("width", "5");
        values.setProperty("height", "3");
        values.setProperty("symmetry", symmetry);
        var file = new ResourceLocation(root + "/ctm/overlay/rule.properties");
        var parsed = rule(CtmLoaderRegistry.get().getLoader(method), values, file);
        var template = southFace(1);
        var input = new BakedQuad(template.getVertexData(), -1, face, STONE, true, template.getFormat());
        var result = TerrainPackRules.transformQuads(new TerrainPackRules.Snapshot(List.of(parsed), List.of()),
                Blocks.STONE.getDefaultState(), new NeighborWorld(Set.of()), new BlockPos(-9, 11, -6),
                BlockRenderLayer.SOLID, 0, List.of(input));
        assertNotNull(result);
        assertEquals(method.equals("overlay_repeat") ? 2 : 1, result.size());
        assertTrue(result.getLast().quad().getSprite().getIconName().endsWith("/ctm/overlay/" + tile));
    }

    @ParameterizedTest
    @CsvSource({"mcpatcher,~/", "mcpatcher,/", "mcpatcher,/~/", "optifine,~/", "optifine,/"})
    void rootedTileReferencesReadAndMatchTheSamePackTexture(String root, String prefix) {
        var file = new ResourceLocation("example", root + "/ctm/walls/rule.properties");
        var loader = CtmLoaderRegistry.get().getLoader("fixed");
        String tile = prefix + "ctm/shared/brick.png";
        var first = rule(loader, properties("fixed", tile), file);
        var intermediate = transform(List.of(first), southFace(1), Set.of());
        assertNotNull(intermediate);
        var sprite = new ResourceLocation(intermediate.getFirst().quad().getSprite().getIconName());
        var texture = new ResourceLocation(sprite.getNamespace(), "textures/" + sprite.getPath() + ".png");
        assertEquals(new ResourceLocation("example", root + "/ctm/shared/brick.png"), ResourceRedirectHandler.redirect(texture));

        var next = properties("fixed", "./finish");
        next.remove("matchBlocks");
        next.setProperty("matchTiles", tile);
        var result = transform(List.of(first, rule(loader, next, file)), southFace(1), Set.of());
        assertNotNull(result);
        assertTrue(result.getFirst().quad().getSprite().getIconName().endsWith("/ctm/walls/finish"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"mcpatcher", "optifine"})
    void rendersFourthReplacementAndStopsCircularTileChains(String root) {
        var file = new ResourceLocation(root + "/ctm/overlay/rule.properties");
        var loader = CtmLoaderRegistry.get().getLoader("fixed");
        var first = rule(loader, properties("fixed", "a"), file);
        var second = replaceTile(file, "a", "b");
        var rules = List.of(first, second, replaceTile(file, "b", "c"), replaceTile(file, "c", "d"), replaceTile(file, "d", "e"));
        var result = transform(rules, southFace(1), Set.of());
        assertNotNull(result);
        assertTrue(result.getFirst().quad().getSprite().getIconName().endsWith("/overlay/d"));

        result = transform(List.of(first, second, replaceTile(file, "b", "a")), southFace(1), Set.of());
        assertNotNull(result);
        assertTrue(result.getFirst().quad().getSprite().getIconName().endsWith("/overlay/b"));
    }

    private static TerrainPackRules.Rule replaceTile(ResourceLocation file, String source, String target) {
        var values = properties("fixed", target);
        values.remove("matchBlocks");
        values.setProperty("matchTiles", "./" + source);
        return rule(CtmLoaderRegistry.get().getLoader("fixed"), values, file);
    }

    @Test
    void legacyCompactPiecesContinueTheirOwnTileChains() {
        var file = new ResourceLocation("mcpatcher/ctm/overlay/rule.properties");
        var compact = rule(CtmLoaderRegistry.get().getLoader("ctm_compact"), properties("ctm_compact", "0-4"), file);
        var rules = List.of(compact, replaceTile(file, "0", "border"), replaceTile(file, "3", "joined"),
                replaceTile(file, "joined", "middle"), replaceTile(file, "middle", "end"), replaceTile(file, "end", "extra"));
        var result = transform(rules, southFace(1), Set.of(POSITION.east()));
        assertNotNull(result);
        assertEquals(4, result.size());
        var sprites = result.stream().map(piece -> piece.quad().getSprite().getIconName()).toList();
        assertEquals(2, sprites.stream().filter(name -> name.endsWith("/overlay/border")).count());
        assertEquals(2, sprites.stream().filter(name -> name.endsWith("/overlay/end")).count());
    }

    private static TerrainPackRules.Rule rule(Properties values) {
        return rule(CtmLoaderRegistry.get().getLoader(values.getProperty("method")), values);
    }

    private static <T extends CtmProperties> TerrainPackRules.Rule rule(CtmLoader<T> loader, Properties values) {
        return rule(loader, values, new ResourceLocation("optifine/ctm/overlay/rule.properties"));
    }

    private static <T extends CtmProperties> TerrainPackRules.Rule rule(CtmLoader<T> loader, Properties values, ResourceLocation file) {
        assertNotNull(loader);
        T properties = loader.getPropertiesFactory().createProperties(values,
                file, "Overlay test", 0, null,
                values.getProperty("method"));
        assertNotNull(properties);
        Map<ResourceLocation, TextureAtlasSprite> sprites = new HashMap<>();
        Function<ResourceLocation, TextureAtlasSprite> getter = id -> sprites.computeIfAbsent(id,
                key -> new Sprite(key.toString()));
        return new TerrainPackRules.Rule(loader.getProcessorFactory().createProcessor(properties, getter),
                loader.getPredicatesFactory().createPredicates(properties, getter), null, null, false);
    }

    private static List<TerrainPackRules.OutputQuad> transform(List<TerrainPackRules.Rule> rules,
            BakedQuad input, Set<BlockPos> neighbors) {
        return TerrainPackRules.transformQuads(new TerrainPackRules.Snapshot(rules, List.of()),
                Blocks.STONE.getDefaultState(), new NeighborWorld(neighbors), POSITION,
                BlockRenderLayer.SOLID, 0, List.of(input));
    }

    private static BakedQuad southFace(float width) {
        var format = DefaultVertexFormats.BLOCK;
        int stride = format.getIntegerSize();
        int uv = format.getUvOffsetById(0) / 4;
        float[][] positions = {{0, 0, 1}, {width, 0, 1}, {width, 1, 1}, {0, 1, 1}};
        int[] data = new int[stride * 4];
        for (int vertex = 0; vertex < 4; vertex++) {
            for (int axis = 0; axis < 3; axis++) {
                data[vertex * stride + axis] = Float.floatToRawIntBits(positions[vertex][axis]);
            }
            data[vertex * stride + uv] = Float.floatToRawIntBits(STONE.getInterpolatedU(positions[vertex][0] * 16));
            data[vertex * stride + uv + 1] = Float.floatToRawIntBits(STONE.getInterpolatedV((1 - positions[vertex][1]) * 16));
        }
        return new BakedQuad(data, -1, EnumFacing.SOUTH, STONE, true, format);
    }

    private static final class Sprite extends TextureAtlasSprite {
        private Sprite(String name) {
            super(name);
            setIconWidth(16);
            setIconHeight(16);
            initSprite(16, 16, 0, 0, false);
        }
    }

    private record NeighborWorld(Set<BlockPos> neighbors, Biome biome, TileEntity tile, LinkedRandomColumns linkedColumns)
            implements IBlockAccess, LinkedRandomColumns.View {
        NeighborWorld(Set<BlockPos> neighbors, Biome biome, TileEntity tile) { this(neighbors, biome, tile, null); }
        NeighborWorld(Set<BlockPos> neighbors) { this(neighbors, Biomes.PLAINS); }
        NeighborWorld(Set<BlockPos> neighbors, Biome biome) { this(neighbors, biome, null); }
        @Override
        public IBlockState getBlockState(BlockPos pos) {
            return pos.equals(POSITION) || neighbors.contains(pos)
                    ? Blocks.STONE.getDefaultState() : Blocks.AIR.getDefaultState();
        }

        @Override public boolean isAirBlock(BlockPos pos) { return getBlockState(pos).getBlock() == Blocks.AIR; }
        @Override public TileEntity getTileEntity(BlockPos pos) { return POSITION.equals(pos) ? tile : null; }
        @Override public int getCombinedLight(BlockPos pos, int lightValue) { throw new UnsupportedOperationException(); }
        @Override public Biome getBiome(BlockPos pos) { return biome; }
        @Override public int getStrongPower(BlockPos pos, EnumFacing direction) { throw new UnsupportedOperationException(); }
        @Override public WorldType getWorldType() { throw new UnsupportedOperationException(); }
        @Override public boolean isSideSolid(BlockPos pos, EnumFacing side, boolean defaultValue) { return false; }
    }
}

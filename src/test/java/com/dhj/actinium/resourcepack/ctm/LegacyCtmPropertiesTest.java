package com.dhj.actinium.resourcepack.ctm;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import javax.imageio.ImageIO;

import com.dhj.actinium.resourcepack.ResourcePackTestSupport;
import com.dhj.actinium.resourcepack.ctm.api.client.CtmLoader;
import com.dhj.actinium.resourcepack.ctm.api.client.CtmLoaderRegistry;
import com.dhj.actinium.resourcepack.ctm.api.client.CtmProperties;
import com.dhj.actinium.resourcepack.ctm.client.CtmRuleTypes;
import com.dhj.actinium.resourcepack.ctm.client.properties.BaseCtmProperties;
import com.dhj.actinium.resourcepack.ctm.client.properties.BasicConnectingCtmProperties;
import com.dhj.actinium.resourcepack.ctm.client.properties.BasicConnectingCtmProperties.ConnectionType;
import com.dhj.actinium.resourcepack.ctm.client.resource.RedirectedTextureAtlasSprite;
import com.dhj.actinium.runtime.ActiniumRuntime;
import net.minecraft.block.BlockLog;
import net.minecraft.block.BlockOldLog;
import net.minecraft.block.BlockPlanks;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.resources.FileResourcePack;
import net.minecraft.client.resources.FolderResourcePack;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.IResourcePack;
import net.minecraft.client.resources.SimpleReloadableResourceManager;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LegacyCtmPropertiesTest {
    private static final ResourceLocation RULE = new ResourceLocation("mcpatcher/ctm/legacy/rule.properties");
    private static final String ASSET_PATH = "assets/minecraft/mcpatcher/ctm/legacy/";
    private static final String SPRITE_PATH = "actinium_ctm/mcpatcher/ctm/legacy/";

    @TempDir Path directory;

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
        CtmRuleTypes.registerLoaders();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void omittedAndBlankTilesDiscoverConsecutiveImagesInDirectoryAndZip(boolean zipped) throws Exception {
        Path root = directory.resolve("pack");
        Files.createDirectories(root.resolve(ASSET_PATH));
        byte[] png = png();
        IResourcePack pack;
        if (zipped) {
            Path zipPath = root.resolve("pack.zip");
            try (var zip = new ZipOutputStream(Files.newOutputStream(zipPath))) {
                for (int tile : List.of(0, 1, 3)) {
                    zip.putNextEntry(new ZipEntry(ASSET_PATH + tile + ".png"));
                    zip.write(png);
                    zip.closeEntry();
                }
            }
            pack = new FileResourcePack(zipPath.toFile());
        } else {
            for (int tile : List.of(0, 1, 3)) {
                Files.write(root.resolve(ASSET_PATH + tile + ".png"), png);
            }
            pack = new FolderResourcePack(root.toFile());
        }
        try {
            var manager = manager(pack);
            var values = values("random");
            assertEquals(List.of(sprite(0), sprite(1)), parse(values, RULE, manager).getSpriteIds());
            values.setProperty("tiles", " \t ");
            assertEquals(List.of(sprite(0), sprite(1)), parse(values, RULE, manager).getSpriteIds());
            values.setProperty("tiles", "3 0");
            assertEquals(List.of(sprite(3), sprite(0)), parse(values, RULE, manager).getSpriteIds());
        } finally {
            if (pack instanceof FileResourcePack zip) {
                zip.close();
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"sandstone_normal", "red_sandstone_normal", "sandstone_smooth", "red_sandstone_smooth"})
    void legacyTopRuleInfersOnlyAnExistingSpriteInItsNamespace(String name) throws Exception {
        var values = new Properties();
        values.setProperty("method", "top");
        values.setProperty("connect", "tile");
        values.setProperty("tiles", "0");
        values.setProperty("faces", "sides");
        var id = new ResourceLocation("mcpatcher/ctm/legacy/" + name + ".properties");
        Path lower = directory.resolve("lower");
        Path textures = lower.resolve("assets/minecraft/textures/blocks");
        Files.createDirectories(textures);
        Files.write(textures.resolve(name + ".png"), png());
        Files.createDirectories(directory.resolve(ASSET_PATH));
        Files.write(directory.resolve(ASSET_PATH + "0.png"), png());
        var manager = manager(new FolderResourcePack(lower.toFile()));
        manager.reloadResourcePack(new FolderResourcePack(directory.toFile()));

        var rule = parse(values, id, manager);
        assertNotNull(rule);
        assertEquals(Set.of(new ResourceLocation("blocks/" + name)), rule.getMatchTilesSet());
        assertEquals(List.of(sprite(0)), rule.getSpriteIds());
        assertNull(parse(values, new ResourceLocation("other", id.getPath()), manager));
        assertNull(parse(values, RULE, manager));
        assertNull(parse(values, new ResourceLocation("optifine/ctm/" + name + ".properties"), manager));

        values.setProperty("metadata", "0");
        values.remove("connect");
        var narrowed = (BasicConnectingCtmProperties) parse(values, id, manager);
        assertEquals(ConnectionType.TILE, narrowed.getConnectionPredicate());
        values.setProperty("connect", "block");
        var explicit = (BasicConnectingCtmProperties) parse(values, id, manager);
        assertEquals(ConnectionType.BLOCK, explicit.getConnectionPredicate());
        values.remove("connect");
        assertEquals(rule.getMatchTilesSet(), narrowed.getMatchTilesSet());
        assertTrue(narrowed.getMatchBlocksPredicate().test(Blocks.SANDSTONE.getStateFromMeta(0)));
        assertFalse(narrowed.getMatchBlocksPredicate().test(Blocks.SANDSTONE.getStateFromMeta(1)));
        assertNull(parse(values, RULE, manager));
        var block = parse(values, new ResourceLocation("mcpatcher/ctm/block_sandstone.properties"), manager);
        assertEquals(ConnectionType.BLOCK, ((BasicConnectingCtmProperties) block).getConnectionPredicate());
        assertTrue(block.getMatchBlocksPredicate().test(Blocks.SANDSTONE.getStateFromMeta(0)));
        assertFalse(block.getMatchBlocksPredicate().test(Blocks.STONE.getStateFromMeta(0)));
        values.remove("metadata");

        values.setProperty("matchTiles", "blocks/stone");
        assertEquals(Set.of(new ResourceLocation("blocks/stone")), parse(values, id, manager).getMatchTilesSet());
        values.setProperty("matchTiles", " ");
        assertNull(parse(values, id, manager));
        values.remove("matchTiles");
        values.setProperty("matchBlocks", "stone");
        assertNull(parse(values, id, manager).getMatchTilesSet());
    }

    @Test
    void missingFirstTileRejectsRuleAndCorruptImageStopsDiscovery() throws Exception {
        Path images = directory.resolve(ASSET_PATH);
        Files.createDirectories(images);
        var manager = manager(new FolderResourcePack(directory.toFile()));
        assertNull(parse(values("random"), RULE, manager));

        Files.write(images.resolve("0.png"), png());
        Files.writeString(images.resolve("1.png"), "invalid PNG");
        Files.write(images.resolve("2.png"), png());
        assertEquals(List.of(sprite(0)), parse(values("fixed"), RULE, manager).getSpriteIds());
    }

    @Test
    void discoveryReadsEffectiveResourcesAcrossPackStack() throws Exception {
        Path lower = directory.resolve("lower");
        Path upper = directory.resolve("upper");
        Files.createDirectories(lower.resolve(ASSET_PATH));
        Files.createDirectories(upper.resolve(ASSET_PATH));
        Files.write(lower.resolve(ASSET_PATH + "0.png"), png());
        Files.write(lower.resolve(ASSET_PATH + "1.png"), png());
        Files.write(upper.resolve(ASSET_PATH + "2.png"), png());
        var manager = manager(new FolderResourcePack(lower.toFile()));
        manager.reloadResourcePack(new FolderResourcePack(upper.toFile()));
        assertEquals(List.of(sprite(0), sprite(1), sprite(2)), parse(values("random"), RULE, manager).getSpriteIds());
    }

    @Test
    void optifineStillRequiresExplicitTilesAndRejectsEmptyLists() {
        ResourceLocation optifine = new ResourceLocation("optifine/ctm/legacy/rule.properties");
        for (String method : List.of("fixed", "random", "ctm", "horizontal", "top", "overlay")) {
            var values = values(method);
            assertNull(parse(values, optifine, null));
            values.setProperty("tiles", " ");
            assertNull(parse(values, optifine, null));
        }
    }

    @Test
    void selectorsForTheSameBlockKeepTheirOwnPropertyCombinations() {
        var values = values("fixed");
        values.setProperty("tiles", "0");
        var oak = Blocks.LOG.getDefaultState().withProperty(BlockOldLog.VARIANT, BlockPlanks.EnumType.OAK);
        var spruce = oak.withProperty(BlockOldLog.VARIANT, BlockPlanks.EnumType.SPRUCE);
        var birch = oak.withProperty(BlockOldLog.VARIANT, BlockPlanks.EnumType.BIRCH);
        values.setProperty("matchBlocks", "log:variant=oak:axis=x,z\tlog:variant=spruce:axis=y log:2");
        var matches = parse(values, RULE, null).getMatchBlocksPredicate();
        assertTrue(matches.test(oak.withProperty(BlockLog.LOG_AXIS, BlockLog.EnumAxis.X)));
        assertTrue(matches.test(oak.withProperty(BlockLog.LOG_AXIS, BlockLog.EnumAxis.Z)));
        assertTrue(matches.test(spruce.withProperty(BlockLog.LOG_AXIS, BlockLog.EnumAxis.Y)));
        assertFalse(matches.test(oak.withProperty(BlockLog.LOG_AXIS, BlockLog.EnumAxis.Y)));
        assertFalse(matches.test(spruce.withProperty(BlockLog.LOG_AXIS, BlockLog.EnumAxis.X)));
        assertTrue(matches.test(birch.withProperty(BlockLog.LOG_AXIS, BlockLog.EnumAxis.Y)));
        assertFalse(matches.test(birch.withProperty(BlockLog.LOG_AXIS, BlockLog.EnumAxis.Z)));

        values.setProperty("matchBlocks", "log:variant=oak log:axis=x");
        var partial = parse(values, RULE, null).getMatchBlocksPredicate();
        assertTrue(partial.test(oak.withProperty(BlockLog.LOG_AXIS, BlockLog.EnumAxis.Y)));
        assertTrue(partial.test(spruce.withProperty(BlockLog.LOG_AXIS, BlockLog.EnumAxis.X)));
        assertFalse(partial.test(spruce.withProperty(BlockLog.LOG_AXIS, BlockLog.EnumAxis.Y)));
    }

    @Test
    void signedWeightsOrderRulesWithoutOverflowAndKeepEarlierPriorityRules() {
        var low = weighted("a", Integer.MIN_VALUE, 0, false);
        var high = weighted("z", Integer.MAX_VALUE, 0, false);
        var normal = weighted("m", 0, 0, false);
        var highPack = weighted("pack", Integer.MIN_VALUE, Integer.MAX_VALUE, false);
        var prioritized = weighted("prioritized", Integer.MIN_VALUE, Integer.MIN_VALUE, true);
        var sorted = new ArrayList<>(List.of(low, high, normal, highPack, prioritized));
        sorted.sort((left, right) -> right.compareTo(left));
        assertEquals(List.of(prioritized, highPack, high, normal, low), sorted);

        var before = weighted("a", 0, 0, false);
        sorted = new ArrayList<>(List.of(normal, before));
        sorted.sort((left, right) -> right.compareTo(left));
        assertSame(before, sorted.getFirst());
    }

    @Test
    void missingRedirectedTileSkipsAtlasStitching() {
        var sprite = new RedirectedTextureAtlasSprite(sprite(11));
        var texture = new ResourceLocation("textures/" + SPRITE_PATH + "11.png");
        var resources = manager(new FolderResourcePack(directory.toFile()));
        assertTrue(sprite.load(resources, texture, ignored -> null));
    }

    @Test
    void resourceModuleAppliesHigherWeightAndOmittedFixedTile() throws Exception {
        Path rules = directory.resolve(ASSET_PATH);
        Files.createDirectories(rules);
        Files.writeString(rules.resolve("a.properties"), "method=fixed\nmatchBlocks=stone\nweight=-10\ntiles=1\n");
        Files.writeString(rules.resolve("z.properties"), "method=fixed\nmatchBlocks=stone\nweight=10\n");
        Files.write(rules.resolve("0.png"), png());
        var pack = new FolderResourcePack(directory.toFile());
        var manager = manager(pack);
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
            var input = new BakedQuad(new int[28], -1, EnumFacing.UP,
                    new Sprite("minecraft:blocks/stone"), true, DefaultVertexFormats.BLOCK);
            var result = TerrainPackRules.transformQuads(snapshot, Blocks.STONE.getDefaultState(), null,
                    BlockPos.ORIGIN, BlockRenderLayer.SOLID, 0, List.of(input));
            assertNotNull(result);
            assertEquals(1, result.size());
            assertEquals(sprite(0).toString(), result.getFirst().quad().getSprite().getIconName());
        } finally {
            settings.ctmModTextures = ctmModTextures;
        }
    }

    private static BaseCtmProperties weighted(String name, int weight, int packPriority, boolean prioritize) {
        var values = values("fixed");
        values.setProperty("tiles", "0");
        values.setProperty("weight", Integer.toString(weight));
        values.setProperty("prioritize", Boolean.toString(prioritize));
        var properties = new BaseCtmProperties(values, new ResourceLocation("mcpatcher/ctm/" + name + ".properties"),
                "Weight test", packPriority, null, "fixed");
        properties.init();
        return properties;
    }

    private static BaseCtmProperties parse(Properties values, ResourceLocation id, IResourceManager manager) {
        return parse(CtmLoaderRegistry.get().getLoader(values.getProperty("method")), values, id, manager);
    }

    private static <T extends CtmProperties> BaseCtmProperties parse(CtmLoader<T> loader, Properties values,
            ResourceLocation id, IResourceManager manager) {
        return (BaseCtmProperties) loader.getPropertiesFactory().createProperties(values, id, "Legacy test", 0,
                manager, values.getProperty("method"));
    }

    private static Properties values(String method) {
        var values = new Properties();
        values.setProperty("method", method);
        values.setProperty("matchBlocks", "stone");
        return values;
    }

    private static ResourceLocation sprite(int index) {
        return new ResourceLocation(SPRITE_PATH + index);
    }

    private static byte[] png() throws Exception {
        var output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB), "png", output);
        return output.toByteArray();
    }

    private static SimpleReloadableResourceManager manager(IResourcePack pack) {
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        manager.reloadResourcePack(pack);
        return manager;
    }

    private static final class Sprite extends TextureAtlasSprite {
        private Sprite(String name) {
            super(name);
            setIconWidth(16);
            setIconHeight(16);
            initSprite(16, 16, 0, 0, false);
        }
    }
}

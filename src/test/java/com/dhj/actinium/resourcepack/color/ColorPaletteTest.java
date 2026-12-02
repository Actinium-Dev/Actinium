package com.dhj.actinium.resourcepack.color;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import javax.imageio.ImageIO;
import com.dhj.actinium.resourcepack.ResourcePackTestSupport;
import net.minecraft.client.resources.FolderResourcePack;
import net.minecraft.client.resources.IResourcePack;
import net.minecraft.client.resources.SimpleReloadableResourceManager;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemMonsterPlacer;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.DimensionType;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ColorPaletteTest {
    @Test
    void unusedLegacyBlockImageMatchesItsFilenameUntilClaimed(@TempDir Path directory) throws Exception {
        Bootstrap.register();
        Path lower = directory.resolve("lower"), upper = directory.resolve("upper");
        String root = "assets/minecraft/mcpatcher/colormap/blocks/";
        Path maps = Files.createDirectories(lower.resolve(root + "rock"));
        var image = new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB);
        image.setRGB(0, 0, 0x113355);
        ImageIO.write(image, "png", maps.resolve("stone.png").toFile());
        Path rules = Files.createDirectories(upper.resolve(root));
        Files.writeString(rules.resolve("override.properties"), "blocks=minecraft:dirt\nsource=./rock/stone.png");
        var base = new FolderResourcePack(lower.toFile());
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        assertEquals(0x113355, stoneColor(manager, List.of(base)));
        List<IResourcePack> packs = List.of(base, new FolderResourcePack(upper.toFile()));
        manager.reloadResources(packs);
        var snapshot = new ColorPackModule().prepare(ResourcePackTestSupport.index(manager, packs));
        assertNull(snapshot.blocks().get(Blocks.STONE));
        assertEquals(0x113355, snapshot.blocks().get(Blocks.DIRT).getFirst().palette().sample(1, 1, 1, 0, 64, 0));
        assertEquals(0x113355, stoneColor(manager, List.of(base)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"optifine", "mcpatcher"})
    void referencedBlockPaletteReadsItsOwnPropertiesAcrossPacks(String formatRoot, @TempDir Path directory) throws Exception {
        Bootstrap.register();
        Path lower = directory.resolve("lower"), upper = directory.resolve("upper");
        String root = "assets/minecraft/" + formatRoot;
        Path maps = Files.createDirectories(lower.resolve(root + "/colormap"));
        Files.writeString(maps.resolveSibling("color.properties"), "palette.block.~/colormap/tiles.png=minecraft:stone");
        var image = new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB);
        image.setRGB(0, 0, 0xff0000);
        ImageIO.write(image, "png", maps.resolve("tiles.png").toFile());
        image.setRGB(0, 0, 0x0000ff);
        ImageIO.write(image, "png", maps.resolve("alternate.png").toFile());
        Path definition = Files.createDirectories(upper.resolve(root + "/colormap")).resolve("tiles.properties");
        IResourcePack base = new FolderResourcePack(lower.toFile()), overlay = new FolderResourcePack(upper.toFile());
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        Files.writeString(definition, "format=fixed\ncolor=00ff00");
        assertEquals(0x00ff00, stoneColor(manager, List.of(base, overlay)));
        Files.writeString(definition, "format=grid\nsource=./alternate.png");
        assertEquals(0x0000ff, stoneColor(manager, List.of(base, overlay)));
        assertEquals(0xff0000, stoneColor(manager, List.of(base)));
        Files.delete(maps.resolve("tiles.png"));
        Files.writeString(definition, "format=fixed\ncolor=123456");
        if (formatRoot.equals("mcpatcher")) {
            Files.writeString(maps.resolveSibling("color.properties"), "palette.block.~/colormap/tiles.properties=minecraft:stone");
            assertEquals(0x123456, stoneColor(manager, List.of(base, overlay)));
        } else {
            manager.reloadResources(List.of(base, overlay));
            var index = ResourcePackTestSupport.index(manager, List.of(base, overlay));
            assertNull(new ColorPackModule().prepare(index).blocks().get(Blocks.STONE));
        }
    }

    private static int stoneColor(SimpleReloadableResourceManager manager, List<IResourcePack> packs) {
        manager.reloadResources(packs);
        var colors = new ColorPackModule().prepare(ResourcePackTestSupport.index(manager, packs));
        var rule = colors.blocks().get(Blocks.STONE).stream()
                .filter(r -> r.matches().test(Blocks.STONE.getDefaultState())).findFirst().orElseThrow();
        return rule.palette().sample(1, 1, 1, 0, 64, 0);
    }

    @Test
    void spawnEggLayersResolveLegacyNamesAndReloadOverrides(@TempDir Path directory) throws Exception {
        Bootstrap.register();
        var stack = new ItemStack(Items.SPAWN_EGG);
        ItemMonsterPlacer.applyEntityIdToItemStack(stack, new ResourceLocation("zombie_pigman"));
        Path config = Files.createDirectories(directory.resolve("assets/minecraft/optifine")).resolve("color.properties");
        Files.writeString(config, "egg.shell.PigZombie=112233\negg.spots.PigZombie=00ff00");
        List<IResourcePack> packs = List.of(new FolderResourcePack(directory.toFile()));
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        var module = new ColorPackModule();
        manager.reloadResources(packs);
        var colors = module.prepare(ResourcePackTestSupport.index(manager, packs));
        int original = 0xabcdef;
        assertEquals(0x112233, colors.spawnEgg(stack, 0, original));
        assertEquals(0x00ff00, colors.spawnEgg(stack, 1, original));

        Files.writeString(config, "egg.shell.minecraft\\:zombie_pigman=221100\negg.shell.PigZombie=112233\negg.spots.zombie_pigman=000000");
        manager.reloadResources(packs);
        colors = module.prepare(ResourcePackTestSupport.index(manager, packs));
        assertEquals(0x221100, colors.spawnEgg(stack, 0, original));
        assertEquals(0, colors.spawnEgg(stack, 1, original));

        manager.reloadResources(List.of());
        colors = module.prepare(ResourcePackTestSupport.index(manager, List.of()));
        assertEquals(original, colors.spawnEgg(stack, 0, original));
        assertEquals(original, colors.spawnEgg(stack, 1, original));
    }

    @Test
    void weatherUsesOnlyLightmapsThatCanSupplyTheRequestedRows(@TempDir Path directory) throws Exception {
        Path root = Files.createDirectories(directory.resolve("assets/minecraft/optifine/lightmap"));
        var clear = new BufferedImage(16, 32, BufferedImage.TYPE_INT_RGB);
        clear.setRGB(0, 0, 0xff0000);
        ImageIO.write(clear, "png", root.resolve("world0.png").toFile());
        Path rainFile = root.resolve("world0_rain.png");
        var rain = new BufferedImage(16, 64, BufferedImage.TYPE_INT_RGB);
        rain.setRGB(0, 0, 0x00ff00);
        rain.setRGB(0, 32, 0x0000ff);
        ImageIO.write(rain, "png", rainFile.toFile());
        List<IResourcePack> packs = List.of(new FolderResourcePack(directory.toFile()));
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        manager.reloadResources(packs);
        var module = new ColorPackModule();
        var weather = module.prepare(ResourcePackTestSupport.index(manager, packs)).lightmaps().get(0);
        int[] pixels = new int[256];
        Arrays.fill(pixels, 0xff123456);
        weather.render(DimensionType.OVERWORLD, pixels, 0, 0, 0.5f, 0, 0, 0);
        for (int color : pixels) assertEquals(0xff123456, color);
        weather.render(DimensionType.OVERWORLD, pixels, 0, 0, 0.5f, 0, 0.5f, 0);
        assertEquals(0xff0000ff, pixels[0]);
        weather.render(DimensionType.OVERWORLD, pixels, 0, 0, 0, 0, 0.5f, 0);
        assertEquals(0xff7f7f00, pixels[0]);

        ImageIO.write(rain.getSubimage(0, 0, 15, 64), "png", rainFile.toFile());
        manager.reloadResources(packs);
        weather = module.prepare(ResourcePackTestSupport.index(manager, packs)).lightmaps().get(0);
        weather.render(DimensionType.OVERWORLD, pixels, 0, 0, 0, 0, 0.5f, 0);
        assertEquals(0xffff0000, pixels[0]);
        Arrays.fill(pixels, 0xff123456);
        weather.render(DimensionType.OVERWORLD, pixels, 0, 0, 0, 0, 1, 0);
        for (int color : pixels) assertEquals(0xff123456, color);

        Files.delete(rainFile);
        manager.reloadResources(packs);
        weather = module.prepare(ResourcePackTestSupport.index(manager, packs)).lightmaps().get(0);
        weather.render(DimensionType.OVERWORLD, pixels, 0, 0, 0, 0, 1, 0);
        assertEquals(0xffff0000, pixels[0]);
    }

    @Test
    void lightmapWidthIsCheckedForTheSelectedBaseMapOnReload(@TempDir Path directory) throws Exception {
        Path assets = directory.resolve("assets/minecraft");
        Path legacy = Files.createDirectories(assets.resolve("mcpatcher/lightmap")).resolve("world0.png");
        Path modern = Files.createDirectories(assets.resolve("optifine/lightmap")).resolve("world0.png");
        var narrow = new BufferedImage(15, 32, BufferedImage.TYPE_INT_RGB);
        narrow.setRGB(14, 0, 0x00ff00);
        ImageIO.write(narrow, "png", legacy.toFile());
        ImageIO.write(narrow, "png", modern.toFile());
        List<IResourcePack> packs = List.of(new FolderResourcePack(directory.toFile()));
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        var module = new ColorPackModule();
        manager.reloadResources(packs);
        assertNull(module.prepare(ResourcePackTestSupport.index(manager, packs)).lightmaps().get(0));

        var wide = new BufferedImage(16, 32, BufferedImage.TYPE_INT_RGB);
        wide.setRGB(15, 0, 0xff0000);
        ImageIO.write(wide, "png", modern.toFile());
        manager.reloadResources(packs);
        int[] pixels = new int[256];
        module.prepare(ResourcePackTestSupport.index(manager, packs)).lightmaps().get(0).render(DimensionType.OVERWORLD, pixels, 1, 0, 0, 0, 0, 0);
        assertEquals(0xffff0000, pixels[0]);

        Files.delete(modern);
        manager.reloadResources(packs);
        module.prepare(ResourcePackTestSupport.index(manager, packs)).lightmaps().get(0).render(DimensionType.OVERWORLD, pixels, 1, 0, 0, 0, 0, 0);
        assertEquals(0xff00ff00, pixels[0]);
    }

    @Test
    void paletteAliasesLoadTheirOwnPropertiesAndYieldToPrimaryNames(@TempDir Path directory) throws Exception {
        Path root = Files.createDirectories(directory.resolve("assets/minecraft/optifine/colormap"));
        var image = new BufferedImage(16, 16, BufferedImage.TYPE_INT_RGB);
        ImageIO.write(image, "png", root.resolve("birchcolor.png").toFile());
        Files.writeString(root.resolve("birchcolor.properties"), "format=fixed\ncolor=ff0000");
        Path settings = root.getParent().resolve("color.properties");
        Files.writeString(settings, "drop.water=123456");
        List<IResourcePack> packs = List.of(new FolderResourcePack(directory.toFile()));
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        manager.reloadResources(packs);
        var module = new ColorPackModule();
        var legacy = module.prepare(ResourcePackTestSupport.index(manager, packs));
        assertEquals(0xff0000, legacy.palettes().get("birch").defaultColor());
        assertEquals(0x123456, legacy.colors().get("particle.water").intValue());

        ImageIO.write(image, "png", root.resolve("birch.png").toFile());
        Files.writeString(root.resolve("birch.properties"), "format=fixed\ncolor=0000ff");
        Files.writeString(settings, "particle.water=abcdef\ndrop.water=123456");
        manager.reloadResources(packs);
        var modern = module.prepare(ResourcePackTestSupport.index(manager, packs));
        assertEquals(0x0000ff, modern.palettes().get("birch").defaultColor());
        assertEquals(0xabcdef, modern.colors().get("particle.water").intValue());
    }

    @Test
    void gridUsesBiomeAndAdjustedHeightAndKeepsItsOwnPixels() {
        var image = new BufferedImage(3, 4, BufferedImage.TYPE_INT_RGB);
        image.setRGB(2, 1, 0x129af0);
        image.setRGB(2, 3, 0xff8700);
        var palette = new ColorPalette(ColorPalette.Format.GRID, image, -1, 0, 60);
        image.setRGB(2, 1, 0x00ff00);
        assertEquals(0x129af0, palette.sample(2, 0, 0, 0, 61, 0));
        assertEquals(0xff8700, palette.sample(20, 0, 0, 0, 90, 0));
    }

    @Test
    void vanillaSamplingUsesClimateInsteadOfCoordinatesOrBiomeId() {
        var image = new BufferedImage(4, 4, BufferedImage.TYPE_INT_RGB);
        image.setRGB(0, 0, 0x20a800);
        image.setRGB(0, 3, 0xd0a800);
        var palette = new ColorPalette(ColorPalette.Format.VANILLA, image, -1, 0, 0);
        int dry = palette.sample(9, 1, 0, 7, 123, 14);
        assertNotEquals(dry, palette.sample(9, 1, 1, 7, 123, 14));
        assertEquals(dry, palette.sample(1, 1, 0, -9, 99, -2));
    }

    @Test
    void vanillaDefaultUsesTheImageCenterWithoutClimateSampling() {
        var image = new BufferedImage(256, 256, BufferedImage.TYPE_INT_RGB);
        image.setRGB(128, 128, 0x147ca5);
        image.setRGB(127, 191, 0xc73310);
        var palette = new ColorPalette(ColorPalette.Format.VANILLA, image, -1, 0, 0);
        assertEquals(0x147ca5, palette.defaultColor());
        assertEquals(0xc73310, palette.sample(1, 0.5f, 0.5f, 0, 64, 0));
    }

    @Test
    void gridDefaultUsesThePlainsHeightSampleWithTheConfiguredOffset() {
        var image = new BufferedImage(4, 128, BufferedImage.TYPE_INT_RGB);
        image.setRGB(1, 60, 0xe33a22);
        var palette = new ColorPalette(ColorPalette.Format.GRID, image, -1, 0, 4);
        assertEquals(0xe33a22, palette.defaultColor());
    }

    @Test
    void explicitDefaultColorDoesNotReplaceWorldSamples() {
        var image = new BufferedImage(4, 128, BufferedImage.TYPE_INT_RGB);
        image.setRGB(1, 64, 0x1234de);
        image.setRGB(0, 0, 0x23a007);
        var grid = new ColorPalette(ColorPalette.Format.GRID, image, 0, 0, 0);
        var vanilla = new ColorPalette(ColorPalette.Format.VANILLA, image, 0, 0, 0);
        assertEquals(0, grid.defaultColor());
        assertEquals(0, vanilla.defaultColor());
        assertEquals(0x1234de, grid.sample(1, 1, 1, 0, 64, 0));
        assertEquals(0x23a007, vanilla.sample(1, 1, 1, 0, 64, 0));
    }
}

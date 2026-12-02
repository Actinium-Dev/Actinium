package com.dhj.actinium.resourcepack.hd;

import com.dhj.actinium.resourcepack.ResourcePackTestSupport;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.resources.FileResourcePack;
import net.minecraft.client.resources.FolderResourcePack;
import net.minecraft.client.resources.IResourcePack;
import net.minecraft.client.resources.SimpleReloadableResourceManager;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.client.resources.data.AnimationMetadataSection;
import net.minecraft.client.resources.data.AnimationMetadataSectionSerializer;
import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HdDialTest {
    @TempDir Path directory;

    @Test
    void positiveRotationAndYOffsetMatchTheFramebufferCoordinates() throws Exception {
        BufferedImage layer = image();
        layer.setRGB(0, 0, 0xffff0000);
        var properties = properties();
        properties.setProperty("rotationSpeed.1", "1");
        var dial = HdDial.parse(properties, path -> path.equals("base") ? image() : layer);
        assertArrayEquals(new int[]{0, 0xffff0000, 0, 0}, dial.render(2, 2, 90));
        properties.setProperty("offsetY.1", "1");
        dial = HdDial.parse(properties, path -> path.equals("base") ? image() : layer);
        assertArrayEquals(new int[]{0, 0, 0xffff0000, 0}, dial.render(2, 2, 0));
    }

    @Test
    void supportsOneBasedLayersNegativeScaleAndInvisibleZeroScale() throws Exception {
        BufferedImage layer = image();
        layer.setRGB(0, 0, 0xffff0000);
        var properties = new Properties();
        properties.putAll(Map.of("source.1", "base", "source.2", "needle", "scaleX.2", "-1"));
        var dial = HdDial.parse(properties, path -> path.equals("base") ? image() : layer);
        assertArrayEquals(new int[]{0, 0xffff0000, 0, 0}, dial.render(2, 2, 0));
        properties.setProperty("scaleX.2", "0");
        dial = HdDial.parse(properties, path -> path.equals("base") ? image() : layer);
        assertArrayEquals(new int[4], dial.render(2, 2, 0));
    }

    @Test
    void usesTheLegacyAlphaTestForAllLayersAndPreservesReplacementRgb() throws Exception {
        BufferedImage layer = image();
        layer.setRGB(0, 0, 0x02ffffff);
        layer.setRGB(1, 0, 0x034080c0);
        var properties = properties();
        properties.setProperty("blend.1", "none");
        var dial = HdDial.parse(properties, path -> path.equals("base") ? image() : layer);
        assertArrayEquals(new int[]{0, 0x034080c0, 0, 0}, dial.render(2, 2, 0));
    }

    @Test
    void customSpriteUsesTheTargetSizeAndAnimationFrameDimensions() throws Exception {
        var dial = HdDial.parse(properties(), ignored -> colored(0xff112233));
        var sprite = new DialSprite("minecraft:items/clock_00", dial, 0);
        var target = new ResourceLocation("textures/items/clock_00.png");
        Path imagePath = directory.resolve("assets/minecraft/textures/items/clock_00.png");
        Files.createDirectories(imagePath.getParent());
        ImageIO.write(new BufferedImage(4, 4, BufferedImage.TYPE_INT_ARGB), "png", imagePath.toFile());
        var pack = new FolderResourcePack(directory.toFile());
        var manager = manager(pack);
        assertFalse(sprite.load(manager, target, ignored -> null));
        assertEquals(4, sprite.getIconWidth());
        assertEquals(4, sprite.getIconHeight());
        assertArrayEquals(dial.render(4, 4, 0), sprite.getFrameTextureData(0)[0]);

        ImageIO.write(new BufferedImage(4, 8, BufferedImage.TYPE_INT_ARGB), "png", imagePath.toFile());
        Files.writeString(imagePath.resolveSibling("clock_00.png.mcmeta"), "{\"animation\":{}}");
        manager.reloadResources(List.of(pack));
        assertFalse(sprite.load(manager, target, ignored -> null));
        assertEquals(4, sprite.getIconHeight());
        assertEquals(1, sprite.getFrameCount());
        assertFalse(sprite.hasAnimationMetadata());
        assertArrayEquals(dial.render(4, 4, 0), sprite.getFrameTextureData(0)[0]);
    }

    @Test
    void resourceModuleRegistersEveryFrameWithVanillaModelAnglesAndReloadsRemoval() throws Exception {
        Path sources = directory.resolve("assets/minecraft/mcpatcher/dial");
        Path targets = directory.resolve("assets/minecraft/textures/items");
        Files.createDirectories(sources);
        Files.createDirectories(targets);
        BufferedImage needle = image();
        needle.setRGB(0, 0, 0xffff0000);
        ImageIO.write(image(), "png", sources.resolve("base.png").toFile());
        ImageIO.write(needle, "png", sources.resolve("needle.png").toFile());
        for (String name : List.of("clock", "compass")) {
            Files.writeString(sources.resolve(name + ".properties"),
                    "source.1=base.png\nsource.2=%blur%%clamp%./needle.png\nrotationSpeed.2=1\n");
            int count = name.equals("clock") ? 64 : 32;
            for (int i = 0; i < count; i++) {
                ImageIO.write(image(), "png", targets.resolve(name + "_" + String.format("%02d", i) + ".png").toFile());
            }
        }
        var pack = new FolderResourcePack(directory.toFile());
        var manager = manager(pack);
        var module = new ResourcePackHd.Module();
        var atlas = new TextureMap("textures");
        var index = ResourcePackTestSupport.index(manager, List.of(pack));
        var prepared = module.prepare(index);
        module.registerSprites(prepared, atlas);
        assertSame(prepared, module.finish(prepared, index, atlas));
        for (String name : List.of("clock", "compass")) {
            int count = name.equals("clock") ? 64 : 32;
            JsonObject baseModel = model(name);
            String property = name.equals("clock") ? "time" : "angle";
            for (int i = 0; i < count; i++) {
                double value = (double) i / count;
                String selected = "item/" + name;
                for (var override : baseModel.getAsJsonArray("overrides")) {
                    JsonObject rule = override.getAsJsonObject();
                    if (rule.getAsJsonObject("predicate").get(property).getAsDouble() <= value) {
                        selected = rule.get("model").getAsString();
                    }
                }
                JsonObject frameModel = model(selected.substring("item/".length()));
                String texture = frameModel.getAsJsonObject("textures").get("layer0").getAsString();
                var sprite = atlas.getTextureExtry("minecraft:" + texture);
                assertInstanceOf(DialSprite.class, sprite);
                assertSame(sprite, atlas.registerSprite(new ResourceLocation(texture)));
                assertFalse(sprite.load(manager, new ResourceLocation("textures/" + texture + ".png"), ignored -> null));
                double legacyAngle = ((value + (name.equals("compass") ? 0.5 : 0)) % 1) * 360;
                assertArrayEquals(prepared.dials().get(name).render(2, 2, legacyAngle), sprite.getFrameTextureData(0)[0], texture);
            }
        }
        manager.reloadResources(List.of());
        var empty = module.prepare(ResourcePackTestSupport.index(manager, List.of()));
        var nextAtlas = new TextureMap("textures");
        module.registerSprites(empty, nextAtlas);
        assertNull(nextAtlas.getTextureExtry("minecraft:items/clock_00"));
        assertNull(nextAtlas.getTextureExtry("minecraft:items/compass_00"));
    }

    private static JsonObject model(String name) throws Exception {
        try (var input = HdDialTest.class.getResourceAsStream("/assets/minecraft/models/item/" + name + ".json")) {
            assertNotNull(input, name);
            return JsonParser.parseReader(new InputStreamReader(input, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    @Test
    void packagePriorityRelativeSourcesAndRemovalSelectTheExpectedDial() throws Exception {
        Path base = directory.resolve("base/assets/minecraft/mcpatcher/dial");
        Files.createDirectories(base);
        ImageIO.write(colored(0xff112233), "png", base.resolve("base.png").toFile());
        ImageIO.write(image(), "png", base.resolve("needle.png").toFile());
        Files.writeString(base.resolve("clock.properties"), "source.1=base.png\nsource.2=./needle.png\n");
        var basePack = new FolderResourcePack(directory.resolve("base").toFile());
        assertEquals(0xff112233, load(basePack).get("clock").render(2, 2, 0)[0]);
        Path archive = directory.resolve("override.zip");
        try (var zip = new ZipOutputStream(Files.newOutputStream(archive))) {
            entry(zip, "optifine/dial/clock.properties", "source.0=~/dial/base.png\nsource.1=minecraft:mcpatcher/dial/needle.png\n");
            zip.putNextEntry(new ZipEntry("assets/minecraft/optifine/dial/base.png"));
            var bytes = new ByteArrayOutputStream();
            ImageIO.write(colored(0xffaabbcc), "png", bytes);
            zip.write(bytes.toByteArray());
            zip.closeEntry();
        }
        try (var zip = new FileResourcePack(archive.toFile())) {
            assertEquals(0xffaabbcc, load(basePack, zip).get("clock").render(2, 2, 0)[0]);
            assertEquals(0xff112233, load(basePack).get("clock").render(2, 2, 0)[0]);
            assertTrue(load().isEmpty());
        }
    }

    @Test
    void rejectsIncompleteLayersAndInvalidBlendFactors() {
        var properties = properties();
        properties.setProperty("blend.1", "unknown");
        assertThrows(IllegalArgumentException.class, () -> HdDial.parse(properties, ignored -> image()));
        properties.setProperty("blend.1", "-1 771");
        assertThrows(IllegalArgumentException.class, () -> HdDial.parse(properties, ignored -> image()));
        properties.remove("source.0");
        properties.remove("blend.1");
        assertThrows(IllegalArgumentException.class, () -> HdDial.parse(properties, ignored -> image()));
    }

    private Map<String, HdDial> load(IResourcePack... packs) {
        var manager = manager(packs);
        return HdDial.load(ResourcePackTestSupport.index(manager, List.of(packs)));
    }

    private static SimpleReloadableResourceManager manager(IResourcePack... packs) {
        var metadata = new MetadataSerializer();
        metadata.registerMetadataSectionType(new AnimationMetadataSectionSerializer(), AnimationMetadataSection.class);
        var manager = new SimpleReloadableResourceManager(metadata);
        manager.reloadResources(List.of(packs));
        return manager;
    }

    private static void entry(ZipOutputStream zip, String name, String text) throws Exception {
        zip.putNextEntry(new ZipEntry("assets/minecraft/" + name));
        zip.write(text.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private static BufferedImage image() { return new BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB); }

    private static BufferedImage colored(int color) {
        BufferedImage image = image();
        for (int y = 0; y < 2; y++) {
            for (int x = 0; x < 2; x++) image.setRGB(x, y, color);
        }
        return image;
    }

    private static Properties properties() {
        var properties = new Properties();
        properties.putAll(Map.of("source.0", "base", "source.1", "needle"));
        return properties;
    }
}

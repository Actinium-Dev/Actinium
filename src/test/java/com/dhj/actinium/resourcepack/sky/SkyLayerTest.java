package com.dhj.actinium.resourcepack.sky;

import com.dhj.actinium.resourcepack.ResourcePackTestSupport;
import net.minecraft.client.resources.FileResourcePack;
import net.minecraft.client.resources.FolderResourcePack;
import net.minecraft.client.resources.IResourcePack;
import net.minecraft.client.resources.SimpleReloadableResourceManager;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.init.Biomes;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.WorldProviderSurface;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SkyLayerTest {
    @TempDir Path directory;

    @BeforeAll
    static void bootstrap() { Bootstrap.register(); }

    @ParameterizedTest
    @ValueSource(floats = {0.5F, 1.5F, 2F, 5.5F})
    void fractionalRotationRemainsContinuousAcrossNoonAndTheWorldDayBoundary(float speed) throws Exception {
        var layer = layer("speed=" + speed);
        var provider = new WorldProviderSurface();
        for (long time : new long[]{6000, 24000, 30000, 48000, 2400000}) {
            float before = layer.rotation().angle(time - 1, provider.calculateCelestialAngle(time - 1, 0));
            float after = layer.rotation().angle(time, provider.calculateCelestialAngle(time, 0));
            assertEquals(Math.sin(Math.toRadians(before)), Math.sin(Math.toRadians(after)), 0.002, "sin at " + time);
            assertEquals(Math.cos(Math.toRadians(before)), Math.cos(Math.toRadians(after)), 0.002, "cos at " + time);
        }
    }

    @Test
    void legacyStaticLayerIgnoresRotationParametersAndReverseMotionRepeatsDaily() throws Exception {
        assertNull(layer("fade=false\nrotate=false\naxis=unused\nspeed=unused").rotation());
        var rotation = layer("fade=false\nspeed=-0.5\naxis=2 0 1").rotation();
        assertEquals(-2, rotation.z());
        assertEquals(-45, rotation.angle(12000, 0.25F));
        assertEquals(-45, rotation.angle(36000, 0.25F));
    }

    @Test
    void g5UsesDefaultAxisForInvalidVectorsAndRejectsNegativeSpeed() throws Exception {
        for (String axis : List.of("0 2 0", "0.001 0 0", "broken")) {
            var rotation = layer("axis=" + axis + "\nspeed=2").rotation();
            assertEquals(1, rotation.x());
            assertEquals(0, rotation.y());
            assertEquals(0, rotation.z());
            assertEquals(180, rotation.angle(6000, 0.25F));
        }
        Path root = directory.resolve("layer");
        Path rule = root.resolve("assets/minecraft/optifine/sky/world0/sky1.properties");
        Files.writeString(rule, times() + "speed=-1\nrotate=false");
        assertTrue(load(new FolderResourcePack(root.toFile())).dimensions().isEmpty());
        Files.writeString(rule, "fade=false\naxis=0 0 0");
        assertTrue(load(new FolderResourcePack(root.toFile())).dimensions().isEmpty());
    }

    @Test
    void positionConditionsResolveLegacyNamesNegationAndHeightBoundaries() throws Exception {
        var layer = layer("biomes=ExtremeHills IcePlains Nether\nheights=64-80\n");
        assertTrue(layer.matchesPosition(Biomes.EXTREME_HILLS, 64));
        assertTrue(layer.matchesPosition(Biomes.ICE_PLAINS, 80));
        assertTrue(layer.matchesPosition(Biomes.HELL, 70));
        assertFalse(layer.matchesPosition(Biomes.EXTREME_HILLS, 63));
        assertFalse(layer.matchesPosition(Biomes.EXTREME_HILLS, 81));
        assertFalse(layer.matchesPosition(Biomes.PLAINS, 70));
        var inverted = layer("biomes=!minecraft:plains IcePlains\n");
        assertFalse(inverted.matchesPosition(Biomes.PLAINS, 70));
        assertFalse(inverted.matchesPosition(Biomes.ICE_PLAINS, 70));
        assertTrue(inverted.matchesPosition(Biomes.EXTREME_HILLS, 70));
        assertFalse(layer("biomes=\n").matchesPosition(Biomes.PLAINS, 70));
        assertTrue(layer("biomes=unknown minecraft:plains\n").matchesPosition(Biomes.PLAINS, 70));
    }

    @Test
    void weatherUsesTheThunderStrengthBeforeRainMultiplication() throws Exception {
        assertEquals(0.6F, layer("weather=clear").brightness(3000, 0, 0.4F, 0.3F, 1), 0.00001);
        assertEquals(0, layer("weather=rain").brightness(3000, 0, 0.4F, 0.3F, 1));
        assertEquals(0.75F, layer("weather=thunder").brightness(3000, 0, 0.4F, 0.3F, 1), 0.00001);
        assertEquals(0.4F, layer("weather=rain thunder").brightness(3000, 0, 0.4F, 0.3F, 1), 0.00001);
        assertEquals(0.5F, layer("weather=clear rain thunder").brightness(3000, 0, 0.4F, 0.3F, 0.5F), 0.00001);
        assertEquals(1, layer("weather=clear").brightness(3000, 0, 0, 0, 1));
    }

    @Test
    void mixedWeatherRetainsRecognizedTokensAndEmptyWeatherProducesNoLight() throws Exception {
        var mixed = layer("weather=clear snow clear");
        assertEquals(1, mixed.brightness(3000, 0, 0, 0, 1));
        assertEquals(0, mixed.brightness(3000, 0, 1, 0, 1));
        for (String weather : List.of("", "snow")) {
            var invisible = layer("weather=" + weather);
            assertEquals(0, invisible.brightness(3000, 0, 0, 0, 1));
            assertEquals(0, invisible.brightness(3000, 0, 1, 1, 1));
        }
    }

    @Test
    void negativeTransitionFollowsPositionChangesOnTheNextClockUpdate() throws Exception {
        var layer = layer("biomes=plains\ntransition=-1");
        var visibility = new ResourcePackSky.Visibility();
        assertEquals(0, visibility.update(500, layer.matchesPosition(Biomes.DESERT, 70), layer.transition()));
        assertEquals(1, visibility.update(501, layer.matchesPosition(Biomes.PLAINS, 70), layer.transition()));
        assertEquals(0, visibility.update(502, layer.matchesPosition(Biomes.DESERT, 70), layer.transition()));
    }

    @Test
    void rangeConditionsAcceptCommaListsAndDistinguishMissingFromEmpty() throws Exception {
        var mixed = layer("heights=64-80, 96,-4--1\ndays=0,2\ndaysLoop=3");
        assertTrue(mixed.matchesPosition(Biomes.PLAINS, -2));
        assertTrue(mixed.matchesPosition(Biomes.PLAINS, 80));
        assertTrue(mixed.matchesPosition(Biomes.PLAINS, 96));
        assertFalse(mixed.matchesPosition(Biomes.PLAINS, 81));
        assertTrue(mixed.active(3000, 0));
        assertFalse(mixed.active(27000, 0));
        assertTrue(mixed.active(51000, 0));
        var empty = layer("heights=\ndays=");
        assertFalse(empty.matchesPosition(Biomes.PLAINS, 70));
        assertFalse(empty.active(3000, 0));
        var malformed = layer("heights=64-80,unknown\ndays=2");
        assertTrue(malformed.matchesPosition(Biomes.PLAINS, 96));
        assertFalse(malformed.active(3000, 0));
        assertTrue(malformed.active(51000, 0));
    }

    @Test
    void dayCycleUsesFadeStartAndSkipsTheInactivePartOfTheDay() throws Exception {
        var layer = layer("startFadeIn=18:00\nendFadeIn=19:00\nstartFadeOut=5:00\nendFadeOut=6:00\ndays=0 2\ndaysLoop=3\n");
        assertFalse(layer.active(6000, 0));
        assertTrue(layer.active(13000, 0));
        assertFalse(layer.active(37000, 0));
        assertTrue(layer.active(61000, 0));
        assertTrue(layer.active(85000, 0));
        assertFalse(layer.active(109000, 0));
        assertTrue(layer.active(-11000, 0));
    }

    @Test
    void legacyFadingClampsAfterApplyingWeatherAndInterpolatesTheCurrentFrame() throws Exception {
        var layer = layer("fade=true\nstartFadeIn=06:00\nendFadeIn=08:00\nendFadeOut=18:00\n");
        assertEquals(1, layer.brightness(6000, 0, 0.5F, 0, 1));
        assertEquals(0.5F, layer.brightness(6000, 0, 0.75F, 0, 1), 0.000001);
        assertEquals(0, layer.brightness(18000, 0, 0, 0, 1));
        assertTrue(layer.active(0, 0.5F));
        assertTrue(layer.brightness(0, 0.5F, 0, 0, 1) > 0);
    }

    @Test
    void loadsUntimedLegacyLayersFromArchivesAndStillAppliesDayWeatherAndPositionConditions() throws Exception {
        Path archive = directory.resolve("sky.zip");
        try (var zip = new ZipOutputStream(Files.newOutputStream(archive))) {
            zip.putNextEntry(new ZipEntry("assets/minecraft/mcpatcher/sky/world0/sky1.png"));
            ImageIO.write(new BufferedImage(6, 4, BufferedImage.TYPE_INT_ARGB), "png", zip);
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("assets/minecraft/mcpatcher/sky/world0/sky1.properties"));
            zip.write("fade=false\ndays=1\ndaysLoop=2\nbiomes=plains\nheights=60-80\n".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        try (var pack = new FileResourcePack(archive.toFile())) {
            var layer = load(pack).dimensions().get(0).layers().getFirst();
            assertFalse(layer.active(0, 0));
            assertTrue(layer.active(24000, 0));
            assertTrue(layer.active(47999, 0.5F));
            assertFalse(layer.active(48000, 0));
            assertEquals(0.6F, layer.brightness(24000, 0, 0.4F, 0, 1));
            assertTrue(layer.matchesPosition(Biomes.PLAINS, 70));
            assertFalse(layer.matchesPosition(Biomes.DESERT, 70));
            assertFalse(layer.matchesPosition(Biomes.PLAINS, 59));
        }
    }

    @Test
    void spatialTransitionUsesElapsedRealTimeAndHandlesDirectionChanges() {
        var visibility = new ResourcePackSky.Visibility();
        assertEquals(0, visibility.update(1000, false, 1));
        assertEquals(0, visibility.update(1000, true, 1));
        float first = visibility.update(1100, true, 1);
        assertEquals(0.37250444F, first, 0.000001);
        float second = visibility.update(1200, false, 1);
        assertEquals(0.23374487F, second, 0.000001);
        assertEquals(second, visibility.update(1200, true, 1));
        assertEquals(1, visibility.update(2200, true, 1));
        assertEquals(0, visibility.update(2201, false, 0));
        assertEquals(1, new ResourcePackSky.Visibility().update(2201, true, 1));
    }

    @Test
    void acceptsLegacyPathsDirectoryAndArchiveOverridesAndRemoval() throws Exception {
        Path base = directory.resolve("base/assets/minecraft");
        for (String source : List.of("sky/world-1/night.png", "mcpatcher/sky/world-1/night.png", "night.png")) {
            writeImage(base.resolve(source));
        }
        Path rule = base.resolve("mcpatcher/sky/world-1/sky1.properties");
        String[][] cases = {
                {"night.png", "night.png"},
                {"./night.png", "mcpatcher/sky/world-1/night.png"},
                {"~/sky/world-1/night.png", "mcpatcher/sky/world-1/night.png"},
                {"/~/sky/world-1/night.png", "mcpatcher/sky/world-1/night.png"},
                {"assets/minecraft/sky/world-1/night.png", "sky/world-1/night.png"},
                {"/sky/world-1/night.png", "sky/world-1/night.png"},
                {"minecraft:mcpatcher/sky/world-1/night.png", "mcpatcher/sky/world-1/night.png"},
                {"%blur%%clamp%./night.png", "mcpatcher/sky/world-1/night.png"}
        };
        var pack = new FolderResourcePack(directory.resolve("base").toFile());
        for (String[] item : cases) {
            Files.writeString(rule, times() + "source=" + item[0]);
            assertEquals(new ResourceLocation(item[1]), load(pack).dimensions().get(-1).layers().getFirst().texture());
        }
        Files.delete(base.resolve("night.png"));
        Files.writeString(rule, times() + "source=night.png");
        assertEquals(new ResourceLocation("mcpatcher/sky/world-1/night.png"), load(pack).dimensions().get(-1).layers().getFirst().texture());
        Files.delete(base.resolve("sky/world-1/night.png"));
        Files.writeString(rule, times() + "source=/sky/world-1/night.png");
        assertEquals(new ResourceLocation("mcpatcher/sky/world-1/night.png"), load(pack).dimensions().get(-1).layers().getFirst().texture());
        writeImage(base.resolve("night.png"));
        Files.writeString(rule, times() + "source=./night.png");
        Path zipPath = directory.resolve("override.zip");
        try (var zip = new ZipOutputStream(Files.newOutputStream(zipPath))) {
            zip.putNextEntry(new ZipEntry("assets/minecraft/optifine/sky/world-1/sky1.properties"));
            zip.write((times() + "source=minecraft:night.png").getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        try (var zip = new FileResourcePack(zipPath.toFile())) {
            assertEquals(new ResourceLocation("night.png"), load(pack, zip).dimensions().get(-1).layers().getFirst().texture());
            assertEquals(new ResourceLocation("mcpatcher/sky/world-1/night.png"), load(zip, pack).dimensions().get(-1).layers().getFirst().texture());
            assertTrue(load().dimensions().isEmpty());
        }
    }

    @Test
    void externalSkyRendererKeepsItsLayersAndStillLoadsFireworkSettings() throws Exception {
        layer("");
        Path properties = directory.resolve("layer/assets/minecraft/optifine/particle.properties");
        Files.writeString(properties, "blend.4=alpha\n");
        var pack = new FolderResourcePack(directory.resolve("layer").toFile());
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        manager.reloadResources(List.of(pack));
        var index = ResourcePackTestSupport.index(manager, List.of(pack));
        var snapshot = new ResourcePackSky.Module(() -> true).prepare(index);
        assertTrue(snapshot.dimensions().isEmpty());
        assertEquals(SkyBlend.parse("alpha", true), snapshot.fireworks());
    }

    @Test
    void selectsLegacyBlendingForExplicitFadeFlagsCelestialLayersAndParticles() throws Exception {
        assertFalse(layer("blend=alpha").blend().legacy());
        assertTrue(layer("blend=alpha\nfade=false").blend().legacy());
        assertTrue(layer("blend=alpha\nfade=true").blend().legacy());
        assertTrue(layer("blend=color").blend().legacy());
        assertTrue(layer("blend=770 771").blend().legacy());
        Path assets = directory.resolve("layer/assets/minecraft/optifine");
        Path sun = assets.resolve("sky/world0/sun.png");
        writeImage(sun);
        Files.writeString(sun.resolveSibling("sun.properties"), "blend=none\n");
        Files.writeString(assets.resolve("particle.properties"), "blend.4=774 771\n");
        var snapshot = load(new FolderResourcePack(directory.resolve("layer").toFile()));
        assertEquals(SkyBlend.parse("replace", true), snapshot.dimensions().get(0).sun().blend());
        assertEquals(SkyBlend.parse("774 771", true), snapshot.fireworks());
        assertFalse(snapshot.fireworks().fadeAlpha());
    }

    private ResourcePackSky.Layer layer(String properties) throws Exception {
        Path source = directory.resolve("layer/assets/minecraft/optifine/sky/world0/sky1.png");
        writeImage(source);
        Files.writeString(source.resolveSibling("sky1.properties"), times() + properties);
        return load(new FolderResourcePack(directory.resolve("layer").toFile())).dimensions().get(0).layers().getFirst();
    }

    @Test
    void numberedSkiesStopAtTheFirstMissingFileInEachDimension() throws Exception {
        Path base = directory.resolve("base/assets/minecraft/mcpatcher/sky");
        for (String name : List.of("sky", "sky0", "sky1", "sky3", "sun", "moon_phases")) {
            writeImage(base.resolve("world0/" + name + ".png"));
            Files.writeString(base.resolve("world0/" + name + ".properties"), times());
        }
        writeImage(base.resolve("world1/sky2.png"));
        Files.writeString(base.resolve("world1/sky2.properties"), times());
        var pack = new FolderResourcePack(directory.resolve("base").toFile());
        var initial = load(pack);
        var first = initial.dimensions().get(0);
        assertEquals(List.of("sky.png", "sky0.png", "sky1.png"), textureNames(first));
        assertEquals(new ResourceLocation("mcpatcher/sky/world0/sun.png"), first.sun().texture());
        assertEquals(new ResourceLocation("mcpatcher/sky/world0/moon_phases.png"), first.moon().texture());
        assertFalse(initial.dimensions().containsKey(1));

        Path second = directory.resolve("patch/assets/minecraft/optifine/sky/world0/sky2.png");
        writeImage(second);
        Files.writeString(second.resolveSibling("sky2.properties"), times());
        var patch = new FolderResourcePack(directory.resolve("patch").toFile());
        assertEquals(List.of("sky.png", "sky0.png", "sky1.png", "sky2.png", "sky3.png"),
                textureNames(load(pack, patch).dimensions().get(0)));
        Files.delete(second);
        assertEquals(List.of("sky.png", "sky0.png", "sky1.png", "sky3.png"), textureNames(load(pack, patch).dimensions().get(0)));
        assertEquals(textureNames(first), textureNames(load(pack).dimensions().get(0)));
    }

    private static List<String> textureNames(ResourcePackSky.Dimension sky) {
        return sky.layers().stream().map(layer -> Path.of(layer.texture().getPath()).getFileName().toString()).toList();
    }

    private static String times() {
        return "startFadeIn=06:00\nendFadeIn=07:00\nstartFadeOut=18:00\nendFadeOut=19:00\n";
    }

    private static void writeImage(Path path) throws Exception {
        Files.createDirectories(path.getParent());
        ImageIO.write(new BufferedImage(6, 4, BufferedImage.TYPE_INT_ARGB), "png", path.toFile());
    }

    private static ResourcePackSky.Snapshot load(IResourcePack... packs) {
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        manager.reloadResources(List.of(packs));
        var index = ResourcePackTestSupport.index(manager, List.of(packs));
        var module = new ResourcePackSky.Module(() -> false);
        return module.finish(module.prepare(index), index, null);
    }
}

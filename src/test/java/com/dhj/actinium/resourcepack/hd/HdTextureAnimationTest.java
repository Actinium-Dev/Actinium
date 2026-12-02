package com.dhj.actinium.resourcepack.hd;

import com.dhj.actinium.resourcepack.ResourcePackTestSupport;
import net.minecraft.client.resources.FileResourcePack;
import net.minecraft.client.resources.FolderResourcePack;
import net.minecraft.client.resources.IResourcePack;
import net.minecraft.client.resources.SimpleReloadableResourceManager;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HdTextureAnimationTest {
    @TempDir Path directory;

    @ParameterizedTest
    @ValueSource(strings = {"./strip.png", "strip.png", "~/anim/strip.png", "/~/anim/strip.png", "/anim/strip.png",
            "mcpatcher/anim/strip.png", "assets/minecraft/mcpatcher/anim/strip.png", "minecraft:mcpatcher/anim/strip.png"})
    void resolvesAnimationPathsAndScalesTheSelectedStrip(String source) throws Exception {
        image("base", "minecraft:mcpatcher/anim/strip.png", 4, 8, 0xffa04020);
        image("base", "minecraft:textures/gui/target.png", 4, 4, 0xff101010);
        config("base", "minecraft:mcpatcher/anim/test.properties", source, "assets/minecraft/textures/gui/target.png", 0, 2);
        var animations = load(pack("base"));
        assertEquals(1, animations.size());
        assertEquals(new ResourceLocation("textures/gui/target.png"), animations.getFirst().target());
        assertEquals(2, animations.getFirst().frames().frames().size());
        assertEquals(0xffa04020, animations.getFirst().frames().cursor().tick()[0]);
    }

    @Test
    void durationOverridesKeepBothFramesPlayingAcrossFormats() throws Exception {
        for (String format : List.of("optifine", "mcpatcher")) {
            String prefix = "minecraft:" + format + "/anim/";
            var strip = new BufferedImage(1, 2, BufferedImage.TYPE_INT_ARGB);
            strip.setRGB(0, 0, 0xffff0000);
            strip.setRGB(0, 1, 0xff0000ff);
            ImageIO.write(strip, "png", file(format, prefix + "strip.png").toFile());
            image(format, "minecraft:textures/target.png", 1, 1, 0);
            String rule = prefix + "test.properties";
            for (String duration : List.of("0", "bad")) {
                config(format, rule, "./strip.png", "textures/target.png", 0, 1);
                Path path = file(format, rule);
                Files.writeString(path, Files.readString(path) + "duration=" + duration);
                var cursor = load(pack(format)).getFirst().frames().cursor();
                for (int cycle = 0; cycle < 2; cycle++) {
                    boolean modern = format.equals("optifine");
                    assertEquals(modern ? 0xff0000ff : 0xffff0000, cursor.tick()[0]);
                    assertEquals(modern ? 0xffff0000 : 0xff0000ff, cursor.tick()[0]);
                }
            }
            for (String duration : List.of("0", "bad", "-1", "+2")) {
                config(format, rule, "./strip.png", "textures/target.png", 0, 1);
                Path path = file(format, rule);
                Files.writeString(path, Files.readString(path) + "duration=3\nduration.1=" + duration);
                int blueTicks = switch (duration) {
                    case "0" -> 1;
                    case "-1" -> format.equals("optifine") ? 1 : 3;
                    case "+2" -> format.equals("optifine") ? 2 : 3;
                    default -> 3;
                };
                var cursor = load(pack(format)).getFirst().frames().cursor();
                if (format.equals("mcpatcher")) assertEquals(0xffff0000, cursor.tick()[0]);
                for (int cycle = 0; cycle < 2; cycle++) {
                    assertNull(cursor.tick());
                    assertNull(cursor.tick());
                    assertEquals(0xff0000ff, cursor.tick()[0]);
                    for (int tick = 1; tick < blueTicks; tick++) assertNull(cursor.tick());
                    assertEquals(0xffff0000, cursor.tick()[0]);
                }
            }
        }
    }

    @Test
    void keepsExplicitNamespacesAndMCPatcherAbsolutePaths() throws Exception {
        image("base", "other:source.png", 1, 2, 0xff336699);
        image("base", "example:textures/target.png", 2, 2, 0);
        config("base", "example:optifine/anim/test.properties", "other:source.png", "/textures/target.png", 1, 1);
        var animations = load(pack("base"));
        assertEquals(new ResourceLocation("example:textures/target.png"), animations.getFirst().target());
        assertEquals(0xff336699, animations.getFirst().frames().cursor().tick()[0]);
    }

    @Test
    void archivePrioritySuppressesOldOverlapsAndRemovalRestoresTheOriginal() throws Exception {
        image("base", "minecraft:textures/gui/target.png", 4, 4, 0xff101010);
        image("base", "minecraft:mcpatcher/anim/strip.png", 2, 4, 0xffa04020);
        config("base", "minecraft:mcpatcher/anim/first.properties", "./strip.png", "textures/gui/target.png", 0, 2);
        config("base", "minecraft:mcpatcher/anim/second.properties", "./strip.png", "textures/gui/target.png", 2, 2);
        image("override", "minecraft:mcpatcher/anim/blue.png", 2, 4, 0xff2040a0);
        config("override", "minecraft:mcpatcher/anim/test.properties", "~/anim/blue.png", "textures/gui/target.png", 0, 2);
        Path archive = zip("override");
        try (var zip = new FileResourcePack(archive.toFile())) {
            var selected = load(pack("base"), zip);
            assertEquals(2, selected.size());
            assertEquals(0xff2040a0, selected.getFirst().frames().cursor().tick()[0]);
            assertEquals(2, selected.get(1).frames().x());
            assertEquals(0xffa04020, selected.get(1).frames().cursor().tick()[0]);
            var original = load(pack("base"));
            assertEquals(2, original.size());
            for (var animation : original) assertEquals(0xffa04020, animation.frames().cursor().tick()[0]);
            assertTrue(load().isEmpty());
        }
    }

    @Test
    void samePathModernRulesFollowThePackProvidingTheTarget() throws Exception {
        String rule = "minecraft:optifine/anim/test.properties";
        String target = "minecraft:textures/gui/target.png";
        int red = 0xffff0000, blue = 0xff0000ff;
        image("base", target, 1, 1, 0);
        image("base", "minecraft:optifine/anim/red.png", 1, 1, red);
        image("upper", "minecraft:optifine/anim/blue.png", 1, 1, blue);
        config("base", rule, "./red.png", target, 0, 1);
        config("upper", rule, "./blue.png", target, 0, 1);
        var base = pack("base");
        var upper = pack("upper");
        var selected = load(base, upper);
        assertEquals(1, selected.size());
        assertEquals(red, selected.getFirst().frames().cursor().tick()[0]);
        image("upper", target, 1, 1, 0);
        try (var zip = new FileResourcePack(zip("upper").toFile())) {
            selected = load(base, zip);
            assertEquals(1, selected.size());
            assertEquals(blue, selected.getFirst().frames().cursor().tick()[0]);
            image("textureOnly", target, 1, 1, 0);
            assertTrue(load(base, zip, pack("textureOnly")).isEmpty());
        }
        assertEquals(red, load(base).getFirst().frames().cursor().tick()[0]);
    }

    @Test
    void higherPriorityTargetSuppressesTheLowerAnimationAndMalformedRulesAreIsolated() throws Exception {
        image("base", "minecraft:textures/gui/target.png", 2, 2, 0);
        image("base", "minecraft:mcpatcher/anim/strip.png", 2, 4, 0xff112233);
        config("base", "minecraft:mcpatcher/anim/test.properties", "./strip.png", "textures/gui/target.png", 0, 2);
        config("base", "minecraft:mcpatcher/anim/bad.properties", "./missing.png", "textures/gui/target.png", 0, 2);
        assertEquals(1, load(pack("base")).size());
        image("override", "minecraft:textures/gui/target.png", 2, 2, 0xff445566);
        assertTrue(load(pack("base"), pack("override")).isEmpty());
    }

    private List<HdTextureAnimation> load(IResourcePack... packs) {
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        manager.reloadResources(List.of(packs));
        return HdTextureAnimation.load(ResourcePackTestSupport.index(manager, List.of(packs)));
    }

    private IResourcePack pack(String name) { return new FolderResourcePack(directory.resolve(name).toFile()); }

    private Path file(String pack, String location) throws Exception {
        var id = new ResourceLocation(location);
        Path file = directory.resolve(pack).resolve("assets").resolve(id.getNamespace()).resolve(id.getPath());
        Files.createDirectories(file.getParent());
        return file;
    }

    private void image(String pack, String path, int width, int height, int color) throws Exception {
        var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) image.setRGB(x, y, color);
        }
        ImageIO.write(image, "png", file(pack, path).toFile());
    }

    private void config(String pack, String path, String source, String target, int x, int size) throws Exception {
        Files.writeString(file(pack, path), "from=" + source + "\nto=" + target + "\nx=" + x + "\ny=0\nw=" + size + "\nh=" + size + "\n");
    }

    private Path zip(String pack) throws Exception {
        Path root = directory.resolve(pack);
        Path archive = directory.resolve(pack + ".zip");
        try (var output = new ZipOutputStream(Files.newOutputStream(archive)); var files = Files.walk(root)) {
            for (Path path : files.filter(Files::isRegularFile).toList()) {
                output.putNextEntry(new ZipEntry(root.relativize(path).toString().replace('\\', '/')));
                output.write(Files.readAllBytes(path));
                output.closeEntry();
            }
        }
        return archive;
    }
}

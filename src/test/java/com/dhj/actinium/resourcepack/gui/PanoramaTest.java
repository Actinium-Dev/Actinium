package com.dhj.actinium.resourcepack.gui;

import com.dhj.actinium.resourcepack.ResourcePackIndex;
import com.dhj.actinium.resourcepack.ResourcePackTestSupport;
import net.minecraft.client.resources.FileResourcePack;
import net.minecraft.client.resources.FolderResourcePack;
import net.minecraft.client.resources.IResourcePack;
import net.minecraft.client.resources.SimpleReloadableResourceManager;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.util.ResourceLocation;
import org.apache.logging.log4j.LogManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PanoramaTest {
    @TempDir
    Path directory;

    @Test
    void weightedSelectionSkipsZeroWeightAndHandlesTotalsAboveIntegerRange() {
        Panorama skipped = parse("skipped", "weight", "0");
        Panorama first = parse("first", "weight", "2147483647");
        Panorama second = parse("second", "weight", "2147483647");
        var choices = List.of(skipped, first, second);
        assertSame(first, ResourcePackPanorama.choose(choices, 0));
        assertSame(first, ResourcePackPanorama.choose(choices, Integer.MAX_VALUE - 1L));
        assertSame(second, ResourcePackPanorama.choose(choices, Integer.MAX_VALUE));
        assertSame(second, ResourcePackPanorama.choose(choices, 2L * Integer.MAX_VALUE - 1));
    }

    @Test
    void localPropertiesReplaceGlobalPropertiesAndMissingFilesInheritThem() throws Exception {
        addPanorama(directory, 0);
        addPanorama(directory, 12);
        Path gui = directory.resolve("assets/minecraft/optifine/gui");
        Files.writeString(gui.resolve("background.properties"), """
                weight=0
                blur1=16
                blur2=5
                blur3=0
                overlay1.top=11223344
                overlay1.bottom=ff123456
                overlay2.top=00000000
                overlay2.bottom=abcdef01
                """);
        Files.writeString(gui.resolve("background12/background.properties"), "weight=1\nblur1=0\n");
        var module = new ResourcePackPanorama.Module();
        ResourcePackIndex index = index(List.of(new FolderResourcePack(directory.toFile())));
        List<Panorama> choices = module.prepare(index);
        assertEquals(3, choices.size());
        Panorama inherited = choices.get(1);
        assertEquals(16, inherited.blur1());
        assertEquals(5, inherited.blur2());
        assertEquals(0, inherited.blur3());
        assertEquals(0x11223344, inherited.overlay1Top());
        assertEquals(0xff123456, inherited.overlay1Bottom());
        assertEquals(0, inherited.overlay2Top());
        assertEquals(0xabcdef01, inherited.overlay2Bottom());
        Panorama local = choices.get(2);
        Panorama defaults = parse("defaults");
        assertEquals(0, local.blur1());
        assertEquals(defaults.blur2(), local.blur2());
        assertEquals(defaults.blur3(), local.blur3());
        assertEquals(defaults.overlay1Top(), local.overlay1Top());
        assertSame(local, module.finish(choices, index, null));
        for (int face = 0; face < 6; face++) {
            assertEquals(new ResourceLocation("optifine/gui/background12/panorama_" + face + ".png"), local.textures().get(face));
        }
    }

    @Test
    void zipPropertiesOverrideDirectoryPackAndRemovingPackRebuildsChoices() throws Exception {
        Path lower = directory.resolve("lower");
        addPanorama(lower, 7);
        Files.writeString(lower.resolve("assets/minecraft/optifine/gui/background7/background.properties"),
                "weight=3\nblur2=8\n");
        Path archive = directory.resolve("panorama.zip");
        try (var output = new ZipOutputStream(Files.newOutputStream(archive))) {
            output.putNextEntry(new ZipEntry("assets/minecraft/optifine/gui/background7/background.properties"));
            output.write("weight=0\nblur2=0\n".getBytes(StandardCharsets.UTF_8));
            output.closeEntry();
        }
        var module = new ResourcePackPanorama.Module();
        var lowerPack = new FolderResourcePack(lower.toFile());
        try (var zip = new FileResourcePack(archive.toFile())) {
            var index = index(List.of(lowerPack, zip));
            var choices = module.prepare(index);
            assertEquals(0, choices.get(1).blur2());
            assertSame(choices.getFirst(), module.finish(choices, index, null));
            var restored = module.prepare(index(List.of(lowerPack)));
            assertEquals(8, restored.get(1).blur2());
            assertSame(restored.get(1), ResourcePackPanorama.choose(restored, 1));
            assertTrue(module.prepare(index(List.of())).isEmpty());
        }
    }

    @Test
    void malformedFieldsUseFormatDefaultsAndAnAllZeroSelectionDisablesCustomPanorama() throws Exception {
        Panorama valid = parse("valid");
        Panorama invalid = parse("invalid", "blur1", "-1", "blur2", "2147483648", "weight", "abc",
                "overlay1.top", "#ffffff", "overlay1.bottom", "no-color");
        assertEquals(valid.weight(), invalid.weight());
        assertEquals(valid.blur1(), invalid.blur1());
        assertEquals(valid.blur2(), invalid.blur2());
        assertEquals(valid.overlay1Top(), invalid.overlay1Top());
        assertEquals(valid.overlay1Bottom(), invalid.overlay1Bottom());
        addPanorama(directory, 0);
        Files.writeString(directory.resolve("assets/minecraft/optifine/gui/background.properties"), "weight=0\n");
        var index = index(List.of(new FolderResourcePack(directory.toFile())));
        var module = new ResourcePackPanorama.Module();
        assertNull(module.finish(module.prepare(index), index, null));
    }

    @Test
    void globalSettingsRequireACustomFolderInTheG5Range() throws Exception {
        addPanorama(directory, 100);
        Files.writeString(directory.resolve("assets/minecraft/optifine/gui/background.properties"), "blur1=12\n");
        var module = new ResourcePackPanorama.Module();
        var index = index(List.of(new FolderResourcePack(directory.toFile())));
        assertTrue(module.prepare(index).isEmpty());
        addPanorama(directory, 99);
        var updated = index(List.of(new FolderResourcePack(directory.toFile())));
        assertEquals(2, module.prepare(updated).size());
    }

    private static Panorama parse(String folder, String... pairs) {
        var properties = new Properties();
        for (int index = 0; index < pairs.length; index += 2) {
            properties.setProperty(pairs[index], pairs[index + 1]);
        }
        return Panorama.parse(folder, properties, LogManager.getLogger(PanoramaTest.class));
    }

    private static void addPanorama(Path root, int number) throws Exception {
        Path folder = root.resolve("assets/minecraft/optifine/gui/background" + number);
        Files.createDirectories(folder);
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB), "png", bytes);
        for (int face = 0; face < 6; face++) {
            Files.write(folder.resolve("panorama_" + face + ".png"), bytes.toByteArray());
        }
    }

    private static ResourcePackIndex index(List<IResourcePack> packs) {
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        manager.reloadResources(packs);
        return ResourcePackTestSupport.index(manager, packs);
    }
}

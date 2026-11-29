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
import org.junit.jupiter.params.provider.CsvSource;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HdFontTest {
    @TempDir Path directory;

    @ParameterizedTest
    @CsvSource({"true,true", "ON,true", "off,false", "FALSE,false"})
    void acceptsFontPropertiesAndKeepsLargeFractionalAdvances(String blend, boolean enabled) throws Exception {
        write("base", "example:mcpatcher/font/custom.png", image(256));
        write("base", "example:mcpatcher/font/custom.properties", "blend= " + blend + " \nwidth.65=12.75\noffsetBold=0.375\n");
        HdFont font = load(pack("base")).get(new ResourceLocation("example:textures/font/custom.png"));
        assertEquals(new ResourceLocation("example:mcpatcher/font/custom.png"), font.texture());
        assertEquals(12.75F, font.widths().get(65));
        assertEquals(0.375F, font.boldOffset());
        assertEquals(enabled, font.blend());
    }

    @Test
    void selectsPropertiesBesideTheChosenTextureAndInheritsThemAcrossPacks() throws Exception {
        write("base", "minecraft:mcpatcher/font/ascii.png", image(256));
        write("base", "minecraft:mcpatcher/font/ascii.properties", "width.65=2.25\noffsetBold=0.25\n");
        write("override", "minecraft:mcpatcher/font/ascii.png", image(512));
        write("override", "minecraft:optifine/font/ascii.properties", "width.65=20\noffsetBold=8\n");
        HdFont font = load(pack("base"), pack("override")).get(new ResourceLocation("textures/font/ascii.png"));
        assertEquals(new ResourceLocation("mcpatcher/font/ascii.png"), font.texture());
        assertEquals(2.25F, font.widths().get(65));
        assertEquals(0.25F, font.boldOffset());
    }

    @Test
    void archiveTexturePriorityAndReloadRemovalSelectTheCorrectFont() throws Exception {
        write("base", "minecraft:optifine/font/ascii.png", image(256));
        write("base", "minecraft:optifine/font/ascii.properties", "width.65=2.25\n");
        Path archive = directory.resolve("override.zip");
        try (var output = new ZipOutputStream(Files.newOutputStream(archive))) {
            output.putNextEntry(new ZipEntry("assets/minecraft/textures/font/ascii.png"));
            output.write(image(512));
            output.closeEntry();
            output.putNextEntry(new ZipEntry("assets/minecraft/textures/font/ascii.properties"));
            output.write("width.65=4.75\n".getBytes(StandardCharsets.UTF_8));
            output.closeEntry();
        }
        var original = new ResourceLocation("textures/font/ascii.png");
        try (var zip = new FileResourcePack(archive.toFile())) {
            HdFont selected = load(pack("base"), zip).get(original);
            assertEquals(original, selected.texture());
            assertEquals(4.75F, selected.widths().get(65));
            assertEquals(2.25F, load(pack("base")).get(original).widths().get(65));
            assertTrue(load().isEmpty());
        }
    }

    @Test
    void optifineTextureWinsAnEqualPriorityTieWithoutTakingAnotherDirectorysProperties() throws Exception {
        write("base", "minecraft:optifine/font/ascii.png", image(256));
        write("base", "minecraft:mcpatcher/font/ascii.png", image(512));
        write("base", "minecraft:mcpatcher/font/ascii.properties", "width.65=12\n");
        HdFont font = load(pack("base")).get(new ResourceLocation("textures/font/ascii.png"));
        assertEquals(new ResourceLocation("optifine/font/ascii.png"), font.texture());
        assertEquals(1F, font.widths().get(65));
        assertEquals(0.5F, font.boldOffset());
    }

    @Test
    void mcpatcherFontOverridesTheVanillaFontWithinOnePack() throws Exception {
        write("base", "minecraft:textures/font/ascii.png", image(128));
        write("base", "minecraft:textures/font/ascii.properties", "width.65=7\n");
        write("base", "minecraft:mcpatcher/font/ascii.png", image(256));
        write("base", "minecraft:mcpatcher/font/ascii.properties", "width.65=2.25\n");
        HdFont font = load(pack("base")).get(new ResourceLocation("textures/font/ascii.png"));
        assertEquals(new ResourceLocation("mcpatcher/font/ascii.png"), font.texture());
        assertEquals(2.25F, font.widths().get(65));
    }

    @Test
    void invalidPropertiesLeaveComputedMetricsAndValidNeighborsIntact() throws Exception {
        write("base", "minecraft:optifine/font/ascii.png", image(256));
        write("base", "minecraft:optifine/font/ascii.properties", """
                width.65=NaN
                width.66=Infinity
                width.67=-1
                width.68=0
                width.69=7.25
                width.256=3
                width.bad=4
                offsetBold=-0.25
                blend=yes
                """);
        HdFont font = load(pack("base")).get(new ResourceLocation("textures/font/ascii.png"));
        assertEquals(1F, font.widths().get(65));
        assertEquals(1F, font.widths().get(66));
        assertEquals(1F, font.widths().get(67));
        assertEquals(0F, font.widths().get(68));
        assertEquals(7.25F, font.widths().get(69));
        assertFalse(font.widths().containsKey(256));
        assertEquals(0.5F, font.boldOffset());
        assertFalse(font.blend());
    }

    @Test
    void unicodePagesRedirectWithoutAsciiGridMeasurements() throws Exception {
        write("base", "minecraft:mcpatcher/font/unicode_page_04.png", image(512));
        HdFont font = load(pack("base")).get(new ResourceLocation("textures/font/unicode_page_04.png"));
        assertEquals(new ResourceLocation("mcpatcher/font/unicode_page_04.png"), font.texture());
        assertTrue(font.widths().isEmpty());
    }

    @Test
    void transparentNoiseIsExcludedFromFractionalFontMetrics() {
        BufferedImage atlas = new BufferedImage(256, 256, BufferedImage.TYPE_INT_ARGB);
        atlas.setRGB(16 + 4, 4 * 16, 0x11ffffff);
        atlas.setRGB(16 + 12, 4 * 16, 0x10ffffff);
        var widths = HdFontMetrics.measure(atlas);
        assertEquals(3.5F, widths.get(65));
        assertEquals(3F, widths.get(32));
    }

    @Test
    void malformedAtlasIsSkippedAndOtherFontsRemainAvailable() throws Exception {
        write("base", "minecraft:optifine/font/ascii.png", image(255));
        write("base", "minecraft:optifine/font/ascii_sga.png", image(256));
        var fonts = load(pack("base"));
        assertFalse(fonts.containsKey(new ResourceLocation("textures/font/ascii.png")));
        assertTrue(fonts.containsKey(new ResourceLocation("textures/font/ascii_sga.png")));
    }

    private Map<ResourceLocation, HdFont> load(IResourcePack... packs) {
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        manager.reloadResources(List.of(packs));
        return HdFont.load(ResourcePackTestSupport.index(manager, List.of(packs)));
    }

    private IResourcePack pack(String name) {
        return new FolderResourcePack(directory.resolve(name).toFile());
    }

    private void write(String pack, String location, String contents) throws Exception {
        write(pack, location, contents.getBytes(StandardCharsets.UTF_8));
    }

    private void write(String pack, String location, byte[] contents) throws Exception {
        ResourceLocation id = new ResourceLocation(location);
        Path file = directory.resolve(pack).resolve("assets").resolve(id.getNamespace()).resolve(id.getPath());
        Files.createDirectories(file.getParent());
        Files.write(file, contents);
    }

    private static byte[] image(int size) throws Exception {
        var output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB), "png", output);
        return output.toByteArray();
    }
}

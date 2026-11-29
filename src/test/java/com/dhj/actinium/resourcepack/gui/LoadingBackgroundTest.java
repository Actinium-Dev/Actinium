package com.dhj.actinium.resourcepack.gui;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import javax.imageio.ImageIO;

import com.dhj.actinium.resourcepack.ResourcePackIndex;
import com.dhj.actinium.resourcepack.ResourcePackTestSupport;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.resources.FileResourcePack;
import net.minecraft.client.resources.FolderResourcePack;
import net.minecraft.client.resources.IResourcePack;
import net.minecraft.client.resources.SimpleReloadableResourceManager;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.util.ResourceLocation;
import org.apache.logging.log4j.LogManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LoadingBackgroundTest {
    @TempDir
    Path directory;

    @ParameterizedTest
    @CsvSource({
            "fixed,2,false,320,180,0,0,10,5.625",
            "fixed,2,true,320,180,-4.5,-2.3125,5.5,3.3125",
            "full,1,false,320,180,0,0,1,0.5625",
            "full,1,true,320,180,0,0.21875,1,0.78125",
            "full,3,true,180,320,0.65625,0,2.34375,3",
            "stretch,2,true,320,180,0,0,2,2"
    })
    void mapsViewportToConfiguredTextureCoordinates(String mode, int scale, boolean center, int width, int height,
            double minU, double minV, double maxU, double maxV) {
        LoadingBackground background = parse(0, "scaleMode", mode, "scale", Integer.toString(scale), "center", Boolean.toString(center));
        assertEquals(new LoadingBackground.Uv(minU, minV, maxU, maxV), background.coordinates(width, height));
        assertVertices(background, width, height, minU, minV, maxU, maxV);
    }

    @Test
    void dimensionPropertiesOverrideGlobalValuesIndependently() {
        var properties = properties("scaleMode", "full", "scale", "2", "center", "true",
                "dim-1.scaleMode", "stretch", "dim-1.scale", "3", "dim1.center", "false");
        LoadingBackground nether = parse(-1, properties);
        assertEquals(new LoadingBackground.Uv(0, 0, 3, 3), nether.coordinates(300, 200));
        LoadingBackground end = parse(1, properties);
        assertEquals(new LoadingBackground.Uv(0, 0, 2, 1), end.coordinates(400, 200));
        LoadingBackground overworld = parse(0, properties);
        assertEquals(new LoadingBackground.Uv(0, 0.5, 2, 1.5), overworld.coordinates(400, 200));
    }

    @Test
    void invalidPropertiesUseFormatDefaultsAndValidNeighborsStillApply() {
        var invalid = parse(-1, "scaleMode", "wrong", "scale", "0", "center", "yes");
        assertEquals(new LoadingBackground.Uv(0, 0, 10, 5), invalid.coordinates(320, 160));
        var full = parse(0, "scaleMode", " full ", "scale", "2147483648", "center", "TRUE");
        assertEquals(new LoadingBackground.Uv(0, 0.25, 1, 0.75), full.coordinates(320, 160));
        var dimension = parse(1, "scaleMode", "stretch", "scale", "4", "dim1.scale", "-2");
        assertEquals(new LoadingBackground.Uv(0, 0, 1, 1), dimension.coordinates(320, 160));
    }

    @Test
    void sparseSignedDimensionsAndPackOverridesSurviveReload() throws Exception {
        Path lower = directory.resolve("lower");
        Path assets = lower.resolve("assets/minecraft/optifine/gui/loading");
        Files.createDirectories(assets);
        for (int dimension : List.of(-1, 0, 1, Integer.MAX_VALUE, Integer.MIN_VALUE)) {
            Files.write(assets.resolve("background" + dimension + ".png"), image());
        }
        Files.write(assets.resolve("backgroundinvalid.png"), image());
        Files.writeString(assets.resolve("loading.properties"), "scaleMode=fixed\nscale=3\n");
        Path archive = directory.resolve("loading.zip");
        try (var output = new ZipOutputStream(Files.newOutputStream(archive))) {
            output.putNextEntry(new ZipEntry("assets/minecraft/optifine/gui/loading/background-1.png"));
            output.write(image());
            output.closeEntry();
            output.putNextEntry(new ZipEntry("assets/minecraft/optifine/gui/loading/loading.properties"));
            output.write("scaleMode=full\ncenter=true\ndim-1.scaleMode=stretch\n".getBytes(StandardCharsets.UTF_8));
            output.closeEntry();
        }
        var module = new ResourcePackLoadingScreens.Module();
        var lowerPack = new FolderResourcePack(lower.toFile());
        try (var zip = new FileResourcePack(archive.toFile())) {
            ResourcePackIndex index = index(List.of(lowerPack, zip));
            Map<Integer, LoadingBackground> screens = module.prepare(index);
            assertEquals(5, screens.size());
            assertEquals(new ResourceLocation("optifine/gui/loading/background-1.png"), screens.get(-1).texture());
            assertEquals(new LoadingBackground.Uv(0, 0, 1, 1), screens.get(-1).coordinates(320, 160));
            assertEquals(new LoadingBackground.Uv(0, 0.25, 1, 0.75), screens.get(0).coordinates(320, 160));
            assertEquals(new LoadingBackground.Uv(0, 0.25, 1, 0.75), screens.get(Integer.MAX_VALUE).coordinates(320, 160));
            assertNull(screens.get(37));
            assertSame(screens, module.finish(screens, index, null));
            var restored = module.prepare(index(List.of(lowerPack)));
            assertEquals(new LoadingBackground.Uv(0, 0, 10, 5), restored.get(-1).coordinates(480, 240));
            assertTrue(module.prepare(index(List.of())).isEmpty());
        }
    }

    private static void assertVertices(LoadingBackground background, int width, int height, double minU, double minV,
            double maxU, double maxV) {
        var buffer = new BufferBuilder(256);
        background.write(buffer, width, height);
        buffer.finishDrawing();
        assertEquals(4, buffer.getVertexCount());
        assertSame(DefaultVertexFormats.POSITION_TEX_COLOR, buffer.getVertexFormat());
        ByteBuffer data = buffer.getByteBuffer();
        int stride = buffer.getVertexFormat().getSize();
        int uv = buffer.getVertexFormat().getUvOffsetById(0);
        int color = buffer.getVertexFormat().getColorOffset();
        double[][] expected = {{0, height, minU, maxV}, {width, height, maxU, maxV},
                {width, 0, maxU, minV}, {0, 0, minU, minV}};
        for (int vertex = 0; vertex < 4; vertex++) {
            assertEquals(expected[vertex][0], data.getFloat(vertex * stride), 0.00001);
            assertEquals(expected[vertex][1], data.getFloat(vertex * stride + 4), 0.00001);
            assertEquals(expected[vertex][2], data.getFloat(vertex * stride + uv), 0.00001);
            assertEquals(expected[vertex][3], data.getFloat(vertex * stride + uv + 4), 0.00001);
            assertEquals(-1, data.getInt(vertex * stride + color));
        }
    }

    private static LoadingBackground parse(int dimension, String... pairs) {
        return parse(dimension, properties(pairs));
    }

    private static LoadingBackground parse(int dimension, Properties properties) {
        return LoadingBackground.parse(new ResourceLocation("optifine/gui/loading/background" + dimension + ".png"),
                dimension, properties, LogManager.getLogger(LoadingBackgroundTest.class));
    }

    private static Properties properties(String... pairs) {
        var result = new Properties();
        for (int index = 0; index < pairs.length; index += 2) {
            result.setProperty(pairs[index], pairs[index + 1]);
        }
        return result;
    }

    private static ResourcePackIndex index(List<IResourcePack> packs) {
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        manager.reloadResources(packs);
        return ResourcePackTestSupport.index(manager, packs);
    }

    private static byte[] image() throws Exception {
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB), "png", bytes);
        return bytes.toByteArray();
    }
}

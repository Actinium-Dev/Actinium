package net.coderbot.iris.screenshot;

import net.coderbot.iris.shaderpack.include.AbsolutePackPath;
import net.coderbot.iris.shaderpack.option.BooleanOption;
import net.coderbot.iris.shaderpack.option.OptionLocation;
import net.coderbot.iris.shaderpack.option.OptionSet;
import net.coderbot.iris.shaderpack.option.OptionType;
import net.coderbot.iris.shaderpack.option.StringOption;
import net.coderbot.iris.shaderpack.option.values.MutableOptionValues;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShaderSettingsScreenshotsTest {
    private static final String SETTINGS = "WAVING_LEAVES=false\nSHADOW_QUALITY=2\nOTHER_PACK_OPTION=1\n";

    @TempDir
    Path directory;

    @Test
    void importsAnAngelicaPngByItsContents() throws IOException {
        Path file = directory.resolve("shot.dat");
        String settings = SETTINGS.replace("SHADOW_QUALITY=2", "SHADOW_QUALITY=1e-3");
        assertTrue(ImageIO.write(angelicaImage(settings, 128), "png", file.toFile()));

        assertEquals(Map.of("WAVING_LEAVES", "false", "SHADOW_QUALITY", "1e-3"),
                ShaderSettingsScreenshots.readImport(file, packOptions()));
    }

    @Test
    void roundTripsAppliedValuesAndOnlyChangesBlueLowBits() throws IOException {
        BufferedImage image = new BufferedImage(37, 32, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                image.setRGB(x, y, 0x80123456 + x * 7 + y * 13);
            }
        }
        int width = image.getWidth();
        int height = image.getHeight();
        int[] original = image.getRGB(0, 0, width, height, null, 0, width);
        OptionSet options = packOptions();
        Map<String, String> applied = Map.of("WAVING_LEAVES", "false", "SHADOW_QUALITY", "0.75");

        ShaderSettingsScreenshots.embed(image, new MutableOptionValues(options, applied));
        Path png = writePng(image);

        assertEquals(applied, ShaderSettingsScreenshots.readImport(png, options));
        BufferedImage saved = ImageIO.read(png.toFile());
        int[] after = saved.getRGB(0, 0, width, height, null, 0, width);
        for (int i = 0; i < original.length; i++) {
            assertEquals(original[i] & ~1, after[i] & ~1, "Pixel " + i);
        }
    }

    @Test
    void readsLegacyPropertiesEscapesAndCustomValues() throws IOException {
        Path file = Files.writeString(directory.resolve("settings.txt"),
                "# Caf\u00e9\nSHADOW_QUALITY: \\\n  \\u0030.75\nWAVING_LEAVES true\nUNKNOWN=skip\n", StandardCharsets.ISO_8859_1);

        assertEquals(Map.of("SHADOW_QUALITY", "0.75", "WAVING_LEAVES", "true"),
                ShaderSettingsScreenshots.readImport(file, packOptions()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"1e-3", "+2E+4", "-.5F", "1.", "1.e2LF", "14u", "077U", "0xFFu", "CUSTOM_VALUE"})
    void readsCustomGlslValues(String value) throws IOException {
        Path file = Files.writeString(directory.resolve("settings.txt"), "SHADOW_QUALITY=" + value);

        assertEquals(Map.of("SHADOW_QUALITY", value), ShaderSettingsScreenshots.readImport(file, packOptions()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"UNKNOWN=1", "WAVING_LEAVES=yes\nSHADOW_QUALITY=2", "SHADOW_QUALITY= ",
            "SHADOW_QUALITY=2\\n#define EXTRA", "SHADOW_QUALITY=\\u00xx", "SHADOW_QUALITY=1e",
            "SHADOW_QUALITY=0x", "SHADOW_QUALITY=09", "SHADOW_QUALITY=2.0u", "SHADOW_QUALITY=1e-3/*extra*/"})
    void rejectsInvalidOrUnmatchedProperties(String contents) throws IOException {
        Path file = Files.writeString(directory.resolve("settings.txt"), contents);

        assertThrows(IOException.class, () -> ShaderSettingsScreenshots.readImport(file, packOptions()));
    }

    @Test
    void skipsEmbeddingIntoAnImageWithInsufficientPixels() {
        BufferedImage image = new BufferedImage(5, 5, BufferedImage.TYPE_INT_RGB);
        OptionSet options = packOptions();

        assertThrows(IOException.class, () -> ShaderSettingsScreenshots.embed(image,
                new MutableOptionValues(options, Map.of("WAVING_LEAVES", "false"))));
        assertEquals(0xFF000000, image.getRGB(0, 0));
    }

    @Test
    void rejectsPngWithoutEmbeddedSettings() throws IOException {
        Path file = writePng(new BufferedImage(128, 128, BufferedImage.TYPE_INT_RGB));

        assertThrows(IOException.class, () -> ShaderSettingsScreenshots.readImport(file, packOptions()));
    }

    @Test
    void importsSettingsFromAn8192SquarePng() throws IOException {
        int size = 8192;
        BufferedImage firstRow = angelicaImage(SETTINGS, size);
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_BYTE_BINARY);
        for (int x = 0; x < size; x++) {
            image.getRaster().setSample(x, 0, 0, firstRow.getRGB(x, 0) & 1);
        }

        assertEquals(Map.of("WAVING_LEAVES", "false", "SHADOW_QUALITY", "2"),
                ShaderSettingsScreenshots.readImport(writePng(image), packOptions()));
    }

    @Test
    void rejectsOversizedPngDimensions() throws IOException {
        Path file = writePng(angelicaImage(SETTINGS, 8193));

        assertThrows(IOException.class, () -> ShaderSettingsScreenshots.readImport(file, packOptions()));
    }

    @Test
    void rejectsAnImageWithTruncatedPngChunks() throws IOException {
        byte[] original = Files.readAllBytes(writePng(angelicaImage(SETTINGS, 128)));
        Path file = Files.write(directory.resolve("truncated.png"), Arrays.copyOf(original, original.length - 12));

        assertThrows(IOException.class, () -> ShaderSettingsScreenshots.readImport(file, packOptions()));
    }

    @Test
    void rejectsPayloadWhoseChecksumNoLongerMatches() throws IOException {
        BufferedImage image = angelicaImage(SETTINGS, 128);
        image.setRGB(97, 0, image.getRGB(97, 0) ^ 1);

        Path file = writePng(image);
        assertThrows(IOException.class, () -> ShaderSettingsScreenshots.readImport(file, packOptions()));
    }

    @Test
    void rejectsPayloadThatInflatesPastTheSettingsLimit() throws IOException {
        Path file = writePng(angelicaImage(SETTINGS + "#" + "a".repeat(1 << 20), 128));

        assertThrows(IOException.class, () -> ShaderSettingsScreenshots.readImport(file, packOptions()));
    }

    private static BufferedImage angelicaImage(String settings, int width) throws IOException {
        ByteArrayOutputStream compressed = new ByteArrayOutputStream();
        Deflater deflater = new Deflater(Deflater.BEST_COMPRESSION, true);
        try (DeflaterOutputStream out = new DeflaterOutputStream(compressed, deflater)) {
            out.write(settings.getBytes(StandardCharsets.UTF_8));
        } finally {
            deflater.end();
        }
        byte[] data = compressed.toByteArray();
        CRC32 checksum = new CRC32();
        checksum.update(data);
        byte[] payload = ByteBuffer.allocate(12 + data.length)
                .put(new byte[]{'E', 'U', 'P', 'H'}).putInt((int) checksum.getValue()).putInt(data.length).put(data).array();
        BufferedImage image = new BufferedImage(width, (payload.length * Byte.SIZE + width) / width, BufferedImage.TYPE_INT_RGB);
        for (int i = 0; i < payload.length * Byte.SIZE; i++) {
            int pixel = i < 96 ? i : i + 1;
            int blue = (payload[i / Byte.SIZE] >>> (7 - i % Byte.SIZE)) & 1;
            image.setRGB(pixel % width, pixel / width, blue);
        }
        return image;
    }

    private Path writePng(BufferedImage image) throws IOException {
        Path png = directory.resolve("shot.png");
        assertTrue(ImageIO.write(image, "png", png.toFile()));
        return png;
    }

    private static OptionSet packOptions() {
        OptionSet.Builder builder = OptionSet.builder();
        OptionLocation location = new OptionLocation(AbsolutePackPath.fromAbsolutePath("/final.fsh"), 0);
        builder.addBooleanOption(location, new BooleanOption(OptionType.DEFINE, "WAVING_LEAVES", null, true));
        builder.addStringOption(location, StringOption.create(OptionType.DEFINE, "SHADOW_QUALITY", "[1 2 3]", "1"));
        return builder.build();
    }
}

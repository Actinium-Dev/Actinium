package net.coderbot.iris.screenshot;

import net.coderbot.iris.Iris;
import net.coderbot.iris.config.IrisConfig;
import net.coderbot.iris.shaderpack.ShaderPack;
import net.coderbot.iris.shaderpack.option.MergedStringOption;
import net.coderbot.iris.shaderpack.option.OptionSet;
import net.coderbot.iris.shaderpack.option.values.OptionValues;

import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.FileImageInputStream;
import javax.imageio.stream.ImageInputStream;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.awt.image.ColorModel;
import java.awt.image.IndexColorModel;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Iterator;
import java.util.Properties;
import java.util.regex.Pattern;
import java.util.zip.CRC32;

/** Imports shader settings and embeds applied overrides in screenshots. */
public final class ShaderSettingsScreenshots {
    private static final long PNG_SIGNATURE = 0x89504E470D0A1A0AL;
    private static final byte[] PNG_END = {'I', 'E', 'N', 'D'};
    private static final int MAX_PNG_BYTES = 272 << 20; // Allow PNG overhead for 8192 × 8192 RGBA8 pixels.
    private static final int MAX_PNG_DIMENSION = 8192;
    private static final Pattern CUSTOM_GLSL_VALUE = Pattern.compile(
            "[A-Za-z_][A-Za-z0-9_]*+"
                    + "|[+-]?(?:(?:0[xX][0-9a-fA-F]++|0[0-7]*+|[1-9][0-9]*+)[uU]?"
                    + "|(?:(?:[0-9]++\\.[0-9]*+|\\.[0-9]++)(?:[eE][+-]?[0-9]++)?"
                    + "|[0-9]++[eE][+-]?[0-9]++)(?:[fF]|lf|LF)?)");

    private ShaderSettingsScreenshots() {
    }

    /** Reads a PNG or legacy properties file and returns values for the supplied pack. */
    public static Properties readImport(Path file, OptionSet options) throws IOException {
        if (options == null) {
            throw new IOException("No shader pack options are available for import");
        }
        if (!Files.isRegularFile(file)) {
            throw new IOException("Shader settings are not a regular file: " + file);
        }

        String text;
        try (ImageInputStream input = new FileImageInputStream(file.toFile())) {
            long length = input.length();
            if (length < 0 || length > MAX_PNG_BYTES) {
                throw new IOException("Shader settings file exceeds the size limit");
            }
            if (length >= Long.BYTES && input.readLong() == PNG_SIGNATURE) {
                verifyPngChunks(input, length);
                input.seek(0);
                text = readPng(input);
            } else {
                if (length > SteganographyCodec.MAX_TEXT_BYTES) {
                    throw new IOException("Shader settings exceed the text size limit");
                }
                input.seek(0);
                byte[] bytes = new byte[(int) length];
                input.readFully(bytes);
                text = new String(bytes, StandardCharsets.ISO_8859_1);
            }
        }

        Properties properties = new Properties();
        try {
            properties.load(new StringReader(text));
        } catch (IllegalArgumentException e) {
            throw new IOException("Malformed shader settings properties", e);
        }
        Properties matched = new Properties();
        for (String name : properties.stringPropertyNames()) {
            String value = properties.getProperty(name);
            MergedStringOption option = options.getStringOptions().get(name);
            if (options.isBooleanOption(name)) {
                if (!value.equals("true") && !value.equals("false")) {
                    throw new IOException("Invalid boolean value for shader option " + name);
                }
            } else if (option != null) {
                if (!isValidStringValue(value, option)) {
                    throw new IOException("Invalid value for shader option " + name);
                }
            } else {
                continue;
            }
            matched.setProperty(name, value);
        }
        if (matched.isEmpty()) {
            throw new IOException("No settings match the selected shader pack");
        }
        return matched;
    }

    private static boolean isValidStringValue(String value, MergedStringOption option) {
        if (value.isBlank() || value.chars().anyMatch(Character::isISOControl)) {
            return false;
        }
        if (option.getOption().getAllowedValues().contains(value)) {
            return true;
        }
        // Legacy configs can select shader values outside the menu's choices.
        return CUSTOM_GLSL_VALUE.matcher(value.stripTrailing()).matches();
    }

    /** Adds the active pack's applied overrides when screenshot embedding is enabled. */
    public static void onScreenshot(BufferedImage image) {
        try {
            IrisConfig config = Iris.getIrisConfig();
            if (config == null || !config.shouldEmbedShaderSettingsInScreenshots()
                    || !config.areShadersEnabled() || Iris.isFallback()) {
                return;
            }
            ShaderPack pack = Iris.getCurrentPack().orElse(null);
            if (pack != null) {
                embed(image, pack.getShaderPackOptions().getOptionValues());
            }
        } catch (IOException | RuntimeException e) {
            Iris.logger.warn("Failed to embed shader settings in screenshot", e);
        }
    }

    static void embed(BufferedImage image, OptionValues options) throws IOException {
        Properties properties = Iris.shaderPackProperties(options);
        if (properties.isEmpty()) {
            return;
        }

        ByteArrayOutputStream text = new ByteArrayOutputStream();
        properties.store(text, null);
        byte[] compressed = SteganographyCodec.compress(text.toString(StandardCharsets.ISO_8859_1));
        int bits = SteganographyCodec.requiredBits(compressed.length);
        int width = image.getWidth();
        int height = image.getHeight();
        checkDimensions(width, height);
        if (bits > (long) width * height) {
            throw new IOException("Screenshot has too few pixels for shader settings");
        }
        ColorModel colors = image.getColorModel();
        if (colors instanceof IndexColorModel || !colors.getColorSpace().isCS_sRGB()
                || Arrays.stream(colors.getComponentSize()).anyMatch(size -> size != Byte.SIZE)
                || image.isAlphaPremultiplied()) {
            throw new IOException("Screenshot pixel format cannot store embedded shader settings");
        }

        byte[] channel = new byte[bits];
        SteganographyCodec.encode(channel, compressed);
        for (int i = 0; i < bits; i++) {
            int x = i % width;
            int y = i / width;
            int pixel = image.getRGB(x, y);
            image.setRGB(x, y, (pixel & ~1) | channel[i]);
        }
    }

    private static String readPng(ImageInputStream input) throws IOException {
        Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName("PNG");
        if (!readers.hasNext()) {
            throw new IOException("PNG reader unavailable");
        }
        ImageReader reader = readers.next();
        try {
            reader.setInput(input, false, true);
            int width = reader.getWidth(0);
            int height = reader.getHeight(0);
            checkDimensions(width, height);
            long capacity = (long) width * height;
            int headerBits = SteganographyCodec.TEXT_START_BIT;
            if (headerBits > capacity) {
                throw new IOException("PNG has too few pixels for embedded shader settings");
            }
            int length = SteganographyCodec.payloadLength(readBlueChannel(reader, width, headerBits));
            int totalBits = SteganographyCodec.requiredBits(length);
            if (totalBits > capacity) {
                throw new IOException("Truncated embedded shader settings");
            }
            return SteganographyCodec.decode(readBlueChannel(reader, width, totalBits));
        } catch (RuntimeException e) {
            throw new IOException("Malformed PNG screenshot", e);
        } finally {
            reader.dispose();
        }
    }

    private static void checkDimensions(int width, int height) throws IOException {
        if (width <= 0 || height <= 0 || width > MAX_PNG_DIMENSION || height > MAX_PNG_DIMENSION) {
            throw new IOException("PNG dimensions exceed the screenshot size limits");
        }
    }

    private static byte[] readBlueChannel(ImageReader reader, int width, int bits) throws IOException {
        ImageReadParam param = reader.getDefaultReadParam();
        param.setSourceRegion(new Rectangle(0, 0, Math.min(width, bits), (bits + width - 1) / width));
        BufferedImage image = reader.read(0, param);
        byte[] channel = new byte[bits];
        for (int i = 0; i < bits; i++) {
            channel[i] = (byte) image.getRGB(i % width, i / width);
        }
        return channel;
    }

    private static void verifyPngChunks(ImageInputStream input, long size) throws IOException {
        // ImageIO can read pixels from a PNG with invalid chunk checksums or a missing IEND.
        byte[] type = new byte[Integer.BYTES];
        byte[] buffer = new byte[8192];
        CRC32 crc = new CRC32();
        while (size - input.getStreamPosition() >= 3 * Integer.BYTES) {
            int length = input.readInt();
            input.readFully(type);
            if (length < 0 || length > size - input.getStreamPosition() - Integer.BYTES) {
                throw new IOException("Invalid PNG chunk length");
            }
            crc.reset();
            crc.update(type);
            for (int remaining = length; remaining > 0; ) {
                int count = Math.min(remaining, buffer.length);
                input.readFully(buffer, 0, count);
                crc.update(buffer, 0, count);
                remaining -= count;
            }
            if ((int) crc.getValue() != input.readInt()) {
                throw new IOException("PNG chunk checksum mismatch");
            }
            if (Arrays.equals(type, PNG_END)) {
                if (length != 0 || input.getStreamPosition() != size) {
                    throw new IOException("Invalid PNG IEND chunk");
                }
                return;
            }
        }
        throw new IOException("PNG has no valid IEND chunk");
    }
}

package com.dhj.actinium.resourcepack.hd;

import com.dhj.actinium.resourcepack.ResourcePackIndex;
import net.minecraft.util.ResourceLocation;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Pattern;

/** Keeps a selected font texture together with its adjacent properties and fractional advances. */
record HdFont(ResourceLocation texture, Map<Integer, Float> widths, boolean blend, float boldOffset) {
    private static final Logger LOGGER = LogManager.getLogger("Actinium/ExtendedHD");
    private static final Pattern FONT_FILE = Pattern.compile("(?:optifine|mcpatcher|textures)/font/.+\\.(?:png|properties)");

    static Map<ResourceLocation, HdFont> load(ResourcePackIndex index) {
        Map<ResourceLocation, HdFont> fonts = new HashMap<>();
        Comparator<ResourceLocation> precedence = Comparator.<ResourceLocation>comparingInt(index::priority)
                .thenComparing(id -> !id.getPath().startsWith("textures/"))
                .thenComparing(id -> id.getPath().startsWith("optifine/"))
                .thenComparing(ResourceLocation::toString);
        for (ResourceLocation file : index.find(id -> FONT_FILE.matcher(id.getPath()).matches())) {
            String name = file.getPath().substring(file.getPath().indexOf('/') + 1).replaceFirst("\\.[^.]+$", "");
            ResourceLocation vanilla = new ResourceLocation(file.getNamespace(), "textures/" + name + ".png");
            if (fonts.containsKey(vanilla)) continue;
            ResourceLocation texture = null;
            for (String prefix : new String[]{"textures/", "mcpatcher/", "optifine/"}) {
                ResourceLocation candidate = new ResourceLocation(file.getNamespace(), prefix + name + ".png");
                if (index.exists(candidate) && (texture == null || precedence.compare(candidate, texture) > 0)) {
                    texture = candidate;
                }
            }
            if (texture == null) continue;
            ResourceLocation properties = new ResourceLocation(texture.getNamespace(),
                    texture.getPath().substring(0, texture.getPath().length() - 4) + ".properties");
            boolean hasProperties = index.exists(properties);
            boolean unicode = name.startsWith("font/unicode_page_");
            try {
                Map<Integer, Float> widths = new HashMap<>();
                float boldOffset = 1;
                if (!unicode) {
                    BufferedImage image;
                    try (var input = index.open(texture)) {
                        image = ImageIO.read(input);
                    }
                    if (image == null) throw new IOException("Invalid font PNG " + texture);
                    if (texture.equals(vanilla) && !hasProperties && image.getWidth() <= 128 && image.getHeight() <= 128) continue;
                    widths.putAll(HdFontMetrics.measure(image));
                    boldOffset = 1 / Math.clamp(image.getWidth() / 128F, 1, 2);
                } else if (texture.equals(vanilla) && !hasProperties) {
                    continue;
                }
                Properties values = hasProperties ? index.readProperties(properties) : new Properties();
                for (String key : values.stringPropertyNames()) {
                    if (!key.startsWith("width.")) continue;
                    try {
                        int glyph = Integer.parseInt(key.substring(6));
                        if (glyph < 0 || glyph >= 256) throw new IllegalArgumentException("Invalid glyph index");
                        widths.put(glyph, nonnegative(values.getProperty(key)));
                    } catch (IllegalArgumentException exception) {
                        warn(index, properties, key, values.getProperty(key), exception);
                    }
                }
                if (values.containsKey("offsetBold")) {
                    try {
                        boldOffset = nonnegative(values.getProperty("offsetBold"));
                    } catch (IllegalArgumentException exception) {
                        warn(index, properties, "offsetBold", values.getProperty("offsetBold"), exception);
                    }
                }
                boolean blend = false;
                if (values.containsKey("blend")) {
                    String value = values.getProperty("blend").trim().toLowerCase(Locale.ROOT);
                    switch (value) {
                        case "true", "on" -> blend = true;
                        case "false", "off" -> blend = false;
                        default -> warn(index, properties, "blend", value, new IllegalArgumentException("Expected true, false, on or off"));
                    }
                }
                fonts.put(vanilla, new HdFont(texture, Map.copyOf(widths), blend, boldOffset));
            } catch (IOException | IllegalArgumentException exception) {
                LOGGER.warn("Could not load font {} from {}", texture, index.packName(texture), exception);
            }
        }
        return Map.copyOf(fonts);
    }

    private static float nonnegative(String value) {
        float number = Float.parseFloat(value);
        if (!Float.isFinite(number) || number < 0) throw new IllegalArgumentException("Expected a finite nonnegative number");
        return number;
    }

    private static void warn(ResourcePackIndex index, ResourceLocation file, String key, String value, Exception exception) {
        LOGGER.warn("Invalid font property {}={} in {} from {}: {}", key, value, file, index.packName(file), exception.getMessage());
    }
}

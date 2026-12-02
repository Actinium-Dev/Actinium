package com.dhj.actinium.resourcepack.gui;

import net.minecraft.util.ResourceLocation;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

/** Holds one panorama's six faces and the rendering options selected for a resource generation. */
public record Panorama(List<ResourceLocation> textures, int weight, int blur1, int blur2, int blur3,
        int overlay1Top, int overlay1Bottom, int overlay2Top, int overlay2Bottom) {
    public Panorama {
        textures = List.copyOf(textures);
    }

    static Panorama parse(String folder, Properties properties, Logger logger) {
        List<ResourceLocation> textures = new ArrayList<>(6);
        for (int face = 0; face < 6; face++) {
            textures.add(new ResourceLocation(folder + "/panorama_" + face + ".png"));
        }
        return new Panorama(textures, integer(properties, "weight", 1, folder, logger),
                integer(properties, "blur1", 64, folder, logger), integer(properties, "blur2", 3, folder, logger),
                integer(properties, "blur3", 3, folder, logger),
                color(properties, "overlay1.top", 0x80ffffff, folder, logger),
                color(properties, "overlay1.bottom", 0x00ffffff, folder, logger),
                color(properties, "overlay2.top", 0x00000000, folder, logger),
                color(properties, "overlay2.bottom", 0x80000000, folder, logger));
    }

    private static int integer(Properties properties, String key, int defaultValue, String folder, Logger logger) {
        String value = properties.getProperty(key);
        if (value == null) {
            return defaultValue;
        }
        try {
            int parsed = Integer.parseInt(value.trim());
            if (parsed < 0) {
                throw new IllegalArgumentException("Expected a nonnegative integer");
            }
            return parsed;
        } catch (IllegalArgumentException ex) {
            logger.warn("Invalid panorama {}='{}' in {}", key, value, folder);
            return defaultValue;
        }
    }

    private static int color(Properties properties, String key, int defaultValue, String folder, Logger logger) {
        String value = properties.getProperty(key);
        if (value == null) {
            return defaultValue;
        }
        try {
            return (int) Long.parseLong(value.trim(), 16);
        } catch (NumberFormatException ex) {
            logger.warn("Invalid panorama {}='{}' in {}", key, value, folder);
            return defaultValue;
        }
    }
}

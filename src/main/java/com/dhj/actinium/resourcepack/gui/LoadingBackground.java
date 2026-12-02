package com.dhj.actinium.resourcepack.gui;

import java.util.Locale;
import java.util.Properties;

import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.util.ResourceLocation;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.GL11;

/** Defines the texture repetition and centering used while a dimension loads. */
record LoadingBackground(ResourceLocation texture, ScaleMode mode, int scale, boolean center) {
    static LoadingBackground parse(ResourceLocation texture, int dimension, Properties properties, Logger logger) {
        String modeText = property(properties, dimension, "scaleMode", "fixed");
        ScaleMode mode;
        try {
            mode = ScaleMode.valueOf(modeText.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            logger.warn("Invalid loading scale mode '{}' for {}", modeText, texture);
            mode = ScaleMode.FIXED;
        }
        int defaultScale = mode == ScaleMode.FIXED ? 2 : 1;
        String scaleText = property(properties, dimension, "scale", Integer.toString(defaultScale));
        int scale;
        try {
            scale = Integer.parseInt(scaleText);
            if (scale < 1) {
                throw new IllegalArgumentException("Scale must be positive");
            }
        } catch (IllegalArgumentException ex) {
            logger.warn("Invalid loading scale '{}' for {}", scaleText, texture);
            scale = defaultScale;
        }
        String centerText = property(properties, dimension, "center", "false");
        boolean center = centerText.equalsIgnoreCase("true");
        if (!center && !centerText.equalsIgnoreCase("false")) {
            logger.warn("Invalid loading center flag '{}' for {}", centerText, texture);
        }
        return new LoadingBackground(texture, mode, scale, center);
    }

    private static String property(Properties properties, int dimension, String key, String defaultValue) {
        return properties.getProperty("dim" + dimension + "." + key, properties.getProperty(key, defaultValue)).trim();
    }

    Uv coordinates(int width, int height) {
        double tile = 16.0 * scale;
        double u = width / tile;
        double v = height / tile;
        double offsetU = center ? (tile - width) / (2 * tile) : 0;
        double offsetV = center ? (tile - height) / (2 * tile) : 0;
        if (mode == ScaleMode.FULL) {
            double span = Math.max(width, height);
            u = (double) scale * width / span;
            v = (double) scale * height / span;
            offsetU = center ? scale * (span - width) / (2 * span) : 0;
            offsetV = center ? scale * (span - height) / (2 * span) : 0;
        } else if (mode == ScaleMode.STRETCH) {
            u = scale;
            v = scale;
            offsetU = 0;
            offsetV = 0;
        }
        return new Uv(offsetU, offsetV, offsetU + u, offsetV + v);
    }

    void write(BufferBuilder buffer, int width, int height) {
        Uv uv = coordinates(width, height);
        buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_TEX_COLOR);
        buffer.pos(0, height, 0).tex(uv.minU, uv.maxV).color(255, 255, 255, 255).endVertex();
        buffer.pos(width, height, 0).tex(uv.maxU, uv.maxV).color(255, 255, 255, 255).endVertex();
        buffer.pos(width, 0, 0).tex(uv.maxU, uv.minV).color(255, 255, 255, 255).endVertex();
        buffer.pos(0, 0, 0).tex(uv.minU, uv.minV).color(255, 255, 255, 255).endVertex();
    }

    enum ScaleMode { FIXED, FULL, STRETCH }

    record Uv(double minU, double minV, double maxU, double maxV) { }
}

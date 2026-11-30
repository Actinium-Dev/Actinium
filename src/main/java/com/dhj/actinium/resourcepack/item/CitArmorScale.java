package com.dhj.actinium.resourcepack.item;

import com.dhj.actinium.resourcepack.ResourcePackIndex;
import java.awt.Dimension;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import net.minecraft.client.renderer.texture.PngSizeInfo;
import net.minecraft.util.ResourceLocation;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

record CitArmorScale(float x, float y) {
    static final CitArmorScale IDENTITY = new CitArmorScale(1, 1);
    private static final ResourceLocation IRON = new ResourceLocation("textures/models/armor/iron_layer_1.png");
    private static final Logger LOGGER = LogManager.getLogger("Actinium/CIT");

    /** Shares image headers across rules during one resource reload. */
    static final class Loader {
        private final ResourcePackIndex index;
        private final Map<ResourceLocation, Optional<Dimension>> sizes = new HashMap<>();

        Loader(ResourcePackIndex index) {
            this.index = index;
        }

        int textureWidth(ResourceLocation file) {
            return sizes.computeIfAbsent(file, this::dimensions).map(size -> size.width).orElse(16);
        }

        CitArmorScale read(Properties properties, ResourceLocation rule, ResourceLocation texture) {
            if (!rule.getPath().startsWith("mcpatcher/") || texture == null) return IDENTITY;
            String x = properties.getProperty("armorScaleX", "").trim();
            String y = properties.getProperty("armorScaleY", "").trim();
            if (!x.isEmpty() && !y.isEmpty()) {
                try {
                    float sx = Float.parseFloat(x);
                    float sy = Float.parseFloat(y);
                    if (Float.isFinite(sx) && Float.isFinite(sy)) return new CitArmorScale(sx, sy);
                    throw new NumberFormatException("Non-finite armor scale");
                } catch (NumberFormatException e) {
                    LOGGER.warn("Invalid armor scale ({}, {}) in {}: {}", x, y, rule, e.getMessage());
                }
            }
            Dimension base = sizes.computeIfAbsent(IRON, this::dimensions).orElseGet(() -> new Dimension(64, 32));
            return sizes.computeIfAbsent(texture, this::dimensions)
                .map(overlay -> new CitArmorScale(Math.max(1f, (float) base.width / overlay.width),
                    0.5f * Math.max(1f, (float) base.height / overlay.height)))
                .orElseGet(() -> new CitArmorScale(1, 0.5f));
        }

        private Optional<Dimension> dimensions(ResourceLocation file) {
            try (var stream = index.open(file)) {
                var header = new PngSizeInfo(stream);
                if (header.pngWidth <= 0 || header.pngHeight <= 0) throw new IOException("Invalid PNG dimensions");
                return Optional.of(new Dimension(header.pngWidth, header.pngHeight));
            } catch (IOException e) {
                if (!(e instanceof FileNotFoundException && file.equals(IRON))) {
                    LOGGER.warn("Cannot read CIT texture dimensions from {}: {}", file, e.toString());
                }
                return Optional.empty();
            }
        }
    }
}

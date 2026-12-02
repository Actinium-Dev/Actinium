package com.dhj.actinium.resourcepack.hd;

import com.dhj.actinium.resourcepack.ResourcePackIndex;
import com.dhj.actinium.resourcepack.LegacyTextureResources;
import com.dhj.actinium.resourcepack.ctm.BetterGlass.Blend;
import net.minecraft.util.ResourceLocation;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

record HdDial(List<Layer> layers, int outputFrames) {
    private static final Logger LOGGER = LogManager.getLogger("Actinium/ExtendedHD");

    /** Loads layer images from the resource paths declared by a dial. */
    interface Images {
        /** Resolves a source using the properties file's namespace and directory. */
        BufferedImage load(String path) throws IOException;
    }

    record Layer(BufferedImage image, double scaleX, double scaleY, double offsetX, double offsetY,
                 double speed, double rotation, Blend blend, boolean debug) {}

    static Map<String, HdDial> load(ResourcePackIndex index) {
        Map<String, HdDial> dials = new HashMap<>();
        for (String name : List.of("clock", "compass")) {
            ResourceLocation selected = null;
            for (String root : List.of("mcpatcher", "optifine")) {
                var candidate = new ResourceLocation(root + "/dial/" + name + ".properties");
                if (index.exists(candidate) && (selected == null || index.priority(candidate) >= index.priority(selected))) {
                    selected = candidate;
                }
            }
            if (selected == null) continue;
            ResourceLocation file = selected;
            try {
                dials.put(name, parse(index.readProperties(file), value -> LegacyTextureResources.image(index, LegacyTextureResources.path(index, file, value))));
            } catch (IOException | IllegalArgumentException exception) {
                LOGGER.warn("Skipping dial {} from {}: {}", file, index.packName(file), exception.getMessage());
            }
        }
        return Map.copyOf(dials);
    }

    static HdDial parse(Properties p, Images images) throws IOException {
        List<Layer> layers = new ArrayList<>();
        for (int i = p.containsKey("source.0") ? 0 : 1; p.containsKey("source." + i); i++) {
            String suffix = "." + i;
            double sx = number(p, "scaleX" + suffix, 1), sy = number(p, "scaleY" + suffix, 1);
            layers.add(new Layer(images.load(p.getProperty("source" + suffix)), sx, sy,
                number(p, "offsetX" + suffix, 0), number(p, "offsetY" + suffix, 0),
                number(p, "rotationSpeed" + suffix, 0), number(p, "rotationOffset" + suffix, 0),
                Blend.parse(p.getProperty("blend" + suffix, "alpha")), Boolean.parseBoolean(p.getProperty("debug" + suffix, "false").trim())));
        }
        if (layers.size() < 2) throw new IllegalArgumentException("A dial requires at least two consecutive layers starting at source.0 or source.1");
        return new HdDial(List.copyOf(layers), Math.max(0, Integer.parseInt(p.getProperty("outputFrames", "0").trim())));
    }

    HdDial adjusted(double scaleX, double scaleY, double offsetX, double offsetY) {
        return new HdDial(layers.stream().map(layer -> layer.debug
                ? new Layer(layer.image, layer.scaleX + scaleX, layer.scaleY + scaleY,
                    layer.offsetX + offsetX, layer.offsetY + offsetY, layer.speed, layer.rotation, layer.blend, true)
                : layer).toList(), outputFrames);
    }

    void exportFrames(Path output, int width, int height) throws IOException {
        var image = new BufferedImage(width, Math.multiplyExact(height, outputFrames), BufferedImage.TYPE_INT_ARGB);
        for (int frame = 0; frame < outputFrames; frame++) {
            image.setRGB(0, frame * height, width, height, render(width, height, frame * (360.0 / outputFrames)), 0, width);
        }
        if (!ImageIO.write(image, "png", output.toFile())) throw new IOException("PNG writer unavailable");
        LOGGER.info("Wrote {}x{} dial frames to {}", image.getWidth(), image.getHeight(), output);
    }

    int[] render(int w, int h, double angle) {
        int[] pixels = new int[Math.multiplyExact(w, h)];
        for (Layer layer : layers) {
            if (layer.scaleX == 0 || layer.scaleY == 0) continue;
            double radians = Math.toRadians(angle * layer.speed + layer.rotation);
            double sin = Math.sin(radians), cos = Math.cos(radians);
            for (int y = 0; y < h; y++) {
                double py = (y + 0.5) * 2 / h - 1 - layer.offsetY;
                for (int x = 0; x < w; x++) {
                    double px = (x + 0.5) * 2 / w - 1 - layer.offsetX;
                    double u = (cos * px / layer.scaleX + sin * py / layer.scaleY + 1) * 0.5;
                    double v = (1 - sin * px / layer.scaleX + cos * py / layer.scaleY) * 0.5;
                    if (u < 0 || u >= 1 || v < 0 || v >= 1) continue;
                    int src = layer.image.getRGB((int) (u * layer.image.getWidth()), (int) (v * layer.image.getHeight()));
                    int i = y * w + x;
                    pixels[i] = composite(pixels[i], src, layer.blend);
                }
            }
        }
        return pixels;
    }

    private static int composite(int dst, int src, Blend blend) {
        int sa = src >>> 24, da = dst >>> 24;
        if (sa <= 2) return dst;
        if (!blend.enabled()) return src;
        double a = sa / 255.0, b = da / 255.0;
        double alpha = a + b * (1 - a);
        int result = (int) Math.round(alpha * 255) << 24;
        for (int bit = 0; bit < 24; bit += 8) {
            double s = (src >>> bit & 255) / 255.0, d = (dst >>> bit & 255) / 255.0;
            double color = s * factor(blend.source(), s, d, a, b) + d * factor(blend.destination(), s, d, a, b);
            result |= (int) Math.round(Math.clamp(color, 0, 1) * 255) << bit;
        }
        return result;
    }

    private static double factor(int factor, double source, double destination, double sourceAlpha, double destinationAlpha) {
        return switch (factor) {
            case GL11.GL_ZERO, GL14.GL_CONSTANT_COLOR, GL14.GL_CONSTANT_ALPHA -> 0;
            case GL11.GL_ONE, GL14.GL_ONE_MINUS_CONSTANT_COLOR, GL14.GL_ONE_MINUS_CONSTANT_ALPHA -> 1;
            case GL11.GL_SRC_COLOR -> source;
            case GL11.GL_ONE_MINUS_SRC_COLOR -> 1 - source;
            case GL11.GL_DST_COLOR -> destination;
            case GL11.GL_ONE_MINUS_DST_COLOR -> 1 - destination;
            case GL11.GL_SRC_ALPHA -> sourceAlpha;
            case GL11.GL_ONE_MINUS_SRC_ALPHA -> 1 - sourceAlpha;
            case GL11.GL_DST_ALPHA -> destinationAlpha;
            case GL11.GL_ONE_MINUS_DST_ALPHA -> 1 - destinationAlpha;
            case GL11.GL_SRC_ALPHA_SATURATE -> Math.min(sourceAlpha, 1 - destinationAlpha);
            default -> throw new IllegalArgumentException("Unsupported dial blend factor " + factor);
        };
    }

    private static double number(Properties p, String key, double defaultValue) {
        double value = Double.parseDouble(p.getProperty(key, Double.toString(defaultValue)));
        if (!Double.isFinite(value)) throw new IllegalArgumentException("Invalid dial value for " + key);
        return value;
    }
}

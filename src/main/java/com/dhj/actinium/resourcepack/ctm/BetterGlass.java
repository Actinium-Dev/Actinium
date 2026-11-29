package com.dhj.actinium.resourcepack.ctm;

import java.util.Comparator;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;

import com.dhj.actinium.resourcepack.ResourcePackIndex;
import com.dhj.actinium.resourcepack.ctm.client.CtmRuleTypes;
import dhj.embeddedt.embeddium.impl.render.chunk.RenderPassConfiguration;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.Material;
import net.minecraft.util.BlockRenderLayer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;

/** Defines MCPatcher's terrain stages and the shared overlay settings for one resource generation. */
public final class BetterGlass {
    private BetterGlass() {
    }

    /** Retains the two extra stages independently of their vanilla scheduling layer. */
    public enum Pass {
        SOLID(BlockRenderLayer.SOLID),
        CUTOUT_MIPPED(BlockRenderLayer.CUTOUT_MIPPED),
        CUTOUT(BlockRenderLayer.CUTOUT),
        TRANSLUCENT(BlockRenderLayer.TRANSLUCENT),
        BACKFACE(BlockRenderLayer.CUTOUT),
        OVERLAY(BlockRenderLayer.TRANSLUCENT);

        private final BlockRenderLayer layer;

        Pass(BlockRenderLayer layer) {
            this.layer = layer;
        }

        public BlockRenderLayer layer() {
            return layer;
        }

        public String key() {
            return name().toLowerCase(Locale.ROOT);
        }

        public Material material(RenderPassConfiguration<?> configuration) {
            return this == BACKFACE || this == OVERLAY ? configuration.getNamedMaterial(key())
                    : configuration.getMaterialForRenderType(layer);
        }

        public static Pass parse(String value) {
            return switch (value.trim().toLowerCase(Locale.ROOT)) {
                case "0", "solid" -> SOLID;
                case "cutout_mipped" -> CUTOUT_MIPPED;
                case "cutout" -> CUTOUT;
                case "1", "translucent" -> TRANSLUCENT;
                case "2", "4", "backface" -> BACKFACE;
                case "3", "5", "overlay" -> OVERLAY;
                default -> throw new IllegalArgumentException("Unknown MCPatcher renderPass: " + value);
            };
        }
    }

    /** Carries the blend factors and the historical color-based lightmap default. */
    public record Blend(int source, int destination, boolean enabled, boolean colorBased) {
        public static Blend parse(String value) {
            return switch (value.trim().toLowerCase(Locale.ROOT)) {
                case "alpha" -> new Blend(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, true, false);
                case "add" -> new Blend(GL11.GL_SRC_ALPHA, GL11.GL_ONE, true, false);
                case "subtract" -> new Blend(GL11.GL_ONE_MINUS_DST_COLOR, GL11.GL_ZERO, true, true);
                case "multiply" -> new Blend(GL11.GL_DST_COLOR, GL11.GL_ONE_MINUS_SRC_ALPHA, true, true);
                case "dodge" -> new Blend(GL11.GL_ONE, GL11.GL_ONE, true, true);
                case "burn" -> new Blend(GL11.GL_ZERO, GL11.GL_ONE_MINUS_SRC_COLOR, true, true);
                case "screen" -> new Blend(GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_COLOR, true, true);
                case "overlay", "color" -> new Blend(GL11.GL_DST_COLOR, GL11.GL_SRC_COLOR, true, true);
                case "replace", "none" -> new Blend(GL11.GL_ONE, GL11.GL_ZERO, false, false);
                default -> custom(value);
            };
        }

        private static Blend custom(String value) {
            String[] factors = value.trim().split("\\s+");
            if (factors.length != 2) throw new IllegalArgumentException("Invalid overlay blend: " + value);
            int source = Integer.parseInt(factors[0]);
            int destination = Integer.parseInt(factors[1]);
            if (!validFactor(source, true) || !validFactor(destination, false)) {
                throw new IllegalArgumentException("Invalid overlay blend factors: " + value);
            }
            return new Blend(source, destination, true, true);
        }

        private static boolean validFactor(int factor, boolean source) {
            return switch (factor) {
                case GL11.GL_ZERO, GL11.GL_ONE, GL11.GL_SRC_COLOR, GL11.GL_ONE_MINUS_SRC_COLOR,
                        GL11.GL_DST_COLOR, GL11.GL_ONE_MINUS_DST_COLOR, GL11.GL_SRC_ALPHA,
                        GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_DST_ALPHA, GL11.GL_ONE_MINUS_DST_ALPHA,
                        GL14.GL_CONSTANT_COLOR, GL14.GL_ONE_MINUS_CONSTANT_COLOR,
                        GL14.GL_CONSTANT_ALPHA, GL14.GL_ONE_MINUS_CONSTANT_ALPHA -> true;
                case GL11.GL_SRC_ALPHA_SATURATE -> source;
                default -> false;
            };
        }
    }

    /** Immutable settings used by meshing and drawing the same resource generation. */
    public record Settings(Blend blend, boolean lightmap, boolean colormap, Map<Pass, Boolean> culling) {
        public static final Settings DEFAULT = parse(new Properties());

        public Settings {
            culling = Map.copyOf(culling);
        }

        public boolean culls(Pass pass) {
            return culling.get(pass);
        }

        public static Settings parse(Properties values) {
            Blend blend = Blend.parse(value(values, "blend", "alpha"));
            var culling = new EnumMap<Pass, Boolean>(Pass.class);
            boolean cutout = flag(values, "backfaceCulling.cutout", true);
            culling.put(Pass.SOLID, true);
            culling.put(Pass.CUTOUT, cutout);
            culling.put(Pass.CUTOUT_MIPPED, flag(values, "backfaceCulling.cutout_mipped", cutout));
            culling.put(Pass.TRANSLUCENT, flag(values, "backfaceCulling.translucent", true));
            culling.put(Pass.BACKFACE, false);
            culling.put(Pass.OVERLAY, booleanValue(value(values, "backfaceCulling", "true")));
            return new Settings(blend, booleanValue(value(values, "enableLightmap",
                    Boolean.toString(!blend.colorBased))), booleanValue(value(values, "enableColormap", "false")),
                    culling);
        }

        private static String value(Properties values, String key, String fallback) {
            return values.getProperty(key + ".overlay", values.getProperty(key + ".3", fallback)).trim();
        }

        private static boolean flag(Properties values, String key, boolean fallback) {
            return booleanValue(values.getProperty(key, Boolean.toString(fallback)).trim());
        }

        private static boolean booleanValue(String value) {
            if (value.equalsIgnoreCase("true")) return true;
            if (value.equalsIgnoreCase("false")) return false;
            throw new IllegalArgumentException("Invalid Better Glass boolean: " + value);
        }
    }

    static Settings load(ResourcePackIndex index) {
        var files = index.find(id -> id.getPath().equals("mcpatcher/renderpass.properties")
                || id.getPath().equals("optifine/renderpass.properties"));
        var selected = files.stream().min(Comparator.comparingInt(index::priority).reversed()
                .thenComparingInt(id -> id.getPath().startsWith("optifine/") ? 0 : 1));
        if (selected.isEmpty()) return Settings.DEFAULT;
        var id = selected.get();
        try {
            return Settings.parse(index.readProperties(id));
        } catch (Exception exception) {
            CtmRuleTypes.LOGGER.warn("Invalid Better Glass settings {} in {}", id, index.packName(id), exception);
            return Settings.DEFAULT;
        }
    }
}

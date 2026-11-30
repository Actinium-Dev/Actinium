package com.dhj.actinium.resourcepack.sky;

import com.dhj.actinium.resourcepack.ResourcePackIndex;
import com.dhj.actinium.resourcepack.ResourcePackReload;
import com.dhj.actinium.resourcepack.LegacyTextureResources;
import com.dhj.actinium.resourcepack.LegacyBiomeConditions;
import com.dhj.actinium.resourcepack.LegacyIntRange;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import net.coderbot.iris.Iris;
import net.coderbot.iris.pipeline.WorldRenderingPhase;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.entity.Entity;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.biome.Biome;
import net.minecraftforge.fml.common.Loader;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.GL11;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;

/** Loads resource-pack skies independently of the vanilla sky geometry. */
public final class ResourcePackSky {
    private static final Logger LOGGER = LogManager.getLogger("Actinium/Sky");
    private static final Pattern FILE = Pattern.compile("(?:optifine|mcpatcher)/sky/world(-?\\d+)/(sky(?:\\d+)?|sun|moon_phases)\\.properties");
    private static final ResourceLocation OLD_PARTICLES = new ResourceLocation("mcpatcher/particle.properties");
    private static final ResourceLocation PARTICLES = new ResourceLocation("optifine/particle.properties");
    private static final int STATE = GL11.GL_ENABLE_BIT | GL11.GL_COLOR_BUFFER_BIT | GL11.GL_CURRENT_BIT
        | GL11.GL_TEXTURE_BIT | GL11.GL_DEPTH_BUFFER_BIT;
    private static ResourcePackReload.Handle<Snapshot> handle;
    private static final Map<Layer, Visibility> visibility = new IdentityHashMap<>();
    private static WorldClient lastWorld;
    private static Snapshot lastSnapshot;

    private ResourcePackSky() {}

    public static void register() {
        handle = ResourcePackReload.register(new Module(() -> Loader.isModLoaded("neoforgeskyboxes")));
    }

    public static void render(float partialTicks) {
        Dimension sky = currentDimension();
        if (sky == null || sky.layers.isEmpty()) return;
        Minecraft mc = Minecraft.getMinecraft();
        Entity camera = mc.getRenderViewEntity();
        if (camera == null) return;
        Snapshot snapshot = handle.get();
        if (lastWorld != mc.world || lastSnapshot != snapshot) {
            visibility.clear();
            lastWorld = mc.world;
            lastSnapshot = snapshot;
        }
        BlockPos pos = camera.getPosition();
        long now = System.currentTimeMillis();
        WorldRenderingPipeline pipeline = Iris.enabled ? Iris.getPipelineManager().getPipelineNullable() : null;
        WorldRenderingPhase prior = pipeline == null ? null : pipeline.getPhase();
        GLStateManager.pushState(STATE);
        try {
            if (pipeline != null) pipeline.setPhase(WorldRenderingPhase.CUSTOM_SKY);
            GlStateManager.enableTexture2D();
            GlStateManager.disableFog();
            GlStateManager.disableCull();
            GlStateManager.depthMask(false);
            GLStateManager.disableDepthTest();
            for (Layer layer : sky.layers) {
                if (!layer.active(mc.world.getWorldTime(), partialTicks)) continue;
                float spatial = layer.biomes == null && layer.heights == null ? 1
                        : visibility.computeIfAbsent(layer, ignored -> new Visibility()).update(now,
                            layer.matchesPosition(mc.world.getBiome(pos), pos.getY()), layer.transition);
                float brightness = layer.brightness(mc.world.getWorldTime(), partialTicks, mc.world.getRainStrength(partialTicks),
                        mc.world.getThunderStrength(partialTicks), spatial);
                if (brightness < 1.0E-4F) continue;
                mc.getTextureManager().bindTexture(layer.texture);
                layer.blend.apply(brightness);
                drawLayer(layer, mc.world, partialTicks);
            }
        } finally {
            try {
                GLStateManager.popState();
            } finally {
                if (pipeline != null) pipeline.setPhase(prior);
            }
        }
    }

    public static ResourceLocation celestialTexture(ResourceLocation original, boolean moon) {
        Layer layer = celestial(moon);
        return layer == null ? original : layer.texture;
    }

    public static boolean hasSkyLayers() {
        Dimension sky = currentDimension();
        return sky != null && !sky.layers.isEmpty();
    }

    public static void drawCelestial(boolean moon, Runnable draw) {
        Layer layer = celestial(moon);
        if (layer == null) {
            draw.run();
            return;
        }
        GLStateManager.pushState(STATE);
        try {
            float partialTicks = Minecraft.getMinecraft().getRenderPartialTicks();
            layer.blend.apply(1 - Minecraft.getMinecraft().world.getRainStrength(partialTicks));
            draw.run();
        } finally {
            GLStateManager.popState();
        }
    }

    public static boolean hasFireworkBlend() {
        Snapshot snapshot = handle == null ? null : handle.get();
        return snapshot != null && snapshot.fireworks != null;
    }

    public static void applyFireworkBlend() {
        handle.get().fireworks.apply(1);
    }

    private static Layer celestial(boolean moon) {
        Dimension dimension = currentDimension();
        return dimension == null ? null : moon ? dimension.moon : dimension.sun;
    }

    private static Dimension currentDimension() {
        Snapshot snapshot = handle == null ? null : handle.get();
        WorldClient world = Minecraft.getMinecraft().world;
        return snapshot == null || world == null ? null : snapshot.dimensions.get(world.provider.getDimension());
    }

    private static void drawLayer(Layer layer, WorldClient world, float partialTicks) {
        GlStateManager.pushMatrix();
        try {
            Rotation rotation = layer.rotation;
            if (rotation != null) {
                GlStateManager.rotate(rotation.angle(world.getWorldTime(), world.getCelestialAngle(partialTicks)),
                        rotation.x, rotation.y, rotation.z);
            }
            GlStateManager.rotate(90, 1, 0, 0);
            GlStateManager.rotate(-90, 0, 0, 1);
            tile(4);
            cap(90, 1);
            cap(-90, 0);
            for (int face : new int[]{5, 2, 3}) {
                GlStateManager.rotate(90, 0, 0, 1);
                tile(face);
            }
        } finally {
            GlStateManager.popMatrix();
        }
    }

    private static void cap(float angle, int face) {
        GlStateManager.pushMatrix();
        try {
            GlStateManager.rotate(angle, 1, 0, 0);
            tile(face);
        } finally {
            GlStateManager.popMatrix();
        }
    }

    private static void tile(int face) {
        Tessellator tessellator = Tessellator.getInstance();
        BufferBuilder buffer = tessellator.getBuffer();
        double u = face % 3 / 3.0;
        double v = face / 3 / 2.0;
        buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_TEX);
        buffer.pos(-100, -100, -100).tex(u, v).endVertex();
        buffer.pos(-100, -100, 100).tex(u, v + 0.5).endVertex();
        buffer.pos(100, -100, 100).tex(u + 1.0 / 3, v + 0.5).endVertex();
        buffer.pos(100, -100, -100).tex(u + 1.0 / 3, v).endVertex();
        tessellator.draw();
    }

    private static ResourceLocation resolveTexture(ResourcePackIndex index, ResourceLocation file, String source) {
        if (source == null) return new ResourceLocation(file.getNamespace(), file.getPath().replace(".properties", ".png"));
        String value = source.trim();
        if (!value.contains("/") && !value.contains(":")) {
            var root = new ResourceLocation(file.getNamespace(), value);
            if (index.exists(root)) return root;
        }
        return LegacyTextureResources.path(index, file, value);
    }

    record Snapshot(Map<Integer, Dimension> dimensions, SkyBlend fireworks) {}
    record Dimension(List<Layer> layers, Layer sun, Layer moon) {}

    record Layer(ResourceLocation texture, SkyBlend blend, SkyFade fade, Rotation rotation, Set<String> weather, Predicate<Biome> biomes,
                         List<LegacyIntRange> heights, List<LegacyIntRange> days, int dayLoop, float transition) {
        static Layer parse(ResourcePackIndex index, ResourceLocation file, boolean celestial) throws IOException {
            Properties p = index.readProperties(file);
            ResourceLocation texture = resolveTexture(index, file, p.getProperty("source"));
            if (!index.exists(texture)) throw new IOException("Missing sky texture " + texture);
            boolean legacy = celestial || p.containsKey("fade");
            Set<String> weather = parseWeather(p.getProperty("weather", "clear"), file);
            int loop = Integer.parseInt(p.getProperty("daysLoop", "8"));
            if (loop <= 0) throw new IllegalArgumentException("daysLoop must be positive");
            float transition = number(p.getProperty("transition", "1"));
            return new Layer(texture, SkyBlend.parse(p.getProperty("blend", "add"), legacy),
                celestial ? null : SkyFade.parse(p),
                Rotation.parse(p, file, legacy, celestial), weather,
                LegacyBiomeConditions.parse(p.getProperty("biomes"), message -> LOGGER.warn("{} in {}", message, file)),
                LegacyIntRange.parse(p, "heights", file, LOGGER), LegacyIntRange.parse(p, "days", file, LOGGER), loop, transition);
        }

        boolean matchesPosition(Biome biome, int height) {
            return LegacyIntRange.matches(heights, height) && (biomes == null || biomes.test(biome));
        }

        boolean active(long time, float partialTicks) {
            long day = Math.floorDiv(time - fade.startIn(), SkyFade.DAY);
            return fade.active(time, partialTicks) && LegacyIntRange.matches(days, Math.floorMod(day, dayLoop));
        }

        float brightness(long time, float partialTicks, float rain, float thunder, float spatial) {
            if (rain > 0) thunder /= rain;
            float weight = (weather.contains("clear") ? 1 - rain : 0) + (weather.contains("rain") ? rain - thunder : 0)
                + (weather.contains("thunder") ? thunder : 0);
            return MathHelper.clamp(fade.brightness(time, partialTicks) * MathHelper.clamp(weight, 0, 1) * spatial, 0, 1);
        }
    }

    record Rotation(float speed, float x, float y, float z, boolean legacy) {
        static Rotation parse(Properties properties, ResourceLocation file, boolean legacy, boolean celestial) {
            String flag = properties.getProperty("rotate", "true").trim();
            boolean enabled = celestial || flag.equalsIgnoreCase("true") || legacy && flag.isEmpty();
            if (!enabled && !flag.equalsIgnoreCase("false")) {
                enabled = !legacy;
                LOGGER.warn("Invalid rotate={} in {}, using {}", flag, file, enabled);
            }
            if (legacy && !enabled) return null;
            float speed;
            try {
                speed = number(properties.getProperty("speed", "1"));
            } catch (IllegalArgumentException e) {
                LOGGER.warn("Invalid speed in {}, using 1: {}", file, e.getMessage());
                speed = 1;
            }
            if (!legacy && speed < 0) throw new IllegalArgumentException("Negative sky speed: " + speed);
            if (!enabled) return null;
            String axis = properties.getProperty("axis", "0 0 1");
            try {
                String[] parts = axis.trim().split("\\s+");
                if (parts.length != 3) throw new IllegalArgumentException("Expected three rotation axis coordinates");
                float x = number(parts[2]), y = number(parts[1]), z = -number(parts[0]);
                float squared = x * x + y * y + z * z;
                if (squared == 0 || !legacy && (squared < 1.0E-5F || Math.abs(x) > 1 || Math.abs(y) > 1 || Math.abs(z) > 1)) {
                    throw new IllegalArgumentException("Invalid sky axis: " + axis);
                }
                return new Rotation(speed, x, y, z, legacy);
            } catch (IllegalArgumentException e) {
                if (legacy) throw e;
                LOGGER.warn("Invalid sky axis {} in {}, using 0 0 1: {}", axis, file, e.getMessage());
                return new Rotation(speed, 1, 0, 0, false);
            }
        }

        float angle(long time, float celestialAngle) {
            if (legacy) return celestialAngle * 360F * speed;
            float dayStart = 0;
            if (speed != Math.round(speed)) {
                long day = (time + 18000L) / SkyFade.DAY;
                dayStart = (float) ((day * (double) (speed % 1F)) % 1);
            }
            return 360F * (dayStart + celestialAngle * speed);
        }
    }

    static final class Visibility {
        private boolean initialized;
        private long lastMillis;
        private float level;

        float update(long millis, boolean visible, float seconds) {
            float target = visible ? 1 : 0;
            if (!initialized) {
                initialized = true;
                level = target;
            } else {
                float elapsed = (millis - lastMillis) / 1000F;
                if (elapsed > 0) {
                    float weight = 1;
                    if (seconds > elapsed && Math.abs(target - level) > 1.0E-6F) {
                        weight = MathHelper.clamp(elapsed / seconds * (4.61F - 1 / (0.13F + seconds / elapsed / 10)), 0, 1);
                    }
                    level += (target - level) * weight;
                }
            }
            lastMillis = millis;
            return level;
        }
    }

    private static Set<String> parseWeather(String value, ResourceLocation file) {
        Set<String> weather = new HashSet<>();
        for (String word : words(value)) {
            switch (word) {
                case "clear", "rain", "thunder" -> weather.add(word);
                default -> LOGGER.warn("Unknown sky weather {} in {}", word, file);
            }
        }
        return Set.copyOf(weather);
    }

    private static List<String> words(String value) {
        return value.isBlank() ? List.of() : List.of(value.trim().split("\\s+"));
    }

    private static float number(String value) {
        float number = Float.parseFloat(value);
        if (!Float.isFinite(number)) throw new IllegalArgumentException("Non-finite sky coordinate or speed");
        return number;
    }

    static final class Module implements ResourcePackReload.Module<Snapshot, Snapshot> {
        private final BooleanSupplier externalSky;

        Module(BooleanSupplier externalSky) {
            this.externalSky = externalSky;
        }

        @Override public String option() { return "customSky"; }

        @Override
        public Snapshot prepare(ResourcePackIndex index) {
            Map<Integer, Map<String, ResourceLocation>> selected = new HashMap<>();
            if (!externalSky.getAsBoolean()) {
                for (ResourceLocation file : index.find(id -> FILE.matcher(id.getPath()).matches())) {
                    var match = FILE.matcher(file.getPath());
                    if (!match.matches()) continue;
                    try {
                        selected.computeIfAbsent(Integer.parseInt(match.group(1)), ignored -> new HashMap<>())
                                .merge(match.group(2), file, (left, right) -> precedence(index).compare(left, right) >= 0 ? left : right);
                    } catch (IllegalArgumentException e) {
                        warn(index, file, e);
                    }
                }
            }
            Map<Integer, Dimension> dimensions = new HashMap<>();
            selected.forEach((dimension, files) -> {
                List<Layer> layers = new ArrayList<>();
                for (int i = -1; ; i++) {
                    ResourceLocation file = files.get(i < 0 ? "sky" : "sky" + i);
                    if (file == null && i > 0) break;
                    Layer layer = loadLayer(index, file, false);
                    if (layer != null) layers.add(layer);
                }
                Layer sun = loadLayer(index, files.get("sun"), true);
                Layer moon = loadLayer(index, files.get("moon_phases"), true);
                if (!layers.isEmpty() || sun != null || moon != null) {
                    dimensions.put(dimension, new Dimension(List.copyOf(layers), sun, moon));
                }
            });
            ResourceLocation fireworks = !index.exists(OLD_PARTICLES) || index.exists(PARTICLES)
                && precedence(index).compare(PARTICLES, OLD_PARTICLES) >= 0 ? PARTICLES : OLD_PARTICLES;
            SkyBlend fireworkBlend = null;
            if (index.exists(fireworks)) {
                try {
                    fireworkBlend = SkyBlend.parse(index.readProperties(fireworks).getProperty("blend.4", "add"), true);
                } catch (IOException | IllegalArgumentException e) {
                    warn(index, fireworks, e);
                }
            }
            return new Snapshot(Map.copyOf(dimensions), fireworkBlend);
        }

        @Override public Snapshot finish(Snapshot prepared, ResourcePackIndex index, TextureMap atlas) { return prepared; }

        private static Layer loadLayer(ResourcePackIndex index, ResourceLocation file, boolean celestial) {
            if (file == null) return null;
            try {
                return Layer.parse(index, file, celestial);
            } catch (IOException | IllegalArgumentException e) {
                warn(index, file, e);
                return null;
            }
        }

        private static Comparator<ResourceLocation> precedence(ResourcePackIndex index) {
            return Comparator.<ResourceLocation>comparingInt(index::priority)
                .thenComparing(id -> id.getPath().startsWith("optifine/"))
                .thenComparing(ResourceLocation::toString);
        }

        private static void warn(ResourcePackIndex index, ResourceLocation file, Exception e) {
            LOGGER.warn("Skipping {} from {}: {}", file, index.packName(file), e.getMessage());
        }
    }
}

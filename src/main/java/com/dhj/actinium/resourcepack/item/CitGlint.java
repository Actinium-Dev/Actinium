package com.dhj.actinium.resourcepack.item;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.rendering.GlintClock;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.function.Consumer;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.util.ResourceLocation;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.GL11;

record CitGlint(ResourceLocation texture, int layer, Blend blend, float speed, float rotation, float duration) {
    private static final Logger LOGGER = LogManager.getLogger("Actinium/CIT");
    enum Method { AVERAGE, LAYERED, CYCLE }

    record Layer(CitGlint effect, int level, boolean legacy) {
        boolean canFade() {
            return !legacy || effect.blend != Blend.REPLACE;
        }

        float intensity(double denominator) {
            return canFade() && denominator > 0 ? (float) (level / denominator) : 1;
        }
    }

    record Settings(boolean vanilla, Method method, int cap, float fade) {
        static final Settings DEFAULT = new Settings(true, Method.AVERAGE, 99, 0.5f);

        double denominator(List<Layer> layers) {
            var levels = layers.stream().filter(Layer::canFade).mapToDouble(Layer::level);
            return method == Method.LAYERED ? levels.max().orElse(0) : levels.sum();
        }

        static Settings parse(Properties properties, ResourceLocation file) {
            String vanilla = properties.getProperty("useGlint", "").trim();
            Method method = DEFAULT.method;
            String name = properties.getProperty("method");
            if (name != null) {
                try {
                    method = Method.valueOf(name.trim().toUpperCase(Locale.ROOT));
                } catch (IllegalArgumentException e) {
                    LOGGER.warn("Ignoring method={} in {}", name, file);
                }
            }
            int cap = DEFAULT.cap;
            String limit = properties.getProperty("cap");
            if (limit != null) {
                try {
                    cap = Math.max(0, Integer.parseInt(limit.trim()));
                } catch (NumberFormatException e) {
                    LOGGER.warn("Ignoring cap={} in {}", limit, file);
                }
            }
            float fade = DEFAULT.fade;
            try {
                fade = Math.max(0, decimal(properties, "fade", fade));
            } catch (IllegalArgumentException e) {
                LOGGER.warn("Ignoring fade={} in {}", properties.getProperty("fade"), file);
            }
            return new Settings(vanilla.isEmpty() || Boolean.parseBoolean(vanilla), method, cap, fade);
        }
    }

    enum Blend {
        ADD(GL11.GL_SRC_ALPHA, GL11.GL_ONE), ALPHA(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA),
        MULTIPLY(GL11.GL_DST_COLOR, GL11.GL_ONE_MINUS_SRC_ALPHA), DODGE(GL11.GL_ONE, GL11.GL_ONE),
        BURN(GL11.GL_ZERO, GL11.GL_ONE_MINUS_SRC_COLOR), SCREEN(GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_COLOR),
        OVERLAY(GL11.GL_DST_COLOR, GL11.GL_SRC_COLOR), SUBTRACT(GL11.GL_ONE_MINUS_DST_COLOR, GL11.GL_ZERO),
        REPLACE(GL11.GL_ONE, GL11.GL_ZERO), GLINT(GL11.GL_SRC_COLOR, GL11.GL_ONE);

        final int source;
        final int destination;

        Blend(int source, int destination) {
            this.source = source;
            this.destination = destination;
        }
    }

    static CitGlint parse(Properties properties, ResourceLocation texture) {
        if (texture == null) throw new IllegalArgumentException("Enchantment rule requires a texture");
        float duration = decimal(properties, "duration", 1);
        if (duration <= 0) throw new IllegalArgumentException("Glint duration must be positive");
        return new CitGlint(texture, Integer.parseInt(properties.getProperty("layer", "0").trim()),
            Blend.valueOf(properties.getProperty("blend", "add").trim().toUpperCase(Locale.ROOT)),
            decimal(properties, "speed", 0), decimal(properties, "rotation", 0), duration);
    }

    private static float decimal(Properties properties, String name, float fallback) {
        float value = Float.parseFloat(properties.getProperty(name, Float.toString(fallback)).trim());
        if (!Float.isFinite(value)) throw new IllegalArgumentException("Invalid " + name);
        return value;
    }

    static void draw(List<Layer> effects, Settings settings, Consumer<ResourceLocation> bind, Runnable render) {
        if (effects.isEmpty()) return;
        int matrix = GLStateManager.glGetInteger(GL11.GL_MATRIX_MODE);
        GLStateManager.glPushAttrib(GL11.GL_ENABLE_BIT | GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT
            | GL11.GL_CURRENT_BIT | GL11.GL_TEXTURE_BIT);
        try {
            GLStateManager.glActiveTexture(OpenGlHelper.defaultTexUnit);
            GLStateManager.glEnable(GL11.GL_BLEND);
            GLStateManager.glDisable(GL11.GL_LIGHTING);
            GLStateManager.glDepthMask(false);
            GLStateManager.glDepthFunc(GL11.GL_EQUAL);
            double seconds = GlintClock.millis() / 1000.0;
            double denominator = settings.denominator(effects);
            double cycle = effects.stream().filter(Layer::canFade).mapToDouble(layer -> layer.effect.duration + 2 * settings.fade).sum();
            double offset = cycle > 0 ? seconds % cycle : 0;
            for (Layer layer : effects) {
                CitGlint effect = layer.effect;
                float intensity = layer.intensity(denominator);
                if (settings.method == Method.CYCLE && layer.canFade()) {
                    intensity = cycleIntensity(offset, effect.duration, settings.fade, layer.legacy);
                    offset -= effect.duration + 2 * settings.fade;
                }
                if (intensity <= 0) continue;
                bind.accept(effect.texture);
                if (layer.legacy) {
                    if (effect.blend == Blend.REPLACE) {
                        GLStateManager.disableBlend();
                    } else {
                        GLStateManager.enableBlend();
                        GLStateManager.glBlendFuncSeparate(effect.blend.source, effect.blend.destination, GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
                    }
                    float rgb = switch (effect.blend) {
                        case ALPHA, ADD, REPLACE -> 1;
                        default -> intensity;
                    };
                    float alpha = switch (effect.blend) {
                        case ALPHA, ADD, MULTIPLY, REPLACE -> intensity;
                        default -> 1;
                    };
                    GLStateManager.glColor4f(rgb, rgb, rgb, alpha);
                } else {
                    GLStateManager.enableBlend();
                    GLStateManager.glBlendFunc(effect.blend.source, effect.blend.destination);
                    GLStateManager.glColor4f(1, 1, 1, intensity);
                }
                GLStateManager.glMatrixMode(GL11.GL_TEXTURE);
                GLStateManager.glPushMatrix();
                try {
                    GLStateManager.glLoadIdentity();
                    double phase = GlintClock.millis() * (double) effect.speed / 3000.0;
                    GLStateManager.glTranslatef((float) (phase - Math.floor(phase)), 0, 0);
                    GLStateManager.glRotatef(effect.rotation, 0, 0, 1);
                    GLStateManager.glMatrixMode(GL11.GL_MODELVIEW);
                    render.run();
                } finally {
                    GLStateManager.glActiveTexture(OpenGlHelper.defaultTexUnit);
                    GLStateManager.glMatrixMode(GL11.GL_TEXTURE);
                    GLStateManager.glPopMatrix();
                }
            }
        } finally {
            GLStateManager.glMatrixMode(matrix);
            GLStateManager.glPopAttrib();
        }
    }

    private static float cycleIntensity(double offset, float duration, float fade, boolean legacy) {
        if (offset < 0 || offset >= duration + 2 * fade) return 0;
        if (legacy) {
            double period = duration + 2.0 * fade;
            double divisor = Math.sin(Math.PI * fade / period);
            return (float) Math.min(1, Math.sin(Math.PI * offset / period) / (divisor == 0 ? 1 : divisor));
        }
        if (fade == 0) return 1;
        return (float) Math.min(1, Math.min(offset, duration + 2 * fade - offset) / fade);
    }
}

package net.coderbot.iris.shaderpack;

import net.coderbot.iris.rendertarget.ShaderFrame.ColorSpace;
import net.coderbot.iris.rendertarget.ShaderFrame.Coverage;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.Properties;
import java.util.Set;

/** Shader-selected colortex indices for temporal reconstruction. An index of -1 omits that input. */
public record TemporalDirectives(int scene, int motion, int motionMask, Coverage coverage, int exposure,
                                 int reactiveMask, int transparencyMask, ColorSpace colorSpace, @Nullable String jitter) {
    private static final String PREFIX = "actinium.temporal.";
    private static final Set<String> KEYS = Set.of("scene", "motion", "motionMask", "coverage", "exposure",
        "reactiveMask", "transparencyMask", "colorSpace", "jitter");
    static final TemporalDirectives NONE = new TemporalDirectives(-1, -1, -1, Coverage.CAMERA_AND_DYNAMIC_OBJECTS,
        -1, -1, -1, ColorSpace.UNKNOWN, null);

    /** A cooperating pack can produce temporal inputs in final.csh without declaring a raster pass. */
    public boolean hasInputs() {
        return !equals(NONE);
    }

    static TemporalDirectives parse(Properties properties) {
        boolean declared = false;
        for (String key : properties.stringPropertyNames()) {
            if (!key.startsWith(PREFIX)) continue;
            if (!KEYS.contains(key.substring(PREFIX.length()))) {
                throw new IllegalArgumentException("Unknown temporal shader property " + key);
            }
            declared = true;
        }
        if (!declared) return NONE;

        int motion = buffer(properties, "motion");
        int mask = buffer(properties, "motionMask");
        if (motion < 0 && (properties.containsKey(PREFIX + "coverage") || mask >= 0)) {
            throw new IllegalArgumentException(PREFIX + "coverage and motionMask require a motion buffer");
        }
        Coverage coverage = Coverage.valueOf(properties.getProperty(PREFIX + "coverage", NONE.coverage.name())
            .trim().toUpperCase(Locale.ROOT));
        if ((coverage == Coverage.DYNAMIC_OBJECTS) != (mask >= 0)) {
            throw new IllegalArgumentException(PREFIX + "motionMask must be set exactly for DYNAMIC_OBJECTS coverage");
        }
        if (mask >= 0 && mask == motion) {
            throw new IllegalArgumentException(PREFIX + "motionMask must be distinct from the motion buffer");
        }
        ColorSpace colorSpace = ColorSpace.valueOf(properties.getProperty(PREFIX + "colorSpace", NONE.colorSpace.name())
            .trim().toUpperCase(Locale.ROOT));
        String jitter = properties.getProperty(PREFIX + "jitter");
        if (jitter != null) {
            jitter = jitter.trim();
            if (!jitter.matches("[a-zA-Z_][a-zA-Z_0-9]*")) {
                throw new IllegalArgumentException(PREFIX + "jitter must name a vec2 uniform or variable");
            }
        }
        return new TemporalDirectives(buffer(properties, "scene"), motion, mask, coverage, buffer(properties, "exposure"),
            buffer(properties, "reactiveMask"), buffer(properties, "transparencyMask"), colorSpace, jitter);
    }

    private static int buffer(Properties properties, String key) {
        String value = properties.getProperty(PREFIX + key);
        if (value == null) return -1;
        value = value.trim();
        if (value.matches("colortex(0|[1-9][0-9]?)")) {
            int index = Integer.parseInt(value.substring("colortex".length()));
            if (index < IrisLimits.MAX_COLOR_BUFFERS) return index;
        }
        throw new IllegalArgumentException("Invalid " + PREFIX + key + " buffer " + value);
    }
}

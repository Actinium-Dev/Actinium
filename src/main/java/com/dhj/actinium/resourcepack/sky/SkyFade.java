package com.dhj.actinium.resourcepack.sky;

import java.util.Properties;

/** Supplies the time-dependent sky intensity before weather and spatial attenuation. */
sealed interface SkyFade {
    int DAY = 24000;

    /** Anchors the layer's repeating day conditions. */
    int startIn();

    /** Preserves legacy intensities above one until weather has been applied. */
    float brightness(long time, float partialTicks);

    /** Selects times when position-dependent visibility needs updating. */
    boolean active(long time, float partialTicks);

    static SkyFade parse(Properties properties) {
        String legacy = properties.getProperty("fade");
        if (legacy != null) {
            if (legacy.trim().equalsIgnoreCase("false")) return Constant.INSTANCE;
            if (legacy.trim().equalsIgnoreCase("true")) return cosine(properties);
            throw new IllegalArgumentException("Invalid sky fade flag: " + legacy);
        }
        int start = (int) time(properties.getProperty("startFadeIn"));
        int endIn = (int) time(properties.getProperty("endFadeIn"));
        int end = (int) time(properties.getProperty("endFadeOut"));
        int in = Math.floorMod(endIn - start, DAY);
        String value = properties.getProperty("startFadeOut");
        int startOut = value == null ? Math.floorMod(end - in, DAY) : (int) time(value);
        if (value == null && Math.floorMod(startOut - start, DAY) <= in) startOut = endIn;
        int full = Math.floorMod(startOut - endIn, DAY);
        int out = Math.floorMod(end - startOut, DAY);
        if (in + full + out + Math.floorMod(start - end, DAY) != DAY) {
            throw new IllegalArgumentException("Invalid sky fade intervals");
        }
        return new Linear(start, in, full, out);
    }

    private static SkyFade cosine(Properties properties) {
        double start = time(properties.getProperty("startFadeIn"), true);
        double in = (time(properties.getProperty("endFadeIn"), true) - start + DAY) % DAY;
        double duration = (time(properties.getProperty("endFadeOut"), true) - start + DAY) % DAY;
        if (in == 0 || duration <= in) throw new IllegalArgumentException("Invalid legacy sky fade intervals");
        double halfDuration = duration * Math.PI / DAY;
        double denominator = Math.cos(in * 2 * Math.PI / DAY - halfDuration) - Math.cos(halfDuration);
        return new Cosine(start, halfDuration, denominator);
    }

    record Linear(int startIn, int in, int full, int out) implements SkyFade {
        @Override
        public float brightness(long time, float partialTicks) {
            int elapsed = Math.floorMod(time - startIn, DAY);
            if (elapsed < in) return (float) elapsed / in;
            elapsed -= in;
            if (elapsed < full) return 1;
            return out == 0 ? 0 : Math.max(0, 1 - (float) (elapsed - full) / out);
        }

        @Override
        public boolean active(long time, float partialTicks) {
            int elapsed = Math.floorMod(time - startIn, DAY);
            return elapsed > 0 && elapsed < in + full + out;
        }
    }

    record Cosine(double start, double halfDuration, double denominator) implements SkyFade {
        @Override
        public int startIn() { return (int) start; }

        @Override
        public float brightness(long time, float partialTicks) {
            double elapsed = Math.floorMod(time, DAY) + (double) partialTicks - start;
            double angle = elapsed * 2 * Math.PI / DAY - halfDuration;
            return (float) ((Math.cos(angle) - Math.cos(halfDuration)) / denominator);
        }

        @Override
        public boolean active(long time, float partialTicks) { return brightness(time, partialTicks) > 0; }
    }

    enum Constant implements SkyFade {
        INSTANCE;

        @Override
        public int startIn() { return 0; }

        @Override
        public float brightness(long time, float partialTicks) { return 1; }

        @Override
        public boolean active(long time, float partialTicks) { return true; }
    }

    private static double time(String value) {
        return time(value, false);
    }

    private static double time(String value, boolean legacy) {
        if (value != null) value = value.trim();
        if (value == null || !legacy && !value.matches("\\d{1,2}:\\d{1,2}(:\\d{1,2})?")) {
            throw new IllegalArgumentException("Expected sky time hh:mm[:ss], got " + value);
        }
        String[] parts = value.split(":");
        if (parts.length < 2) throw new IllegalArgumentException("Expected sky time hh:mm[:ss], got " + value);
        int hour = Integer.parseInt(parts[0].trim());
        int minute = Integer.parseInt(parts[1].trim());
        int second = parts.length >= 3 ? Integer.parseInt(parts[2].trim()) : 0;
        if (!legacy && (hour > 23 || minute > 59 || second > 59)) throw new IllegalArgumentException("Invalid sky time " + value);
        return Math.floorMod(hour * 3600L + minute * 60L + second - 21600, 86400) * (5.0 / 18);
    }
}

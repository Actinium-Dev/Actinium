package com.gtnewhorizons.angelica.glsm.streaming;

/** Selects bounded native benchmark cases without changing production runtime options. */
public final class BenchmarkOptions {
    private BenchmarkOptions() {}

    /** Parses positive comma-separated case sizes, using the supplied cases when unset. */
    public static int[] sizes(String property, int... defaults) {
        final String configured = System.getProperty(property);
        if (configured == null) return defaults;
        final String[] values = configured.split(",");
        final int[] result = new int[values.length];
        for (int index = 0; index < values.length; index++) {
            result[index] = Integer.parseInt(values[index].trim());
            if (result[index] <= 0) throw new IllegalArgumentException(property + " requires positive sizes");
        }
        return result;
    }

    /** Selects named or boolean cases from a comma-separated filter. */
    public static boolean selected(String property, String value) {
        final String configured = System.getProperty(property);
        if (configured == null) return true;
        for (String candidate : configured.split(",")) if (candidate.trim().equalsIgnoreCase(value)) return true;
        return false;
    }

    /** Starts a wall-clock warmup period; each caller also enforces its minimum complete rounds. */
    public static long warmupDeadline(long millis) {
        if (millis < 0) throw new IllegalArgumentException("Benchmark warmupMillis must be nonnegative");
        return Math.addExact(System.nanoTime(), Math.multiplyExact(millis, 1_000_000L));
    }
}

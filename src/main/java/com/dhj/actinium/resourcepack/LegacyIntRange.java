package com.dhj.actinium.resourcepack;

import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import javax.annotation.Nullable;
import net.minecraft.util.ResourceLocation;
import org.apache.logging.log4j.Logger;

/** Inclusive integer interval in a resource-pack condition. */
public record LegacyIntRange(int first, int last) {
    private static final Pattern INTERVAL = Pattern.compile("(-?\\d+)(?:-(-?\\d+))?");

    /** An absent or malformed property leaves the value unrestricted. An empty list matches nothing. */
    @Nullable
    public static List<LegacyIntRange> parse(Properties properties, String key, ResourceLocation file, Logger logger) {
        return parse(properties.getProperty(key), message -> logger.warn("Ignoring {} in {} due to {}", key, file, message));
    }

    /** Parses a condition while reporting malformed intervals to the owning rule. */
    @Nullable
    public static List<LegacyIntRange> parse(@Nullable String value, Consumer<String> warn) {
        if (value == null) return null;
        List<LegacyIntRange> ranges = new ArrayList<>();
        for (String token : value.trim().split("[,\\s]+")) {
            if (token.isEmpty()) continue;
            var matcher = INTERVAL.matcher(token);
            try {
                if (!matcher.matches()) throw new IllegalArgumentException("Expected an integer or interval");
                int a = Integer.parseInt(matcher.group(1));
                int b = matcher.group(2) == null ? a : Integer.parseInt(matcher.group(2));
                ranges.add(new LegacyIntRange(Math.min(a, b), Math.max(a, b)));
            } catch (IllegalArgumentException e) {
                warn.accept("invalid range " + token + ": " + e.getMessage());
                return null;
            }
        }
        return List.copyOf(ranges);
    }

    public static boolean matches(@Nullable List<LegacyIntRange> ranges, int value) {
        if (ranges == null) return true;
        for (LegacyIntRange range : ranges) {
            if (value >= range.first && value <= range.last) return true;
        }
        return false;
    }
}

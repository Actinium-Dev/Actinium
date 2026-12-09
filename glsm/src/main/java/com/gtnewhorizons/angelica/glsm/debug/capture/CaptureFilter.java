package com.gtnewhorizons.angelica.glsm.debug.capture;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Matches copied subject fields before any stack walk, resource extraction or driver query. */
public record CaptureFilter(RenderSubject.Kind kind, Map<String, String> fields) {
    private static final Set<String> NUMERIC = Set.of("id", "dimension", "x", "y", "z");

    public CaptureFilter {
        Objects.requireNonNull(kind);
        Set<String> allowed = switch (kind) {
            case ANY, FRAME -> Set.of();
            case WORLD -> Set.of("dimension", "name");
            case ENTITY -> Set.of("id", "type", "dimension", "renderer");
            case BLOCK_ENTITY -> Set.of("x", "y", "z", "dimension", "type", "renderer");
            case SECTION -> Set.of("x", "y", "z", "dimension");
            case PASS -> Set.of("name");
            case RESOURCE -> Set.of("name", "type");
        };
        Map<String, String> normalized = new LinkedHashMap<>();
        fields.forEach((key, value) -> {
            if (!allowed.contains(key)) throw new IllegalArgumentException("Unsupported capture field: " + key);
            String text = value.trim();
            if (text.isEmpty()) throw new IllegalArgumentException("Empty capture field: " + key);
            if (NUMERIC.contains(key)) text = Integer.toString(Integer.parseInt(text));
            normalized.put(key, text);
        });
        fields = Map.copyOf(normalized);
    }

    /** Parses semicolon-separated exact field selections such as id=42;dimension=0. */
    public static CaptureFilter parse(RenderSubject.Kind kind, String expression) {
        Map<String, String> values = new LinkedHashMap<>();
        if (!expression.isBlank()) {
            for (String entry : expression.split(";", -1)) {
                int separator = entry.indexOf('=');
                if (separator < 1 || separator == entry.length() - 1) {
                    throw new IllegalArgumentException("Expected capture field=value: " + entry);
                }
                String name = entry.substring(0, separator).trim();
                if (values.putIfAbsent(name, entry.substring(separator + 1).trim()) != null) {
                    throw new IllegalArgumentException("Duplicate capture field: " + name);
                }
            }
        }
        return new CaptureFilter(kind, values);
    }

    /** Includes every subject when ANY is selected, otherwise requires all supplied fields. */
    public boolean matches(RenderSubject subject) {
        if (kind != RenderSubject.Kind.ANY && kind != subject.kind()) return false;
        return fields.entrySet().stream().allMatch(entry -> entry.getValue().equals(subject.attributes().get(entry.getKey())));
    }
}

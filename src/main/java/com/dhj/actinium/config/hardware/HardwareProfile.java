package com.dhj.actinium.config.hardware;

import com.gtnewhorizons.angelica.glsm.hardware.HardwareQuirk;

import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Immutable definition of a single hardware preset entry loaded from {@code actinium-hardware.json5}.
 */
public final class HardwareProfile {
    private final String id;
    private final String description;
    private final boolean enabled;
    private final int priority;
    private final boolean force;
    private final HardwareMatchCriteria match;
    private final Map<String, Object> options;
    private final Map<HardwareQuirk, Boolean> quirks;

    private HardwareProfile(Builder builder) {
        if (builder.id == null || builder.id.trim().isEmpty()) {
            throw new IllegalArgumentException("Hardware profile id must not be empty");
        }
        this.id = builder.id.trim();
        this.description = builder.description == null ? "" : builder.description.trim();
        this.enabled = builder.enabled;
        this.priority = builder.priority;
        this.force = builder.force;
        this.match = builder.match != null ? builder.match : HardwareMatchCriteria.builder().build();
        this.options = Collections.unmodifiableMap(new LinkedHashMap<>(builder.options));
        if (builder.quirks.isEmpty()) {
            this.quirks = Collections.emptyMap();
        } else {
            this.quirks = Collections.unmodifiableMap(new EnumMap<>(builder.quirks));
        }
    }

    /** Creates a new builder for a {@link HardwareProfile} with the required unique {@code id}. */
    public static Builder builder(String id) {
        return new Builder(id);
    }

    /** Returns a builder pre-populated with all fields of this profile for layered merging. */
    public Builder toBuilder() {
        return new Builder(id)
                .description(description)
                .enabled(enabled)
                .priority(priority)
                .force(force)
                .match(match)
                .options(options)
                .quirks(quirks);
    }

    public String id() { return id; }
    public String description() { return description; }
    public boolean enabled() { return enabled; }
    public int priority() { return priority; }
    public boolean force() { return force; }
    public HardwareMatchCriteria match() { return match; }
    public Map<String, Object> options() { return options; }
    public Map<HardwareQuirk, Boolean> quirks() { return quirks; }

    /** Builder for {@link HardwareProfile}. */
    public static final class Builder {
        private final String id;
        private String description = "";
        private boolean enabled = true;
        private int priority = 0;
        private boolean force = false;
        private HardwareMatchCriteria match;
        private final Map<String, Object> options = new LinkedHashMap<>();
        private final Map<HardwareQuirk, Boolean> quirks = new EnumMap<>(HardwareQuirk.class);

        private Builder(String id) {
            this.id = id;
        }

        public Builder description(String description) {
            this.description = description;
            return this;
        }

        public Builder enabled(boolean enabled) {
            this.enabled = enabled;
            return this;
        }

        public Builder priority(int priority) {
            this.priority = priority;
            return this;
        }

        public Builder force(boolean force) {
            this.force = force;
            return this;
        }

        public Builder match(HardwareMatchCriteria match) {
            this.match = match;
            return this;
        }

        public Builder options(Map<String, Object> entries) {
            if (entries != null) {
                this.options.putAll(entries);
            }
            return this;
        }

        public Builder putOption(String key, Object value) {
            if (key != null && !key.trim().isEmpty()) {
                this.options.put(key.trim(), value);
            }
            return this;
        }

        public Builder quirks(Map<HardwareQuirk, Boolean> entries) {
            if (entries != null) {
                this.quirks.putAll(entries);
            }
            return this;
        }

        public Builder putQuirk(HardwareQuirk quirk, boolean value) {
            if (quirk != null) {
                this.quirks.put(quirk, value);
            }
            return this;
        }

        /** Constructs the immutable {@link HardwareProfile}. */
        public HardwareProfile build() {
            return new HardwareProfile(this);
        }
    }
}

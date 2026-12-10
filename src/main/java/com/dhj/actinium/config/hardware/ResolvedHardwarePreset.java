package com.dhj.actinium.config.hardware;

import com.gtnewhorizons.angelica.glsm.hardware.HardwareQuirk;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Aggregated result of evaluating all enabled {@link HardwareProfile} entries against a
 * {@link com.gtnewhorizons.angelica.glsm.hardware.HardwareSnapshot}.
 */
public final class ResolvedHardwarePreset {
    private static final ResolvedHardwarePreset EMPTY = new ResolvedHardwarePreset(
            Collections.emptyList(), Collections.emptyMap(), Collections.emptyMap());

    private final List<String> matchedProfileIds;
    private final Map<String, OptionOverride> options;
    private final Map<HardwareQuirk, Boolean> quirks;

    public ResolvedHardwarePreset(List<String> matchedProfileIds,
                                  Map<String, OptionOverride> options,
                                  Map<HardwareQuirk, Boolean> quirks) {
        this.matchedProfileIds = Collections.unmodifiableList(new ArrayList<>(matchedProfileIds));
        this.options = Collections.unmodifiableMap(new LinkedHashMap<>(options));
        if (quirks.isEmpty()) {
            this.quirks = Collections.emptyMap();
        } else {
            this.quirks = Collections.unmodifiableMap(new EnumMap<>(quirks));
        }
    }

    /** Returns an empty preset with no matched profiles, options, or quirk overrides. */
    public static ResolvedHardwarePreset empty() {
        return EMPTY;
    }

    /** Returns the ordered IDs of every profile that matched the active hardware snapshot. */
    public List<String> matchedProfileIds() {
        return matchedProfileIds;
    }

    /** Returns the resolved option overrides keyed by dot-delimited option path. */
    public Map<String, OptionOverride> options() {
        return options;
    }

    /** Returns the resolved driver quirk overrides. */
    public Map<HardwareQuirk, Boolean> quirks() {
        return quirks;
    }

    /** Returns the explicit quirk override, or {@code null} when no matched profile set it. */
    public Boolean quirkOverride(HardwareQuirk quirk) {
        return quirks.get(quirk);
    }

    /** Returns whether no profile matched the hardware snapshot. */
    public boolean isEmpty() {
        return matchedProfileIds.isEmpty();
    }

    /**
     * Single resolved option value along with whether the winning profile requires forced override
     * over user-saved values and which profile produced it.
     */
    public static final class OptionOverride {
        private final Object value;
        private final boolean force;
        private final String sourceProfileId;

        public OptionOverride(Object value, boolean force, String sourceProfileId) {
            this.value = value;
            this.force = force;
            this.sourceProfileId = sourceProfileId;
        }

        public Object value() { return value; }
        public boolean force() { return force; }
        public String sourceProfileId() { return sourceProfileId; }
    }
}

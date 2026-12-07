package com.dhj.actinium.config.hardware;

import com.gtnewhorizons.angelica.glsm.hardware.HardwareQuirk;
import com.gtnewhorizons.angelica.glsm.hardware.HardwareSnapshot;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Default {@link HardwareProfileMatcher} implementation. Matching profiles are sorted by ascending
 * {@code priority} (preserving declaration order for ties) so higher-priority profiles win when
 * merging option or quirk overrides.
 */
public final class HardwareProfileMatcherImpl implements HardwareProfileMatcher {
    @Override
    public ResolvedHardwarePreset match(HardwareSnapshot snapshot, List<HardwareProfile> profiles) {
        if (snapshot == null || profiles == null || profiles.isEmpty()) {
            return ResolvedHardwarePreset.empty();
        }
        List<HardwareProfile> matched = new ArrayList<>();
        for (HardwareProfile profile : profiles) {
            if (profile != null && profile.enabled() && profile.match().matches(snapshot)) {
                matched.add(profile);
            }
        }
        if (matched.isEmpty()) {
            return ResolvedHardwarePreset.empty();
        }
        matched.sort(Comparator.comparingInt(HardwareProfile::priority));

        List<String> matchedIds = new ArrayList<>(matched.size());
        Map<String, ResolvedHardwarePreset.OptionOverride> mergedOptions = new LinkedHashMap<>();
        Map<HardwareQuirk, Boolean> mergedQuirks = new EnumMap<>(HardwareQuirk.class);

        for (HardwareProfile profile : matched) {
            matchedIds.add(profile.id());
            for (Map.Entry<String, Object> opt : profile.options().entrySet()) {
                mergedOptions.put(opt.getKey(),
                        new ResolvedHardwarePreset.OptionOverride(opt.getValue(), profile.force(), profile.id()));
            }
            mergedQuirks.putAll(profile.quirks());
        }

        return new ResolvedHardwarePreset(matchedIds, mergedOptions, mergedQuirks);
    }
}

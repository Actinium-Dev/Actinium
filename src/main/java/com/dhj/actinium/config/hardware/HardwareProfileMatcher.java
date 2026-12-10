package com.dhj.actinium.config.hardware;

import com.gtnewhorizons.angelica.glsm.hardware.HardwareSnapshot;

import java.util.List;

/**
 * Evaluates a list of {@link HardwareProfile} rules against a {@link HardwareSnapshot} and merges
 * all matching entries in priority order.
 */
public interface HardwareProfileMatcher {
    /** Resolves all matching enabled profiles into a single {@link ResolvedHardwarePreset}. */
    ResolvedHardwarePreset match(HardwareSnapshot snapshot, List<HardwareProfile> profiles);
}

package com.dhj.actinium.config.hardware;

import com.gtnewhorizons.angelica.glsm.hardware.HardwareSnapshot;
import dhj.embeddedt.embeddium.impl.gui.SodiumGameOptions;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.List;

/**
 * Startup coordinator that runs hardware discovery, loads the layered unified
 * {@code actinium-hardware.json5} manifest, resolves matching profiles, and applies runtime
 * option and driver quirk overrides in memory.
 */
public final class HardwarePresetBootstrap {
    private static final Logger LOGGER = LogManager.getLogger("ActiniumHardwareConfig");

    private static volatile HardwareSnapshot lastSnapshot;
    private static volatile ResolvedHardwarePreset lastPreset = ResolvedHardwarePreset.empty();

    private HardwarePresetBootstrap() {
    }

    /** Executes hardware discovery and applies matching presets to {@code options} in memory. */
    public static ResolvedHardwarePreset initialize(SodiumGameOptions options) {
        return initialize(options,
                new HardwareDiscoveryImpl(),
                new HardwareProfileCatalogImpl(),
                new HardwareProfileMatcherImpl(),
                new HardwareOptionApplicatorImpl());
    }

    /** Testable overload allowing explicit discovery, catalog, matcher, and applicator instances. */
    public static ResolvedHardwarePreset initialize(SodiumGameOptions options,
                                                    HardwareDiscovery discovery,
                                                    HardwareProfileCatalog catalog,
                                                    HardwareProfileMatcher matcher,
                                                    HardwareOptionApplicator applicator) {
        HardwareSnapshot snapshot = discovery.discover();
        lastSnapshot = snapshot;

        List<HardwareProfile> profiles = catalog.load();
        ResolvedHardwarePreset preset = matcher.match(snapshot, profiles);
        lastPreset = preset;

        List<String> appliedOptions = applicator.apply(options, preset);
        LOGGER.info("Hardware discovery: {}", snapshot.describe());
        if (preset.isEmpty()) {
            LOGGER.info("Hardware profiles: none matched ({} loaded)", profiles.size());
        } else {
            LOGGER.info("Hardware profiles matched: {} (applied options={}, quirks={})",
                    preset.matchedProfileIds(), appliedOptions, preset.quirks());
        }
        return preset;
    }

    /** Returns the most recently discovered {@link HardwareSnapshot}, or {@code null} before init. */
    public static HardwareSnapshot lastSnapshot() {
        return lastSnapshot;
    }

    /** Returns the most recently resolved {@link ResolvedHardwarePreset}. */
    public static ResolvedHardwarePreset lastPreset() {
        return lastPreset;
    }
}

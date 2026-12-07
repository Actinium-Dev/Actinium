package com.dhj.actinium.config.hardware;

import com.gtnewhorizons.angelica.glsm.hardware.HardwareSnapshot;

/**
 * Probes the active host platform, graphics backend, OpenGL identity strings, and rendering
 * capabilities into a {@link HardwareSnapshot} and publishes it to GLSM.
 */
public interface HardwareDiscovery {
    /** Probes the current runtime environment and returns the resulting {@link HardwareSnapshot}. */
    HardwareSnapshot discover();
}

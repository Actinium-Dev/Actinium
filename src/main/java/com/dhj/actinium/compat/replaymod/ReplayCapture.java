package com.dhj.actinium.compat.replaymod;

import com.gtnewhorizons.angelica.rendering.GlintClock;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;

/** Render-thread state only. The optional mixins publish flags without retaining ReplayMod objects. */
public final class ReplayCapture {
    /** Marker for the local player during playback, including spectator cameras. */
    public interface Camera {}

    private static boolean blend;
    private static boolean capturingWorld;
    private static boolean omnidirectional;

    private ReplayCapture() {}

    public static void setExportingBlend(boolean active) {
        blend = active;
    }

    public static boolean exportingBlend() {
        return blend;
    }

    /** The vanilla force-loading hook cannot drain Actinium's terrain builder. */
    public static boolean needsImmediateTerrain() {
        return capturingWorld || blend;
    }

    /** Blend records each particle, and panoramas rotate each billboard towards the capture origin. */
    public static boolean needsParticleCallbacks() {
        return blend || omnidirectional;
    }

    /** Immediate playback draws use ReplayMod's clock. An export has one clock for all item and armor passes. */
    public static long glintTime(Object player, Operation<Long> original) {
        return !capturingWorld && player instanceof Camera ? original.call() : GlintClock.millis();
    }

    public static void renderWorld(boolean panorama, long startTime, float partialTicks, long finishTime,
                                   Operation<Void> original) {
        long previousTime = GlintClock.millis();
        boolean previousWorld = capturingWorld;
        boolean previousPanorama = omnidirectional;
        capturingWorld = true;
        omnidirectional = panorama;
        try {
            // ReplayMod adds the selected timeline or output-frame offset to its nanosecond origin.
            GlintClock.beginFrame((finishTime - startTime) / 1_000_000L);
            original.call(partialTicks, finishTime);
        } finally {
            omnidirectional = previousPanorama;
            capturingWorld = previousWorld;
            GlintClock.beginFrame(previousTime);
        }
    }
}

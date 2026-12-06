package com.gtnewhorizons.angelica.debugger.shader;

import com.gtnewhorizons.angelica.glsm.debug.PbrDiagnostics;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import org.apache.logging.log4j.Level;

/** Formats PBR lifecycle events while retaining every enabled occurrence. */
public final class PbrDiagnosticsImpl implements PbrDiagnostics {
    private final BooleanSupplier enabled;
    private final DiagnosticOutput output;

    public PbrDiagnosticsImpl(BooleanSupplier enabled, DiagnosticOutput output) {
        this.enabled = Objects.requireNonNull(enabled);
        this.output = Objects.requireNonNull(output);
    }

    @Override public boolean isEnabled() { return enabled.getAsBoolean(); }

    @Override
    public void spriteLoaded(String type, String location, int width, int height, int frames, int metadataFrames) {
        if (!isEnabled()) return;
        output.log(Level.INFO, "pbr-sprite-loaded type={} location={} size={}x{} frames={} metadata={}", null,
            type, location, width, height, frames, metadataFrames < 0 ? "none" : metadataFrames);
    }

    @Override
    public void textureLoaded(String type, String location) {
        if (isEnabled()) output.log(Level.INFO, "pbr-texture-loaded type={} location={}", null, type, location);
    }

    @Override
    public void spriteMissing(String type, String location, String reason) {
        if (isEnabled()) output.log(Level.DEBUG, "pbr-sprite-missing type={} location={} reason={}", null, type, location, reason);
    }

    @Override
    public void spriteFailed(String type, String location, Throwable failure) {
        if (isEnabled()) output.log(Level.WARN, "pbr-sprite-failed type={} location={}", failure, type, location);
    }

    @Override
    public void atlasUploaded(String type, String location, int width, int height, int mipLevel, int sprites, int animated) {
        if (!isEnabled()) return;
        output.log(Level.INFO, "pbr-atlas-uploaded type={} id={} size={}x{} mipLevel={} sprites={} animatedSprites={}",
            null, type, location, width, height, mipLevel, sprites, animated);
    }

    @Override
    public void atlasClosed(String type, String location) {
        if (isEnabled()) output.log(Level.INFO, "pbr-atlas-closed type={} id={}", null, type, location);
    }
}

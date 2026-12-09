package com.gtnewhorizons.angelica.debugger.shader;

import com.gtnewhorizons.angelica.glsm.debug.PbrDiagnostics;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureContext;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureEvidence;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureScope;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureStackSite;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderCapture;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderSubject;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/** Associates PBR lifecycle evidence with resource subjects in the manual capture session. */
public final class PbrDiagnosticsImpl implements PbrDiagnostics {
    private final RenderCapture capture;

    public PbrDiagnosticsImpl(RenderCapture capture) {
        this.capture = Objects.requireNonNull(capture);
    }

    @Override public boolean isEnabled() { return capture.accepts(CaptureEvidence.RESOURCES); }

    @Override
    public void spriteLoaded(String type, String location, int width, int height, int frames, int metadataFrames) {
        emit(type, location, "pbr_sprite_loaded", () -> Map.of("width", width, "height", height,
            "frames", frames, "metadataFrames", metadataFrames));
    }

    @Override
    public void textureLoaded(String type, String location) {
        emit(type, location, "pbr_texture_loaded", Map::of);
    }

    @Override
    public void spriteMissing(String type, String location, String reason) {
        emit(type, location, "pbr_sprite_missing", () -> Map.of("reason", reason));
    }

    @Override
    public void spriteFailed(String type, String location, Throwable failure) {
        emit(type, location, "pbr_sprite_failed", () -> {
            StringWriter stack = new StringWriter();
            failure.printStackTrace(new PrintWriter(stack));
            return Map.of("exception", failure.getClass().getName(), "exceptionStack", stack.toString());
        });
    }

    @Override
    public void atlasUploaded(String type, String location, int width, int height, int mipLevel, int sprites, int animated) {
        emit(type, location, "pbr_atlas_uploaded", () -> Map.of("width", width, "height", height,
            "mipLevel", mipLevel, "sprites", sprites, "animatedSprites", animated));
    }

    @Override
    public void atlasClosed(String type, String location) {
        emit(type, location, "pbr_atlas_closed", Map::of);
    }

    private void emit(String type, String location, String event, Supplier<Map<String, ?>> data) {
        if (!isEnabled()) return;
        CaptureContext parent = capture.context();
        try (CaptureScope ignored = capture.open(new RenderSubject(RenderSubject.Kind.RESOURCE,
                Map.of("name", location, "type", type)), event, parent == null ? 0 : parent.graphicsContextId(), false)) {
            if (capture.wants(CaptureEvidence.RESOURCES)) {
                capture.event(CaptureEvidence.RESOURCES, event, data.get(), CaptureStackSite.DETECTION);
            }
        }
    }
}

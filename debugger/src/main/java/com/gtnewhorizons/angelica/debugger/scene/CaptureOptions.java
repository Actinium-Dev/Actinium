package com.gtnewhorizons.angelica.debugger.scene;

import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureEvidence;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureFilter;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderSubject;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Freezes selection and evidence costs for one requested recording. */
public record CaptureOptions(boolean enabled, CaptureFilter filter, Set<CaptureEvidence> evidence) {
    public CaptureOptions {
        Objects.requireNonNull(filter);
        evidence = Set.copyOf(evidence);
    }

    /** Leaves hooks disabled until the user enables capture in video settings. */
    public static CaptureOptions disabled() {
        return new CaptureOptions(false, new CaptureFilter(RenderSubject.Kind.ANY, Map.of()), Set.of());
    }
}

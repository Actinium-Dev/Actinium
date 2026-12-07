package com.gtnewhorizons.angelica.glsm.debug.capture;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import java.util.Map;

/** Records observed GLSM mutations at their execution sites without querying the driver. */
public final class CaptureChanges {
    private CaptureChanges() {}

    /** Retains cached before values independently of the requested driver state. */
    public static void integer(String field, int before, int after) {
        if (!RenderCaptures.wants(CaptureEvidence.STATE_CHANGES)) return;
        event(field, before, after, Map.of());
    }

    /** Associates an indexed binding change with its texture target and unit. */
    public static void texture(int unit, int target, int before, int after) {
        if (!RenderCaptures.wants(CaptureEvidence.STATE_CHANGES)) return;
        event("texture_binding", before, after, Map.of("unit", unit, "target", target));
    }

    /** Records a multi-component mutation whose values were copied before the setter executed. */
    public static void values(String field, Object before, Object after) {
        if (!RenderCaptures.wants(CaptureEvidence.STATE_CHANGES)) return;
        event(field, before, after, Map.of());
    }

    /** Captures capability writes, including emulated fixed-function state. */
    public static void capability(int capability, boolean before, boolean after, boolean driverApplied) {
        if (!RenderCaptures.wants(CaptureEvidence.STATE_CHANGES)) return;
        event("capability", before, after, Map.of("capability", capability, "driverApplied", driverApplied));
    }

    private static void event(String field, Object before, Object after, Map<String, ?> indices) {
        RenderCaptures.event(CaptureEvidence.STATE_CHANGES, "state_change", Map.of(
            "field", field, "before", before, "after", after,
            "source", "glsm", "beforeSource", "cached",
            "cacheEnabled", GLStateManager.isCachingEnabled() && !GLStateManager.BYPASS_CACHE,
            "indices", indices,
            "observedContextId", RenderCaptures.graphicsContext(GLStateManager.getBoundContextToken())), CaptureStackSite.CHANGE);
    }
}

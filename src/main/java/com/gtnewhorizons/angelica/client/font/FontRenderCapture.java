package com.gtnewhorizons.angelica.client.font;

import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureEvidence;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureStackSite;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderCaptures;
import java.util.Map;
import java.util.function.Supplier;

/** Associates font decisions and resource evidence with the selected manual capture. */
public final class FontRenderCapture {
    private FontRenderCapture() {}

    /** Checks selection before collecting font or driver data. */
    public static boolean enabled() {
        return RenderCaptures.wants(CaptureEvidence.STATE);
    }

    /** Reports evidence failures through the session without interrupting font drawing. */
    public static void event(String type, Supplier<Map<String, ?>> values) {
        if (!enabled()) return;
        try {
            RenderCaptures.event(CaptureEvidence.STATE, type, values.get(), CaptureStackSite.DETECTION);
        } catch (RuntimeException failure) {
            RenderCaptures.failed(failure);
        }
    }

    /** Records the fixed-function color used for a splash renderer's zero-color input. */
    public static void color(boolean splash, int currentColor, int outputColor) {
        event("font_color", () -> Map.of("splash", splash, "currentColor", currentColor, "outputColor", outputColor));
    }
}

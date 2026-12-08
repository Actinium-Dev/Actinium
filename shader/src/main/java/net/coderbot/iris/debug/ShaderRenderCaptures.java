package net.coderbot.iris.debug;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureEvidence;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureResources;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureScope;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureStackSite;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderCaptures;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderSubject;
import java.util.Map;

/** Supplies shader-owned pass names and program choices to the optional capture receiver. */
public final class ShaderRenderCaptures {
    private ShaderRenderCaptures() {}

    /** Restores the parent operation when a shader pass finishes or throws. */
    public static CaptureScope pass(String name, String stage, boolean view) {
        if (!RenderCaptures.isActive()) return CaptureScope.INACTIVE;
        long context = BackendManager.RENDER_BACKEND.hasContextOnThread()
            ? RenderCaptures.graphicsContext(GLStateManager.getBoundContextToken()) : 0;
        return RenderCaptures.open(new RenderSubject(RenderSubject.Kind.PASS, Map.of("name", name)), stage, context, view);
    }

    /** Associates the chosen program and output attachments with their enclosing pass. */
    public static void program(String kind, int program, int... drawBuffers) {
        if (!RenderCaptures.wants(CaptureEvidence.RESOURCES)) return;
        RenderCaptures.event(CaptureEvidence.RESOURCES, "shader_program", Map.of(
            "kind", kind, "program", program, "resourceId", CaptureResources.reference("program", program),
            "drawBuffers", drawBuffers.clone()), CaptureStackSite.DETECTION);
    }
}

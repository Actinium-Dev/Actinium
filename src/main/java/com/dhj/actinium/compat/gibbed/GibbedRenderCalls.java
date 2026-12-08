package com.dhj.actinium.compat.gibbed;

import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureEvidence;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureStackSite;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderCaptures;
import fonnymunkey.gibbed.util.IModelRenderer;
import java.util.Map;
import net.minecraft.client.model.ModelRenderer;

/** Selects the available Gibbed model path and records it in the active entity operation. */
public final class GibbedRenderCalls {
    private GibbedRenderCalls() {}

    /** Preserves Gibbed's singular-part behavior when the Actinium model extension is absent. */
    public static void single(IModelRenderer renderer, float scale) {
        if (renderer instanceof ActiniumModelRenderer model) {
            record("single-immediate", renderer);
            model.actinium$renderGibbedSingleModelPart(scale);
        } else {
            record("single-fallback", renderer);
            renderer.gibbed$renderSingular(scale);
        }
    }

    /** Includes child parts through the model extension or the original renderer. */
    public static void full(ModelRenderer renderer, float scale) {
        if (renderer instanceof ActiniumModelRenderer model) {
            record("full-immediate", renderer);
            model.actinium$renderGibbedModel(scale);
        } else {
            record("full-fallback", renderer);
            renderer.render(scale);
        }
    }

    private static void record(String path, Object renderer) {
        RenderCaptures.event(CaptureEvidence.STATE, "gibbed_render_path", () -> Map.of(
            "path", path, "renderer", renderer.getClass().getName()), CaptureStackSite.DETECTION);
    }
}

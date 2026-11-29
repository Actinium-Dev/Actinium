package com.dhj.actinium.mixin.features.tesr;

import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.rendering.tesr.BatchEligibility;
import com.gtnewhorizons.angelica.rendering.tesr.ModelPartBatcher;
import net.minecraft.client.model.ModelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Intercepts part draws after vanilla has applied the parent and local pose.
 */
@Mixin(value = ModelRenderer.class, priority = 1500)
public abstract class MixinModelRenderer {

    @Redirect(
        method = {"render", "renderWithRotation"},
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GlStateManager;callList(I)V")
    )
    private void actinium$batchPart(int list, float scale) {
        if (!ModelPartBatcher.isBatchingActive()
            || !ModelPartBatcher.partDraw((ModelRenderer) (Object) this, scale, null)) {
            final long drawsBefore = GLSMDraws.drawCalls;
            GLSMDraws.glCallList(list);
            BatchEligibility.onPartFallback(drawsBefore, GLSMDraws.drawCalls);
        }
    }
}

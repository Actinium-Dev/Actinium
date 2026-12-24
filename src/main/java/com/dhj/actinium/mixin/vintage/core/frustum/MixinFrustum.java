package com.dhj.actinium.mixin.vintage.core.frustum;

import net.minecraft.client.renderer.culling.ClippingHelper;
import net.minecraft.client.renderer.culling.Frustum;
import dhj.embeddedt.embeddium.impl.render.viewport.Viewport;
import dhj.embeddedt.embeddium.impl.render.viewport.ViewportProvider;
import org.spongepowered.asm.mixin.*;
import com.dhj.actinium.render.frustum.IClippingHelper;
import com.dhj.actinium.render.frustum.ClippingHelperState;
import com.dhj.actinium.render.RenderWorldRecursionGuard;
import dhj.embeddedt.embeddium.api.shader.ShaderProviderHolder;
import net.minecraft.client.renderer.culling.ICamera;
import net.minecraft.util.math.AxisAlignedBB;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Frustum.class)
public class MixinFrustum implements ViewportProvider {
    @Shadow
    @Final
    private ClippingHelper clippingHelper;

    @Shadow
    private double x, y, z;

    @Overwrite
    public boolean isBoxInFrustum(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        return ClippingHelperState.isBoxInFrustum(((IClippingHelper) clippingHelper).celeritas$getJomlFrustum(),
            this.x, this.y, this.z, minX, minY, minZ, maxX, maxY, maxZ);
    }

    @Inject(method = "isBoundingBoxInFrustum", at = @At("HEAD"), cancellable = true)
    private void actinium$acceptMainViewGeometry(AxisAlignedBB box, CallbackInfoReturnable<Boolean> cir) {
        if (RenderWorldRecursionGuard.bypassesFrustumCulling((ICamera) (Object) this) && !ShaderProviderHolder.isShadowPass()) {
            cir.setReturnValue(true);
        }
    }

    @Override
    public Viewport sodium$createViewport() {
        return ((IClippingHelper) clippingHelper).celeritas$createViewport(this.x, this.y, this.z);
    }
}

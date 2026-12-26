package com.dhj.actinium.mixin.mod.betterportals;

import com.dhj.actinium.render.ActiveRenderInfoState;
import com.dhj.actinium.render.RenderWorldRecursionGuard;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

@Pseudo
@Mixin(targets = "de.johni0702.minecraft.view.impl.client.render.ViewRenderPlan", remap = false)
public abstract class MixinViewRenderPlan {
    @WrapMethod(method = "renderDeps(F)V")
    private void actinium$markPortalSubviews(float partialTicks, Operation<Void> original) {
        try (var vanilla = RenderWorldRecursionGuard.tracksTerrain() ? ActiveRenderInfoState.save() : null) {
            RenderWorldRecursionGuard.renderPortalSubviews(() -> original.call(partialTicks));
        }
    }
}

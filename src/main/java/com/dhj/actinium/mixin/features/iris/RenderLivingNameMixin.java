package com.dhj.actinium.mixin.features.iris;

import com.dhj.actinium.render.RenderWorldRecursionGuard;
import com.dhj.actinium.render.entity.EntityNames;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.renderer.culling.ICamera;
import net.minecraft.client.renderer.entity.RenderLiving;
import net.minecraft.client.renderer.entity.RenderLivingBase;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.entity.EntityLiving;
import net.minecraft.util.math.AxisAlignedBB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(RenderLiving.class)
public abstract class RenderLivingNameMixin<T extends EntityLiving> extends RenderLivingBase<T> {
    protected RenderLivingNameMixin(RenderManager manager, ModelBase model, float shadowSize) {
        super(manager, model, shadowSize);
    }

    @WrapOperation(
        method = "shouldRender(Lnet/minecraft/entity/EntityLiving;Lnet/minecraft/client/renderer/culling/ICamera;DDD)Z",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/culling/ICamera;isBoundingBoxInFrustum(Lnet/minecraft/util/math/AxisAlignedBB;)Z")
    )
    private boolean actinium$testLeashHolderFrustum(ICamera camera, AxisAlignedBB box, Operation<Boolean> original) {
        return RenderWorldRecursionGuard.testWithFrustumCulling(camera, () -> original.call(camera, box));
    }

    /**
     * @author Actinium
     * @reason Reject ineligible nameplates before querying teams and visibility.
     */
    @Overwrite
    protected boolean canRenderName(T entity) {
        return EntityNames.hasNameplateCandidate(entity, renderManager.pointedEntity) && super.canRenderName(entity);
    }
}

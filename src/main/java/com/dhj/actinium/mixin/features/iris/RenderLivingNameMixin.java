package com.dhj.actinium.mixin.features.iris;

import com.dhj.actinium.render.entity.EntityNames;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.renderer.entity.RenderLiving;
import net.minecraft.client.renderer.entity.RenderLivingBase;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.entity.EntityLiving;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;

@Mixin(RenderLiving.class)
public abstract class RenderLivingNameMixin<T extends EntityLiving> extends RenderLivingBase<T> {
    protected RenderLivingNameMixin(RenderManager manager, ModelBase model, float shadowSize) {
        super(manager, model, shadowSize);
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

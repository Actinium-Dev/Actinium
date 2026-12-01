package com.dhj.actinium.mixin.features.iris;

import com.dhj.actinium.mixinterface.features.iris.RenderManagerBoundsAccess;
import com.dhj.actinium.mixinterface.features.iris.RenderManagerRendererAccess;
import com.dhj.actinium.render.entity.EntityRendererSelection;
import com.gtnewhorizons.angelica.rendering.tesr.EntityRenderCalls;
import net.minecraft.client.renderer.entity.Render;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Dynamic;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.gen.Invoker;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(RenderManager.class)
public abstract class RenderManagerIrisMixin implements RenderManagerBoundsAccess, RenderManagerRendererAccess {
    @Shadow private boolean renderOutlines;

    @Unique
    private final EntityRendererSelection actinium$rendererSelection = EntityRendererSelection.create();

    @Override
    public EntityRendererSelection actinium$rendererSelection() {
        return actinium$rendererSelection;
    }

    @Override
    public boolean actinium$isRenderingOutlines() {
        return renderOutlines;
    }

    @Dynamic("LagGoggles moves the original renderer calls into laggoggles_trueRender")
    @Redirect(method = {"shouldRender", "isRenderMultipass", "renderMultipass(Lnet/minecraft/entity/Entity;F)V",
        "renderEntity(Lnet/minecraft/entity/Entity;DDDFFZ)V", "laggoggles_trueRender"},
        at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/entity/RenderManager;getEntityRenderObject(Lnet/minecraft/entity/Entity;)Lnet/minecraft/client/renderer/entity/Render;"))
    private Render<Entity> actinium$useSelectedRenderer(RenderManager manager, Entity entity) {
        return actinium$rendererSelection.resolve(manager, entity);
    }

    @Invoker("renderDebugBoundingBox")
    public abstract void actinium$renderDebugBoundingBox(Entity entity, double x, double y, double z,
                                                         float yaw, float partialTicks);

    @Dynamic("LagGoggles moves the original renderer calls into laggoggles_trueRender")
    @Redirect(method = {"renderEntity(Lnet/minecraft/entity/Entity;DDDFFZ)V", "laggoggles_trueRender"},
        at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/entity/Render;doRender(Lnet/minecraft/entity/Entity;DDDFF)V"))
    private void actinium$renderEntity(Render<Entity> renderer, Entity entity, double x, double y, double z,
                                       float entityYaw, float partialTicks) {
        EntityRenderCalls.renderEntity(renderer, entity, x, y, z, entityYaw, partialTicks, renderOutlines);
    }

    @Dynamic("LagGoggles moves the original renderer calls into laggoggles_trueRender")
    @Redirect(method = {"renderEntity(Lnet/minecraft/entity/Entity;DDDFFZ)V", "laggoggles_trueRender"},
        at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/entity/Render;doRenderShadowAndFire(Lnet/minecraft/entity/Entity;DDDFF)V"))
    private void actinium$renderEffects(Render<Entity> renderer, Entity entityIn, double x, double y, double z,
                                        float yaw, float partialTicks) {
        EntityRenderCalls.renderEffects(renderer, entityIn, x, y, z, yaw, partialTicks, renderOutlines);
    }

    @Dynamic("LagGoggles moves the original renderer calls into laggoggles_trueRender")
    @Redirect(method = {"renderEntity(Lnet/minecraft/entity/Entity;DDDFFZ)V", "laggoggles_trueRender"},
        at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/entity/RenderManager;renderDebugBoundingBox(Lnet/minecraft/entity/Entity;DDDFF)V"))
    private void actinium$renderBounds(RenderManager manager, Entity entityIn, double x, double y, double z,
                                       float entityYaw, float partialTicks) {
        EntityRenderCalls.renderBounds(manager, entityIn, x, y, z, entityYaw, partialTicks, renderOutlines);
    }

    @Redirect(method = "renderMultipass(Lnet/minecraft/entity/Entity;F)V", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/entity/Render;renderMultipass(Lnet/minecraft/entity/Entity;DDDFF)V"))
    private void actinium$renderMultipass(Render<Entity> renderer, Entity entityIn, double x, double y, double z,
                                          float entityYaw, float partialTicks) {
        EntityRenderCalls.renderMultipass(renderer, entityIn, x, y, z, entityYaw, partialTicks);
    }
}

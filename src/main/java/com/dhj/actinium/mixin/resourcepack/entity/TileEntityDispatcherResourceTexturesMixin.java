package com.dhj.actinium.mixin.resourcepack.entity;

import com.dhj.actinium.resourcepack.cem.CemRenderContext;
import com.dhj.actinium.resourcepack.cem.ResourcePackModels;
import com.dhj.actinium.resourcepack.entity.ResourcePackEntities;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.tileentity.TileEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(TileEntityRendererDispatcher.class)
public abstract class TileEntityDispatcherResourceTexturesMixin {
    @Inject(method = "getRenderer(Ljava/lang/Class;)Lnet/minecraft/client/renderer/tileentity/TileEntitySpecialRenderer;", at = @At("HEAD"))
    private void actinium$refreshModels(Class<? extends TileEntity> type,
                                        CallbackInfoReturnable<TileEntitySpecialRenderer<?>> cir) {
        ResourcePackModels.refresh();
    }

    @WrapMethod(method = "render(Lnet/minecraft/tileentity/TileEntity;DDDFIF)V")
    private void actinium$blockEntityTextures(TileEntity tile, double x, double y, double z, float tick,
                                              int destroyStage, float alpha, Operation<Void> original) {
        try (var scope = ResourcePackEntities.enter(tile, destroyStage);
             var models = CemRenderContext.enter(null, tick)) {
            original.call(tile, x, y, z, tick, destroyStage, alpha);
        }
    }
}

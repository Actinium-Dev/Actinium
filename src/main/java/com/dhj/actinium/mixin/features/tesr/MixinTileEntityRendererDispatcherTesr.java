package com.dhj.actinium.mixin.features.tesr;

import com.gtnewhorizons.angelica.rendering.tesr.ShadowFastTesr;
import com.gtnewhorizons.angelica.rendering.tesr.TileEntityRenderCalls;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.tileentity.TileEntity;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Hands every tile entity renderer call to the TESR batch brackets. */
@Mixin(TileEntityRendererDispatcher.class)
public abstract class MixinTileEntityRendererDispatcherTesr {

    @ModifyExpressionValue(method = "render(Lnet/minecraft/tileentity/TileEntity;DDDFIF)V",
        at = @At(value = "FIELD", target = "Lnet/minecraft/client/renderer/tileentity/TileEntityRendererDispatcher;drawingBatch:Z", remap = false, opcode = Opcodes.GETFIELD),
        require = 1, allow = 1)
    private boolean actinium$selectShadowFastRenderer(boolean drawingBatch) {
        return drawingBatch || ShadowFastTesr.active();
    }

    @Redirect(
        method = "render(Lnet/minecraft/tileentity/TileEntity;DDDFIF)V",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/tileentity/TileEntitySpecialRenderer;render(Lnet/minecraft/tileentity/TileEntity;DDDFIF)V"
        )
    )
    private void actinium$renderTesrBatched(TileEntitySpecialRenderer<TileEntity> renderer, TileEntity te,
                                            double x, double y, double z, float partialTicks, int destroyStage,
                                            float alpha) {
        TileEntityRenderCalls.render(renderer, te, x, y, z, partialTicks, destroyStage, alpha);
    }

    @Redirect(
        method = "render(Lnet/minecraft/tileentity/TileEntity;DDDFIF)V",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/tileentity/TileEntitySpecialRenderer;renderTileEntityFast(Lnet/minecraft/tileentity/TileEntity;DDDFIFLnet/minecraft/client/renderer/BufferBuilder;)V", remap = false)
    )
    private void actinium$recordFastTesr(TileEntitySpecialRenderer<TileEntity> renderer, TileEntity te,
                                         double x, double y, double z, float partialTicks, int destroyStage,
                                         float partial, BufferBuilder buffer) {
        TileEntityRenderCalls.renderFast((TileEntityRendererDispatcher) (Object) this, renderer, te,
            x, y, z, partialTicks, destroyStage, partial, buffer);
    }
}

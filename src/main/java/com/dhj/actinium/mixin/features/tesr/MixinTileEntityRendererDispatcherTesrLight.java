package com.dhj.actinium.mixin.features.tesr;

import com.dhj.actinium.render.dynamiclights.DynamicLights;
import com.gtnewhorizons.angelica.rendering.tesr.TesrLightCache;
import com.gtnewhorizons.angelica.rendering.tesr.TileEntityLight;
import net.irisshaders.iris.api.v0.IrisApi;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = TileEntityRendererDispatcher.class, priority = 900)
public abstract class MixinTileEntityRendererDispatcherTesrLight {

    @Redirect(
        method = "render(Lnet/minecraft/tileentity/TileEntity;FI)V",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;getCombinedLight(Lnet/minecraft/util/math/BlockPos;I)I")
    )
    private int actinium$tesrLight(World world, BlockPos pos, int lightValue) {
        int combined = TesrLightCache.get(world, pos, lightValue);
        return TileEntityLight.packedLight(world, pos, combined, lightValue, IrisApi.getInstance().isShaderPackInUse(),
                DynamicLights.snapshot(world));
    }

    @Inject(method = "setWorld", at = @At("HEAD"))
    private void actinium$dropTesrLightmapCache(World worldIn, CallbackInfo ci) {
        TesrLightCache.clear();
    }
}

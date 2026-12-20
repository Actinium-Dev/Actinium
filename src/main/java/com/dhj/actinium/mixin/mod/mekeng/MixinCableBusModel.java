package com.dhj.actinium.mixin.mod.mekeng;

import com.dhj.actinium.compat.mekeng.GasPartModel;
import net.minecraft.client.Minecraft;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.common.ForgeModContainer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Pseudo
@Mixin(targets = "appeng.client.render.cablebus.CableBusModel", remap = false)
abstract class MixinCableBusModel {
    // Change only the Forge lookup. AE2 must still index the baked part by the original gas id.
    @ModifyArg(
        method = "tryLoadPartModel(Lnet/minecraft/util/ResourceLocation;)Lnet/minecraftforge/client/model/IModel;",
        at = @At(value = "INVOKE", target = "Lnet/minecraftforge/client/model/ModelLoaderRegistry;getModel(Lnet/minecraft/util/ResourceLocation;)Lnet/minecraftforge/client/model/IModel;"),
        index = 0, require = 0, expect = 0, allow = 1
    )
    private ResourceLocation actinium$resolveGasIndicator(ResourceLocation id) {
        if (!ForgeModContainer.forgeLightPipelineEnabled || !"mekeng".equals(id.getNamespace())) return id;
        return GasPartModel.resolve(id, Minecraft.getMinecraft().getResourceManager());
    }
}

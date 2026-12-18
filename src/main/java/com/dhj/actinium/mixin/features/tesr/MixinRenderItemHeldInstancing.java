package com.dhj.actinium.mixin.features.tesr;

import com.dhj.actinium.mixinterface.features.tesr.CustomHeldItemRenderer;
import com.dhj.actinium.mixinterface.features.tesr.ItemRenderCalls;
import com.dhj.actinium.resourcepack.item.ItemPackRendering;
import com.gtnewhorizons.angelica.rendering.items.DroppedItemInstancer;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.RenderItem;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms.TransformType;
import net.minecraft.client.renderer.color.ItemColors;
import net.minecraft.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;

@Mixin(RenderItem.class)
public abstract class MixinRenderItemHeldInstancing implements ItemRenderCalls {
    @Invoker("renderItem")
    public abstract void actinium$renderItem(ItemStack stack, IBakedModel model);

    @Invoker("renderQuads")
    public abstract void actinium$renderQuads(BufferBuilder buffer, List<BakedQuad> quads, int color, ItemStack stack);

    @Accessor("itemColors")
    public abstract ItemColors actinium$itemColors();

    // WhimCraft redirects this call to its drawable API. Only consume draws owned by the instancer.
    @WrapWithCondition(method = "renderItemModel", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/RenderItem;renderItem(Lnet/minecraft/item/ItemStack;Lnet/minecraft/client/renderer/block/model/IBakedModel;)V"),
        require = 1, allow = 1)
    private boolean actinium$instanceHeldItem(RenderItem renderer, ItemStack stack, IBakedModel model,
                                              @Local(argsOnly = true) TransformType transform) {
        if (stack.getItem() instanceof CustomHeldItemRenderer || ItemPackRendering.requiresImmediate(stack, model)) return true;
        DroppedItemInstancer.renderHeldItem((ItemRenderCalls) renderer, stack, model, transform);
        return false;
    }
}

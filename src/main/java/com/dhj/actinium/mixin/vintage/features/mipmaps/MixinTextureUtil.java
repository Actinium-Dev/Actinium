package com.dhj.actinium.mixin.vintage.features.mipmaps;

import com.dhj.actinium.runtime.ActiniumRuntime;
import com.dhj.actinium.texture.ImagePixels;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dhj.embeddedt.embeddium.impl.texture.MipmapGeneration;
import dhj.embeddedt.embeddium.impl.texture.MipmapStrategy;
import net.minecraft.client.renderer.texture.TextureUtil;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.awt.image.BufferedImage;

@Mixin(value = TextureUtil.class, priority = 900)
public class MixinTextureUtil {
    @ModifyConstant(method = "uploadTextureImageSubImpl", constant = @Constant(intValue = 4194304))
    private static int actinium$limitUploadPixels(int capacity, BufferedImage image, int x, int y, boolean blur, boolean clamp) {
        return ImagePixels.uploadLimit(capacity, image.getWidth(), image.getHeight());
    }

    // Outlands uses ImagePixels.of and arraycopy instead of the vanilla getRGB call.
    @WrapOperation(method = "uploadTextureImageSubImpl", require = 0, expect = 0, at = @At(value = "INVOKE",
            target = "Ljava/awt/image/BufferedImage;getRGB(IIII[III)[I", remap = false))
    private static int[] actinium$readImageRows(BufferedImage image, int x, int y, int width, int height,
                                               int[] pixels, int offset, int stride, Operation<int[]> original) {
        return ImagePixels.read(image, x, y, width, height, pixels, offset, stride)
                ? pixels : original.call(image, x, y, width, height, pixels, offset, stride);
    }

    @Inject(method = "blendColors", at = @At("HEAD"), cancellable = true)
    private static void actinium$blendColors(int one, int two, int three, int four, boolean checkAlpha,
                                             CallbackInfoReturnable<Integer> cir) {
        if (ActiniumRuntime.options().quality.mipmapGeneration == MipmapGeneration.CELERITAS) {
            cir.setReturnValue(MipmapStrategy.blend(one, two, three, four));
        }
    }
}

package com.dhj.actinium.mixin.vintage.features.mipmaps;

import com.dhj.actinium.runtime.ActiniumRuntime;
import com.dhj.actinium.texture.SpriteExtension;
import com.dhj.actinium.texture.SpriteMipPixels;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dhj.embeddedt.embeddium.impl.render.chunk.sprite.SpriteTransparencyLevel;
import net.coderbot.iris.texture.mipmap.CustomMipmapGenerator;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

@Mixin(TextureAtlasSprite.class)
public abstract class MixinTextureAtlasSprite implements SpriteExtension, SpriteTransparencyLevel.Holder {
    @Shadow
    protected List<int[][]> framesTextureData;

    @Shadow
    @Final
    private String iconName;

    @Shadow
    protected int width;

    @Unique
    private SpriteMipPixels.Preparation actinium$mipmaps;

    @Inject(method = "generateMipmaps", at = @At("HEAD"))
    private void actinium$prepareMipmaps(int mipLevel, CallbackInfo ci) {
        if (this.framesTextureData == null) {
            return;
        }
        this.actinium$mipmaps = SpriteMipPixels.prepare(this.framesTextureData, this.iconName, this.width,
                mipLevel > 0 && !(this instanceof CustomMipmapGenerator.Provider),
                ActiniumRuntime.options().quality.mipmapGeneration);
    }

    @WrapOperation(method = "generateMipmaps",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/texture/TextureUtil;generateMipmapData(II[[I)[[I"))
    private int[][] actinium$generateMipmaps(int levels, int width, int[][] frame, Operation<int[][]> original) {
        int[][] generated = this.actinium$mipmaps.generate(frame, width, levels);
        return generated != null ? generated : original.call(levels, width, frame);
    }

    @Override
    public SpriteTransparencyLevel embeddium$getTransparencyLevel() {
        return this.actinium$mipmaps == null ? SpriteTransparencyLevel.TRANSLUCENT : this.actinium$mipmaps.transparency();
    }
}

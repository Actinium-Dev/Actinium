package com.dhj.actinium.mixin.vintage.features.mipmaps;

import com.dhj.actinium.texture.SpriteExtension;
import com.dhj.actinium.texture.SpriteMipPixels;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dhj.embeddedt.embeddium.impl.render.chunk.sprite.SpriteTransparencyLevel;
import dhj.embeddedt.embeddium.impl.texture.MipmapStrategy;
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
    private SpriteTransparencyLevel embeddium$transparencyLevel = SpriteTransparencyLevel.TRANSLUCENT;

    @Unique
    private MipmapStrategy actinium$mipmapStrategy = MipmapStrategy.DEFAULT;

    @Inject(method = "generateMipmaps", at = @At("HEAD"))
    private void actinium$prepareMipmaps(int mipLevel, CallbackInfo ci) {
        if (this.framesTextureData == null) {
            return;
        }
        var preparation = SpriteMipPixels.prepare(this.framesTextureData, this.iconName, this.width,
                mipLevel > 0 && !(this instanceof CustomMipmapGenerator.Provider));
        this.embeddium$transparencyLevel = preparation.transparency();
        this.actinium$mipmapStrategy = preparation.strategy();
    }

    @WrapOperation(method = "generateMipmaps",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/texture/TextureUtil;generateMipmapData(II[[I)[[I"))
    private int[][] actinium$generateMipmaps(int levels, int width, int[][] frame, Operation<int[][]> original) {
        int[][] foliageMips = this.actinium$mipmapStrategy.generate(frame, width, levels);
        return foliageMips != null ? foliageMips : original.call(levels, width, frame);
    }

    @Override
    public SpriteTransparencyLevel embeddium$getTransparencyLevel() {
        return this.embeddium$transparencyLevel;
    }
}

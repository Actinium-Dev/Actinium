package com.dhj.actinium.mixin.resourcepack;

import com.dhj.actinium.resourcepack.ctm.TerrainPackRules;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.renderer.BlockModelShapes;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(BlockModelShapes.class)
abstract class MixinCtmParticleTexture {
    @ModifyExpressionValue(method = "getTexture", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/block/model/IBakedModel;getParticleTexture()Lnet/minecraft/client/renderer/texture/TextureAtlasSprite;"))
    private TextureAtlasSprite actinium$particleTile(TextureAtlasSprite sprite) {
        return TerrainPackRules.particleSprite(sprite);
    }
}

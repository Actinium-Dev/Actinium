package com.dhj.actinium.mixin.vintage.features.textures;

import com.dhj.actinium.texture.PBRAnimationMarks;
import com.dhj.actinium.texture.SpriteExtension;
import com.gtnewhorizons.angelica.api.terrain.TerrainRendering;
import com.gtnewhorizons.angelica.mixins.interfaces.IPatchedTextureAtlasSprite;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.coderbot.iris.texture.SpriteAnimationDryRun;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(TextureAtlasSprite.class)
public abstract class MixinTextureAtlasSprite implements SpriteExtension, IPatchedTextureAtlasSprite {
    @Unique private boolean celeritas$isActive;
    @Unique private long actinium$deferredTicks;

    @Shadow
    public abstract void updateAnimation();

    @Inject(method = { "resetSprite", "initSprite" }, at = @At("HEAD"))
    private void actinium$resetAnimation(CallbackInfo ci) {
        actinium$deferredTicks = 0;
        celeritas$isActive = false;
    }

    @Override
    public void celeritas$markActive() {
        this.celeritas$isActive = true;
        TerrainRendering.recordSprite((TextureAtlasSprite) (Object) this);
    }

    @Override
    public boolean celeritas$shouldUpdate() {
        if (this.celeritas$isActive) {
            this.celeritas$isActive = false;
            return true;
        } else {
            return false;
        }
    }

    @Override
    public void angelica$markNeedsAnimationUpdate() {
        this.celeritas$markActive();
    }

    @Override
    public boolean angelica$needsAnimationUpdate() {
        if (this.celeritas$isActive) {
            this.celeritas$isActive = false;
            PBRAnimationMarks.markFromBaseSprite((TextureAtlasSprite) (Object) this);
            return true;
        }
        return false;
    }

    @Override
    public void angelica$unmarkNeedsAnimationUpdate() {
        this.celeritas$isActive = false;
    }

    @Override
    public boolean angelica$tickAnimation(boolean onlyVisible) {
        if (onlyVisible && !angelica$needsAnimationUpdate()) {
            actinium$deferredTicks++;
            return false;
        }
        angelica$flushDryRunTicks();
        updateAnimation();
        return true;
    }

    @Override
    public void angelica$flushDryRunTicks() {
        if (actinium$deferredTicks != 0) {
            SpriteAnimationDryRun.advance((TextureAtlasSprite) (Object) this, actinium$deferredTicks);
            actinium$deferredTicks = 0;
        }
    }

    @ModifyReturnValue(method = { "getMinU", "getInterpolatedU" }, at = @At("RETURN"))
    private float markActiveWhenGettingCoords(float original) {
        this.celeritas$markActive();
        return original;
    }
}

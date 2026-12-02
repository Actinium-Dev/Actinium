package com.dhj.actinium.mixin.vintage.fontrenderer;

import com.dhj.actinium.compat.dragoncore.DragonCoreFontBatching;
import com.dhj.actinium.compat.dragoncore.DragonCoreFontSession;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.util.ResourceLocation;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(FontRenderer.class)
public abstract class MixinDragonCoreGlyphCapture {
    @Shadow @Final private TextureManager renderEngine;
    @Shadow @Final protected ResourceLocation locationFontTexture;
    @Shadow private boolean underlineStyle;
    @Shadow private boolean strikethroughStyle;

    @WrapOperation(method = {"renderDefaultChar(IZ)F", "renderUnicodeChar(CZ)F"},
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GlStateManager;glBegin(I)V"), require = 2)
    private void actinium$captureGlyphBegin(int mode, Operation<Void> original) {
        DragonCoreFontSession session = DragonCoreFontBatching.current();
        if (session == null || !session.beginPrimitive(this, mode)) original.call(mode);
    }

    @WrapOperation(method = {"renderDefaultChar(IZ)F", "renderUnicodeChar(CZ)F"},
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GlStateManager;glTexCoord2f(FF)V"), require = 8)
    private void actinium$captureGlyphTexCoord(float u, float v, Operation<Void> original) {
        DragonCoreFontSession session = DragonCoreFontBatching.current();
        if (session == null || !session.texCoord(u, v)) original.call(u, v);
    }

    @WrapOperation(method = {"renderDefaultChar(IZ)F", "renderUnicodeChar(CZ)F"},
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GlStateManager;glVertex3f(FFF)V"), require = 8)
    private void actinium$captureGlyphVertex(float x, float y, float z, Operation<Void> original) {
        DragonCoreFontSession session = DragonCoreFontBatching.current();
        if (session == null || !session.vertex(x, y, z)) original.call(x, y, z);
    }

    @WrapOperation(method = {"renderDefaultChar(IZ)F", "renderUnicodeChar(CZ)F"},
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GlStateManager;glEnd()V"), require = 2)
    private void actinium$captureGlyphEnd(Operation<Void> original) {
        DragonCoreFontSession session = DragonCoreFontBatching.current();
        if (session == null || !session.endPrimitive()) original.call();
    }

    @WrapMethod(method = "bindTexture(Lnet/minecraft/util/ResourceLocation;)V")
    private void actinium$guardGlyphTextureLoad(ResourceLocation location, Operation<Void> original) {
        DragonCoreFontSession session = DragonCoreFontBatching.current();
        if (session == null || !session.isActive(this) || DragonCoreFontBatching.canBindWithoutDrain(renderEngine, location, locationFontTexture)) {
            original.call(location);
            return;
        }
        session.suspend();
        try {
            original.call(location);
        } finally {
            session.resume();
        }
    }

    @WrapMethod(method = "doDraw(F)V", remap = false)
    private void actinium$guardGlyphDecorations(float advance, Operation<Void> original) {
        DragonCoreFontSession session = DragonCoreFontBatching.current();
        if (session == null || !session.isActive(this) || (!underlineStyle && !strikethroughStyle)) {
            original.call(advance);
            return;
        }
        session.suspend();
        try {
            original.call(advance);
        } finally {
            session.resume();
        }
    }
}

package com.dhj.actinium.mixin.mod.dragoncore;

import com.dhj.actinium.compat.dragoncore.DragonCoreFontBatching;
import com.dhj.actinium.compat.dragoncore.DragonCoreFontSession;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;

@Pseudo
@Mixin(targets = "eos.moe.dragoncore.bt", remap = false)
public abstract class MixinDragonCoreFontRenderer {
    @WrapMethod(method = {"func_78255_a(Ljava/lang/String;Z)V", "renderStringAtPos(Ljava/lang/String;Z)V"})
    private void actinium$batchNativeFontGeometry(String text, boolean shadow, Operation<Void> original) {
        DragonCoreFontSession session = DragonCoreFontBatching.enter(this);
        try {
            original.call(text, shadow);
        } finally {
            session.leave();
        }
    }

    @WrapOperation(method = {"func_78255_a(Ljava/lang/String;Z)V", "renderStringAtPos(Ljava/lang/String;Z)V"},
        at = {
            @At(value = "INVOKE", target = "Leos/moe/dragoncore/bt;func_181559_a(CZ)F"),
            @At(value = "INVOKE", target = "Leos/moe/dragoncore/bt;renderChar(CZ)F")
        }, require = 2)
    private float actinium$captureNativeGlyph(@Coerce Object renderer, char character, boolean italic, Operation<Float> original) {
        DragonCoreFontSession session = DragonCoreFontBatching.current();
        session.enterGlyph(renderer, true);
        try {
            return original.call(renderer, character, italic);
        } finally {
            session.leaveGlyph();
        }
    }

    @WrapOperation(method = {"func_78255_a(Ljava/lang/String;Z)V", "renderStringAtPos(Ljava/lang/String;Z)V"},
        at = @At(value = "INVOKE", target = "Leos/moe/dragoncore/gw;ALLATORIxDEMO(Ljava/lang/String;)V"), require = 2)
    private void actinium$drainBeforeIconTextureLookup(String location, Operation<Void> original) {
        DragonCoreFontSession session = DragonCoreFontBatching.current();
        session.suspend();
        try {
            original.call(location);
        } finally {
            session.resume();
        }
    }

    @WrapOperation(method = {"func_78255_a(Ljava/lang/String;Z)V", "renderStringAtPos(Ljava/lang/String;Z)V"},
        at = @At(value = "INVOKE", target = "Leos/moe/dragoncore/io;ALLATORIxDEMO(FFFFFFFF)V"), require = 2)
    private void actinium$captureNativeIcon(float x, float y, float u, float v, float width, float height,
                                          float textureWidth, float textureHeight, Operation<Void> original) {
        DragonCoreFontSession session = DragonCoreFontBatching.current();
        if (session.icon(this, x, y, u, v, width, height, textureWidth, textureHeight)) return;
        session.suspend();
        try {
            original.call(x, y, u, v, width, height, textureWidth, textureHeight);
        } finally {
            session.resume();
        }
    }
}

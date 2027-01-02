package com.dhj.actinium.mixin.mod.dh;

import com.dhj.actinium.compat.dh.DhRecordTextures;
import com.seibel.distanthorizons.common.render.openGl.glObject.buffer.GLBuffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = GLBuffer.class, remap = false)
public abstract class MixinGLBuffer {
    @Inject(method = "destroyBufferIdNow", at = @At("HEAD"))
    private static void actinium$releaseRecords(int id, String reason, CallbackInfo ci) {
        DhRecordTextures.release(id);
    }
}

package com.dhj.actinium.mixin.mod.dh;

import com.dhj.actinium.compat.dh.DhRecordTextures;
import com.seibel.distanthorizons.common.render.openGl.terrain.GlDhTerrainShaderProgram;
import com.seibel.distanthorizons.lwjgl.ILWJGLService;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = GlDhTerrainShaderProgram.class, remap = false)
public abstract class MixinGlDhTerrainShaderProgram {
    @Unique private int actinium$boundBuffer;

    @ModifyArg(method = "render", at = @At(value = "INVOKE",
        target = "Lcom/seibel/distanthorizons/api/interfaces/override/rendering/IDhApiShaderProgram;bindVertexBuffer(I)V"))
    private int actinium$trackBuffer(int buffer) {
        actinium$boundBuffer = buffer;
        return buffer;
    }

    @Redirect(method = "render", at = @At(value = "INVOKE",
        target = "Lcom/seibel/distanthorizons/lwjgl/ILWJGLService;glBindTexture(II)V"))
    private void actinium$bindRecords(ILWJGLService gl, int target, int texture) {
        DhRecordTextures.bind(target, texture);
    }

    @Redirect(method = "render", at = @At(value = "INVOKE",
        target = "Lcom/seibel/distanthorizons/lwjgl/ILWJGLService;glDrawElements(IIII)V"))
    private void actinium$drawRecords(ILWJGLService gl, int mode, int count, int type, int indices) {
        DhRecordTextures.draw(gl, mode, count, type, indices, actinium$boundBuffer);
    }

    @Inject(method = "render", at = @At("RETURN"))
    private void actinium$endPass(CallbackInfo ci) {
        DhRecordTextures.endPass();
    }
}

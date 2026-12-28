package com.dhj.actinium.mixin.mod.ctm;

import com.dhj.actinium.compat.ctm.CtmTextureCoordinates;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.renderer.vertex.VertexFormat;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import team.chisel.ctm.client.util.Quad;

import java.util.List;

@Mixin(value = Quad.Builder.class, remap = false)
public abstract class MixinQuadBuilder {
    @Shadow
    public abstract VertexFormat getVertexFormat();

    // CTM reads positions first, then one list containing every UV channel in vertex order.
    @ModifyExpressionValue(method = "build", at = @At(value = "INVOKE",
            target = "Lcom/google/common/collect/ListMultimap;get(Ljava/lang/Object;)Ljava/util/List;", ordinal = 1),
            require = 1, allow = 1, remap = false)
    private List<float[]> actinium$readSpriteCoordinates(List<float[]> rows) {
        return CtmTextureCoordinates.spriteRows(getVertexFormat(), rows);
    }
}

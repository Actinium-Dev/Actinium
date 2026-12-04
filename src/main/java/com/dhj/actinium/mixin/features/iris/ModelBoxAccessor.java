package com.dhj.actinium.mixin.features.iris;

import com.dhj.actinium.mixinterface.features.iris.ModelBoxAccess;
import net.minecraft.client.model.ModelBox;
import net.minecraft.client.model.TexturedQuad;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ModelBox.class)
public interface ModelBoxAccessor extends ModelBoxAccess {
    @Accessor("quadList")
    TexturedQuad[] actinium$getQuadList();
}

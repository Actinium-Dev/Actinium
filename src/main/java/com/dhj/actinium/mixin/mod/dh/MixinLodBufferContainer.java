package com.dhj.actinium.mixin.mod.dh;

import com.dhj.actinium.compat.dh.DhRecordTextures;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.seibel.distanthorizons.api.interfaces.render.renderDef.AbstractDhApiRenderDefinition;
import com.seibel.distanthorizons.api.interfaces.render.renderDef.objects.IDhApiVertexBufferWrapper;
import com.seibel.distanthorizons.core.dataObjects.render.bufferBuilding.LodBufferContainer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.nio.ByteBuffer;
import java.util.ArrayList;

@Mixin(value = LodBufferContainer.class, remap = false)
public abstract class MixinLodBufferContainer {
    @WrapOperation(method = "lambda$tryMakeAndUploadBuffersAsync$1", require = 3,
        at = @At(value = "INVOKE", target = "Lcom/seibel/distanthorizons/core/dataObjects/render/bufferBuilding/LodBufferContainer;createBufferWrappers(Lcom/seibel/distanthorizons/api/interfaces/render/renderDef/AbstractDhApiRenderDefinition;[Lcom/seibel/distanthorizons/api/interfaces/render/renderDef/objects/IDhApiVertexBufferWrapper;Ljava/util/ArrayList;)V"))
    private static void actinium$markSections(AbstractDhApiRenderDefinition definition, IDhApiVertexBufferWrapper[] wrappers,
                                              ArrayList<ByteBuffer> data, Operation<Void> original,
                                              @Local(argsOnly = true) LodBufferContainer container) {
        original.call(definition, wrappers, data);
        DhRecordTextures.markSections(definition, wrappers, container.pos);
    }
}

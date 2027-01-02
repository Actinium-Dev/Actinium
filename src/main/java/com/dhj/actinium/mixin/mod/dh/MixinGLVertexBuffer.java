package com.dhj.actinium.mixin.mod.dh;

import com.dhj.actinium.compat.dh.DhRecordTextures;
import com.dhj.actinium.compat.dh.mixinterface.DhRecordSource;
import com.seibel.distanthorizons.common.render.openGl.glObject.buffer.GLVertexBuffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.nio.ByteBuffer;

@Mixin(value = GLVertexBuffer.class, remap = false)
public abstract class MixinGLVertexBuffer implements DhRecordSource {
    @Shadow private int recordTextureId;
    @Unique private long actinium$recordSection;

    @Override
    public void actinium$setRecordSection(long pos) {
        actinium$recordSection = pos;
    }

    // DH has assigned the VBO id but has not yet registered a privately owned texture.
    @Inject(method = "uploadRecordTexture", cancellable = true, at = @At(value = "INVOKE",
        target = "Ljava/util/concurrent/ConcurrentHashMap;get(Ljava/lang/Object;)Ljava/lang/Object;"))
    private void actinium$uploadRecords(ByteBuffer data, CallbackInfo ci) {
        if (actinium$recordSection == 0 || !data.hasRemaining()) return;
        recordTextureId = DhRecordTextures.upload(((GLVertexBuffer) (Object) this).getId(), actinium$recordSection, data,
            DhRecordTextures.needsChunking(data.remaining()));
        ci.cancel();
    }
}

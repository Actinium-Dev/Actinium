package com.dhj.actinium.mixin.features.tesr;

import com.dhj.actinium.mixinterface.features.tesr.EntityBatchEligibilityAccess;
import com.gtnewhorizons.angelica.rendering.tesr.BatchEligibility;
import net.minecraft.client.renderer.entity.Render;
import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(Entity.class)
public abstract class MixinEntityBatchEligibility implements EntityBatchEligibilityAccess {
    @Unique
    private Render<?> actinium$batchRenderer;
    @Unique
    private byte actinium$batchState;

    @Override
    public byte actinium$batchState(Render<?> renderer) {
        return this.actinium$batchRenderer == renderer ? this.actinium$batchState : BatchEligibility.UNKNOWN;
    }

    @Override
    public void actinium$setBatchState(Render<?> renderer, byte state) {
        this.actinium$batchRenderer = renderer;
        this.actinium$batchState = state;
    }
}

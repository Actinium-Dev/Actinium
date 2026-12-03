package com.dhj.actinium.mixin.vintage.core;

import com.dhj.actinium.mixinterface.features.events.EventBusAccess;
import net.minecraftforge.fml.common.eventhandler.EventBus;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = EventBus.class, remap = false)
public abstract class MixinEventBusAccess implements EventBusAccess {
    @Override
    @Accessor("busID")
    public abstract int actinium$getBusId();

    @Override
    @Accessor("shutdown")
    public abstract boolean actinium$isShutdown();
}

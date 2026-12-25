package com.dhj.actinium.api.client;

import net.minecraftforge.fml.common.eventhandler.Event;

public final class LightmapUpdateEvent extends Event {
    private final int[] colors;
    private final float partialTicks;
    private final float torchFlicker;
    private final float bossTint;

    public LightmapUpdateEvent(int[] colors, float partialTicks, float torchFlicker, float bossTint) {
        this.colors = colors;
        this.partialTicks = partialTicks;
        this.torchFlicker = torchFlicker;
        this.bossTint = bossTint;
    }

    public int[] getColors() {
        return colors;
    }

    public float getPartialTicks() {
        return partialTicks;
    }

    public float getTorchFlicker() {
        return torchFlicker;
    }

    public float getBossTint() {
        return bossTint;
    }
}

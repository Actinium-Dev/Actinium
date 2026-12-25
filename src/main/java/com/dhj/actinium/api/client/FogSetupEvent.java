package com.dhj.actinium.api.client;

import net.minecraftforge.fml.common.eventhandler.Event;

public final class FogSetupEvent extends Event {
    private final int fogMode;
    private final float partialTicks;
    private final float farPlaneDistance;

    public FogSetupEvent(int fogMode, float partialTicks, float farPlaneDistance) {
        this.fogMode = fogMode;
        this.partialTicks = partialTicks;
        this.farPlaneDistance = farPlaneDistance;
    }

    public int getFogMode() {
        return fogMode;
    }

    public float getPartialTicks() {
        return partialTicks;
    }

    public float getFarPlaneDistance() {
        return farPlaneDistance;
    }
}

package com.dhj.actinium.api.render.upscaling;

/** Reason the render thread is closing an upscaling session. */
public enum CloseReason {
    DEACTIVATED,
    REPLACED,
    UNREGISTERED,
    UNSUPPORTED,
    FAILED,
    /** The original GL context is gone. Discard its object names without issuing GL deletion calls. */
    DEVICE_LOST,
    SHUTDOWN,
    /** The client is leaving its world. The selected provider can open a new session for the next world. */
    WORLD_CHANGE
}

package com.dhj.actinium.api.render.upscaling;

/** Conditions that invalidate the previous successful temporal frame. */
public enum HistoryResetReason {
    FIRST_FRAME,
    WORLD_CHANGE,
    CAMERA_CHANGE,
    RESIZE,
    SHADER_RELOAD,
    TELEPORT,
    INTERRUPTED
}

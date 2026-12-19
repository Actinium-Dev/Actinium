package com.dhj.actinium.api.render.upscaling;

/** Owns a registered provider until the addon closes the handle. */
public interface Registration extends AutoCloseable {
    /** Unregisters the provider and requests closure of its session. Safe to call repeatedly. */
    @Override
    void close();
}

package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.interop.OpenGlFrame;
import com.dhj.actinium.api.render.world.RenderSize;
import com.dhj.actinium.api.render.world.WorldRenderTarget;
import net.minecraft.client.shader.Framebuffer;

import java.util.function.Consumer;

/** Gives the frame scheduler ownership of the world target lifecycle. */
interface WorldFrameTargets {
    /** Acquires the input attachments for the current native output. */
    void begin(Framebuffer main, RenderSize input);

    /** Returns the framebuffer that the world renderer draws into. */
    Framebuffer target();

    /** Describes the borrowed scene textures. */
    WorldRenderTarget source();

    /** Describes the native color output. */
    WorldRenderTarget output();

    /** Returns the current world and native GL targets, including the unmodified world depth. */
    OpenGlFrame openGl();

    /** Provides the scene to the addon and restores native rendering state. */
    void present(Consumer<OpenGlFrame> callback);

    /** Copies native-size scene color when only frame generation is active. */
    void copyColor();

    /** Ends the frame without presenting it. */
    void abort();

    /** Releases attachments owned by the current GL context. */
    void close();
}

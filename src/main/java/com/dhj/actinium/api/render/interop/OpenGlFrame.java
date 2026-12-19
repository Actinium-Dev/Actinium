package com.dhj.actinium.api.render.interop;

/**
 * Borrowed OpenGL names valid only in the current world callback. The source textures are read-only.
 * Only the upscaler may write the output. It must complete the color texture or framebuffer before returning.
 * The addon owns its programs and intermediate resources. It must preserve the borrowed textures and framebuffer.
 * The source depth texture contains raw OpenGL window depth. A name of zero means no depth texture.
 * Change ordinary GL state such as framebuffer, viewport, program, texture and blend/depth state through
 * Actinium's GLSM-tracked calls. Restore any state changed outside GLSM and any untracked state, including
 * image and shader storage buffer bindings, even if the callback fails. Issue the memory barriers required
 * to make output color writes visible to subsequent rendering before returning.
 */
public record OpenGlFrame(int sourceColorTexture, int sourceDepthTexture, int outputColorTexture,
                          int outputFramebuffer) {
}

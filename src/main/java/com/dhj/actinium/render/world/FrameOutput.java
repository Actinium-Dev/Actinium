package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.world.RenderSize;

/** Owns a separate presentation surface for the lifetime of a frame generation session. */
interface FrameOutput extends AutoCloseable {
    /** Submits the next native-sized image. An expired surface returns false before switching back to GL. */
    boolean present(int texture, RenderSize size);

    /** Reveals the original window when the display loop reuses a background or skips generation. */
    void hide();

    /** Releases the swapchain before the addon can destroy its device. */
    @Override
    void close();
}

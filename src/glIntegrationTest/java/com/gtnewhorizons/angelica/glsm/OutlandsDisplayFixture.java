package com.gtnewhorizons.angelica.glsm;

import org.junit.jupiter.api.BeforeAll;
import org.lwjgl.opengl.Display;
import top.outlands.foundation.boot.MainThreadExecutor;

import java.util.concurrent.CompletableFuture;

/** Display's static initializer queries SDL through the Foundation event loop on the window thread. */
abstract class OutlandsDisplayFixture extends GLStateManagerIntegrationFixture {
    @BeforeAll
    static void initializeDisplay() {
        CompletableFuture.runAsync(Display::getDrawable,
            task -> MainThreadExecutor.start("GLSM test client", task)).join();
    }
}

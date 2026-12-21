package com.gtnewhorizons.angelica.sdlgpu;

import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import com.gtnewhorizons.angelica.lwjgl3.Lwjgl3GLRenderBackend;
import com.gtnewhorizons.angelica.sdlgpu.device.SDLDrawable;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.SharedDrawable;

import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SDLGPUDisplayBridgeTest {
    @Test
    void outlandsBackendsIdentifyDrawablesByTheContextUsedAtDestruction() throws Exception {
        SDLDrawable display = new SDLDrawable();
        SharedDrawable shared = new SharedDrawable(display);
        Object opaque = new Object();

        for (RenderBackend backend : new RenderBackend[] {new Lwjgl3GLRenderBackend(), new SDLGPURenderBackend()}) {
            assertSame(display.getContext(), backend.contextIdentity(display));
            assertSame(shared.getContext(), backend.contextIdentity(shared));
            assertSame(shared.getContext(), backend.contextIdentity(shared.getContext()));
            assertSame(opaque, backend.contextIdentity(opaque));
        }
    }

    @Test
    void sharedDrawableRetainsAnIndependentTokenAndTheSdlSource() throws Exception {
        SDLDrawable display = new SDLDrawable();
        SharedDrawable first = new SharedDrawable(display);
        SharedDrawable nested = new SharedDrawable(first);

        assertSame(display, first.getSharingDrawable());
        assertSame(first, nested.getSharingDrawable());
        assertNotSame(display.getContext(), first.getContext());
        assertNotSame(first.getContext(), nested.getContext());
        assertTrue(SDLGPUDisplayBridge.isSdlSharedDrawable(first));
        assertTrue(SDLGPUDisplayBridge.isSdlSharedDrawable(nested));
    }
}

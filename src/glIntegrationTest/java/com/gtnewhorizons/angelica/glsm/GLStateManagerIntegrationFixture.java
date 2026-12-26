package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizon.gtnhlib.client.renderer.ClientRenderThread;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormat;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormatElement;
import com.gtnewhorizons.angelica.glsm.backend.WindowBackends;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMInitConfig;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import net.minecraft.launchwrapper.Launch;
import net.minecraft.launchwrapper.LaunchClassLoader;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.GL;
import top.outlands.foundation.boot.MainThreadExecutor;

import java.net.URL;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.sdl.SDLError.SDL_GetError;
import static org.lwjgl.sdl.SDLInit.SDL_INIT_VIDEO;
import static org.lwjgl.sdl.SDLInit.SDL_Init;
import static org.lwjgl.sdl.SDLInit.SDL_Quit;
import static org.lwjgl.sdl.SDLVideo.SDL_CreateWindow;
import static org.lwjgl.sdl.SDLVideo.SDL_DestroyWindow;
import static org.lwjgl.sdl.SDLVideo.SDL_GL_CONTEXT_MAJOR_VERSION;
import static org.lwjgl.sdl.SDLVideo.SDL_GL_CONTEXT_MINOR_VERSION;
import static org.lwjgl.sdl.SDLVideo.SDL_GL_CONTEXT_PROFILE_CORE;
import static org.lwjgl.sdl.SDLVideo.SDL_GL_CONTEXT_PROFILE_MASK;
import static org.lwjgl.sdl.SDLVideo.SDL_GL_CreateContext;
import static org.lwjgl.sdl.SDLVideo.SDL_GL_DestroyContext;
import static org.lwjgl.sdl.SDLVideo.SDL_GL_MakeCurrent;
import static org.lwjgl.sdl.SDLVideo.SDL_GL_ResetAttributes;
import static org.lwjgl.sdl.SDLVideo.SDL_GL_SetAttribute;
import static org.lwjgl.sdl.SDLVideo.SDL_WINDOW_HIDDEN;
import static org.lwjgl.sdl.SDLVideo.SDL_WINDOW_OPENGL;

public abstract class GLStateManagerIntegrationFixture {
    protected static final int WINDOW_WIDTH = 64;
    protected static final int WINDOW_HEIGHT = 64;

    protected static long window;
    protected static long context;

    /**
     * Installs the host config the streaming upload paths read. Subclasses outside this package cannot reach
     * {@code GLStateManager.applyInitConfig}, which stays package-private.
     */
    protected static void installDefaultGlsmConfig() {
        GLStateManager.applyInitConfig(GLSMInitConfig.builder().build());
    }

    /** Outlands queries the desktop mode on its event thread when a drawable first reads Display. */
    public abstract static class WithDisplay extends GLStateManagerIntegrationFixture {
        @BeforeAll
        static void initializeDisplay() {
            initializeDisplaySupport();
        }
    }

    protected static void initializeDisplaySupport() {
        CompletableFuture.runAsync(Display::getDesktopDisplayMode,
            task -> MainThreadExecutor.start("GL display test", task)).join();
    }

    private static boolean formatRoutingRegistered;
    private static boolean routeFormats;

    /**
     * Routes {@code VertexFormat.setupBufferState} through GLSM generic attribute pointers. The production
     * redirector rewrites those calls; the harness has no redirector, so the compat client-array entry points
     * would reach the core-profile driver and silently leave the attribute unset.
     */
    protected static void routeVertexFormats(boolean enabled) {
        routeFormats = enabled;
        if (formatRoutingRegistered) return;
        formatRoutingRegistered = true;
        VertexFormat.registerSetupBufferStateOverride((format, offset) -> {
            if (!routeFormats) return false;
            final int stride = format.getVertexSize();
            long elementOffset = offset;
            for (VertexFormatElement element : format.getElements()) {
                final VertexFormatElement.Usage usage = element.getUsage();
                final int location = usage.getAttributeLocation(element.getIndex());
                GLSMVertexInput.glEnableVertexAttribArray(location);
                GLSMVertexInput.glVertexAttribPointer(location, element.getCount(),
                    element.getType().getGlType(), usage.isNormalized(), stride, elementOffset);
                elementOffset += element.getByteSize();
            }
            GLStateManager.getVaoManager().setVertexFlags(format.getVertexFlags());
            return true;
        });
        VertexFormat.registerClearBufferStateOverride(format -> {
            if (!routeFormats) return false;
            for (VertexFormatElement element : format.getElements()) {
                GLSMVertexInput.glDisableVertexAttribArray(element.getUsage().getAttributeLocation(element.getIndex()));
            }
            GLStateManager.getVaoManager().setVertexFlags(0);
            return true;
        });
    }

    @BeforeAll
    static void createGlContext() {
        createGlContext(false);
    }

    static void createGlContext(boolean coreProfile) {
        ClientRenderThread.bind(Thread.currentThread());
        if (Launch.blackboard == null) Launch.blackboard = new Object2ObjectOpenHashMap<>();
        Launch.blackboard.putIfAbsent("forgeLaunchArgs", new Object2ObjectOpenHashMap<String, String>());
        Launch.blackboard.putIfAbsent("fml.deobfuscatedEnvironment", false);
        if (Launch.classLoader == null) Launch.classLoader = new LaunchClassLoader(new URL[0]);
        WindowBackends.useSdl();
        assertTrue(SDL_Init(SDL_INIT_VIDEO), () -> sdlError("SDL_Init"));
        try {
            if (coreProfile) {
                assertTrue(SDL_GL_SetAttribute(SDL_GL_CONTEXT_MAJOR_VERSION, 3), () -> sdlError("GL major version"));
                assertTrue(SDL_GL_SetAttribute(SDL_GL_CONTEXT_MINOR_VERSION, 3), () -> sdlError("GL minor version"));
                assertTrue(SDL_GL_SetAttribute(SDL_GL_CONTEXT_PROFILE_MASK, SDL_GL_CONTEXT_PROFILE_CORE),
                    () -> sdlError("GL core profile"));
            }
            createWindowAndContext();
        } finally {
            if (coreProfile) SDL_GL_ResetAttributes();
        }
    }

    private static void createWindowAndContext() {
        window = SDL_CreateWindow(
            "Actinium GLSM integration", WINDOW_WIDTH, WINDOW_HEIGHT, SDL_WINDOW_OPENGL | SDL_WINDOW_HIDDEN);
        assertNotEquals(MemoryUtilities.NULL, window, () -> sdlError("SDL_CreateWindow"));
        context = SDL_GL_CreateContext(window);
        assertNotEquals(MemoryUtilities.NULL, context, () -> sdlError("SDL_GL_CreateContext"));
        assertTrue(SDL_GL_MakeCurrent(window, context), () -> sdlError("SDL_GL_MakeCurrent"));
        GL.createCapabilities();
    }

    @AfterAll
    static void destroyGlContext() {
        try {
            if (context != MemoryUtilities.NULL) {
                assertTrue(SDL_GL_DestroyContext(context), () -> sdlError("SDL_GL_DestroyContext"));
            }
        } finally {
            try {
                if (window != MemoryUtilities.NULL) {
                    SDL_DestroyWindow(window);
                }
            } finally {
                SDL_Quit();
            }
        }
    }

    private static String sdlError(String operation) {
        return operation + " failed: " + SDL_GetError();
    }
}

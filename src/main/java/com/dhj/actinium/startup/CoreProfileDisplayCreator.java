package com.dhj.actinium.startup;

import com.dhj.actinium.compat.ForgeEarlyConfigCompat;
import com.dhj.actinium.compat.lwjgl.DisplayContextBinding;
import com.dhj.actinium.debug.ActiniumStartupDebugConfig;
import com.dhj.actinium.debug.CoreProfileContextAttributes;
import com.dhj.actinium.debug.OpenGlVersion;
import com.gtnewhorizon.gtnhlib.client.renderer.ClientRenderThread;
import com.gtnewhorizons.angelica.config.GLVersionChoice;
import com.gtnewhorizons.angelica.config.SystemProperties;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.backend.BackendOptions;
import net.minecraft.util.Util;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.LWJGLException;
import org.lwjgl.opengl.ContextAttribs;
import org.lwjgl.opengl.ContextCapabilities;
import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GLContext;
import org.lwjgl.opengl.PixelFormat;

/** Creates the display selected by Minecraft's startup settings. */
public final class CoreProfileDisplayCreator {
    private static final Logger LOGGER = LogManager.getLogger("Celeritas");

    private static final int ES_MAJOR = 3;
    private static final int ES_MINOR = 2;
    private static final int REQUIRED_MAJOR = RenderSystem.MIN_CORE_VERSION / 10;
    private static final int REQUIRED_MINOR = RenderSystem.MIN_CORE_VERSION % 10;
    private static final String REQUIRED_VERSION = REQUIRED_MAJOR + "." + REQUIRED_MINOR;

    private CoreProfileDisplayCreator() {
    }

    public static void create(PixelFormat format) throws LWJGLException {
        ClientRenderThread.bind(Thread.currentThread());
        if (SdlGpuBootstrap.createDisplay(format)) return;
        final boolean launcherControlled = launcherControlsGlContext();
        final int requested = launcherControlled ? GLVersionChoice.AUTO.version() : requestedGlVersion();
        final boolean lwjglDebug = ActiniumStartupDebugConfig.enableLwjglDebug();
        if (requested == GLVersionChoice.GLES32.version()) {
            createEsDisplay(format, lwjglDebug);
            return;
        }

        ForgeEarlyConfigCompat.Snapshot original = ForgeEarlyConfigCompat.snapshot();
        Throwable creationFailure = null;
        try {
            createWithFallback(format, lwjglDebug, requested, launcherControlled);
        } catch (Throwable failure) {
            creationFailure = failure;
            throw failure;
        } finally {
            try {
                CoreProfileContextAttributes.restoreForgeEarlyCompatProfile(original.major(), original.minor(), original.debugContext());
                CoreProfileContextAttributes.persistForgeEarlyCompatProfile();
            } catch (RuntimeException | Error restoreFailure) {
                if (creationFailure == null) {
                    throw restoreFailure;
                }
                creationFailure.addSuppressed(restoreFailure);
            }
        }
    }

    /** Outlands exposes SDL context profile selection through its window lifecycle API. */
    public static boolean supportsEsProfileRequest() {
        return Display.class.getResource("/org/lwjgl/opengl/DisplayEvents.class") != null;
    }

    private static void createEsDisplay(PixelFormat format, boolean debug) throws LWJGLException {
        if (!supportsEsProfileRequest()) {
            throw new LWJGLException("OpenGL ES 3.2 requires an Outlands SDL display");
        }
        final String version;
        try {
            ContextAttribs attributes = new ContextAttribs(ES_MAJOR, ES_MINOR).withProfileES(true).withDebug(debug);
            createDisplay(format, attributes);
            version = GL11.glGetString(GL11.GL_VERSION);
        } catch (LWJGLException | RuntimeException failure) {
            throw esDisplayFailure(failure);
        }
        finishEsDisplay(version, debug);
    }

    private static void finishEsDisplay(String version, boolean debug) throws LWJGLException {
        try {
            configureEsCapabilities(version, GLContext.getCapabilities());
            LOGGER.info("Created OpenGL ES context (debug={}): {} ({})", debug, version, GL11.glGetString(GL11.GL_RENDERER));
            DisplayContextBinding.markEsDisplay();
        } catch (RuntimeException failure) {
            throw esDisplayFailure(failure);
        }
    }

    private static LWJGLException esDisplayFailure(Exception failure) {
        destroyDisplayAfterFailure();
        return new LWJGLException("Could not create OpenGL ES 3.2 context: " + failure.getMessage(), failure);
    }

    static void configureEsCapabilities(String version, ContextCapabilities caps) {
        if (!OpenGlVersion.parseEs(version).isAtLeast(ES_MAJOR, ES_MINOR)) {
            throw new IllegalStateException("Expected OpenGL ES 3.2 or newer, driver returned: " + version);
        }

        // OpenGlHelper selects multitexture, separate blending, VBOs, shaders and FBOs by desktop
        // version. ES drivers can omit unrelated desktop entry points that LWJGL checks for each version.
        caps.OpenGL13 = true;
        caps.OpenGL14 = true;
        caps.OpenGL15 = true;
        caps.OpenGL20 = true;
        caps.OpenGL21 = true;
        caps.OpenGL30 = true;
        caps.OpenGL31 = true;
    }

    private static void createWithFallback(PixelFormat format, boolean lwjglDebug, int requested, boolean launcherControlled)
        throws LWJGLException {
        int maxProbe = initialProbeVersion(requested, glVersionCeiling());
        final int maxMajor = maxProbe / 10;
        final int maxMinor = maxProbe % 10;
        Exception lastException = null;
        String lastRejection = null;

        for (int major = maxMajor; major >= REQUIRED_MAJOR; --major) {
            int startMinor = major == 4 ? maxMinor : REQUIRED_MINOR;
            int endMinor = major == REQUIRED_MAJOR ? REQUIRED_MINOR : 0;

            for (int minor = startMinor; minor >= endMinor; --minor) {
                if (major * 10 + minor > maxProbe) continue;
                // Legacy LWJGLXX reads ForgeEarlyConfig instead of ContextAttribs.
                CoreProfileContextAttributes.applyForgeEarlyCoreProfile(major, minor, lwjglDebug);
                ContextAttribs attribs = CoreProfileContextAttributes.create(major, minor, lwjglDebug);
                try {
                    createDisplay(format, attribs);
                } catch (Exception e) {
                    lastException = e;
                    LOGGER.debug(
                        "Failed to create requested OpenGL {}.{} core profile context (debug={})",
                        major,
                        minor,
                        lwjglDebug,
                        e
                    );
                    destroyDisplayAfterFailure();
                    continue;
                }

                String actualVersionString = null;
                int actualVersionPacked = -1;
                OpenGlVersion actualVersion;
                try {
                    actualVersionString = GL11.glGetString(GL11.GL_VERSION);
                    if (launcherControlled && OpenGlVersion.isEs(actualVersionString)) {
                        finishEsDisplay(actualVersionString, lwjglDebug);
                        return;
                    }
                    actualVersion = OpenGlVersion.parse(actualVersionString);
                    actualVersionPacked = actualVersion.major() * 10 + actualVersion.minor();
                    if (!actualVersion.isAtLeast(REQUIRED_MAJOR, REQUIRED_MINOR)) {
                        throw new IllegalStateException(
                            "OpenGL " + REQUIRED_VERSION + " or newer is required, but the created context reports "
                                + actualVersion.major() + '.' + actualVersion.minor()
                        );
                    }
                } catch (RuntimeException e) {
                    boolean coreProfile = !OpenGlVersion.isEs(actualVersionString) && (GL11.glGetInteger(GL32.GL_CONTEXT_PROFILE_MASK)
                        & GL32.GL_CONTEXT_CORE_PROFILE_BIT) != 0;
                    String renderer = GL11.glGetString(GL11.GL_RENDERER);
                    lastRejection = describeRejection(major, minor, actualVersionString, coreProfile, renderer);
                    lastException = createContextValidationFailure(e);
                    maxProbe = Math.min(
                        maxProbe,
                        RenderSystem.probeCapAfterRejection(major * 10 + minor, actualVersionPacked)
                    );
                    LOGGER.warn(
                        "Rejected OpenGL {}.{} core profile request with GL_VERSION={}; next probe ceiling={}",
                        major,
                        minor,
                        actualVersionString,
                        maxProbe,
                        e
                    );
                    destroyDisplayAfterFailure();
                    continue;
                }

                LOGGER.info(
                    "Created OpenGL core profile context: requested={}.{} (debug={}), actual={}.{} ({})",
                    major,
                    minor,
                    lwjglDebug,
                    actualVersion.major(),
                    actualVersion.minor(),
                    actualVersionString
                );
                return;
            }
        }

        final String failureMessage = describeFailure(lastRejection, lastException);
        LOGGER.error("FATAL: {}", failureMessage);
        throw new LWJGLException(failureMessage, lastException);
    }

    /**
     * Assembles the startup failure text. Each part is only appended when the corresponding attempt
     * recorded it, so a driver that never created a context reports its error alone.
     *
     * @param lastRejection description from {@link #describeRejection}, or null when no context was created
     * @param lastException failure from the last attempt, or null when every attempt produced a context
     */
    static String describeFailure(String lastRejection, Exception lastException) {
        final StringBuilder message = new StringBuilder(
            "Actinium requires an OpenGL " + REQUIRED_VERSION + " core profile context and could not create one."
        );
        if (lastRejection != null) {
            message.append(" Last driver answer: ").append(lastRejection).append('.');
        }
        if (lastException != null) {
            message.append(" Last error: ").append(lastException.getMessage()).append('.');
        }
        return message.append(" Update or install the GPU driver.").toString();
    }

    /**
     * Builds the driver-answer line quoted by the startup failure. It repeats the minimum version next to
     * what the driver answered, because a report below the requirement is what makes the fallback scan
     * skip versions that cannot work.
     *
     * @param driverVersion value of {@code GL_VERSION} on the created context, or null when unreadable
     */
    static String describeRejection(
        int major,
        int minor,
        String driverVersion,
        boolean coreProfile,
        String renderer
    ) {
        return "requested OpenGL " + major + '.' + minor + " core profile, driver returned \"" + driverVersion
            + "\" (core profile: " + coreProfile + ", GPU: " + renderer + "); OpenGL " + REQUIRED_VERSION
            + " core or newer is required";
    }

    private static Exception createContextValidationFailure(RuntimeException e) {
        // Keep the return type as Exception so CleanMix can still resolve the lastException frame during transformation.
        return new LWJGLException("Created context does not provide valid OpenGL " + REQUIRED_VERSION, e);
    }

    private static void createDisplay(PixelFormat format, ContextAttribs attribs) throws LWJGLException {
        Display.create(format, attribs);
        if (!Display.isCreated()) {
            throw new LWJGLException("Display.create returned without creating an OpenGL context");
        }
    }

    /** Logs cleanup errors while allowing profile fallback to continue. */
    private static void destroyDisplayAfterFailure() {
        try {
            Display.destroy();
        } catch (RuntimeException destroyFailure) {
            LOGGER.warn("Failed to destroy an unsuccessful OpenGL context", destroyFailure);
        }
    }

    /** Returns whether the launcher owns the OpenGL version setting. */
    public static boolean launcherControlsGlContext() {
        return launcherControlsGlContext(System.getenv("POJAV_RENDERER"));
    }

    static boolean launcherControlsGlContext(String launcherRenderer) {
        return launcherRenderer != null && !launcherRenderer.isEmpty();
    }

    static int initialProbeVersion(int requestedVersion, int ceiling) {
        GLVersionChoice requested = GLVersionChoice.of(requestedVersion, ceiling);
        return requested == GLVersionChoice.AUTO ? ceiling : requested.version();
    }

    /** Returns the highest core profile version the platform can request. */
    public static int glVersionCeiling() {
        return Util.getOSType() == Util.EnumOS.OSX ? 41 : 46;
    }

    /** Returns the packed JVM override, or -1 when the configuration decides the version. */
    public static int glVersionOverride() {
        return parseGlProfile(SystemProperties.GL_PROFILE.trim());
    }

    private static int requestedGlVersion() {
        final int parsed = glVersionOverride();
        if (parsed != -1) {
            return parsed;
        }
        if (!SystemProperties.GL_PROFILE.isBlank()) {
            LOGGER.warn("Ignoring unparsable {} value '{}'", SystemProperties.KEY_GL_PROFILE, SystemProperties.GL_PROFILE);
        }
        return BackendOptions.configGlVersion();
    }

    /** Only the explicit ES keyword may select the negative ES configuration value. */
    static int parseGlProfile(String raw) {
        if (raw.equalsIgnoreCase("es")) return GLVersionChoice.GLES32.version();
        final int dot = raw.indexOf('.');
        try {
            final int major = Integer.parseInt(dot < 0 ? raw : raw.substring(0, dot));
            final String minorPart = dot < 0 ? "" : raw.substring(dot + 1);
            final int minor = minorPart.isEmpty() ? 0 : Integer.parseInt(minorPart);
            if (major < 0 || minor < 0) return -1;
            return Math.addExact(Math.multiplyExact(major, 10), minor);
        } catch (NumberFormatException | ArithmeticException e) {
            return -1;
        }
    }
}

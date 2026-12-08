package com.gtnewhorizons.angelica.glsm.debug.capture;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import java.util.Map;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;

/** Associates resource lifecycle observations with the native context currently owned by this thread. */
public final class CaptureResources {
    private CaptureResources() {}

    /** Registers a newly allocated or recreated name before it can be reused by a draw. */
    public static int created(String type, int name) {
        update(type, name, CaptureResourceAction.CREATE, Map.of());
        return name;
    }

    /** Keeps deletion requests distinct from lifetime end while GL retains bound objects. */
    public static void deleted(String type, int name) {
        update(type, name, CaptureResourceAction.DELETE_REQUEST, Map.of());
    }

    /** Reports storage replacement independently of native-name allocation. */
    public static void storage(String type, int name, Map<String, ?> metadata) {
        update(type, name, CaptureResourceAction.STORAGE, metadata);
    }

    /** Creates an observed definition for resources allocated before the recording began. */
    public static long reference(String type, int name) {
        return update(type, name, CaptureResourceAction.OBSERVE, Map.of());
    }

    /** Records mutable allocation attempts using the buffer bound by the backend at submission. */
    public static void bufferData(int target, long bytes, int usage) {
        if (!RenderCaptures.isActive()) return;
        try {
            storage("buffer", BackendManager.RENDER_BACKEND.getBoundBuffer(target), Map.of(
                "api", "buffer_data", "target", target, "bytes", bytes, "usage", usage, "phase", "submitted"));
        } catch (RuntimeException failure) {
            RenderCaptures.failed(failure);
        }
    }

    /** Records immutable allocation attempts independently of sub-data writes and mapping. */
    public static void bufferStorage(int target, long bytes, int flags) {
        if (!RenderCaptures.isActive()) return;
        try {
            storage("buffer", BackendManager.RENDER_BACKEND.getBoundBuffer(target), Map.of(
                "api", "buffer_storage", "target", target, "bytes", bytes, "flags", flags, "phase", "submitted"));
        } catch (RuntimeException failure) {
            RenderCaptures.failed(failure);
        }
    }

    /** Attributes direct-state allocation to its explicit object, regardless of current bindings. */
    public static void namedBufferData(int buffer, long bytes, int usage) {
        if (!RenderCaptures.isActive()) return;
        storage("buffer", buffer, Map.of("api", "named_buffer_data", "bytes", bytes,
            "usage", usage, "phase", "submitted"));
    }

    /** Records helpers that create and allocate one buffer without exposing their internal binding strategy. */
    public static int createdBuffer(int buffer, long bytes, int usage) {
        if (RenderCaptures.isActive()) {
            created("buffer", buffer);
            storage("buffer", buffer, Map.of("api", "create_buffer_data", "bytes", bytes,
                "usage", usage, "phase", "submitted"));
        }
        return buffer;
    }

    /** Advances executable identity only after a successful link or binary load. */
    public static void programLinked(int program, String api) {
        if (!RenderCaptures.isActive()) return;
        try {
            boolean successful = BackendManager.RENDER_BACKEND.getProgrami(program, GL20.GL_LINK_STATUS) == GL11.GL_TRUE;
            if (successful) storage("program", program, Map.of("api", api, "phase", "completed"));
            if (RenderCaptures.wants(CaptureEvidence.RESOURCES)) {
                RenderCaptures.event(CaptureEvidence.RESOURCES, "program_link", Map.of(
                    "program", program, "resourceId", reference("program", program),
                    "api", api, "successful", successful), CaptureStackSite.CHANGE);
            }
        } catch (RuntimeException failure) {
            RenderCaptures.failed(failure);
        }
    }

    private static long update(String type, int name, CaptureResourceAction action, Map<String, ?> metadata) {
        if (!RenderCaptures.isActive() || name == 0) return 0;
        long context = RenderCaptures.graphicsContext(GLStateManager.getBoundContextToken());
        return RenderCaptures.resource(context, type, name, action, metadata);
    }
}

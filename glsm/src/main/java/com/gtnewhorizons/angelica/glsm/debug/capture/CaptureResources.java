package com.gtnewhorizons.angelica.glsm.debug.capture;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import java.util.Map;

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

    private static long update(String type, int name, CaptureResourceAction action, Map<String, ?> metadata) {
        if (!RenderCaptures.isActive() || name == 0) return 0;
        long context = RenderCaptures.graphicsContext(GLStateManager.getBoundContextToken());
        return RenderCaptures.resource(context, type, name, action, metadata);
    }
}

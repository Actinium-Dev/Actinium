package com.gtnewhorizons.angelica.glsm.debug.capture;

import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.texture.TextureTargets;
import java.util.LinkedHashMap;
import java.util.Map;

/** Records submitted texture allocations once, at the binding or direct-state call that performs them. */
public final class TextureAllocations {
    private TextureAllocations() {}

    /** Resolves the actual target binding, including cube faces, after an image allocation call. */
    public static void boundImage(String api, int target, int level, int format, int width, int height, int depth) {
        if (!RenderCaptures.isActive() || TextureTargets.isProxyTarget(target)) return;
        try {
            image(api, boundTexture(target), target, level, format, width, height, depth);
        } catch (RuntimeException failure) {
            RenderCaptures.failed(failure);
        }
    }

    /** Uses the explicit texture name supplied to a direct-state image allocation. */
    public static void image(String api, int texture, int target, int level, int format, int width, int height, int depth) {
        if (!RenderCaptures.isActive() || TextureTargets.isProxyTarget(target)) return;
        Map<String, Object> data = metadata(api, target, format, width, height, depth);
        data.put("level", level);
        data.put("immutable", false);
        CaptureResources.storage("texture", texture, data);
    }

    /** Resolves the binding for one immutable allocation spanning all requested mip levels. */
    public static void boundStorage(String api, int target, int levels, int format, int width, int height, int depth) {
        if (!RenderCaptures.isActive() || TextureTargets.isProxyTarget(target)) return;
        try {
            storage(api, boundTexture(target), target, levels, format, width, height, depth);
        } catch (RuntimeException failure) {
            RenderCaptures.failed(failure);
        }
    }

    /** Records explicit immutable storage; target zero means the API supplies no target. */
    public static void storage(String api, int texture, int target, int levels, int format, int width, int height, int depth) {
        if (!RenderCaptures.isActive() || TextureTargets.isProxyTarget(target)) return;
        Map<String, Object> data = metadata(api, target, format, width, height, depth);
        data.put("levels", levels);
        data.put("immutable", true);
        CaptureResources.storage("texture", texture, data);
    }

    private static int boundTexture(int target) {
        return BackendManager.RENDER_BACKEND.getInteger(TextureTargets.bindingQuery(target));
    }

    private static Map<String, Object> metadata(String api, int target, int format, int width, int height, int depth) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("api", api);
        data.put("phase", "submitted");
        if (target != 0) data.put("target", target);
        data.put("internalFormat", format);
        data.put("width", width);
        data.put("height", height);
        data.put("depth", depth);
        return data;
    }
}

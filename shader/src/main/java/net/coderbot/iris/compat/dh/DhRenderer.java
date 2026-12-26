package net.coderbot.iris.compat.dh;

import com.seibel.distanthorizons.api.DhApi;
import com.seibel.distanthorizons.api.enums.config.EDhApiDepthDirection;
import com.seibel.distanthorizons.api.enums.rendering.EDhApiTerrainVertexFormat;
import com.seibel.distanthorizons.api.interfaces.config.IDhApiConfig;
import com.seibel.distanthorizons.api.interfaces.config.IDhApiConfigValue;
import com.seibel.distanthorizons.api.interfaces.render.IDhApiRenderProxy;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiRenderParam;
import com.seibel.distanthorizons.api.objects.DhApiResult;
import com.seibel.distanthorizons.common.render.openGl.GlDhRenderApiDefinition;
import com.seibel.distanthorizons.common.render.openGl.terrain.GlBlockTextureAtlas;
import com.seibel.distanthorizons.coreapi.interfaces.dependencyInjection.IOverrideInjector;

import java.util.concurrent.CompletableFuture;

final class DhRenderer {
    static final boolean HAS_RENDER_DEFINITIONS = supportsApi(3);
    private static final String NAME = "Actinium";
    private final IDhApiRenderProxy proxy;
    private final IDhApiConfig config;
    private CompletableFuture<DhApiResult<String>> pending;
    private boolean requested;
    private boolean previousDeferred;

    DhRenderer(IDhApiRenderProxy proxy, IDhApiConfig config) {
        this.proxy = proxy;
        this.config = config;
    }

    private static boolean supportsApi(int minor) {
        return DhApi.getApiMajorVersion() > 7 || DhApi.getApiMajorVersion() == 7 && DhApi.getApiMinorVersion() >= minor;
    }

    // DH chooses the pass before firing DhApiBeforeRenderEvent and processes switches on its render thread.
    void update(boolean enabled) {
        if (pending != null && !pending.isDone()) return;
        try {
            if (pending != null) {
                var result = pending.join();
                pending = null;
                if (!result.success) throw new IllegalStateException(result.message);
            }
            if (requested == enabled) return;

            requested = enabled;
            if (enabled) {
                previousDeferred = proxy.getDeferTransparentRendering();
                applySettings();
            } else {
                restoreSettings();
            }
            if (HAS_RENDER_DEFINITIONS) {
                pending = enabled ? Definition.install(proxy) : proxy.clearRenderDefinitionOverrideAsync();
            }
        } catch (RuntimeException failure) {
            pending = null;
            requested = !requested;
            if (requested) applySettings();
            else restoreSettings();
            throw new IllegalStateException("Failed to switch DH renderer", failure);
        }
    }

    private void applySettings() {
        proxy.setDeferTransparentRendering(true);
        disable(config.graphics().fog().enableDhFog());
        disable(config.graphics().ambientOcclusion().enabled());
    }

    @SuppressWarnings("deprecation")
    private static void disable(IDhApiConfigValue<Boolean> setting) {
        boolean changed = supportsApi(2) ? setting.setValue(false, NAME) : setting.setValue(false);
        if (!changed) throw new IllegalStateException("DH rejected the shader configuration override for " + setting);
    }

    private void restoreSettings() {
        proxy.setDeferTransparentRendering(previousDeferred);
        config.graphics().fog().enableDhFog().clearValue();
        config.graphics().ambientOcclusion().enabled().clearValue();
    }

    boolean accepts(DhApiRenderParam pass, boolean enabled) {
        return requested == enabled && (!HAS_RENDER_DEFINITIONS || Definition.active(pass) == enabled);
    }

    static int blockAtlas(int whitePixel) {
        // The proxy caches the ID before DH uploads tiles and potentially replaces the texture.
        int atlas = HAS_RENDER_DEFINITIONS ? GlBlockTextureAtlas.INSTANCE.getTextureId() : 0;
        return atlas > 0 ? atlas : whitePixel;
    }

    // Only load the native OpenGL definition on DH API 7.3+, after DH has bound its mod accessors.
    private static final class Definition extends GlDhRenderApiDefinition {
        private static final Definition INSTANCE = new Definition();

        static CompletableFuture<DhApiResult<String>> install(IDhApiRenderProxy proxy) {
            return proxy.setRenderDefinitionOverrideAsync(INSTANCE, NAME);
        }

        static boolean active(DhApiRenderParam pass) {
            return pass.renderDefinition == INSTANCE;
        }

        @Override
        public String getName() {
            return NAME;
        }

        @Override
        public int getPriority() {
            return IOverrideInjector.DEFAULT_NON_CORE_OVERRIDE_PRIORITY;
        }

        @Override
        public EDhApiDepthDirection getDepthDirection() {
            return EDhApiDepthDirection.FORWARD_Z;
        }

        @Override
        public EDhApiTerrainVertexFormat getTerrainVertexFormat() {
            return EDhApiTerrainVertexFormat.POS_META_COLOR_MATERIAL_NORMAL_TEXTURE_OFFSET;
        }
    }
}

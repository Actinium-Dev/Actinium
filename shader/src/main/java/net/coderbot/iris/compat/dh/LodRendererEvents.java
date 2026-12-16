package net.coderbot.iris.compat.dh;

import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.rendering.RenderingState;
import com.seibel.distanthorizons.api.DhApi;
import com.seibel.distanthorizons.api.enums.rendering.EDhApiRenderPass;
import com.seibel.distanthorizons.api.interfaces.override.rendering.IDhApiFramebuffer;
import com.seibel.distanthorizons.api.interfaces.override.rendering.IDhApiGenericObjectShaderProgram;
import com.seibel.distanthorizons.api.interfaces.override.rendering.IDhApiShadowCullingFrustum;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiAfterColorDepthTextureCreatedEvent;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiAfterDhInitEvent;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBeforeApplyShaderRenderEvent;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBeforeBufferRenderEvent;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBeforeDeferredRenderEvent;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBeforeGenericObjectRenderEvent;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBeforeGenericRenderSetupEvent;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBeforeRenderCleanupEvent;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBeforeRenderEvent;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBeforeRenderPassEvent;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBeforeRenderSetupEvent;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBeforeTextureClearEvent;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiCancelableEventParam;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiEventParam;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiRenderParam;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiTextureCreatedParam;
import com.seibel.distanthorizons.api.objects.math.DhApiMat4f;
import net.coderbot.iris.Iris;
import net.coderbot.iris.pipeline.ShadowRenderer;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.coderbot.iris.shadows.ShadowRenderingState;
import net.coderbot.iris.uniforms.CapturedRenderingState;
import net.irisshaders.iris.api.v0.IrisApi;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

public final class LodRendererEvents {
    private static boolean eventHandlersBound;
    private static DhRenderer renderer;
    private static DHCompatInternal failedPipeline;
    private static DHCompatInternal bound;
    private static IDhApiShadowCullingFrustum shadowFrustum;
    private static boolean depthCleared;
    private static int textureWidth;
    private static int textureHeight;
    private static final Matrix4f projection = new Matrix4f();

    public static void setupEventHandlers() {
        if (eventHandlersBound) return;
        DhApi.events.bind(DhApiAfterDhInitEvent.class, new DhApiAfterDhInitEvent() {
            @Override
            public void afterDistantHorizonsInit(DhApiEventParam<Void> event) {
                renderer = new DhRenderer(DhApi.Delayed.renderProxy, DhApi.Delayed.configs);
                DHCompatInternal.dhEnabled = DHCompatInternal.hasRenderingEnabled();
                bindRenderEvents();
                Iris.loadShaderpackWhenPossible();
                Iris.logger.info("DH Iris events bound.");
            }
        });
        eventHandlersBound = true;
    }

    private static DHCompatInternal getInstance() {
        WorldRenderingPipeline pipeline = Iris.getPipelineManager().getPipelineNullable();
        DHCompatInternal instance = pipeline == null ? null : pipeline.getDHCompat().getInstance();
        return instance == null ? DHCompatInternal.SHADERLESS : instance;
    }

    static void updateRenderer() {
        if (renderer == null) return;
        DHCompatInternal instance = getInstance();
        if (instance == failedPipeline) return;
        failedPipeline = null;
        try {
            renderer.update(instance.shouldOverride && DHCompatInternal.dhEnabled);
        } catch (IllegalStateException failure) {
            failedPipeline = instance;
            Iris.logger.error("DH renderer switch failed. Reload the shader pack to retry.", failure);
        }
    }

    private static void bindRenderEvents() {
        DhApi.events.bind(DhApiBeforeRenderEvent.class, new DhApiBeforeRenderEvent() {
            @Override
            public void beforeRender(DhApiCancelableEventParam<DhApiRenderParam> event) {
                cancelUnsupportedPass(event);
            }
        });
        DhApi.events.bind(DhApiBeforeDeferredRenderEvent.class, new DhApiBeforeDeferredRenderEvent() {
            @Override
            public void beforeRender(DhApiCancelableEventParam<DhApiRenderParam> event) {
                cancelUnsupportedPass(event);
            }
        });
        DhApi.events.bind(DhApiAfterColorDepthTextureCreatedEvent.class, new DhApiAfterColorDepthTextureCreatedEvent() {
            @Override
            public void onResize(DhApiEventParam<DhApiTextureCreatedParam> event) {
                textureWidth = event.value.newWidth;
                textureHeight = event.value.newHeight;
            }
        });
        DhApi.events.bind(DhApiBeforeRenderSetupEvent.class, new DhApiBeforeRenderSetupEvent() {
            @Override
            public void beforeSetup(DhApiEventParam<DhApiRenderParam> event) {
                if (bound != null) unbind(bound);
                DHCompatInternal instance = getInstance();
                if (!instance.shouldOverride) return;

                bound = instance;
                depthCleared = false;
                boolean shadow = ShadowRenderingState.areShadowsCurrentlyBeingRendered();
                if (shadow) {
                    shadowFrustum = (IDhApiShadowCullingFrustum) ShadowRenderer.FRUSTUM;
                    DhApi.overrides.bind(IDhApiShadowCullingFrustum.class, shadowFrustum);
                }
                DhApi.overrides.bind(IDhApiFramebuffer.class, shadow ? instance.getShadowFBWrapper() : instance.getSolidFBWrapper());
                DhApi.overrides.bind(IDhApiGenericObjectShaderProgram.class, instance.getGenericShader(shadow));
            }
        });
        DhApi.events.bind(DhApiBeforeTextureClearEvent.class, new DhApiBeforeTextureClearEvent() {
            @Override
            public void beforeClear(DhApiCancelableEventParam<DhApiRenderParam> event) {
                if (bound == null) return;
                event.cancelEvent();
                // Both GlDhMetaRenderer and LodRenderer request a clear on the opaque pass.
                if (depthCleared || shadowFrustum != null || event.value.renderPass != EDhApiRenderPass.OPAQUE) return;
                var depth = DhApi.Delayed.renderProxy.getDhDepthTextureId();
                if (!depth.success) throw new IllegalStateException(depth.message);
                bound.reconnectDHTextures(depth.payload);
                bound.getSolidFB().bind();
                GLSMDepthStencilAlpha.glClearDepth(1.0);
                GLSMFramebuffer.glClear(GL11.GL_DEPTH_BUFFER_BIT);
                depthCleared = true;
            }
        });
        DhApi.events.bind(DhApiBeforeRenderPassEvent.class, new DhApiBeforeRenderPassEvent() {
            @Override
            public void beforeRender(DhApiEventParam<DhApiRenderParam> event) {
                if (bound != null) beginPass(event.value);
            }
        });
        DhApi.events.bind(DhApiBeforeBufferRenderEvent.class, new DhApiBeforeBufferRenderEvent() {
            @Override
            public void beforeRender(DhApiEventParam<EventParam> event) {
                if (bound == null) return;
                IrisLodRenderProgram program = programFor(event.value.renderPass);
                program.bind();
                program.setModelPos(event.value.modelPos);
            }
        });
        DhApi.events.bind(DhApiBeforeGenericRenderSetupEvent.class, new DhApiBeforeGenericRenderSetupEvent() {
            @Override
            public void beforeSetup(DhApiEventParam<DhApiRenderParam> event) {
                if (bound != null) {
                    (shadowFrustum == null ? bound.getGenericFB() : bound.getShadowFB()).bind();
                }
            }
        });
        DhApi.events.bind(DhApiBeforeGenericObjectRenderEvent.class, new DhApiBeforeGenericObjectRenderEvent() {
            @Override
            public void beforeRender(DhApiCancelableEventParam<EventParam> event) {
                if (bound != null && "Clouds".equalsIgnoreCase(event.value.resourceLocationPath) && bound.avoidRenderingClouds()) {
                    event.cancelEvent();
                }
            }
        });
        DhApi.events.bind(DhApiBeforeApplyShaderRenderEvent.class, new DhApiBeforeApplyShaderRenderEvent() {
            @Override
            public void beforeRender(DhApiCancelableEventParam<DhApiRenderParam> event) {
                if (bound != null) event.cancelEvent();
            }
        });
        DhApi.events.bind(DhApiBeforeRenderCleanupEvent.class, new DhApiBeforeRenderCleanupEvent() {
            @Override
            public void beforeCleanup(DhApiEventParam<DhApiRenderParam> event) {
                if (bound == null) return;
                try {
                    programFor(event.value.renderPass).unbind();
                    if (depthCleared) bound.copyTranslucents(textureWidth, textureHeight);
                } finally {
                    unbind(bound);
                }
            }
        });
    }

    private static void cancelUnsupportedPass(DhApiCancelableEventParam<DhApiRenderParam> event) {
        DHCompatInternal instance = getInstance();
        boolean shadow = ShadowRenderingState.areShadowsCurrentlyBeingRendered();
        if (instance == failedPipeline || !renderer.accepts(event.value, instance.shouldOverride)
            || (IrisApi.getInstance().isShaderPackInUse() && !instance.shouldOverride)
            || (shadow && !instance.shouldOverrideShadow)
            || (instance.shouldOverride && event.value.renderPass == EDhApiRenderPass.OPAQUE_AND_TRANSPARENT)) {
            event.cancelEvent();
        }
    }

    private static IrisLodRenderProgram programFor(EDhApiRenderPass pass) {
        if (shadowFrustum != null) return bound.getShadowShader();
        return pass == EDhApiRenderPass.TRANSPARENT ? bound.getTranslucentShader() : bound.getSolidShader();
    }

    private static void beginPass(DhApiRenderParam pass) {
        IrisLodRenderProgram program = programFor(pass.renderPass);
        program.bind();
        if (shadowFrustum != null) {
            bound.getShadowFB().bind();
            program.fillUniformData(ShadowRenderer.PROJECTION, ShadowRenderer.MODELVIEW, pass.worldYOffset, pass.partialTicks);
        } else {
            boolean transparent = pass.renderPass == EDhApiRenderPass.TRANSPARENT;
            (transparent ? bound.getTranslucentFB() : bound.getSolidFB()).bind();
            Matrix4f camera = RenderingState.INSTANCE.getProjectionMatrix();
            projection.setPerspective(camera.perspectiveFov(), camera.m11() / camera.m00(), pass.nearClipPlane, pass.farClipPlane);
            program.fillUniformData(projection, RenderingState.INSTANCE.getModelViewMatrix(), pass.worldYOffset, pass.partialTicks);
        }
    }

    static void unbind(DHCompatInternal instance) {
        if (instance == failedPipeline) failedPipeline = null;
        if (instance != bound) return;
        boolean shadow = shadowFrustum != null;
        DhApi.overrides.unbind(IDhApiGenericObjectShaderProgram.class, instance.getGenericShader(shadow));
        DhApi.overrides.unbind(IDhApiFramebuffer.class, shadow ? instance.getShadowFBWrapper() : instance.getSolidFBWrapper());
        if (shadow) {
            DhApi.overrides.unbind(IDhApiShadowCullingFrustum.class, shadowFrustum);
            shadowFrustum = null;
        }
        bound = null;
    }

    static void renderShadow(boolean translucent) {
        if (!getInstance().shouldOverrideShadow || !DhApi.Delayed.worldProxy.worldLoaded()) return;
        var level = DhApi.Delayed.worldProxy.getSinglePlayerLevel();
        if (level == null) return;

        int draw = GLSMFramebuffer.getDrawFramebuffer();
        int read = GLSMFramebuffer.getReadFramebuffer();
        int program = GLSMPrograms.getActiveProgram();
        GLSMAttribStack.glPushAttrib(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT | GL11.GL_POLYGON_BIT
            | GL11.GL_SCISSOR_BIT | GL11.GL_TEXTURE_BIT | GL11.GL_VIEWPORT_BIT);
        GLSMAttribStack.glPushClientAttrib(GL11.GL_CLIENT_VERTEX_ARRAY_BIT);
        try {
            DhApi.Delayed.renderProxy.renderLodPass(toDhMatrix(ShadowRenderer.MODELVIEW), toDhMatrix(ShadowRenderer.PROJECTION),
                CapturedRenderingState.INSTANCE.getTickDelta(), level, translucent);
        } finally {
            if (bound != null) unbind(bound);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
            GLSMPrograms.glUseProgram(program);
            GLSMAttribStack.glPopClientAttrib();
            GLSMAttribStack.glPopAttrib();
        }
    }

    private static DhApiMat4f toDhMatrix(Matrix4f matrix) {
        var result = new DhApiMat4f(matrix.get(new float[16]));
        result.transpose();
        return result;
    }
}

package net.coderbot.iris.compat.dh;

import com.gtnewhorizon.gtnhlib.compat.Mods;
import net.coderbot.iris.pipeline.DeferredWorldRenderingPipeline;
import net.coderbot.iris.rendertarget.IRenderTargetExt;
import net.coderbot.iris.rendertarget.WorldViewBridge;
import net.coderbot.iris.uniforms.CapturedRenderingState;
import net.minecraft.client.Minecraft;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

public class DHCompat {
    private static boolean dhPresent;
    private static boolean lastIncompatible;
    private DHCompatInternal compatInternalInstance;
    private final static Matrix4f tempProj = new Matrix4f();

    public DHCompat(DeferredWorldRenderingPipeline pipeline, boolean renderDHShadow) {
        if (pipeline != null && dhPresent) {
            lastIncompatible = false;
            compatInternalInstance = new DHCompatInternal(pipeline, renderDHShadow);
            lastIncompatible = compatInternalInstance.incompatiblePack();
        }
    }

    public static Matrix4fc getProjection() {
        Matrix4fc projection = CapturedRenderingState.INSTANCE.getGbufferProjection();
        if (!dhPresent) {
            return projection;
        }

        Matrix4fc stable = WorldViewBridge.stableProjection(new Matrix4f(projection));
        return perspective(stable)
            .m20(projection.m20() - stable.m20())
            .m21(projection.m21() - stable.m21());
    }

    public static Matrix4fc getStableProjection(Matrix4fc stableProjection) {
        return dhPresent ? perspective(stableProjection) : stableProjection;
    }

    private static Matrix4f perspective(Matrix4fc projection) {
        return tempProj.setPerspective(projection.perspectiveFov(), projection.m11() / projection.m00(), getNearPlane(), getFarPlane());
    }

    public static void run() {
        dhPresent = isDistantHorizonsLoaded();
        try {
            if (dhPresent) {
                LodRendererEvents.setupEventHandlers();
            }
        } catch (Throwable e) {
            dhPresent = false;
            if (e instanceof ExceptionInInitializerError eiie) {
                throw new RuntimeException("Failure loading DH compat.", eiie.getCause());
            } else {
                throw new RuntimeException("Failed to register Distant Horizons render events.", e);
            }
        }
    }

    public static boolean isDistantHorizonsLoaded() {
        return Mods.DISTANTHORIZONS;
    }

    public static boolean lastPackIncompatible() {
        return dhPresent && hasRenderingEnabled() && lastIncompatible;
    }

    public static float getFarPlane() {
        if (!dhPresent) return 0.01f;
        return DHCompatInternal.getFarPlane();
    }

    public static float getNearPlane() {
        if (!dhPresent) return 0.01f;
        return DHCompatInternal.getNearPlane();
    }

    public static int getRenderDistance() {
        if (!dhPresent) return Minecraft.getMinecraft().gameSettings.renderDistanceChunks * 16;

        return DHCompatInternal.getRenderDistance();
    }

    public static boolean checkFrame() {
        if (!dhPresent) {
            return false;
        }

        return DHCompatInternal.checkFrame();
    }

    public static boolean hasRenderingEnabled() {
        return dhPresent && DHCompatInternal.hasRenderingEnabled();
    }

    public static boolean supportsTextures() {
        return dhPresent && DhRenderer.HAS_RENDER_DEFINITIONS;
    }

    public static void updateRenderer() {
        if (dhPresent) LodRendererEvents.updateRenderer();
    }

    public static void renderShadow(boolean translucent) {
        if (dhPresent && DhRenderer.HAS_RENDER_DEFINITIONS) LodRendererEvents.renderShadow(translucent);
    }

    public void clearPipeline() {
        if (compatInternalInstance == null) return;

        compatInternalInstance.clear();
    }

    public int getDepthTex() {
        return resolveDepthTexture(compatInternalInstance, (IRenderTargetExt) WorldViewBridge.framebuffer(), false);
    }

    public int getDepthTexNoTranslucent() {
        return resolveDepthTexture(compatInternalInstance, (IRenderTargetExt) WorldViewBridge.framebuffer(), true);
    }

    static int resolveDepthTexture(DHCompatInternal compat, IRenderTargetExt framebuffer, boolean opaqueOnly) {
        if (compat != null && compat.shouldOverride && compat.getDepthTarget() == framebuffer
            && compat.getCachedDepthBufferVersion() == framebuffer.iris$getDepthBufferVersion()) {
            int texture = opaqueOnly ? compat.getDepthTexNoTranslucent() : compat.getStoredDepthTex();
            if (texture > 0) return texture;
        }
        return framebuffer.iris$getDepthTextureId();
    }

    public DHCompatInternal getInstance() {
        return compatInternalInstance;
    }
}

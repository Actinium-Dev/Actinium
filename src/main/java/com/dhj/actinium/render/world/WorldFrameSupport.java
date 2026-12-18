package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.upscaling.RenderCapability;
import com.dhj.actinium.api.render.world.RenderSize;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import net.coderbot.iris.Iris;
import net.coderbot.iris.rendertarget.IRenderTargetExt;
import net.coderbot.iris.shaderpack.ShaderPack;
import net.coderbot.iris.shaderpack.option.values.OptionValues;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.shader.Framebuffer;
import org.lwjgl.opengl.GL11;

import java.util.Locale;
import java.util.Set;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;
import static com.mitchej123.lwjgl.LWJGLServiceProvider.LWJGL;

/** Checks that the current backend and shader pack can provide the requested frame inputs. */
final class WorldFrameSupport implements WorldFrameDispatch.Environment {
    private static final long NO_CONTEXT = Long.MIN_VALUE;
    private static final Set<String> TEMPORAL_OPTIONS = Set.of("TAA", "TEMPORAL_AA", "TEMPORAL_ANTIALIASING");
    private final int[] viewportLimits = new int[2];

    @Override
    public Framebuffer nativeTarget() {
        return Minecraft.getMinecraft().getFramebuffer();
    }

    @Override
    public long contextHandle() {
        return RENDER_BACKEND.hasContextOnThread() ? RENDER_BACKEND.getContextHandle() : NO_CONTEXT;
    }

    @Override
    public String unsupported(Set<RenderCapability> requirements, boolean temporal) {
        if (RENDER_BACKEND.isSDLGPU() || !RENDER_BACKEND.hasContextOnThread() || RenderSystem.isGLES()
            || !LWJGL.isOpenGLVersionSupported(3, 0)) {
            return "World rendering extensions need a current desktop OpenGL 3.0 or newer context";
        }
        if (!OpenGlHelper.isFramebufferEnabled()) {
            return "Framebuffer rendering is disabled";
        }
        Framebuffer main = nativeTarget();
        if (main.framebufferObject <= 0 || main.framebufferTexture <= 0 || !main.useDepth
            || !(main instanceof IRenderTargetExt ext) || ext.iris$getDepthTextureId() <= 0) {
            return "The native framebuffer needs texture-backed color and depth";
        }
        if (requirements.contains(RenderCapability.COMPUTE_SHADERS) && !RenderSystem.supportsCompute()) {
            return "The provider requires OpenGL compute shaders";
        }
        if (temporal && Iris.enabled) {
            Iris.tryLoadShaderpackWhenPossible();
            String option = Iris.getCurrentPack().map(WorldFrameSupport::enabledTemporalOption).orElse(null);
            if (option != null) {
                return "Disable the shader pack's " + option + " option before enabling temporal upscaling";
            }
        }
        return null;
    }

    @Override
    public boolean supports(RenderSize size) {
        int limit = GLStateManager.glGetInteger(GL11.GL_MAX_TEXTURE_SIZE);
        GLStateManager.glGetInteger(GL11.GL_MAX_VIEWPORT_DIMS, viewportLimits);
        return size.width() <= Math.min(limit, viewportLimits[0])
            && size.height() <= Math.min(limit, viewportLimits[1]);
    }

    private static String enabledTemporalOption(ShaderPack pack) {
        OptionValues values = pack.getShaderPackOptions().getOptionValues();
        for (String name : TEMPORAL_OPTIONS) {
            if (values.getOptionSet().getBooleanOptions().containsKey(name) && values.getBooleanValueOrDefault(name)) {
                return name;
            }
            if (values.getOptionSet().getStringOptions().containsKey(name)) {
                String value = values.getStringValueOrDefault(name).toLowerCase(Locale.ROOT);
                switch (value) {
                    case "0", "false", "off", "disabled", "none" -> { }
                    default -> { return name; }
                }
            }
        }
        return null;
    }
}

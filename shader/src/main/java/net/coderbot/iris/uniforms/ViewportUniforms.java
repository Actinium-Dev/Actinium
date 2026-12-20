package net.coderbot.iris.uniforms;

import net.coderbot.iris.gl.uniform.UniformHolder;
import net.coderbot.iris.rendertarget.WorldViewBridge;
import net.minecraft.client.shader.Framebuffer;

import static net.coderbot.iris.gl.uniform.UniformUpdateFrequency.PER_FRAME;

/** Viewport dimensions follow the active world target, which can change during final processing. */
public final class ViewportUniforms {
	private ViewportUniforms() {
	}

	public static void addViewportUniforms(UniformHolder uniforms) {
		uniforms
			.uniform1f(PER_FRAME, "viewHeight", () -> WorldViewBridge.framebuffer().framebufferHeight)
			.uniform1f(PER_FRAME, "viewWidth", () -> WorldViewBridge.framebuffer().framebufferWidth)
			.uniform1f(PER_FRAME, "aspectRatio", ViewportUniforms::getAspectRatio);
	}

    /** These inputs retain the original dimensions when the final pass switches to a larger viewport. */
    static void addSceneSizeUniforms(UniformHolder uniforms) {
        uniforms
            .uniform1f(PER_FRAME, "actiniumInputWidth", () -> WorldViewBridge.framebuffer().framebufferWidth)
            .uniform1f(PER_FRAME, "actiniumInputHeight", () -> WorldViewBridge.framebuffer().framebufferHeight);
    }

	private static float getAspectRatio() {
		Framebuffer target = WorldViewBridge.framebuffer();
		return (float) target.framebufferWidth / target.framebufferHeight;
	}
}

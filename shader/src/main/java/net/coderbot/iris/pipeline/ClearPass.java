package net.coderbot.iris.pipeline;

import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import net.coderbot.iris.gl.framebuffer.GlFramebuffer;
import net.minecraft.client.Minecraft;
import org.joml.Vector4f;

import java.util.function.IntSupplier;

public class ClearPass {
	private final Vector4f color;
	private final IntSupplier viewportX;
	private final IntSupplier viewportY;
	private final GlFramebuffer framebuffer;
	private final int[] clearTypes;

	public ClearPass(Vector4f color, IntSupplier viewportX, IntSupplier viewportY, GlFramebuffer framebuffer, int[] clearTypes) {
		this.color = color;
		this.viewportX = viewportX;
		this.viewportY = viewportY;
		this.framebuffer = framebuffer;
		this.clearTypes = clearTypes;
	}

	public void execute(Vector4f defaultClearColor) {
		GLSMRasterizer.glViewport(0, 0, viewportX.getAsInt(), viewportY.getAsInt());
		framebuffer.bind();

		Vector4f color = this.color != null ? this.color : defaultClearColor;
		GLSMFramebuffer.clearColorBuffers(clearTypes, color.x, color.y, color.z, color.w);
		if (Minecraft.IS_RUNNING_ON_MAC) {
			GLSMQueries.glGetError();
		}
	}

	public GlFramebuffer getFramebuffer() {
		return framebuffer;
	}
}

package net.coderbot.iris.rendertarget;

import com.gtnewhorizons.angelica.glsm.DeferredTextureBinding;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import net.coderbot.iris.gl.GlResource;
import net.coderbot.iris.gl.texture.DepthBufferFormat;
import net.coderbot.iris.pipeline.PipelineConstruction;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;

public class DepthTexture extends GlResource {
	public DepthTexture(int width, int height, DepthBufferFormat format) {
		super(create(width, height, format));
	}

	private static int create(int width, int height, DepthBufferFormat format) {
		// Without direct state access, createTexture binds the new name before returning it.
		DeferredTextureBinding.consume();
		int previous = GLSMTextures.getBoundTextureForServerState();
		int texture = RenderSystem.createTexture(GL11.GL_TEXTURE_2D);
		try {
			resizeTexture(texture, width, height, format);
			RenderSystem.texParameteri(texture, GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
			RenderSystem.texParameteri(texture, GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
			RenderSystem.texParameteri(texture, GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
			RenderSystem.texParameteri(texture, GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
			GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, previous);
			return texture;
		} catch (RuntimeException | Error failure) {
			PipelineConstruction.cleanup(failure, () -> GLSMTextures.glDeleteTextures(texture));
			PipelineConstruction.cleanup(failure, () -> GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, previous));
			throw failure;
		}
	}

	void resize(int width, int height, DepthBufferFormat format) {
		resizeTexture(getTextureId(), width, height, format);
	}

	private static void resizeTexture(int texture, int width, int height, DepthBufferFormat format) {
		RenderSystem.texImage2D(texture, GL11.GL_TEXTURE_2D, 0, format.getGlInternalFormat(), width, height, 0,
			format.getGlType(), format.getGlFormat(), null);
	}

	public int getTextureId() {
		return getGlId();
	}

	@Override
	protected void destroyInternal() {
		GLSMTextures.glDeleteTextures(getGlId());
	}
}

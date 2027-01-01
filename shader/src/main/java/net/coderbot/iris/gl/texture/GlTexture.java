package net.coderbot.iris.gl.texture;

import com.gtnewhorizons.angelica.glsm.DeferredTextureBinding;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.states.PixelStoreState;
import dhj.embeddedt.embeddium.impl.gl.GlObject;
import net.coderbot.iris.pipeline.PipelineConstruction;
import net.coderbot.iris.shaderpack.texture.TextureFilteringData;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL14;

import java.nio.ByteBuffer;
import java.util.function.IntSupplier;

public class GlTexture extends GlObject implements TextureAccess {
	private static final PixelStoreState RAW_UNPACK = PixelStoreState.DEFAULT.with(GL11.GL_UNPACK_ALIGNMENT, 1);
	private final TextureType target;

	public GlTexture(TextureType target, int sizeX, int sizeY, int sizeZ, int internalFormat, int format, int pixelType, byte[] pixels, TextureFilteringData filteringData) {
		final ByteBuffer buffer = BufferUtils.createByteBuffer(pixels.length);
		buffer.put(pixels);
		buffer.flip();

		this.target = target;
		int type = target.getGlType();
		DeferredTextureBinding.consume();
		int previous = GLSMTextures.getBoundTextureForTarget(type);
		setHandle(GLSMTextures.glGenTextures());
		int texture = handle();
		try {
			bindTextureForSetup(type, texture);
			Throwable uploadFailure = null;
			try {
				GLSMTextures.forcePixelUnpackState(RAW_UNPACK);
				target.apply(texture, sizeX, sizeY, sizeZ, internalFormat, format, pixelType, buffer);
			} catch (RuntimeException | Error failure) {
				uploadFailure = failure;
				throw failure;
			} finally {
				PipelineConstruction.cleanup(uploadFailure, () -> GLSMTextures.restorePixelUnpackState(RAW_UNPACK));
			}

			int filter = filteringData.shouldBlur() ? GL11.GL_LINEAR : GL11.GL_NEAREST;
			int wrap = filteringData.shouldClamp() ? GL12.GL_CLAMP_TO_EDGE : GL11.GL_REPEAT;
			RenderSystem.texParameteri(texture, type, GL11.GL_TEXTURE_MIN_FILTER, filter);
			RenderSystem.texParameteri(texture, type, GL11.GL_TEXTURE_MAG_FILTER, filter);
			RenderSystem.texParameteri(texture, type, GL11.GL_TEXTURE_WRAP_S, wrap);
			if (sizeY > 0) RenderSystem.texParameteri(texture, type, GL11.GL_TEXTURE_WRAP_T, wrap);
			if (sizeZ > 0) RenderSystem.texParameteri(texture, type, GL12.GL_TEXTURE_WRAP_R, wrap);
			RenderSystem.texParameteri(texture, type, GL12.GL_TEXTURE_MAX_LEVEL, 0);
			RenderSystem.texParameteri(texture, type, GL12.GL_TEXTURE_MIN_LOD, 0);
			RenderSystem.texParameteri(texture, type, GL12.GL_TEXTURE_MAX_LOD, 0);
			RenderSystem.texParameterf(texture, type, GL14.GL_TEXTURE_LOD_BIAS, 0.0F);
			bindTextureForSetup(type, previous);
		} catch (RuntimeException | Error failure) {
			PipelineConstruction.cleanup(failure, () -> GLSMTextures.glDeleteTextures(texture));
			PipelineConstruction.cleanup(failure, () -> bindTextureForSetup(type, previous));
			throw failure;
		}
	}

	public static void bindTextureForSetup(int glType, int glId) {
		GLSMTextures.glBindTexture(glType, glId);
	}

	public TextureType getTarget() {
		return target;
	}

	public void bind(int unit) {
		RenderSystem.bindTextureToUnit(target.getGlType(), unit, handle());
	}

	@Override
	public TextureType getType() {
		return target;
	}

	@Override
	public IntSupplier getTextureId() {
		return this::handle;
	}

	@Override
	protected void destroyInternal() {
		GLSMTextures.glDeleteTextures(handle());
	}
}

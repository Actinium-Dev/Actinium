package net.coderbot.iris.rendertarget;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryStack.*;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryStack;
import com.gtnewhorizons.angelica.glsm.DeferredTextureBinding;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import lombok.Getter;
import net.coderbot.iris.gl.framebuffer.GlFramebuffer;
import net.coderbot.iris.gl.texture.InternalTextureFormat;
import net.coderbot.iris.gl.texture.PixelFormat;
import net.coderbot.iris.gl.texture.PixelType;
import org.joml.Vector2i;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;

public class RenderTarget {
	@Getter
    private final InternalTextureFormat internalFormat;
	private final PixelFormat format;
	private final PixelFormat glesImageSampleFormat;
	private final PixelType type;
	private final boolean linearFiltering;
	@Getter
    private int width;
	@Getter
    private int height;

	private boolean isValid;
	private int mainTexture;
	private int altTexture;

	private static final ByteBuffer NULL_BUFFER = null;

	public RenderTarget(Builder builder) {
		this.isValid = true;

		this.internalFormat = builder.internalFormat;
		this.format = builder.format;
		this.glesImageSampleFormat = builder.glesImageSampleFormat;
		this.type = builder.type;
		this.linearFiltering = !builder.nearestFiltering && internalFormat.allowsLinearFiltering();

		createTextures(builder.width, builder.height);
	}

	private void createTextures(int width, int height) {
		DeferredTextureBinding.consume();
		int previousTexture = GLSMTextures.getBoundTextureForServerState();
		try (MemoryStack stack = stackPush()) {
			IntBuffer textures = stack.mallocInt(2);
			GLSMTextures.glGenTextures(textures);
			try {
				setupTexture(textures.get(0), width, height);
				setupTexture(textures.get(1), width, height);
			} catch (RuntimeException | Error failure) {
				GLSMTextures.glDeleteTextures(textures);
				throw failure;
			} finally {
				GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, previousTexture);
			}
			this.mainTexture = textures.get(0);
			this.altTexture = textures.get(1);
			this.width = width;
			this.height = height;
		}
	}

	private void setupTexture(int texture, int width, int height) {
		if (RenderSystem.isGLES()) {
			int levels = Integer.SIZE - Integer.numberOfLeadingZeros(Math.max(width, height));
			RenderSystem.textureStorage2D(texture, GL11.GL_TEXTURE_2D, levels, internalFormat.getGlFormat(), width, height);
			if (glesImageSampleFormat != null) {
				glesImageSampleFormat.swizzleWidenedTexture(texture, GL11.GL_TEXTURE_2D, internalFormat.getPixelFormat());
			}
		} else {
			resizeTexture(texture, width, height);
		}

		RenderSystem.texParameteri(texture, GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, linearFiltering ? GL11.GL_LINEAR : GL11.GL_NEAREST);
		RenderSystem.texParameteri(texture, GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, linearFiltering ? GL11.GL_LINEAR : GL11.GL_NEAREST);
		RenderSystem.texParameteri(texture, GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
		RenderSystem.texParameteri(texture, GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
	}

	private void resizeTexture(int texture, int width, int height) {
		RenderSystem.texImage2D(texture, GL11.GL_TEXTURE_2D, 0, internalFormat.getGlFormat(), width, height, 0, format.getGlFormat(), type.getGlFormat(), NULL_BUFFER);
	}

	void resize(Vector2i dimensions, Iterable<GlFramebuffer> framebuffers) {
		requireValid();
		int width = dimensions.x;
		int height = dimensions.y;
		if (this.width == width && this.height == height) return;
		if (RenderSystem.isGLES()) {
			int previousMain = mainTexture;
			int previousAlt = altTexture;
			createTextures(width, height);
			for (GlFramebuffer framebuffer : framebuffers) {
				framebuffer.replaceColorAttachment(previousMain, mainTexture);
				framebuffer.replaceColorAttachment(previousAlt, altTexture);
			}
			GLSMTextures.glDeleteTextures(previousMain);
			GLSMTextures.glDeleteTextures(previousAlt);
		} else {
			resizeTexture(mainTexture, width, height);
			resizeTexture(altTexture, width, height);
			this.width = width;
			this.height = height;
		}
	}

    public int getMainTexture() {
		requireValid();

		return mainTexture;
	}

	public int getAltTexture() {
		requireValid();

		return altTexture;
	}

	public void destroy() {
		requireValid();
		isValid = false;
		GLSMTextures.glDeleteTextures(mainTexture);
		GLSMTextures.glDeleteTextures(altTexture);
	}

	private void requireValid() {
		if (!isValid) {
			throw new IllegalStateException("Attempted to use a deleted composite render target");
		}
	}

	public static Builder builder() {
		return new Builder();
	}

	public static class Builder {
		private InternalTextureFormat internalFormat = InternalTextureFormat.RGBA8;
		private int width = 0;
		private int height = 0;
		private PixelFormat format = PixelFormat.RGBA;
		private PixelFormat glesImageSampleFormat;
		private PixelType type = PixelType.UNSIGNED_BYTE;
		private boolean nearestFiltering;

		private Builder() {}

		public Builder setInternalFormat(InternalTextureFormat format) {
			this.internalFormat = format;

			return this;
		}

		public Builder setGlesImageFormat(InternalTextureFormat requestedFormat) {
			this.internalFormat = requestedFormat.getGlesImageFormat();
			this.format = internalFormat.getPixelFormat();
			this.glesImageSampleFormat = requestedFormat.getPixelFormat();
			return this;
		}

		public Builder setDimensions(int width, int height) {
			if (width <= 0) {
				throw new IllegalArgumentException("Width must be greater than zero");
			}

			if (height <= 0) {
				throw new IllegalArgumentException("Height must be greater than zero");
			}

			this.width = width;
			this.height = height;

			return this;
		}

		public Builder setPixelFormat(PixelFormat pixelFormat) {
			this.format = pixelFormat;

			return this;
		}

		public Builder setPixelType(PixelType pixelType) {
			this.type = pixelType;

			return this;
		}

		public Builder setNearestFiltering(boolean nearestFiltering) {
			this.nearestFiltering = nearestFiltering;
			return this;
		}

		public RenderTarget build() {
			return new RenderTarget(this);
		}
	}
}

package net.coderbot.iris.rendertarget;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryStack.*;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryStack;
import com.gtnewhorizons.angelica.glsm.DeferredTextureBinding;
import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import lombok.Getter;
import net.coderbot.iris.gl.framebuffer.GlFramebuffer;
import net.coderbot.iris.gl.texture.InternalTextureFormat;
import net.coderbot.iris.gl.texture.PixelFormat;
import net.coderbot.iris.gl.texture.PixelType;
import org.joml.Vector2i;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;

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
	private boolean mainDirty = true;
	private boolean altDirty = true;
	private boolean mainLevelsAllocated;
	private boolean altLevelsAllocated;
	private int mipRead;
	private int mipDraw;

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
				GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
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

	/** The caller owns the level-zero copy, including any GLES format widening. */
	public int createSnapshotTexture() {
		requireValid();
		int texture = RenderSystem.createTexture(GL11.GL_TEXTURE_2D);
		try {
			if (RenderSystem.isGLES()) {
				RenderSystem.textureStorage2D(texture, GL11.GL_TEXTURE_2D, 1, internalFormat.getGlFormat(), width, height);
			} else {
				resizeTexture(texture, width, height);
			}
			RenderSystem.texParameteri(texture, GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
			RenderSystem.texParameteri(texture, GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
			return texture;
		} catch (RuntimeException | Error failure) {
			GLSMTextures.glDeleteTextures(texture);
			throw failure;
		}
	}

	void resize(Vector2i dimensions, Iterable<GlFramebuffer> framebuffers) {
		requireValid();
		int width = dimensions.x;
		int height = dimensions.y;
		if (this.width == width && this.height == height) return;
		if (RenderSystem.isGLES()) {
			releaseMipFramebuffers();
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
		mainLevelsAllocated = altLevelsAllocated = false;
		markBothDirty();
	}

    public void markDirty(boolean alt) {
        if (alt) altDirty = true;
        else mainDirty = true;
    }

    public void markBothDirty() {
        mainDirty = true;
        altDirty = true;
    }

    public void setupMipmapping(boolean alt) {
        int texture = alt ? getAltTexture() : getMainTexture();
        DeferredTextureBinding.consume();
        int previousTexture = GLSMTextures.getBoundTextureForServerState();
        try {
            if (alt ? altDirty : mainDirty) {
                if (BackendManager.RENDER_BACKEND.isOpenGL() && !internalFormat.allowsLinearFiltering()) {
                    blitMipmaps(texture, alt);
                } else {
                    RenderSystem.generateMipmaps(texture, GL11.GL_TEXTURE_2D);
                }
                if (alt) altDirty = false;
                else mainDirty = false;
            }
            int filter = linearFiltering ? GL11.GL_LINEAR_MIPMAP_LINEAR : GL11.GL_NEAREST_MIPMAP_NEAREST;
            RenderSystem.texParameteri(texture, GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, filter);
        } finally {
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, previousTexture);
        }
    }

    // Integer and non-filterable GLES float targets need explicit nearest reduction.
    private void blitMipmaps(int texture, boolean alt) {
        if (width == 1 && height == 1) return;
        if (!RenderSystem.isGLES() && !(alt ? altLevelsAllocated : mainLevelsAllocated)) {
            int levels = Integer.SIZE - Integer.numberOfLeadingZeros(Math.max(width, height));
            for (int level = 1; level < levels; level++) {
                RenderSystem.texImage2D(texture, GL11.GL_TEXTURE_2D, level, internalFormat.getGlFormat(),
                    Math.max(1, width >> level), Math.max(1, height >> level), 0, format.getGlFormat(), type.getGlFormat(), NULL_BUFFER);
            }
            if (alt) altLevelsAllocated = true;
            else mainLevelsAllocated = true;
        }

        int previousRead = GLSMFramebuffer.getReadFramebuffer();
        int previousDraw = GLSMFramebuffer.getDrawFramebuffer();
        GLSMAttribStack.glPushAttrib(GL11.GL_SCISSOR_BIT);
        try {
            GLSMRasterizer.disableScissorTest();
            if (mipRead == 0) mipRead = RenderSystem.createFramebuffer();
            if (mipDraw == 0) mipDraw = RenderSystem.createFramebuffer();
            int read = mipRead, draw = mipDraw;
            RenderSystem.framebufferTexture2D(read, GL30.GL_READ_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, texture, 0);
            int w = width, h = height;
            for (int level = 1; w > 1 || h > 1; level++) {
                int nextWidth = Math.max(1, w / 2), nextHeight = Math.max(1, h / 2);
                RenderSystem.framebufferTexture2D(draw, GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, texture, level);
                RenderSystem.blitFramebuffer(read, draw, 0, 0, w, h, 0, 0, nextWidth, nextHeight, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
                int swap = read;
                read = draw;
                draw = swap;
                w = nextWidth;
                h = nextHeight;
            }
        } finally {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, previousRead);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, previousDraw);
            GLSMAttribStack.glPopAttrib();
        }
    }

    private void releaseMipFramebuffers() {
        if (mipRead != 0) GLSMFramebuffer.glDeleteFramebuffers(mipRead);
        if (mipDraw != 0) GLSMFramebuffer.glDeleteFramebuffers(mipDraw);
        mipRead = mipDraw = 0;
    }

    public void resetMinFilter() {
        int filter = linearFiltering ? GL11.GL_LINEAR : GL11.GL_NEAREST;
        RenderSystem.texParameteri(getMainTexture(), GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, filter);
        RenderSystem.texParameteri(getAltTexture(), GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, filter);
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
		releaseMipFramebuffers();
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

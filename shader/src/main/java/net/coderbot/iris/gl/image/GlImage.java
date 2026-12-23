package net.coderbot.iris.gl.image;

import com.gtnewhorizons.angelica.glsm.GLDebug;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import net.coderbot.iris.gl.texture.InternalTextureFormat;
import net.coderbot.iris.gl.texture.PixelFormat;
import net.coderbot.iris.gl.texture.PixelType;
import net.coderbot.iris.gl.texture.TextureType;
import dhj.embeddedt.embeddium.impl.gl.GlObject;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL14;

public class GlImage extends GlObject {
	protected final String name;
	protected final String samplerName;
	protected final TextureType target;
	protected final PixelFormat format;
	private final PixelFormat sampleFormat;
	protected final InternalTextureFormat internalTextureFormat;
	protected final PixelType pixelType;
	private final boolean clear;

	public GlImage(String name, String samplerName, TextureType target, PixelFormat format, InternalTextureFormat internalFormat, PixelType pixelType, boolean clear, int width, int height, int depth) {
		this.name = name;
		this.samplerName = samplerName;
		this.target = target;
		this.format = format;
		this.sampleFormat = internalFormat.getPixelFormat();
		this.internalTextureFormat = RenderSystem.isGLES() ? internalFormat.getGlesImageFormat() : internalFormat;
		this.pixelType = pixelType;
		this.clear = clear;

		setHandle(createTexture(width, height, depth));
	}

	private int createTexture(int width, int height, int depth) {
		int texture = RenderSystem.createTexture(target.getGlType());
		try {
			GLDebug.nameObject(GL11.GL_TEXTURE, texture, name);
			allocate(texture, width, height, depth);
			return texture;
		} catch (RuntimeException | Error failure) {
			GLSMTextures.glDeleteTextures(texture);
			throw failure;
		}
	}

	private void allocate(int texture, int width, int height, int depth) {
		int glTarget = target.getGlType();
		GLSMTextures.glBindTexture(glTarget, texture);
		try {
			int storage = internalTextureFormat.getGlFormat();
			if (RenderSystem.isGLES()) {
				// ES image load/store requires immutable texture storage.
				switch (target) {
					case TEXTURE_1D -> RenderSystem.textureStorage1D(texture, glTarget, 1, storage, width);
					case TEXTURE_2D, TEXTURE_RECTANGLE -> RenderSystem.textureStorage2D(texture, glTarget, 1, storage, width, height);
					case TEXTURE_3D -> RenderSystem.textureStorage3D(texture, glTarget, 1, storage, width, height, depth);
				}
			} else {
				target.apply(texture, width, height, depth, storage, format.getGlFormat(), pixelType.getGlFormat(), null);
			}
			setup(texture, width, height, depth);
		} finally {
			GLSMTextures.glBindTexture(glTarget, 0);
		}
	}

	final void resize(int width, int height) {
		int previous = handle();
		if (RenderSystem.isGLES()) {
			setHandle(createTexture(width, height, 0));
			GLSMTextures.glDeleteTextures(previous);
		} else {
			allocate(previous, width, height, 0);
		}
	}

	protected void setup(int texture, int width, int height, int depth) {
		final int filter = internalTextureFormat.allowsLinearFiltering() ? GL11.GL_LINEAR : GL11.GL_NEAREST;
		RenderSystem.texParameteri(texture, target.getGlType(), GL11.GL_TEXTURE_MIN_FILTER, filter);
		RenderSystem.texParameteri(texture, target.getGlType(), GL11.GL_TEXTURE_MAG_FILTER, filter);
		RenderSystem.texParameteri(texture, target.getGlType(), GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);

		if (height > 0) {
			RenderSystem.texParameteri(texture, target.getGlType(), GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
		}

		if (depth > 0) {
			RenderSystem.texParameteri(texture, target.getGlType(), GL12.GL_TEXTURE_WRAP_R, GL12.GL_CLAMP_TO_EDGE);
		}

		RenderSystem.texParameteri(texture, target.getGlType(), GL12.GL_TEXTURE_MAX_LEVEL, 0);
		RenderSystem.texParameteri(texture, target.getGlType(), GL12.GL_TEXTURE_MIN_LOD, 0);
		RenderSystem.texParameteri(texture, target.getGlType(), GL12.GL_TEXTURE_MAX_LOD, 0);
		RenderSystem.texParameterf(texture, target.getGlType(), GL14.GL_TEXTURE_LOD_BIAS, 0.0F);

		if (RenderSystem.isGLES()) sampleFormat.swizzleWidenedTexture(texture, target.getGlType(), internalTextureFormat.getPixelFormat());

		RenderSystem.clearTexImage(texture, target.getGlType(), 0, format.getGlFormat(), pixelType.getGlFormat());
	}

	public String getName() {
		return name;
	}

	public String getSamplerName() {
		return samplerName;
	}

	public TextureType getTarget() {
		return target;
	}

	public boolean shouldClear() {
		return clear;
	}

	public int getId() {
		return handle();
	}

	public void clear() {
		RenderSystem.clearTexImage(handle(), target.getGlType(), 0, format.getGlFormat(), pixelType.getGlFormat());
	}

	/** Only relative images follow the framebuffer size. */
	public void updateNewSize(int width, int height) {}

	@Override
	protected void destroyInternal() {
		GLSMTextures.glDeleteTextures(handle());
	}

	public InternalTextureFormat getInternalFormat() {
		return internalTextureFormat;
	}

	@Override
	public String toString() {
		return "GlImage name " + name + " format " + format + "internalformat " + internalTextureFormat + " pixeltype " + pixelType;
	}

	public PixelFormat getFormat() {
		return format;
	}

	public PixelType getPixelType() {
		return pixelType;
	}

	public static class Relative extends GlImage {

		private final float relativeHeight;
		private final float relativeWidth;

		public Relative(String name, String samplerName, PixelFormat format, InternalTextureFormat internalFormat, PixelType pixelType, boolean clear, float relativeWidth, float relativeHeight, int currentWidth, int currentHeight) {
			super(name, samplerName, TextureType.TEXTURE_2D, format, internalFormat, pixelType, clear,
				scale(currentWidth, relativeWidth), scale(currentHeight, relativeHeight), 0);

			this.relativeWidth = relativeWidth;
			this.relativeHeight = relativeHeight;
		}

		private static int scale(int size, float factor) {
			return Math.max(1, (int) (size * factor));
		}

		@Override
		public void updateNewSize(int width, int height) {
			resize(scale(width, relativeWidth), scale(height, relativeHeight));
		}
	}
}

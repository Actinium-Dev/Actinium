package net.coderbot.iris.gl.program;

import com.google.common.collect.ImmutableList;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.coderbot.iris.gl.image.ImageBinding;
import net.coderbot.iris.gl.image.ImageHolder;
import net.coderbot.iris.gl.image.ImageLimits;
import net.coderbot.iris.gl.texture.InternalTextureFormat;
import org.lwjgl.opengl.ARBShaderImageLoadStore;
import org.lwjgl.opengl.GL20;
import org.lwjgl.system.MemoryStack;

import java.nio.IntBuffer;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntSupplier;

public class ProgramImages {
	private static final Set<String> warnedImageFormats = ConcurrentHashMap.newKeySet();
	private final ImmutableList<ImageBinding> imageBindings;
    private ObjectArrayList<GlUniform1iCall> initializer;

    private ProgramImages(ImmutableList<ImageBinding> imageBindings, ObjectArrayList<GlUniform1iCall> initializer) {
		this.imageBindings = imageBindings;
		this.initializer = initializer;
	}

	public void update() {
		if (initializer != null) {
            final var initializerSize = initializer.size();
            final Object[] initializerArray = initializer.elements();
            for (int callIndex = 0; callIndex < initializerSize; callIndex++) {
                GlUniform1iCall call = (GlUniform1iCall) initializerArray[callIndex];
				RenderSystem.uniform1i(call.getLocation(), call.getValue());
			}

			initializer = null;
		}

		for (ImageBinding imageBinding : imageBindings) {
			imageBinding.update();
		}
	}

	public int getActiveImages() {
		return imageBindings.size();
	}

	public static Builder builder(int program) {
		return new Builder(program);
	}

	public static final class Builder implements ImageHolder {
		private final int program;
		private final ImmutableList.Builder<ImageBinding> images;
		private final boolean gles;
		private Int2ObjectOpenHashMap<InternalTextureFormat> linkedImageFormats;
        private final ObjectArrayList<GlUniform1iCall> calls;
		private int nextImageUnit;
		private final int maxImageUnits;

		private Builder(int program) {
			this.program = program;
			this.images = ImmutableList.builder();
			this.gles = RenderSystem.isGLES();
            this.calls = new ObjectArrayList<>();
			this.nextImageUnit = 0;
			this.maxImageUnits = ImageLimits.get().getMaxImageUnits();
		}

		@Override
		public boolean hasImage(String name) {
			return getImageLocation(name) != -1;
		}

		private int getImageLocation(String name) {
			int location = GLSMPrograms.glGetUniformLocation(program, name);
			if (location == -1 && gles) {
				return GLSMPrograms.glGetUniformLocation(program, ImageBinding.readAlias(name));
			}
			return location;
		}

		@Override
		public void addTextureImage(IntSupplier textureID, InternalTextureFormat internalFormat, String name) {
			int location = getImageLocation(name);
			if (location == -1) {
				return;
			}

			// ESSL image units are fixed at link time. glUniform1i rejects image uniforms.
			int unit = gles ? GLStateManager.glGetUniformi(program, location) : nextImageUnit;
			if (unit >= maxImageUnits) {
				if (maxImageUnits == 0) {
					throw new IllegalStateException("Image units are not supported on this platform, but a shader" +
							" program attempted to reference " + name + ".");
				} else {
					throw new IllegalStateException("No more available texture units while activating image " + name + "." +
							" Only " + maxImageUnits + " image units are available.");
				}
			}

			// GLES immutable image formats are compatible by texel size.
			if (gles && (internalFormat == InternalTextureFormat.R32F
					|| internalFormat == InternalTextureFormat.R32I || internalFormat == InternalTextureFormat.R32UI)) {
				if (linkedImageFormats == null) {
					linkedImageFormats = readLinkedImageFormats();
				}
				internalFormat = linkedImageFormats.getOrDefault(location, internalFormat);
			}

			if (!GLSMTextures.isImageFormat(internalFormat.getGlFormat()) && warnedImageFormats.add(name + ":" + internalFormat)) {
				GLStateManager.LOGGER.warn("Cannot bind shader pack image {} with unsupported image format {}", name, internalFormat);
			}
			images.add(new ImageBinding(unit, internalFormat.getGlFormat(), textureID));
			if (!gles) {
				calls.add(new GlUniform1iCall(location, nextImageUnit++));
			}
		}

		private Int2ObjectOpenHashMap<InternalTextureFormat> readLinkedImageFormats() {
			int count = GLSMPrograms.glGetProgrami(program, GL20.GL_ACTIVE_UNIFORMS);
			int maxLength = GLSMPrograms.glGetProgrami(program, GL20.GL_ACTIVE_UNIFORM_MAX_LENGTH);
			var formats = new Int2ObjectOpenHashMap<InternalTextureFormat>();
			try (MemoryStack stack = MemoryStack.stackPush()) {
				IntBuffer sizeType = stack.mallocInt(2);
				for (int index = 0; index < count; index++) {
					String name = RenderSystem.getActiveUniform(program, index, maxLength, sizeType);
					InternalTextureFormat format = switch (sizeType.get(1)) {
						case ARBShaderImageLoadStore.GL_IMAGE_2D, ARBShaderImageLoadStore.GL_IMAGE_3D -> InternalTextureFormat.R32F;
						case ARBShaderImageLoadStore.GL_INT_IMAGE_2D, ARBShaderImageLoadStore.GL_INT_IMAGE_3D -> InternalTextureFormat.R32I;
						case ARBShaderImageLoadStore.GL_UNSIGNED_INT_IMAGE_2D, ARBShaderImageLoadStore.GL_UNSIGNED_INT_IMAGE_3D -> InternalTextureFormat.R32UI;
						default -> null;
					};
					if (format == null) continue;

					String arrayName = name.endsWith("[0]") ? name.substring(0, name.length() - 3) : name;
					int size = sizeType.get(0);
					for (int element = 0; element < size; element++) {
						String elementName = element == 0 ? name : arrayName + "[" + element + "]";
						int location = GLSMPrograms.glGetUniformLocation(program, elementName);
						if (location != -1) formats.put(location, format);
					}
				}
			}
			return formats;
		}

		public ProgramImages build() {
			return new ProgramImages(images.build(), calls);
		}
	}
}

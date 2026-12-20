package net.coderbot.iris.gl.program;

import com.google.common.collect.ImmutableList;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.coderbot.iris.gl.image.ImageBinding;
import net.coderbot.iris.gl.image.ImageHolder;
import net.coderbot.iris.gl.image.ImageLimits;
import net.coderbot.iris.gl.texture.InternalTextureFormat;

import java.util.function.IntSupplier;

public class ProgramImages {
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
        private final ObjectArrayList<GlUniform1iCall> calls;
		private int nextImageUnit;
		private final int maxImageUnits;

		private Builder(int program) {
			this.program = program;
			this.images = ImmutableList.builder();
            this.calls = new ObjectArrayList<>();
			this.nextImageUnit = 0;
			this.maxImageUnits = ImageLimits.get().getMaxImageUnits();
		}

		@Override
		public boolean hasImage(String name) {
			return GLSMPrograms.glGetUniformLocation(program, name) != -1;
		}

		@Override
		public void addTextureImage(IntSupplier textureID, InternalTextureFormat internalFormat, String name) {
			int location = GLSMPrograms.glGetUniformLocation(program, name);

			if (location == -1) {
				return;
			}

			// ESSL image units are fixed at link time. glUniform1i rejects image uniforms.
			int unit = RenderSystem.isGLES() ? GLStateManager.glGetUniformi(program, location) : nextImageUnit;
			if (unit >= maxImageUnits) {
				if (maxImageUnits == 0) {
					throw new IllegalStateException("Image units are not supported on this platform, but a shader" +
							" program attempted to reference " + name + ".");
				} else {
					throw new IllegalStateException("No more available texture units while activating image " + name + "." +
							" Only " + maxImageUnits + " image units are available.");
				}
			}

			if (internalFormat == InternalTextureFormat.RGBA) {
				internalFormat = InternalTextureFormat.RGBA8;
			}

			images.add(new ImageBinding(unit, internalFormat.getGlFormat(), textureID));
			if (!RenderSystem.isGLES()) {
				calls.add(new GlUniform1iCall(location, nextImageUnit++));
			}
		}

		public ProgramImages build() {
			return new ProgramImages(images.build(), calls);
		}
	}
}

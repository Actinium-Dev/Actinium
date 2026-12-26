package net.coderbot.iris.samplers;

import com.gtnewhorizon.gtnhlib.util.ReadOnlyIntSets;
import it.unimi.dsi.fastutil.ints.IntLinkedOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import net.coderbot.iris.gl.image.GlImage;
import net.coderbot.iris.gl.image.ImageHolder;
import net.coderbot.iris.gl.texture.InternalTextureFormat;
import net.coderbot.iris.rendertarget.RenderTarget;
import net.coderbot.iris.rendertarget.RenderTargets;
import net.coderbot.iris.shaderpack.PackShadowDirectives;
import net.coderbot.iris.shadows.ShadowRenderTargets;

import java.util.Set;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

public class IrisImages {
    public static void addRenderTargetImages(ImageHolder images, Supplier<IntSet> flipped,
											 RenderTargets renderTargets) {
		for (int i = 0; i < renderTargets.getRenderTargetCount(); i++) {
			final int index = i;

			final String name = "colorimg" + i;

			if (!images.hasImage(name)) continue;

            final IntSupplier textureID = () -> renderTargets.getColorTexture(index, flipped.get());

			final InternalTextureFormat internalFormat = renderTargets.getOrCreate(index).getInternalFormat();

			images.addTextureImage(textureID, internalFormat, name);
		}
	}

	public static boolean hasShadowImages(ImageHolder images) {
		if (images == null) return false;
		for (int i = 0; i < PackShadowDirectives.MAX_SHADOW_COLOR_BUFFERS_IRIS; i++) {
			if (images.hasImage("shadowcolorimg" + i)) return true;
		}
		return false;
	}

	public static boolean hasRenderTargetImages(ImageHolder images, RenderTargets targets) {
		for (int i = 0; i < targets.getRenderTargetCount(); i++) {
			if (images != null && images.hasImage("colorimg" + i)) {
				return true;
			}
		}
		return false;
	}

    public static void addShadowColorImages(ImageHolder images, ShadowRenderTargets shadowRenderTargets, IntSet flipped) {
        final IntSet flippedSnapshot = flipped == null ? null : ReadOnlyIntSets.view(new IntLinkedOpenHashSet(flipped));
		if (images == null) {
			return;
		}
		for (int i = 0; i < shadowRenderTargets.getNumColorTextures(); i++) {
			final int index = i;
			final String name = "shadowcolorimg" + i;
			if (!images.hasImage(name)) continue;
			RenderTarget target = shadowRenderTargets.getOrCreate(index);

			IntSupplier textureID;
            if (flippedSnapshot == null) {
				textureID = () -> shadowRenderTargets.getColorTextureId(index);
			} else {
                textureID = () -> flippedSnapshot.contains(index) ? shadowRenderTargets.get(index).getAltTexture() : shadowRenderTargets.get(index).getMainTexture();
			}
			images.addTextureImage(textureID, target.getInternalFormat(), name);
		}
	}

	public static void addCustomImages(ImageHolder images, Set<GlImage> customImages) {
		customImages.forEach(image -> {
			images.addTextureImage(image::getId, image.getInternalFormat(), image.getName());
		});
	}
}

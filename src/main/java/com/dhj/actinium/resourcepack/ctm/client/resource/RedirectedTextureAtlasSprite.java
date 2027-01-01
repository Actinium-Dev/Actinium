// Derived from Continuity-For-Actinium (4281538), PepperCode1 and contributors.
// SPDX-License-Identifier: LGPL-3.0-only
package com.dhj.actinium.resourcepack.ctm.client.resource;

import java.io.IOException;
import java.util.function.Function;

import com.dhj.actinium.resourcepack.ctm.client.CtmRuleTypes;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.PngSizeInfo;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.util.ResourceLocation;

public class RedirectedTextureAtlasSprite extends TextureAtlasSprite {
	public RedirectedTextureAtlasSprite(ResourceLocation location) {
		super(location.toString());
	}

	@Override
	public boolean hasCustomLoader(IResourceManager manager, ResourceLocation location) {
		return location.getPath().startsWith(ResourceRedirectHandler.PATH_START);
	}

	@Override
	public boolean load(IResourceManager manager, ResourceLocation location, Function<ResourceLocation, TextureAtlasSprite> textureGetter) {
		try {
			ResourceLocation redirectedLocation = ResourceRedirectHandler.redirect(location);
			IResource resource = manager.getResource(redirectedLocation);
			PngSizeInfo sizeInfo = PngSizeInfo.makeFromResource(resource);
			resource = manager.getResource(redirectedLocation);
			boolean animated = resource.getMetadata("animation") != null;
			loadSprite(sizeInfo, animated);
			int mipmapLevels = Minecraft.getMinecraft().gameSettings.mipmapLevels;
			loadSpriteFrames(resource, mipmapLevels + 1);
			generateMipmaps(mipmapLevels);
			return false;
		} catch (IOException e) {
			CtmRuleTypes.LOGGER.error("Failed to load redirected sprite '{}'", location, e);
			// Forge 1.12 skips stitching on true, contrary to TextureAtlasSprite.load's Javadoc.
			return true;
		}
	}
}

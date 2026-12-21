// Derived from Continuity-For-Actinium (4281538), PepperCode1 and contributors.
// SPDX-License-Identifier: LGPL-3.0-only
package com.dhj.actinium.resourcepack.ctm.client.util;

import java.util.Map;
import java.util.Set;

import javax.annotation.Nullable;

import com.google.common.collect.MapMaker;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.util.ResourceLocation;

public final class RenderUtil {
	// Avoid contention between chunk builders and let old atlases release their sprites.
	private static final ThreadLocal<Map<TextureAtlasSprite, ResourceLocation>> SPRITE_IDS =
			ThreadLocal.withInitial(() -> new MapMaker().weakKeys().makeMap());

	private RenderUtil() {
	}

	public static boolean matchesSprite(Set<ResourceLocation> tiles, @Nullable TextureAtlasSprite sprite) {
		if (sprite == null) return false;
		ResourceLocation id = SPRITE_IDS.get().computeIfAbsent(sprite, key -> new ResourceLocation(key.getIconName()));
		return tiles.contains(id);
	}

	public static boolean isMissingSprite(TextureAtlasSprite sprite) {
		return sprite.getIconName().equals(TextureMap.LOCATION_MISSING_TEXTURE.toString())
				|| sprite.getIconName().equals(TextureMap.LOCATION_MISSING_TEXTURE.getPath());
	}
}

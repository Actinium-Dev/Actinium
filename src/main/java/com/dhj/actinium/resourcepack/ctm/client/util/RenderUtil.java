// Derived from Continuity-For-Actinium (4281538), PepperCode1 and contributors.
// SPDX-License-Identifier: LGPL-3.0-only
package com.dhj.actinium.resourcepack.ctm.client.util;

import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.Set;

import javax.annotation.Nullable;

import com.google.common.collect.MapMaker;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.util.ResourceLocation;

public final class RenderUtil {
	// Avoid contention between chunk builders and let old atlases release their sprites.
	private static final ThreadLocal<SpriteIds> SPRITE_IDS = ThreadLocal.withInitial(SpriteIds::new);

	private static final class SpriteIds {
		private final Map<TextureAtlasSprite, SpriteId> ids = new MapMaker().weakKeys().makeMap();
		private SpriteId last;

		ResourceLocation get(TextureAtlasSprite sprite) {
			// The rules for one face repeatedly check the same sprite. Neither the
			// hot entry nor the backing map may keep an old atlas alive.
			if (last == null || last.get() != sprite) {
				last = ids.computeIfAbsent(sprite, SpriteId::new);
			}
			return last.id;
		}
	}

	private static final class SpriteId extends WeakReference<TextureAtlasSprite> {
		private final ResourceLocation id;

		SpriteId(TextureAtlasSprite sprite) {
			super(sprite);
			id = new ResourceLocation(sprite.getIconName());
		}
	}

	private RenderUtil() {
	}

	public static boolean matchesSprite(Set<ResourceLocation> tiles, @Nullable TextureAtlasSprite sprite) {
		if (sprite == null) return false;
		return tiles.contains(spriteId(sprite));
	}

	public static ResourceLocation spriteId(TextureAtlasSprite sprite) {
		return SPRITE_IDS.get().get(sprite);
	}

	public static boolean isMissingSprite(TextureAtlasSprite sprite) {
		return sprite.getIconName().equals(TextureMap.LOCATION_MISSING_TEXTURE.toString())
				|| sprite.getIconName().equals(TextureMap.LOCATION_MISSING_TEXTURE.getPath());
	}
}

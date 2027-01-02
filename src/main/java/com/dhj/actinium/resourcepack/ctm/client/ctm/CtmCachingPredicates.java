// Derived from Continuity-For-Actinium (4281538), PepperCode1 and contributors.
// SPDX-License-Identifier: LGPL-3.0-only
package com.dhj.actinium.resourcepack.ctm.client.ctm;

import java.util.Set;
import java.util.function.Function;

import com.dhj.actinium.resourcepack.ctm.api.client.CachingPredicates;
import com.dhj.actinium.resourcepack.ctm.client.util.RenderUtil;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.util.ResourceLocation;

/** CTM metadata targets the base texture of a face independently of its block state. */
public class CtmCachingPredicates implements CachingPredicates {
	protected final Set<ResourceLocation> spriteIdSet;

	public CtmCachingPredicates(Set<ResourceLocation> spriteIdSet) {
		this.spriteIdSet = spriteIdSet;
	}

	@Override
	public boolean affectsSprites() {
		return true;
	}

	@Override
	public boolean affectsSprite(TextureAtlasSprite sprite) {
		return RenderUtil.matchesSprite(spriteIdSet, sprite);
	}

	@Override
	public boolean affectsBlockStates() {
		return false;
	}

	@Override
	public boolean affectsBlockState(IBlockState state) {
		return true;
	}

	@Override
	public boolean isValidForMultipass() {
		// CTM Vintage transforms the texture's source quad once; generated texture sprites are not
		// recursively interpreted as another CTM definition.
		return false;
	}

	private static final class Baked extends CtmCachingPredicates implements CachingPredicates.Indexed {
		Baked(ResourceLocation id) {
			super(Set.of(id));
		}

		@Override
		public Set<ResourceLocation> requiredSprites() {
			return spriteIdSet;
		}
	}

	public static class Factory<T extends CtmDefinition> implements CachingPredicates.Factory<T> {
		@Override
		public CachingPredicates createPredicates(T properties, Function<ResourceLocation, TextureAtlasSprite> spriteGetter) {
			return new Baked(properties.getResourceId());
		}
	}
}

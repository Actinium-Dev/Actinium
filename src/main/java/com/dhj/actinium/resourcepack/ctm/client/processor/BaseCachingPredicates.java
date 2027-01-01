// Derived from Continuity-For-Actinium (4281538), PepperCode1 and contributors.
// SPDX-License-Identifier: LGPL-3.0-only
package com.dhj.actinium.resourcepack.ctm.client.processor;

import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

import javax.annotation.Nullable;

import com.dhj.actinium.resourcepack.ctm.api.client.CachingPredicates;
import com.dhj.actinium.resourcepack.ctm.client.properties.BaseCtmProperties;
import com.dhj.actinium.resourcepack.ctm.client.properties.PropertiesParsingHelper;
import com.dhj.actinium.resourcepack.ctm.client.util.RenderUtil;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.util.ResourceLocation;

public class BaseCachingPredicates implements CachingPredicates {
	@Nullable
	protected Set<ResourceLocation> spriteIdSet;
	@Nullable
	protected Predicate<IBlockState> blockStatePredicate;
	protected boolean isValidForMultipass;

	public BaseCachingPredicates(@Nullable Set<ResourceLocation> spriteIdSet, @Nullable Predicate<IBlockState> blockStatePredicate, boolean isValidForMultipass) {
		this.spriteIdSet = spriteIdSet;
		this.blockStatePredicate = blockStatePredicate;
		this.isValidForMultipass = isValidForMultipass;
	}

	@Override
	public boolean affectsSprites() {
		return spriteIdSet != null;
	}

	@Override
	public boolean affectsSprite(TextureAtlasSprite sprite) {
		return spriteIdSet != null && RenderUtil.matchesSprite(spriteIdSet, sprite);
	}

	@Override
	public boolean affectsBlockStates() {
		return blockStatePredicate != null;
	}

	@Override
	public boolean affectsBlockState(IBlockState state) {
		if (blockStatePredicate != null) {
			return blockStatePredicate.test(state);
		}
		return false;
	}

	@Override
	public boolean isValidForMultipass() {
		return isValidForMultipass;
	}

	private static final class Baked extends BaseCachingPredicates implements CachingPredicates.Indexed {
		Baked(@Nullable Set<ResourceLocation> tiles, @Nullable Predicate<IBlockState> blocks, boolean multipass) {
			super(tiles == null ? null : Set.copyOf(tiles), blocks, multipass);
		}

		@Override
		public @Nullable Block requiredBlock() {
			return blockStatePredicate instanceof PropertiesParsingHelper.BlockSelector selector ? selector.block() : null;
		}

		@Override
		public @Nullable Set<ResourceLocation> requiredSprites() {
			// A state predicate must still run in its original position, even for a sprite mismatch.
			return blockStatePredicate == null ? spriteIdSet : null;
		}
	}

	public static class Factory<T extends BaseCtmProperties> implements CachingPredicates.Factory<T> {
		protected boolean isValidForMultipass;

		public Factory(boolean isValidForMultipass) {
			this.isValidForMultipass = isValidForMultipass;
		}

		@Override
		public CachingPredicates createPredicates(T properties, Function<ResourceLocation, TextureAtlasSprite> spriteGetter) {
			return new Baked(properties.getMatchTilesSet(), properties.getMatchBlocksPredicate(), isValidForMultipass);
		}
	}
}

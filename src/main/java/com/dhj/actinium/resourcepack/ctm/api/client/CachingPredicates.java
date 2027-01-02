// Derived from Continuity-For-Actinium (4281538), PepperCode1 and contributors.
// SPDX-License-Identifier: LGPL-3.0-only
package com.dhj.actinium.resourcepack.ctm.api.client;

import java.util.Set;
import java.util.function.Function;

import javax.annotation.Nullable;

import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.util.ResourceLocation;

public interface CachingPredicates {
	boolean affectsSprites();

	boolean affectsSprite(TextureAtlasSprite sprite);

	boolean affectsBlockStates();

	boolean affectsBlockState(IBlockState state);

	boolean isValidForMultipass();

	/** Only baked selectors with a fixed necessary condition participate in snapshot indexing. */
	interface Indexed extends CachingPredicates {
		@Nullable
		default Block requiredBlock() {
			return null;
		}

		@Nullable
		default Set<ResourceLocation> requiredSprites() {
			return null;
		}
	}

	interface Factory<T extends CtmProperties> {
		CachingPredicates createPredicates(T properties, Function<ResourceLocation, TextureAtlasSprite> spriteGetter);
	}
}

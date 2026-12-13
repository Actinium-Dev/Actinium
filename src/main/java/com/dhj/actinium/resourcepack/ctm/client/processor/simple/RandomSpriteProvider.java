// Derived from Continuity-For-Actinium (4281538), PepperCode1 and contributors.
// SPDX-License-Identifier: LGPL-3.0-only
package com.dhj.actinium.resourcepack.ctm.client.processor.simple;

import javax.annotation.Nullable;

import com.dhj.actinium.resourcepack.ctm.api.client.ProcessingDataProvider;
import com.dhj.actinium.resourcepack.ctm.LinkedRandomColumns;
import com.dhj.actinium.resourcepack.ctm.client.CtmRuleTypes;
import com.dhj.actinium.resourcepack.ctm.client.processor.ProcessingDataKeys;
import com.dhj.actinium.resourcepack.ctm.client.processor.Symmetry;
import com.dhj.actinium.resourcepack.ctm.client.properties.RandomCtmProperties;
import com.dhj.actinium.resourcepack.ctm.client.util.MathUtil;
import com.dhj.actinium.resourcepack.ctm.client.util.RandomIndexProvider;
import com.dhj.actinium.world.WorldHeight;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;

public class RandomSpriteProvider implements SpriteProvider {
	protected TextureAtlasSprite[] sprites;
	protected RandomIndexProvider indexProvider;
	protected int randomLoops;
	protected Symmetry symmetry;
	protected boolean linked;
	private final boolean legacy;

	public RandomSpriteProvider(TextureAtlasSprite[] sprites, RandomIndexProvider indexProvider, int randomLoops, Symmetry symmetry, boolean linked) {
		this(sprites, indexProvider, randomLoops, symmetry, linked, false);
	}

	private RandomSpriteProvider(TextureAtlasSprite[] sprites, RandomIndexProvider indexProvider, int randomLoops, Symmetry symmetry, boolean linked, boolean legacy) {
		this.sprites = sprites;
		this.indexProvider = indexProvider;
		this.randomLoops = randomLoops;
		this.symmetry = symmetry;
		this.linked = linked;
		this.legacy = legacy;
	}

	@Override
	@Nullable
	public TextureAtlasSprite getSprite(BakedQuad quad, TextureAtlasSprite sprite, IBlockAccess level, BlockPos pos, IBlockState appearanceState, IBlockState state, long rand, ProcessingDataProvider dataProvider) {
		EnumFacing face = quad.getFace();
		if (face == null) {
			face = EnumFacing.DOWN;
		}

		int x = pos.getX();
		int y = pos.getY();
		int z = pos.getZ();

		if (linked) {
			Block block = appearanceState.getBlock();
			BlockPos.MutableBlockPos mutablePos = dataProvider.getData(ProcessingDataKeys.MUTABLE_POS).setPos(pos);

			var columns = legacy && level instanceof LinkedRandomColumns.View view ? view.linkedColumns() : null;
			if (columns != null) {
				y = columns.bottomInSlice(level, mutablePos, block);
			} else {
				int minY = y - 2;
				if (legacy) {
					WorldHeight height = WorldHeight.forAccess(level);
					// Synthetic block views delimit columns by returning air outside their data.
					minY = height != null ? height.minY() : Integer.MIN_VALUE;
				}
				y = LinkedRandomColumns.findBottom(level, mutablePos, block, minY);
			}
		}

		int side = symmetry.apply(face).getIndex();
		int seed = legacy ? MathUtil.legacyRandom(x, y, z, side, randomLoops) : MathUtil.mix(x, y, z, side, randomLoops);
		return sprites[indexProvider.getRandomIndex(seed)];
	}

	public static class Factory implements SpriteProvider.Factory<RandomCtmProperties> {
		@Override
		public SpriteProvider createSpriteProvider(TextureAtlasSprite[] sprites, RandomCtmProperties properties) {
			if (sprites.length <= 1) {
				if (sprites.length == 0) {
					CtmRuleTypes.LOGGER.error("Random texture '{}' resolved to no sprites (tiles='{}')", properties.getResourceId(), properties.getSpriteIds());
				}
				return new FixedSpriteProvider(sprites.length == 0 ? null : sprites[0]);
			}
			return new RandomSpriteProvider(sprites, properties.getIndexProviderFactory().createIndexProvider(sprites.length),
					properties.getRandomLoops(), properties.getSymmetry(), properties.getLinked(),
					properties.getResourceId().getPath().startsWith("mcpatcher/ctm/"));
		}

		@Override
		public int getSpriteAmount(RandomCtmProperties properties) {
			return properties.getSpriteIds().size();
		}
	}
}

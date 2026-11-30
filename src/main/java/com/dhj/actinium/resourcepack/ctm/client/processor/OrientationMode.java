// Derived from Continuity-For-Actinium (4281538), PepperCode1 and contributors.
// SPDX-License-Identifier: LGPL-3.0-only
package com.dhj.actinium.resourcepack.ctm.client.processor;

import com.dhj.actinium.resourcepack.ctm.client.util.QuadUtil;
import net.minecraft.block.BlockLog;
import net.minecraft.block.BlockQuartz;
import net.minecraft.block.properties.IProperty;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.util.EnumFacing;

public enum OrientationMode {
	NONE,
	STATE_AXIS,
	TEXTURE;

	public static final int[][] AXIS_ORIENTATIONS = new int[][] {
			{ 3, 3, 1, 3, 0, 2 },
			{ 0, 0, 0, 0, 0, 0 },
			{ 2, 0, 2, 0, 1, 3 }
	};

	public int getOrientation(BakedQuad quad, IBlockState state) {
		return switch (this) {
			case NONE -> 0;
			case STATE_AXIS -> {
				EnumFacing face = quad.getFace();
				if (face == null) {
					yield 0;
				}
				yield AXIS_ORIENTATIONS[stateAxis(state).ordinal()][face.ordinal()];
			}
			case TEXTURE -> QuadUtil.getTextureOrientation(quad);
		};
	}

	static EnumFacing localFace(IBlockState state, EnumFacing face) {
		return switch (stateAxis(state)) {
			case X -> face.rotateAround(EnumFacing.Axis.Z);
			case Z -> {
				EnumFacing rotated = face.rotateAround(EnumFacing.Axis.X);
				boolean legacy = state.getBlock() instanceof BlockLog || state.getBlock() instanceof BlockQuartz;
				yield legacy && face.getAxis() != EnumFacing.Axis.X ? rotated.getOpposite() : rotated;
			}
			case Y -> face;
		};
	}

	private static EnumFacing.Axis stateAxis(IBlockState state) {
		if (state.getBlock() instanceof BlockQuartz) {
			return switch (state.getValue(BlockQuartz.VARIANT)) {
				case LINES_X -> EnumFacing.Axis.X;
				case LINES_Z -> EnumFacing.Axis.Z;
				default -> EnumFacing.Axis.Y;
			};
		}
		for (IProperty<?> property : state.getPropertyKeys()) {
			if (!property.getName().equals("axis")) continue;
			Object value = state.getValue(property);
			if (value instanceof EnumFacing.Axis axis) return axis;
			if (value instanceof BlockLog.EnumAxis axis) {
				return switch (axis) {
					case X -> EnumFacing.Axis.X;
					case Z -> EnumFacing.Axis.Z;
					default -> EnumFacing.Axis.Y;
				};
			}
		}
		return EnumFacing.Axis.Y;
	}
}

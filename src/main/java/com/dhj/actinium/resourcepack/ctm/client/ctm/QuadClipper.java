// Derived from Continuity-For-Actinium (4281538), PepperCode1 and contributors.
// SPDX-License-Identifier: LGPL-3.0-only
package com.dhj.actinium.resourcepack.ctm.client.ctm;

import javax.annotation.Nullable;
import java.util.List;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.client.renderer.vertex.VertexFormatElement;
import net.minecraft.util.EnumFacing;

/** Clips model faces and remaps their texture coordinates for CTM rules. */
public final class QuadClipper {
	private static final float EPSILON = 1e-6f;
	private static final CtmSubmap[][] FACE_QUARTERS = CtmSubmap.x2Grid();

	private QuadClipper() {
	}

	/** Returns the intersections with the four sprite quadrants in reading order. */
	public static BakedQuad[] subdivide4(BakedQuad quad, TextureAtlasSprite sprite) {
		BakedQuad[] parts = new BakedQuad[4];
		for (int i = 0; i < parts.length; i++) {
			parts[i] = clipSpriteQuadrant(quad, sprite, i);
		}
		return parts;
	}

	/** Clips against sprite quadrants so a model's partial face does not repeat all four tiles. */
	@Nullable
	public static BakedQuad clipSpriteQuadrant(BakedQuad quad, TextureAtlasSprite sprite, int quadrant) {
		float minU = Float.POSITIVE_INFINITY, minV = Float.POSITIVE_INFINITY;
		float maxU = Float.NEGATIVE_INFINITY, maxV = Float.NEGATIVE_INFINITY;
		for (int i = 0; i < 4; i++) {
			float u = getU(quad, i), v = getV(quad, i);
			minU = Math.min(minU, u);
			minV = Math.min(minV, v);
			maxU = Math.max(maxU, u);
			maxV = Math.max(maxV, v);
		}
		float midU = (sprite.getMinU() + sprite.getMaxU()) * 0.5f;
		float midV = (sprite.getMinV() + sprite.getMaxV()) * 0.5f;
		float splitU = splitFraction(minU, maxU, midU);
		float splitV = splitFraction(minV, maxV, midV);
		float u0 = (quadrant & 1) == 0 ? 0 : splitU;
		float u1 = (quadrant & 1) == 0 ? splitU : 1;
		float v0 = quadrant < 2 ? 0 : splitV;
		float v1 = quadrant < 2 ? splitV : 1;
		if (u0 == u1 || v0 == v1) {
			return null;
		}
		if (u0 == 0 && v0 == 0 && u1 == 1 && v1 == 1) {
			return quad;
		}
		return subdivideUv(quad, sprite, u0, v0, u1, v1);
	}

	private static float splitFraction(float min, float max, float center) {
		if (max <= center) return 1;
		if (min >= center) return 0;
		return (center - min) / (max - min);
	}

	/** Clips the quad to a sub-rect of its UV box, expressed in 0..1 fractions of the quad. */
	private static BakedQuad subdivideUv(BakedQuad quad, TextureAtlasSprite sprite, float uMin, float vMin, float uMax, float vMax) {
		VertexFormat format = quad.getFormat();
		float[][] positions = new float[4][3];
		float[][] uvs = new float[4][2];
		for (int i = 0; i < 4; i++) {
			positions[i][0] = positionComponent(quad, i, 0);
			positions[i][1] = positionComponent(quad, i, 1);
			positions[i][2] = positionComponent(quad, i, 2);
			uvs[i][0] = getU(quad, i);
			uvs[i][1] = getV(quad, i);
		}

		float uMinF = Float.MAX_VALUE;
		float vMinF = Float.MAX_VALUE;
		float uMaxF = -Float.MAX_VALUE;
		float vMaxF = -Float.MAX_VALUE;
		for (int i = 0; i < 4; i++) {
			uMinF = Math.min(uMinF, uvs[i][0]);
			vMinF = Math.min(vMinF, uvs[i][1]);
			uMaxF = Math.max(uMaxF, uvs[i][0]);
			vMaxF = Math.max(vMaxF, uvs[i][1]);
		}
		float uSpan = uMaxF - uMinF;
		float vSpan = vMaxF - vMinF;

		// Locate the world position of each UV corner of the quad. Block-model quads are
		// axis-aligned rectangles and map their UV box affinely onto the face, so the sub-rect's
		// world corners are a bilinear interpolation of these four corners. This works for every
		// face orientation without any flip rules (texture V=0 is the top of the texture, which is
		// wherever the quad's own UVs say it is).
		float[][] corners = new float[4][3];
		corners[0] = positionAtUv(positions, uvs, uMinF, vMinF); // (minU, minV)
		corners[1] = positionAtUv(positions, uvs, uMaxF, vMinF); // (maxU, minV)
		corners[2] = positionAtUv(positions, uvs, uMaxF, vMaxF); // (maxU, maxV)
		corners[3] = positionAtUv(positions, uvs, uMinF, vMaxF); // (minU, maxV)

		// Each output vertex keeps the input winding; its (u,v) fraction maps 1:1 into the sub-rect.
		float[][] newPos = new float[4][3];
		float[][] newUvs = new float[4][2];
		for (int j = 0; j < 4; j++) {
			float fu = uSpan == 0 ? 0.5f : (uvs[j][0] - uMinF) / uSpan;
			float fv = vSpan == 0 ? 0.5f : (uvs[j][1] - vMinF) / vSpan;
			// fraction within the sub-rect
			float gu = uMin + fu * (uMax - uMin);
			float gv = vMin + fv * (vMax - vMin);
			newUvs[j][0] = uMinF + gu * uSpan;
			newUvs[j][1] = vMinF + gv * vSpan;
			bilinear(corners, gu, gv, newPos[j]);
		}

		// Write back geometry and UVs
		int[] data = quad.getVertexData().clone();
		for (int i = 0; i < 4; i++) {
			int uvIndex = format.getUvOffsetById(0) / 4 + i * format.getIntegerSize();
			data[uvIndex] = Float.floatToIntBits(newUvs[i][0]);
			data[uvIndex + 1] = Float.floatToIntBits(newUvs[i][1]);

			int posIndex = format.getOffset(0) / 4 + i * format.getIntegerSize();
			data[posIndex] = Float.floatToIntBits(newPos[i][0]);
			data[posIndex + 1] = Float.floatToIntBits(newPos[i][1]);
			data[posIndex + 2] = Float.floatToIntBits(newPos[i][2]);
		}
		return new BakedQuad(data, quad.getTintIndex(), quad.getFace(), sprite, quad.shouldApplyDiffuseLighting(), format);
	}

	/** World position of the vertex whose UV equals the given (u, v) within the quad. */
	private static float[] positionAtUv(float[][] positions, float[][] uvs, float u, float v) {
		int best = 0;
		float bestDist = Float.MAX_VALUE;
		for (int i = 0; i < 4; i++) {
			float du = uvs[i][0] - u;
			float dv = uvs[i][1] - v;
			float dist = du * du + dv * dv;
			if (dist < bestDist) {
				bestDist = dist;
				best = i;
			}
		}
		return positions[best];
	}

	/**
	 * Bilinear interpolation over the four corners ordered (minU,minV), (maxU,minV),
	 * (maxU,maxV), (minU,maxV), at fractions (u, v) of the quad's UV box. Output goes into
	 * {@code out}.
	 */
	private static void bilinear(float[][] corners, float u, float v, float[] out) {
		for (int a = 0; a < 3; a++) {
			float bottom = lerp(corners[0][a], corners[1][a], u);
			float top = lerp(corners[3][a], corners[2][a], u);
			out[a] = lerp(bottom, top, v);
		}
	}

	/** Maps a sprite quadrant to the whole sprite, preserving partial UV coverage. */
	public static BakedQuad grow(BakedQuad quad, TextureAtlasSprite sprite, int quadrant) {
		float x = quadrant == 1 || quadrant == 2 ? -1 : 0;
		float y = quadrant < 2 ? -1 : 0;
		return transformUVs(quad, sprite, sprite, CtmSubmap.fromUnitScale(2, 2, x, y));
	}

	/**
	 * Returns the UV quadrant (0..3) of the given quad, using the same convention as the CTM
	 * format: 0 = top-left, 1 = top-right, 2 = bottom-left, 3 = bottom-right (in 0..1 UV space).
	 */
	public static int getQuadrant(BakedQuad quad, TextureAtlasSprite sprite) {
		float minU = Float.MAX_VALUE;
		float minV = Float.MAX_VALUE;
		float maxU = -Float.MAX_VALUE;
		float maxV = -Float.MAX_VALUE;
		for (int i = 0; i < 4; i++) {
			float u = getU(quad, i);
			float v = getV(quad, i);
			minU = Math.min(minU, u);
			minV = Math.min(minV, v);
			maxU = Math.max(maxU, u);
			maxV = Math.max(maxV, v);
		}
		// Normalize to 0..1
		float w = sprite.getMaxU() - sprite.getMinU();
		float h = sprite.getMaxV() - sprite.getMinV();
		float nMaxU = w == 0 ? 0.5f : (maxU - sprite.getMinU()) / w;
		float nMaxV = h == 0 ? 0.5f : (maxV - sprite.getMinV()) / h;
		if (nMaxU <= 0.5f) {
			return nMaxV <= 0.5f ? 3 : 0;
		}
		return nMaxV <= 0.5f ? 2 : 1;
	}

	/** Clips custom CTM output to its region in block-face coordinates. */
	@Nullable
	public static BakedQuad clipFace(BakedQuad quad, CtmSubmap face, TextureAtlasSprite target, @Nullable CtmSubmap tile) {
		EnumFacing normal = quad.getFace();
		boolean horizontal = normal.getAxis() == EnumFacing.Axis.Y;
		if (!horizontal) {
			face = face.flipY();
		}
		if (normal == EnumFacing.NORTH || normal == EnumFacing.EAST) {
			face = face.flipX();
		}
		int widthAxis = normal.getAxis() == EnumFacing.Axis.X ? 2 : 0;
		int heightAxis = horizontal ? 2 : 1;
		VertexFormat format = quad.getFormat();
		int[] data = quad.getVertexData().clone();
		float minX = Float.POSITIVE_INFINITY, minY = Float.POSITIVE_INFINITY;
		float maxX = Float.NEGATIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY;
		for (int i = 0; i < 4; i++) {
			float x = Math.clamp(positionComponent(quad, i, widthAxis), face.getMinU(), face.getMaxU());
			float y = Math.clamp(positionComponent(quad, i, heightAxis), face.getMinV(), face.getMaxV());
			minX = Math.min(minX, x);
			maxX = Math.max(maxX, x);
			minY = Math.min(minY, y);
			maxY = Math.max(maxY, y);
			int pos = i * format.getIntegerSize() + format.getOffset(0) / Integer.BYTES;
			data[pos + widthAxis] = Float.floatToIntBits(x);
			data[pos + heightAxis] = Float.floatToIntBits(y);
			if (tile == null) {
				interpolateFaceUv(quad, data, i, widthAxis, heightAxis, x, y);
			}
		}
		if (minX == maxX || minY == maxY) {
			return null;
		}
		return tile == null ? new BakedQuad(data, quad.getTintIndex(), normal, target, quad.shouldApplyDiffuseLighting(), format)
				: assignTile(quad, data, target, tile);
	}

	/** Appends the occupied block-face quarters while preserving the quad's existing UV mapping. */
	public static void subdivideMappedFace(BakedQuad quad, List<BakedQuad> out) {
		for (var row : FACE_QUARTERS) {
			for (var region : row) {
				var clipped = clipFace(quad, region, quad.getSprite(), null);
				if (clipped != null) out.add(clipped);
			}
		}
	}

	private static void interpolateFaceUv(BakedQuad quad, int[] data, int i, int xAxis, int yAxis, float x, float y) {
		int a = (i + 1) & 3, b = (i + 3) & 3;
		float x0 = positionComponent(quad, i, xAxis), y0 = positionComponent(quad, i, yAxis);
		float dx = x - x0, dy = y - y0;
		if (dx == 0 && dy == 0) return;
		float ax = positionComponent(quad, a, xAxis) - x0, ay = positionComponent(quad, a, yAxis) - y0;
		float bx = positionComponent(quad, b, xAxis) - x0, by = positionComponent(quad, b, yAxis) - y0;
		float det = ax * by - ay * bx;
		if (det == 0) return;
		float s = (dx * by - dy * bx) / det, t = (ax * dy - ay * dx) / det;
		float u = getU(quad, i), v = getV(quad, i);
		int uv = i * quad.getFormat().getIntegerSize() + quad.getFormat().getUvOffsetById(0) / Integer.BYTES;
		data[uv] = Float.floatToIntBits(u + s * (getU(quad, a) - u) + t * (getU(quad, b) - u));
		data[uv + 1] = Float.floatToIntBits(v + s * (getV(quad, a) - v) + t * (getV(quad, b) - v));
	}

	/**
	 * Re-targets a quad's UVs onto a sub-region of the given sprite, while keeping the geometry
	 * unchanged. The quad's current UVs are treated as fractions of its original sprite's UV box
	 * and remapped into the destination submap of the destination sprite.
	 *
	 * @param quad       the quad (whose geometry is already correct)
	 * @param fromSprite the sprite the quad's current UVs are relative to
	 * @param toSprite   the destination sprite
	 * @param submap     the sub-region of the destination sprite, in 16th-pixel units
	 */
	public static BakedQuad transformUVs(BakedQuad quad, TextureAtlasSprite fromSprite, TextureAtlasSprite toSprite, CtmSubmap submap) {
		VertexFormat format = quad.getFormat();
		int[] data = quad.getVertexData().clone();

		float srcMinU = fromSprite.getMinU();
		float srcMaxU = fromSprite.getMaxU();
		float srcMinV = fromSprite.getMinV();
		float srcMaxV = fromSprite.getMaxV();
		float srcW = srcMaxU - srcMinU;
		float srcH = srcMaxV - srcMinV;

		float dstMinU = toSprite.getMinU() + (toSprite.getMaxU() - toSprite.getMinU()) * submap.getMinU();
		float dstMaxU = toSprite.getMinU() + (toSprite.getMaxU() - toSprite.getMinU()) * submap.getMaxU();
		float dstMinV = toSprite.getMinV() + (toSprite.getMaxV() - toSprite.getMinV()) * submap.getMinV();
		float dstMaxV = toSprite.getMinV() + (toSprite.getMaxV() - toSprite.getMinV()) * submap.getMaxV();

		for (int i = 0; i < 4; i++) {
			float u = getU(quad, i);
			float v = getV(quad, i);
			float uFrac = srcW == 0 ? 0.5f : (u - srcMinU) / srcW;
			float vFrac = srcH == 0 ? 0.5f : (v - srcMinV) / srcH;
			int uvIndex = format.getUvOffsetById(0) / 4 + i * format.getIntegerSize();
			data[uvIndex] = Float.floatToIntBits(lerp(dstMinU, dstMaxU, uFrac));
			data[uvIndex + 1] = Float.floatToIntBits(lerp(dstMinV, dstMaxV, vFrac));
		}

		return new BakedQuad(data, quad.getTintIndex(), quad.getFace(), toSprite, quad.shouldApplyDiffuseLighting(), format);
	}

	/** Assigns the whole output submap to the clipped quad, matching CTM Vintage's {@code setUVs}. */
	public static BakedQuad setUVs(BakedQuad quad, TextureAtlasSprite toSprite, CtmSubmap submap) {
		return assignTile(quad, quad.getVertexData().clone(), toSprite, submap);
	}

	private static BakedQuad assignTile(BakedQuad quad, int[] data, TextureAtlasSprite target, CtmSubmap tile) {
		VertexFormat format = quad.getFormat();
		float left = target.getInterpolatedU(tile.xOffset);
		float right = target.getInterpolatedU(tile.xOffset + tile.width);
		float top = target.getInterpolatedV(tile.yOffset);
		float bottom = target.getInterpolatedV(tile.yOffset + tile.height);
		for (int i = 0; i < 4; i++) {
			int uv = i * format.getIntegerSize() + format.getUvOffsetById(0) / Integer.BYTES;
			data[uv] = Float.floatToIntBits(i < 2 ? left : right);
			data[uv + 1] = Float.floatToIntBits(i == 1 || i == 2 ? bottom : top);
		}
		return new BakedQuad(data, quad.getTintIndex(), quad.getFace(), target, quad.shouldApplyDiffuseLighting(), format);
	}

	/**
	 * Rotates a quad's UVs in sprite space. 0 = identity, 1 = 90掳 (u,v)->(v,1-u), 2 = 180掳,
	 * 3 = 270掳 (matching the CTM format's {@code Quad.rotate}).
	 */
	public static BakedQuad rotate(BakedQuad quad, TextureAtlasSprite sprite, int amount) {
		if (amount % 4 == 0) {
			return quad;
		}
		VertexFormat format = quad.getFormat();
		int[] data = quad.getVertexData().clone();

		float srcMinU = sprite.getMinU();
		float srcMaxU = sprite.getMaxU();
		float srcMinV = sprite.getMinV();
		float srcMaxV = sprite.getMaxV();
		float srcW = srcMaxU - srcMinU;
		float srcH = srcMaxV - srcMinV;

		for (int i = 0; i < 4; i++) {
			float u = srcW == 0 ? 0.5f : (getU(quad, i) - srcMinU) / srcW;
			float v = srcH == 0 ? 0.5f : (getV(quad, i) - srcMinV) / srcH;
			float nu;
			float nv;
			switch (amount % 4) {
				case 1 -> {
					nu = v;
					nv = 1 - u;
				}
				case 2 -> {
					nu = 1 - u;
					nv = 1 - v;
				}
				default -> {
					nu = 1 - v;
					nv = u;
				}
			}
			int uvIndex = format.getUvOffsetById(0) / 4 + i * format.getIntegerSize();
			data[uvIndex] = Float.floatToIntBits(srcMinU + nu * srcW);
			data[uvIndex + 1] = Float.floatToIntBits(srcMinV + nv * srcH);
		}

		return new BakedQuad(data, quad.getTintIndex(), quad.getFace(), sprite, quad.shouldApplyDiffuseLighting(), format);
	}

	/** Applies a small UV offset only to the interior vertices of a subdivided quad. */
	public static BakedQuad offsetInteriorUv(BakedQuad quad, BakedQuad uvSource, TextureAtlasSprite sprite,
			float offsetU, float offsetV) {
		VertexFormat format = quad.getFormat();
		int[] data = quad.getVertexData().clone();
		float minU = Float.MAX_VALUE;
		float minV = Float.MAX_VALUE;
		float maxU = -Float.MAX_VALUE;
		float maxV = -Float.MAX_VALUE;
		for (int i = 0; i < 4; i++) {
			minU = Math.min(minU, getU(uvSource, i));
			minV = Math.min(minV, getV(uvSource, i));
			maxU = Math.max(maxU, getU(uvSource, i));
			maxV = Math.max(maxV, getV(uvSource, i));
		}

		for (int i = 0; i < 4; i++) {
			float u = getU(quad, i);
			float v = getV(quad, i);
			if (u != minU && u != maxU && v != minV && v != maxV) {
				float normalizedU = normalize(minU, maxU, u) + offsetU;
				float normalizedV = normalize(minV, maxV, v) + offsetV;
				int uvIndex = format.getUvOffsetById(0) / 4 + i * format.getIntegerSize();
				data[uvIndex] = Float.floatToIntBits(lerp(minU, maxU, normalizedU));
				data[uvIndex + 1] = Float.floatToIntBits(lerp(minV, maxV, normalizedV));
			}
		}

		return new BakedQuad(data, quad.getTintIndex(), quad.getFace(), sprite, quad.shouldApplyDiffuseLighting(), format);
	}

	static float getU(BakedQuad quad, int vertex) {
		VertexFormat format = quad.getFormat();
		if (!format.hasUvOffset(0)) {
			return 0;
		}
		int index = format.getUvOffsetById(0) / 4 + vertex * format.getIntegerSize();
		return Float.intBitsToFloat(quad.getVertexData()[index]);
	}

	static float getV(BakedQuad quad, int vertex) {
		VertexFormat format = quad.getFormat();
		if (!format.hasUvOffset(0)) {
			return 0;
		}
		int index = format.getUvOffsetById(0) / 4 + vertex * format.getIntegerSize() + 1;
		return Float.intBitsToFloat(quad.getVertexData()[index]);
	}

	static float positionComponent(BakedQuad quad, int vertex, int axis) {
		VertexFormat format = quad.getFormat();
		int index = format.getOffset(0) / 4 + vertex * format.getIntegerSize() + axis;
		return Float.intBitsToFloat(quad.getVertexData()[index]);
	}

	private static float normalize(float min, float max, float x) {
		if (Math.abs(min - max) < EPSILON) {
			return 0.5f;
		}
		return (x - min) / (max - min);
	}

	private static float lerp(float a, float b, float f) {
		return (a * (1 - f)) + (b * f);
	}
}

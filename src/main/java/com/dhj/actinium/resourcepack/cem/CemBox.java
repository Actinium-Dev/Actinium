package com.dhj.actinium.resourcepack.cem;

import net.minecraft.client.model.ModelBox;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.model.PositionTextureVertex;
import net.minecraft.client.model.TexturedQuad;
import net.minecraft.client.renderer.BufferBuilder;

import java.util.ArrayList;
import java.util.List;

/** Supplies arbitrary face UVs to both vanilla and Actinium's model mesh collectors. */
public final class CemBox extends ModelBox {
    private static final int[][] CORNERS = {{5, 1, 2, 6}, {0, 4, 7, 3}, {5, 4, 0, 1},
            {2, 3, 7, 6}, {1, 0, 3, 2}, {4, 5, 6, 7}};
    private static final int[] FACE_ORDER = {5, 4, 0, 1, 2, 3};
    private static final int[] CUSTOM_FACE_ORDER = {4, 5, 1, 0, 2, 3};
    private final boolean sprite;
    private final int spriteDepth;
    private float spriteScale = Float.NaN;
    private TexturedQuad[] scaledSprite;

    private CemBox(ModelRenderer owner, float[] box, TexturedQuad[] quads, boolean sprite) {
        super(owner, 0, 0, box[0], box[1], box[2], (int) box[3], (int) box[4], (int) box[5], 0);
        quadList = quads;
        posX2 = box[0] + box[3];
        posY2 = box[1] + box[4];
        posZ2 = box[2] + box[5];
        this.sprite = sprite;
        this.spriteDepth = (int) box[5];
    }

    public static ModelBox box(ModelRenderer owner, float[] box, float expansion, int[] offset,
                               int[][] faces) {
        float x = box[0] - expansion;
        float y = box[1] - expansion;
        float z = box[2] - expansion;
        float endX = box[0] + box[3] + expansion;
        float endY = box[1] + box[4] + expansion;
        float endZ = box[2] + box[5] + expansion;
        if (owner.mirror) {
            float swap = x;
            x = endX;
            endX = swap;
        }
        PositionTextureVertex[] vertices = {
            vertex(x, y, z), vertex(endX, y, z), vertex(endX, endY, z), vertex(x, endY, z),
            vertex(x, y, endZ), vertex(endX, y, endZ), vertex(endX, endY, endZ), vertex(x, endY, endZ)
        };
        int[][] texture = faces == null ? unfolded(offset, (int) box[3], (int) box[4], (int) box[5]) : faces;
        var quads = new ArrayList<TexturedQuad>(6);
        for (int i = 0; i < CORNERS.length; i++) {
            int[] uv = texture[faces == null ? FACE_ORDER[i] : CUSTOM_FACE_ORDER[i]];
            if (uv == null) {
                continue;
            }
            PositionTextureVertex[] corners = new PositionTextureVertex[4];
            for (int j = 0; j < corners.length; j++) {
                corners[j] = vertices[CORNERS[i][j]];
            }
            boolean reverse = faces != null && (i == 2 || i == 3);
            int u1 = reverse ? uv[2] : uv[0];
            int u2 = reverse ? uv[0] : uv[2];
            int v1 = reverse ? uv[3] : uv[1];
            int v2 = reverse ? uv[1] : uv[3];
            TexturedQuad quad = new TexturedQuad(corners, u1, v1, u2, v2, owner.textureWidth, owner.textureHeight);
            if (owner.mirror) {
                quad.flipFace();
            }
            quads.add(quad);
        }
        return new CemBox(owner, box, quads.toArray(TexturedQuad[]::new), false);
    }

    public static ModelBox sprite(ModelRenderer owner, float[] box, int[] offset, boolean mirrorV) {
        int width = (int) box[3];
        int height = (int) box[4];
        float depth = Math.max((int) box[5], 0.01F);
        float u0 = offset[0] / owner.textureWidth;
        float u1 = (offset[0] + width) / owner.textureWidth;
        float v0 = offset[1] / owner.textureHeight;
        float v1 = (offset[1] + height) / owner.textureHeight;
        if (owner.mirror) {
            float swap = u0;
            u0 = u1;
            u1 = swap;
        }
        if (mirrorV) {
            float swap = v0;
            v0 = v1;
            v1 = swap;
        }
        List<TexturedQuad> quads = new ArrayList<>();
        addSpriteFace(quads, box, new float[][]{{0, height, 0, u0, v1}, {width, height, 0, u1, v1},
                {width, 0, 0, u1, v0}, {0, 0, 0, u0, v0}});
        addSpriteFace(quads, box, new float[][]{{0, 0, depth, u0, v0}, {width, 0, depth, u1, v0},
                {width, height, depth, u1, v1}, {0, height, depth, u0, v1}});
        for (int i = 0; i < width; i++) {
            float u = u0 + (u1 - u0) * (i + 0.5F) / width;
            addSpriteFace(quads, box, new float[][]{{i, height, depth, u, v1}, {i, height, 0, u, v1},
                    {i, 0, 0, u, v0}, {i, 0, depth, u, v0}});
            addSpriteFace(quads, box, new float[][]{{i + 1, 0, depth, u, v0}, {i + 1, 0, 0, u, v0},
                    {i + 1, height, 0, u, v1}, {i + 1, height, depth, u, v1}});
        }
        for (int i = 0; i < height; i++) {
            float v = v0 + (v1 - v0) * (i + 0.5F) / height;
            addSpriteFace(quads, box, new float[][]{{0, i + 1, depth, u0, v}, {width, i + 1, depth, u1, v},
                    {width, i + 1, 0, u1, v}, {0, i + 1, 0, u0, v}});
            addSpriteFace(quads, box, new float[][]{{width, i, depth, u1, v}, {0, i, depth, u0, v},
                    {0, i, 0, u0, v}, {width, i, 0, u1, v}});
        }
        return new CemBox(owner, box, quads.toArray(TexturedQuad[]::new), true);
    }

    @Override
    public void render(BufferBuilder buffer, float scale) {
        if (!sprite) {
            super.render(buffer, scale);
            return;
        }
        for (TexturedQuad quad : spriteQuads(scale)) {
            quad.draw(buffer, 1);
        }
    }

    /** Returns pre-scaled sprite faces or null for a regular box whose vertices use the model scale. */
    public TexturedQuad[] spriteQuads(float scale) {
        if (!sprite) return null;
        if (scaledSprite != null && scale == spriteScale) {
            return scaledSprite;
        }
        scaledSprite = new TexturedQuad[quadList.length];
        float depth = Math.max(spriteDepth * scale, 0.000625F);
        float originalDepth = Math.max(spriteDepth, 0.01F);
        for (int i = 0; i < quadList.length; i++) {
            PositionTextureVertex[] vertices = new PositionTextureVertex[4];
            for (int j = 0; j < vertices.length; j++) {
                PositionTextureVertex original = quadList[i].vertexPositions[j];
                var position = original.vector3D;
                vertices[j] = new PositionTextureVertex(
                        (float) (posX1 * scale + (position.x - posX1) / 16),
                        (float) (posY1 * scale + (position.y - posY1) / 16),
                        (float) (posZ1 * scale + (position.z - posZ1) * depth / originalDepth),
                        original.texturePositionX, original.texturePositionY);
            }
            scaledSprite[i] = new TexturedQuad(vertices);
        }
        spriteScale = scale;
        return scaledSprite;
    }

    private static void addSpriteFace(List<TexturedQuad> quads, float[] origin, float[][] points) {
        PositionTextureVertex[] vertices = new PositionTextureVertex[4];
        for (int i = 0; i < 4; i++) {
            float[] point = points[i];
            vertices[i] = new PositionTextureVertex(origin[0] + point[0], origin[1] + point[1], origin[2] + point[2], point[3], point[4]);
        }
        quads.add(new TexturedQuad(vertices));
    }

    private static PositionTextureVertex vertex(float x, float y, float z) {
        return new PositionTextureVertex(x, y, z, 0, 0);
    }

    private static int[][] unfolded(int[] offset, int x, int y, int z) {
        int u = offset[0];
        int v = offset[1];
        return new int[][]{
            {u + z, v, u + z + x, v + z}, {u + z + x, v + z, u + z + 2 * x, v},
            {u + z, v + z, u + z + x, v + z + y}, {u + 2 * z + x, v + z, u + 2 * z + 2 * x, v + z + y},
            {u, v + z, u + z, v + z + y}, {u + z + x, v + z, u + 2 * z + x, v + z + y}
        };
    }
}

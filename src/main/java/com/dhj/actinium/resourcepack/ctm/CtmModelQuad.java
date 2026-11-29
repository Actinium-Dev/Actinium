package com.dhj.actinium.resourcepack.ctm;

import javax.annotation.Nullable;

import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexFormat;

/** Carries a model's tint-index rule to terrain processing without matching other models. */
final class CtmModelQuad extends BakedQuad {
    final TerrainPackRules.Rule rule;

    CtmModelQuad(BakedQuad original, TerrainPackRules.Rule rule) {
        super(original.getVertexData().clone(), original.getTintIndex(), original.getFace(), original.getSprite(),
                original.shouldApplyDiffuseLighting(), original.getFormat());
        this.rule = rule;
    }

    static BakedQuad itemLight(BakedQuad quad, @Nullable TerrainPackRules.Light light) {
        if (light == null) return quad;
        VertexFormat format = quad.getFormat();
        int stride = format.getIntegerSize();
        int[] vertices = quad.getVertexData().clone();
        if (!format.hasUvOffset(1)) {
            format = new VertexFormat(format).addElement(DefaultVertexFormats.TEX_2S);
            int[] expanded = new int[4 * format.getIntegerSize()];
            for (int vertex = 0; vertex < 4; vertex++) {
                System.arraycopy(vertices, vertex * stride, expanded, vertex * format.getIntegerSize(), stride);
            }
            vertices = expanded;
            stride = format.getIntegerSize();
        }
        int uv = format.getUvOffsetById(1) / Integer.BYTES;
        for (int vertex = 0; vertex < 4; vertex++) {
            int offset = vertex * stride + uv;
            int previous = vertices[offset];
            vertices[offset] = Math.max(previous & 0xffff, light.block() << 4)
                    | (Math.max(previous >>> 16, light.sky() << 4) << 16);
        }
        boolean shade = quad.shouldApplyDiffuseLighting() && (light.block() != 15 || light.sky() != 15);
        return new BakedQuad(vertices, quad.getTintIndex(), quad.getFace(), quad.getSprite(), shade, format);
    }
}

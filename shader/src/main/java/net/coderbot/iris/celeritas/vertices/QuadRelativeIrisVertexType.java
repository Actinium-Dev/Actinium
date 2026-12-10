package net.coderbot.iris.celeritas.vertices;

import dhj.embeddedt.embeddium.impl.gl.attribute.GlVertexAttributeFormat;
import dhj.embeddedt.embeddium.impl.gl.attribute.GlVertexFormat;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexEncoder;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexLayout;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.impl.QuadRelativeChunkVertex;
import org.jetbrains.annotations.Nullable;

import java.util.Map;

/**
 * Stores the Iris attributes shared by all corners in the quad header.
 * Mid-block coordinates remain per vertex because they depend on the vertex position.
 */
public final class QuadRelativeIrisVertexType extends QuadRelativeChunkVertex {
    private final ChunkVertexLayout layout;

    public QuadRelativeIrisVertexType(TerrainVertexFormatRequirements requirements) {
        int headerStride = HEADER_STRIDE;
        for (var attribute : TerrainVertexFormatRequirements.Attribute.VALUES) {
            if (attribute != TerrainVertexFormatRequirements.Attribute.MID_BLOCK && requirements.requires(attribute)) {
                headerStride += Integer.BYTES;
            }
        }

        var header = GlVertexFormat.builder(headerStride).addElements(HEADER_FORMAT.getAttributes());
        if (requirements.requires(TerrainVertexFormatRequirements.Attribute.MID_TEX_COORD)) {
            header.addElement("mc_midTexCoord", GlVertexFormat.NEXT_ALIGNED_POINTER,
                    GlVertexAttributeFormat.UNSIGNED_SHORT, 2, false, false);
        }
        if (requirements.requires(TerrainVertexFormatRequirements.Attribute.TANGENT)) {
            header.addElement("at_tangent", GlVertexFormat.NEXT_ALIGNED_POINTER,
                    GlVertexAttributeFormat.BYTE, 4, true, false);
        }
        if (requirements.requires(TerrainVertexFormatRequirements.Attribute.MC_ENTITY)) {
            header.addElement("mc_Entity", GlVertexFormat.NEXT_ALIGNED_POINTER,
                    GlVertexAttributeFormat.UNSIGNED_INT, 1, false, true);
        }
        if (requirements.requires(TerrainVertexFormatRequirements.Attribute.NORMAL)) {
            header.addElement("iris_Normal", GlVertexFormat.NEXT_ALIGNED_POINTER,
                    GlVertexAttributeFormat.BYTE, 3, true, false);
        }

        var vertex = VERTEX_FORMAT;
        if (requirements.requires(TerrainVertexFormatRequirements.Attribute.MID_BLOCK)) {
            vertex = GlVertexFormat.builder(VERTEX_STRIDE + Integer.BYTES).addElements(VERTEX_FORMAT.getAttributes())
                    .addElement("at_midBlock", VERTEX_STRIDE, GlVertexAttributeFormat.BYTE, 4, false, false)
                    .build();
        }
        this.layout = ChunkVertexLayout.withHeader(vertex, header.build(), 4);
    }

    @Override
    public ChunkVertexLayout getLayout() {
        return this.layout;
    }

    @Override
    public GlVertexFormat getVertexFormat() {
        return this.layout.vertex();
    }

    @Override
    public Map<String, String> getDefines() {
        var defines = super.getDefines();
        defines.remove("VERT_QUAD_RDH_FACTOR");
        return defines;
    }

    @Override
    public ChunkVertexEncoder createEncoder() {
        return new QuadRelativeIrisVertexEncoder(this.layout);
    }

    static int attributeOffset(GlVertexFormat format, String name) {
        return format.getAttributes().stream().filter(attribute -> attribute.getName().equals(name))
                .mapToInt(attribute -> attribute.getPointer()).findFirst().orElse(-1);
    }
}

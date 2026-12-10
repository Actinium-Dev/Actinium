package net.coderbot.iris.celeritas.vertices;

import dhj.embeddedt.embeddium.api.shader.vertex.BlockRenderContext;
import dhj.embeddedt.embeddium.api.shader.vertex.ExtendedDataHelper;
import dhj.embeddedt.embeddium.api.util.NormI8;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.Material;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexLayout;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.impl.QuadRelativeChunkVertex;
import net.coderbot.iris.debug.IrisGlDebug;
import net.coderbot.iris.vertices.IrisQuadView;
import net.coderbot.iris.vertices.NormalHelper;
import org.joml.Vector3f;

import static com.mitchej123.lwjgl.LWJGLServiceProvider.LWJGL;
import static net.coderbot.iris.celeritas.vertices.QuadRelativeIrisVertexType.attributeOffset;

/** Encodes Iris attributes at the same precision as the extended vertex layout. */
final class QuadRelativeIrisVertexEncoder extends IrisChunkVertexEncoder implements IrisQuadView {
    private final QuadRelativeChunkVertex.Encoder base = new QuadRelativeChunkVertex.Encoder();
    private final Vector3f normal = new Vector3f();
    private final BlockRenderContext vanillaContext = new BlockRenderContext();
    private final int headerStride;
    private final int vertexStride;
    private final int entityOffset;
    private final int normalOffset;
    private final int tangentOffset;
    private final int midTexOffset;
    private final int midBlockOffset;
    private Vertex[] vertices;

    QuadRelativeIrisVertexEncoder(ChunkVertexLayout layout) {
        this(layout, attributeOffset(layout.header().format(), "mc_Entity"), attributeOffset(layout.vertex(), "at_midBlock"));
    }

    private QuadRelativeIrisVertexEncoder(ChunkVertexLayout layout, int entityOffset, int midBlockOffset) {
        super(entityOffset >= 0, midBlockOffset >= 0);
        var header = layout.header().format();
        this.headerStride = header.getStride();
        this.vertexStride = layout.vertex().getStride();
        this.entityOffset = entityOffset;
        this.midBlockOffset = midBlockOffset;
        this.normalOffset = attributeOffset(header, "iris_Normal");
        this.tangentOffset = attributeOffset(header, "at_tangent");
        this.midTexOffset = attributeOffset(header, "mc_midTexCoord");
    }

    @Override
    public long write(long ptr, Material material, Vertex vertex, int sectionIndex) {
        throw new UnsupportedOperationException("Quad-relative encoding requires a complete quad");
    }

    @Override
    public void writePrimitive(long ptr, Material material, Vertex[] vertices, int sectionIndex) {
        this.base.prepare(vertices);
        this.base.writeQuad(ptr, material, vertices, sectionIndex, 0, this.headerStride, this.vertexStride);

        BlockRenderContext ctx = this.context == null ? this.vanillaContext : this.context;
        if (this.entityOffset >= 0) {
            LWJGL.memPutInt(ptr + this.entityOffset, ((ctx.blockId + 1) << 1) | (ctx.renderType & 1));
            IrisGlDebug.logTerrainMaterialSample("encoder", ctx.blockId, ctx.renderType, ctx.lightValue,
                    ctx.localPosX, ctx.localPosY, ctx.localPosZ, vertices[0].u, vertices[0].v);
        }
        if (this.midBlockOffset >= 0) {
            long midBlock = ptr + this.headerStride + this.midBlockOffset;
            for (var vertex : vertices) {
                int packed = ExtendedDataHelper.computeMidBlock(vertex.x, vertex.y, vertex.z, ctx.localPosX, ctx.localPosY, ctx.localPosZ);
                LWJGL.memPutInt(midBlock, (packed & 0xFFFFFF) | ((ctx.lightValue & 0xFF) << 24));
                midBlock += this.vertexStride;
            }
        }
        if (this.midTexOffset >= 0) {
            float u = 0;
            float v = 0;
            for (var vertex : vertices) {
                u += vertex.u;
                v += vertex.v;
            }
            LWJGL.memPutInt(ptr + this.midTexOffset, ExtendedChunkVertexType.encodeMidTexture(u * 0.25f, v * 0.25f));
        }
        if (this.normalOffset >= 0 || this.tangentOffset >= 0) {
            this.vertices = vertices;
            try {
                NormalHelper.computeFaceNormal(this.normal, this);
                if (this.normalOffset >= 0) {
                    LWJGL.memPutInt(ptr + this.normalOffset, NormI8.pack(this.normal));
                }
                if (this.tangentOffset >= 0) {
                    LWJGL.memPutInt(ptr + this.tangentOffset,
                            NormalHelper.computeTangent(this.normal.x, this.normal.y, this.normal.z, this));
                }
            } finally {
                this.vertices = null;
            }
        }
    }

    @Override
    public float x(int index) {
        return this.vertices[index].x;
    }

    @Override
    public float y(int index) {
        return this.vertices[index].y;
    }

    @Override
    public float z(int index) {
        return this.vertices[index].z;
    }

    @Override
    public float u(int index) {
        return this.vertices[index].u;
    }

    @Override
    public float v(int index) {
        return this.vertices[index].v;
    }
}

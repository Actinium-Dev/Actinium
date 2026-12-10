package net.coderbot.iris.celeritas.vertices;

import net.coderbot.iris.debug.IrisGlDebug;
import net.coderbot.iris.vertices.NormalHelper;
import dhj.embeddedt.embeddium.api.util.NormI8;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.Material;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexEncoder;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.impl.VanillaLikeChunkVertex;
import org.joml.Vector3f;
import dhj.embeddedt.embeddium.api.shader.vertex.BlockRenderContext;
import dhj.embeddedt.embeddium.api.shader.vertex.ExtendedDataHelper;

import static com.mitchej123.lwjgl.LWJGLServiceProvider.LWJGL;

public class ExtendedChunkVertexEncoder extends IrisChunkVertexEncoder {
    private static final float TEX_CENTROID_BIAS = 1.0f / 32768.0f;

    private final ExtendedChunkVertexType vertexType;
    private final ChunkVertexEncoder baseEncoder = VanillaLikeChunkVertex.createBaseEncoder();
    private final LwjglQuadView quad = new LwjglQuadView();
    private final Vector3f normal = new Vector3f();
    private final int midTexOffset;
    private final int tangentOffset;
    private final int normalOffset;
    private final int mcEntityOffset;
    private final int midBlockOffset;
    private final int texCoordOffset;
    private final int stride;

    private int vertexCount;
    private float uSum;
    private float vSum;

    public ExtendedChunkVertexEncoder(ExtendedChunkVertexType vertexType) {
        super(vertexType.requires(TerrainVertexFormatRequirements.Attribute.MC_ENTITY),
                vertexType.requires(TerrainVertexFormatRequirements.Attribute.MID_BLOCK));
        this.vertexType = vertexType;
        this.midTexOffset = getOffset(TerrainVertexFormatRequirements.Attribute.MID_TEX_COORD, "mc_midTexCoord");
        this.tangentOffset = getOffset(TerrainVertexFormatRequirements.Attribute.TANGENT, "at_tangent");
        this.normalOffset = getOffset(TerrainVertexFormatRequirements.Attribute.NORMAL, "iris_Normal");
        this.mcEntityOffset = getOffset(TerrainVertexFormatRequirements.Attribute.MC_ENTITY, "mc_Entity");
        this.midBlockOffset = getOffset(TerrainVertexFormatRequirements.Attribute.MID_BLOCK, "at_midBlock");
        this.texCoordOffset = vertexType.getVertexFormat().getAttribute("a_TexCoord").getPointer();
        this.stride = vertexType.getVertexFormat().getStride();
    }

    @Override
    public void finishRenderingBlock() {
        super.finishRenderingBlock();
        this.vertexCount = 0;
        this.uSum = 0.0f;
        this.vSum = 0.0f;
    }

    @Override
    public long write(long ptr, Material material, Vertex vertex, int sectionIndex) {
        if (this.midTexOffset >= 0) {
            this.uSum += vertex.u;
            this.vSum += vertex.v;
        }
        if (needsQuadData()) {
            this.vertexCount++;
        }

        vertex.rdhFactor = 0;
        this.baseEncoder.write(ptr, material, vertex, sectionIndex);

        BlockRenderContext ctx = this.context;
        if (this.mcEntityOffset >= 0 || this.midBlockOffset >= 0) {
            if (ctx == null) {
                ctx = new BlockRenderContext();
            }
        }

        if (this.mcEntityOffset >= 0) {
            LWJGL.memPutInt(ptr + this.mcEntityOffset, ((ctx.blockId + 1) << 1) | (ctx.renderType & 1));
            if (this.vertexCount == 1) {
                IrisGlDebug.logTerrainMaterialSample(
                        "encoder",
                        ctx.blockId,
                        ctx.renderType,
                        ctx.lightValue,
                        ctx.localPosX,
                        ctx.localPosY,
                        ctx.localPosZ,
                        vertex.u,
                        vertex.v
                );
            }
        }

        if (this.midBlockOffset >= 0) {
            int midBlock = ExtendedDataHelper.computeMidBlock(vertex.x, vertex.y, vertex.z, ctx.localPosX, ctx.localPosY, ctx.localPosZ);
            LWJGL.memPutInt(ptr + this.midBlockOffset, midBlock);
            LWJGL.memPutByte(ptr + this.midBlockOffset + 3L, ctx.lightValue);
        }

        if (needsQuadData() && this.vertexCount == 4) {
            this.vertexCount = 0;

            if (this.midTexOffset >= 0) {
                int midUV = ExtendedChunkVertexType.encodeMidTexture(this.uSum * 0.25f, this.vSum * 0.25f);
                writeQuadInt(ptr, this.midTexOffset, midUV);

                float midU = this.uSum * 0.25f;
                float midV = this.vSum * 0.25f;
                for (int vertexIndex = 0; vertexIndex < 4; vertexIndex++) {
                    long uvBase = ptr - (long) (3 - vertexIndex) * this.stride + this.texCoordOffset;
                    float vertexU = LWJGL.memGetFloat(uvBase);
                    float vertexV = LWJGL.memGetFloat(uvBase + 4L);

                    LWJGL.memPutFloat(uvBase, vertexU + (vertexU < midU ? TEX_CENTROID_BIAS : -TEX_CENTROID_BIAS));
                    LWJGL.memPutFloat(uvBase + 4L, vertexV + (vertexV < midV ? TEX_CENTROID_BIAS : -TEX_CENTROID_BIAS));
                }
                logMidTextureSample(ptr, midU, midV);
                this.uSum = 0.0f;
                this.vSum = 0.0f;
            }

            if (this.normalOffset >= 0 || this.tangentOffset >= 0) {
                this.quad.setup(ptr, this.stride);
                NormalHelper.computeFaceNormal(this.normal, this.quad);
                if (this.normalOffset >= 0) {
                    writeQuadInt(ptr, this.normalOffset, NormI8.pack(this.normal));
                }
                if (this.tangentOffset >= 0) {
                    int tangent = NormalHelper.computeTangent(this.normal.x(), this.normal.y(), this.normal.z(), this.quad);
                    writeQuadInt(ptr, this.tangentOffset, tangent);
                }
            }
        }

        return ptr + this.stride;
    }

    private void logMidTextureSample(long ptr, float midU, float midV) {
        BlockRenderContext ctx = this.context;
        if (ctx == null || !IrisGlDebug.shouldLogTerrainMidTex(ctx.blockId)) {
            return;
        }

        float[] vertexUs = new float[4];
        float[] vertexVs = new float[4];
        for (int vertexIndex = 0; vertexIndex < 4; vertexIndex++) {
            long uvBase = ptr - (long) (3 - vertexIndex) * this.stride + this.texCoordOffset;
            vertexUs[vertexIndex] = LWJGL.memGetFloat(uvBase);
            vertexVs[vertexIndex] = LWJGL.memGetFloat(uvBase + 4L);
        }

        IrisGlDebug.logTerrainMidTexSample(
                ctx.blockId,
                ctx.localPosX,
                ctx.localPosY,
                ctx.localPosZ,
                midU,
                midV,
                vertexUs,
                vertexVs
        );
    }

    private int getOffset(TerrainVertexFormatRequirements.Attribute attribute, String name) {
        return this.vertexType.requires(attribute) ? this.vertexType.getVertexFormat().getAttribute(name).getPointer() : -1;
    }

    private boolean needsQuadData() {
        return this.midTexOffset >= 0 || this.normalOffset >= 0 || this.tangentOffset >= 0;
    }

    private void writeQuadInt(long ptr, int offset, int value) {
        for (int vertexIndex = 0; vertexIndex < 4; vertexIndex++) {
            LWJGL.memPutInt(ptr - (long) vertexIndex * this.stride + offset, value);
        }
    }

}


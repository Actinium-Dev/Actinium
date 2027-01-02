package dhj.embeddedt.embeddium.impl.render.chunk.compile;

import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import dhj.embeddedt.embeddium.impl.gl.util.VertexRange;
import dhj.embeddedt.embeddium.impl.model.quad.properties.ModelQuadFacing;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import dhj.embeddedt.embeddium.impl.render.chunk.data.BuiltRenderSectionData;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.Material;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.parameters.AlphaCutoffParameter;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexEncoder;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.impl.CompactChunkVertex;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.BufferOverflowException;
import java.nio.ByteBuffer;
import java.util.Map;

import static dhj.embeddedt.embeddium.impl.model.quad.properties.ModelQuadFacing.NEG_Z;
import static dhj.embeddedt.embeddium.impl.model.quad.properties.ModelQuadFacing.POS_X;
import static dhj.embeddedt.embeddium.impl.model.quad.properties.ModelQuadFacing.UNASSIGNED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ChunkBuildBuffersGLTest extends GLStateManagerIntegrationFixture {
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void copiesOnlyWrittenRangesAndKeepsEarlierMeshesIndependent(boolean sorted) {
        var pass = TerrainRenderPass.builder().name("test").vertexType(new CompactChunkVertex())
                .primitiveType(QuadPrimitiveType.TRIANGULATED).useReverseOrder(sorted)
                .useTranslucencySorting(sorted).build();
        var material = new Material(pass, AlphaCutoffParameter.ZERO, false);
        var buffers = new ChunkBuildBuffers(null);
        try {
            buffers.init(new BuiltRenderSectionData(), 1);
            var builder = buffers.get(pass);
            assertNull(buffers.createMesh(pass, 0, 0, 0));
            push(buffers, material, NEG_Z, 3);
            push(buffers, material, POS_X, 1);
            push(buffers, material, NEG_Z, 2);
            var first = builder.getVertexBuffer(POS_X);
            assertThrows(BufferOverflowException.class, () -> first.copyTo(ByteBuffer.allocate(1)));
            var expected = ByteBuffer.allocate(3 * pass.bytesPerPrimitive());
            expected.put(first.slice());
            if (!sorted) expected.put(builder.getVertexBuffer(NEG_Z).slice());
            expected.flip();

            var mesh = buffers.createMesh(pass, 0, 0, 0);
            try {
                assertEquals(expected, mesh.vertexBuffer().getDirectBuffer());
                if (sorted) {
                    assertEquals(Map.of(UNASSIGNED, new VertexRange(0, 12)), mesh.ranges());
                    assertNotNull(mesh.indexBuffer());
                } else {
                    assertEquals(Map.of(POS_X, new VertexRange(0, 4), NEG_Z, new VertexRange(4, 8)), mesh.ranges());
                    assertNull(mesh.indexBuffer());
                }
                var repeated = buffers.createMesh(pass, 0, 0, 0);
                try {
                    assertEquals(expected, repeated.vertexBuffer().getDirectBuffer());
                    if (sorted) assertEquals(mesh.indexBuffer().getDirectBuffer(), repeated.indexBuffer().getDirectBuffer());
                } finally {
                    repeated.free();
                }
                buffers.resetForTask();
                buffers.init(new BuiltRenderSectionData(), 2);
                push(buffers, material, POS_X, 7);
                var smaller = buffers.createMesh(pass, 0, 0, 0);
                try {
                    assertEquals(first.slice(), smaller.vertexBuffer().getDirectBuffer());
                    assertEquals(expected, mesh.vertexBuffer().getDirectBuffer());
                } finally {
                    smaller.free();
                }
            } finally {
                mesh.free();
            }
        } finally {
            buffers.destroy();
        }
    }

    private static void push(ChunkBuildBuffers buffers, Material material, ModelQuadFacing facing, int z) {
        var quad = ChunkVertexEncoder.Vertex.uninitializedQuad();
        quad[1].x = quad[2].x = quad[2].y = quad[3].y = 1;
        for (var vertex : quad) vertex.z = z;
        buffers.get(material).getVertexBuffer(facing).push(quad, material);
    }
}

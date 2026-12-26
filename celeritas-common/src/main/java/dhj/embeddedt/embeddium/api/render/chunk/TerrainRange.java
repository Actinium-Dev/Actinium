package dhj.embeddedt.embeddium.api.render.chunk;

/**
 * A read-only allocation snapshot. Buffer names and offsets may change on arena migration.
 *
 * @param geometryId renderer-local geometry generation
 * @param indexId positive for resident indices, negative for temporary camera indices, zero for shared indices
 * @param vertexBuffer current vertex buffer name
 * @param indexBuffer current per-section index buffer name, zero for shared indices
 * @param baseVertex vertex offset in the bound geometry page
 * @param vertexCount actual number of vertices, excluding allocation padding
 * @param firstIndex offset in 32-bit index elements
 * @param indexCount number of per-section indices, zero for shared indices
 */
public record TerrainRange(long geometryId, long indexId, int vertexBuffer, int indexBuffer,
                           int baseVertex, int vertexCount, int firstIndex, int indexCount) {
}

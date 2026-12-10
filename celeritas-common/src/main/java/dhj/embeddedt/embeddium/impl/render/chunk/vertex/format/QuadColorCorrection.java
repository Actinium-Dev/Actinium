package dhj.embeddedt.embeddium.impl.render.chunk.vertex.format;

/** Encodes the per-quad correction for bilinear color interpolation across the 0-2 diagonal. */
public final class QuadColorCorrection {
    private QuadColorCorrection() {}

    /** Packs four signed channels, with red in the lowest bits. */
    public static int encode(ChunkVertexEncoder.Vertex[] vertices, int bits) {
        if (vertices.length != 4 || hasRepeatedPosition(vertices)) {
            return 0;
        }

        float scale = ((1 << (bits - 1)) - 1) / 510.0F;
        int mask = (1 << bits) - 1;
        int factor = 0;
        for (int channel = 0; channel < 4; channel++) {
            int shift = channel * 8;
            int difference = ((vertices[3].color >>> shift) & 0xFF) + ((vertices[1].color >>> shift) & 0xFF)
                    - ((vertices[0].color >>> shift) & 0xFF) - ((vertices[2].color >>> shift) & 0xFF);
            factor |= (Math.round(difference * scale) & mask) << (channel * bits);
        }
        return factor;
    }

    /** A triangle encoded as a quad has no fourth corner for bilinear interpolation. */
    private static boolean hasRepeatedPosition(ChunkVertexEncoder.Vertex[] vertices) {
        for (int i = 0; i < vertices.length; i++) {
            var first = vertices[i];
            for (int j = i + 1; j < vertices.length; j++) {
                var second = vertices[j];
                if (first.x == second.x && first.y == second.y && first.z == second.z) {
                    return true;
                }
            }
        }
        return false;
    }
}

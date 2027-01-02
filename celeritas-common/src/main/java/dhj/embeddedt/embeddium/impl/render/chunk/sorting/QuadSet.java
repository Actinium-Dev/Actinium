package dhj.embeddedt.embeddium.impl.render.chunk.sorting;

public record QuadSet(int count, float[] centers, float[] bounds, float[] normals, float[] dots, byte[] facings) implements QuadInput {
    static final float EPSILON = 1e-4f;
    static final float OVERLAP_EPSILON = 0.008f;

    public QuadSet {
        if (count < 0) {
            throw new IllegalArgumentException("count must be non-negative");
        }

        if (centers.length != count * 3) {
            throw new IllegalArgumentException("centers length must be count * 3");
        }

        if (bounds.length != count * 6) {
            throw new IllegalArgumentException("bounds length must be count * 6");
        }

        if (normals.length != count * 3) {
            throw new IllegalArgumentException("normals length must be count * 3");
        }

        if (dots.length != count) {
            throw new IllegalArgumentException("dots length must be count");
        }

        if (facings.length != count) {
            throw new IllegalArgumentException("facings length must be count");
        }
    }

    @Override
    public float[] retainedCenters() {
        return centers;
    }

    public record Bounds(float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
        public float minDot(float nx, float ny, float nz) {
            return nx * (nx >= 0 ? minX : maxX) + ny * (ny >= 0 ? minY : maxY) + nz * (nz >= 0 ? minZ : maxZ);
        }

        public float maxDot(float nx, float ny, float nz) {
            return nx * (nx >= 0 ? maxX : minX) + ny * (ny >= 0 ? maxY : minY) + nz * (nz >= 0 ? maxZ : minZ);
        }
    }
}

package dhj.embeddedt.embeddium.impl.render.chunk.sorting;

import dhj.embeddedt.embeddium.impl.model.quad.properties.ModelQuadFacing;

import static dhj.embeddedt.embeddium.impl.render.chunk.sorting.QuadSet.EPSILON;
import static dhj.embeddedt.embeddium.impl.render.chunk.sorting.QuadSet.OVERLAP_EPSILON;

/** Only the prefix given by count is valid. All reads finish before the recorder is reused. */
interface QuadInput {
    int count();
    float[] centers();
    float[] bounds();
    float[] normals();
    float[] dots();
    byte[] facings();

    /** Dynamic sorting alone retains the coordinates beyond the analysis. */
    float[] retainedCenters();

    /**
     * The smallest projection of the quad's bounds onto {@code (nx, ny, nz)}. The nearest corner is the one that is
     * lowest along each axis the direction points up, and highest along each axis it points down, so no corner
     * enumeration is needed.
     */
    default float minDot(int quad, float nx, float ny, float nz) {
        int boundOffset = quad * 6;

        return nx * (nx >= 0 ? bounds()[boundOffset + 0] : bounds()[boundOffset + 3])
                + ny * (ny >= 0 ? bounds()[boundOffset + 1] : bounds()[boundOffset + 4])
                + nz * (nz >= 0 ? bounds()[boundOffset + 2] : bounds()[boundOffset + 5]);
    }

    /**
     * The largest projection of the quad's bounds onto {@code (nx, ny, nz)}: {@link #minDot} with the corner choices
     * reversed.
     */
    default float maxDot(int quad, float nx, float ny, float nz) {
        int boundOffset = quad * 6;

        return nx * (nx >= 0 ? bounds()[boundOffset + 3] : bounds()[boundOffset + 0])
                + ny * (ny >= 0 ? bounds()[boundOffset + 4] : bounds()[boundOffset + 1])
                + nz * (nz >= 0 ? bounds()[boundOffset + 5] : bounds()[boundOffset + 2]);
    }

    default boolean isCoplanar(int a, int b) {
        float normalDot = normalDot(a, b);

        if (Math.abs(Math.abs(normalDot) - 1.0f) > EPSILON) {
            return false;
        }

        float offsetB = normalDot < 0 ? -dots()[b] : dots()[b];
        return Math.abs(dots()[a] - offsetB) < EPSILON;
    }

    default float normalDot(int a, int b) {
        int ao = a * 3, bo = b * 3;

        return normals()[ao] * normals()[bo] + normals()[ao + 1] * normals()[bo + 1] + normals()[ao + 2] * normals()[bo + 2];
    }

    default boolean isDegenerate(int quad) {
        int normalOffset = quad * 3;

        return normals()[normalOffset] == 0 && normals()[normalOffset + 1] == 0 && normals()[normalOffset + 2] == 0;
    }

    default float normalX(int quad) {
        return normals()[quad * 3];
    }

    default float normalY(int quad) {
        return normals()[quad * 3 + 1];
    }

    default float normalZ(int quad) {
        return normals()[quad * 3 + 2];
    }

    default ModelQuadFacing facing(int quad) {
        return ModelQuadFacing.VALUES[facings()[quad]];
    }

    default QuadSet.Bounds union() {
        float minX = Float.POSITIVE_INFINITY, minY = Float.POSITIVE_INFINITY, minZ = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY, maxZ = Float.NEGATIVE_INFINITY;

        for (int quad = 0; quad < count(); quad++) {
            if (isDegenerate(quad)) continue;

            int boundOffset = quad * 6;

            minX = Math.min(minX, bounds()[boundOffset + 0]);
            minY = Math.min(minY, bounds()[boundOffset + 1]);
            minZ = Math.min(minZ, bounds()[boundOffset + 2]);
            maxX = Math.max(maxX, bounds()[boundOffset + 3]);
            maxY = Math.max(maxY, bounds()[boundOffset + 4]);
            maxZ = Math.max(maxZ, bounds()[boundOffset + 5]);
        }

        return new QuadSet.Bounds(minX, minY, minZ, maxX, maxY, maxZ);
    }

    /** if p must be drawn before q */
    default boolean isSeenThrough(int p, int q) {
        if (isCoplanar(p, q)) return false;

        float qnx = normalX(q), qny = normalY(q), qnz = normalZ(q);
        float pnx = normalX(p), pny = normalY(p), pnz = normalZ(p);
        float pMin = minDot(p, qnx, qny, qnz), qMax = maxDot(q, pnx, pny, pnz);

        // only a quad spanning the other's normal can overhang its plane; a flat one is a real separation, however small
        float pTol = maxDot(p, qnx, qny, qnz) - pMin > EPSILON ? OVERLAP_EPSILON : EPSILON;
        float qTol = qMax - minDot(q, pnx, pny, pnz) > EPSILON ? OVERLAP_EPSILON : EPSILON;

        return pMin < dots()[q] - pTol && qMax > dots()[p] + qTol;
    }

    default float boundsMin(int quad, int axis) {
        return bounds()[quad * 6 + axis];
    }

    default float boundsMax(int quad, int axis) {
        return bounds()[quad * 6 + 3 + axis];
    }
}

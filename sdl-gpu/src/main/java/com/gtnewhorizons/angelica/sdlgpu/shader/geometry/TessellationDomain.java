package com.gtnewhorizons.angelica.sdlgpu.shader.geometry;

/** Generates normalized gl_TessCoord values and independent primitives for one patch. */
public record TessellationDomain(Primitive primitive, Spacing spacing, boolean clockwise, boolean pointMode) {
    private static final int MAX_LEVEL = 64;
    private static final Mesh EMPTY = new Mesh(new float[0], new int[0]);

    public enum Primitive { TRIANGLES, QUADS, ISOLINES }

    public enum Spacing { EQUAL, FRACTIONAL_EVEN, FRACTIONAL_ODD }

    /** Each index addresses a triple of consecutive floats in coordinates. */
    public record Mesh(float[] coordinates, int[] indices) {}

    public int primitiveVertices() {
        return pointMode ? 1 : primitive == Primitive.ISOLINES ? 2 : 3;
    }

    public Mesh generate(float outer0, float outer1, float outer2, float outer3, float inner0, float inner1) {
        // A NaN or nonpositive relevant outer level discards the whole patch.
        if (!(outer0 > 0 && outer1 > 0)) return EMPTY;
        if (primitive == Primitive.ISOLINES) return isolines(outer0, outer1);
        if (!(outer2 > 0) || primitive == Primitive.QUADS && !(outer3 > 0)) return EMPTY;

        float[] left = divide(outer0, false);
        float[] bottom = divide(outer1, false);
        float[] right = divide(outer2, false);
        int perimeter = left.length + bottom.length + right.length - 3;
        if (primitive == Primitive.TRIANGLES) {
            return triangles(new float[][]{left, bottom, right}, perimeter, inner0);
        }
        float[] top = divide(outer3, false);
        return quads(new float[][]{left, bottom, right, top}, perimeter + top.length - 1, inner0, inner1);
    }

    private static int roundedLevel(float level) {
        return level > 1 ? (int) Math.ceil(Math.min(level, MAX_LEVEL)) : 1;
    }

    private float[] divide(float level, boolean interior) {
        int n = roundedLevel(level);
        if (interior && n == 1) n = 2;
        n = switch (spacing) {
            case EQUAL -> n;
            case FRACTIONAL_EVEN -> (n + 1) & ~1;
            case FRACTIONAL_ODD -> Math.min(n | 1, MAX_LEVEL - 1);
        };

        float[] positions = new float[n + 1];
        positions[n] = 1;
        if (n == 1) return positions;
        if (n == 2) {
            positions[1] = 0.5f;
            return positions;
        }

        // Interpolate between n-2 and n segments. The two new segments grow from zero
        // in mirrored positions, with insertion sites distributed in powers-of-two groups.
        int half = n / 2;
        int split = n == 3 ? 1 : 2 * (half - Integer.highestOneBit(half - 1));
        double weight = spacing == Spacing.EQUAL || level >= n ? 1 : level > 1 ? (level - (n - 2)) * 0.5 : 0;
        double shortLength = weight / n;
        double length = (1 - 2 * shortLength) / (n - 2);
        for (int i = 1; i <= half; i++) {
            double t = i < split ? i * length : (i - 1) * length + shortLength;
            // Derive the smaller value from the rounded larger value so a reversed
            // patch edge produces the exact float complement used by the TES.
            positions[n - i] = (float) (1 - t);
            positions[i] = 1f - positions[n - i];
        }
        return positions;
    }

    private Mesh isolines(float lineLevel, float segmentLevel) {
        // Spacing qualifiers apply to segments, never to the number of isolines.
        int lines = roundedLevel(lineLevel);
        float[] u = divide(segmentLevel, false);
        var mesh = new Builder(lines * u.length, 2 * lines * (u.length - 1));
        for (int line = 0; line < lines; line++) {
            float v = (float) line / lines;
            for (int i = 0; i < u.length; i++) {
                int vertex = mesh.vertex(u[i], v, 0);
                if (!pointMode && i > 0) {
                    mesh.index(vertex - 1);
                    mesh.index(vertex);
                }
            }
        }
        return mesh.finish();
    }

    private Mesh triangles(float[][] outer, int perimeter, float innerLevel) {
        boolean subdivided = perimeter > 3 || innerLevel > 1;
        float[] inner = divide(innerLevel, subdivided);
        int n = inner.length - 1;
        // The concentric rings have 3(n-2), 3(n-4), ... vertices, plus a center for even n.
        int interior = (3 * (n - 1) * (n - 1) + 1) / 4;
        var mesh = surface(perimeter, interior);
        Edge[] previous = new Edge[3];
        for (int depth = 0; depth <= n / 2; depth++) {
            int first = mesh.vertices;
            int segments = n - 2 * depth;
            if (segments == 0) mesh.vertex(1f / 3, 1f / 3, 1f / 3);

            // Projecting the subdivided edge along its normal gives the barycentric
            // distance to this ring. Each other weight loses half that distance.
            double inset = inner[depth] * (2.0 / 3);
            for (int side = 0; side < 3; side++) {
                int start = segments == 0 ? first : mesh.vertices;
                float[] positions = depth == 0 ? outer[side] : inner;
                int last = positions.length - 1;
                for (int i = depth; i < last - depth; i++) {
                    float t = (float) (positions[i] - inset / 2);
                    float reverse = (float) (positions[last - i] - inset / 2);
                    switch (side) {
                        case 0 -> mesh.vertex((float) inset, reverse, t);
                        case 1 -> mesh.vertex(t, (float) inset, reverse);
                        case 2 -> mesh.vertex(reverse, t, (float) inset);
                    }
                }
                var edge = new Edge(start, last - 2 * depth, 1, side == 2 || segments == 0 ? first : mesh.vertices);
                if (depth > 0) mesh.connect(previous[side], edge);
                previous[side] = edge;
            }
            if (segments == 1) mesh.triangle(first, first + 1, first + 2);
        }
        return mesh.finish();
    }

    private Mesh quads(float[][] outer, int perimeter, float inner0, float inner1) {
        boolean subdivided = perimeter > 4 || inner0 > 1 || inner1 > 1;
        float[] u = divide(inner0, subdivided);
        float[] v = divide(inner1, subdivided);
        int width = u.length - 2;
        int height = v.length - 2;
        var mesh = surface(perimeter, width * height);
        Edge[] boundary = new Edge[4];
        for (int side = 0; side < 4; side++) {
            int start = mesh.vertices;
            float[] positions = outer[side];
            int last = positions.length - 1;
            for (int i = 0; i < last; i++) {
                switch (side) {
                    case 0 -> mesh.vertex(0, positions[last - i], 0);
                    case 1 -> mesh.vertex(positions[i], 0, 0);
                    case 2 -> mesh.vertex(1, positions[i], 0);
                    case 3 -> mesh.vertex(positions[last - i], 1, 0);
                }
            }
            boundary[side] = new Edge(start, last, 1, side == 3 ? 0 : mesh.vertices);
        }
        if (!subdivided) {
            mesh.triangle(0, 1, 2);
            mesh.triangle(0, 2, 3);
            return mesh.finish();
        }
        int bottomLeft = mesh.vertices;
        for (int y = 1; y <= height; y++) {
            for (int x = 1; x <= width; x++) {
                int p = mesh.vertex(u[x], v[y], 0);
                if (x > 1 && y > 1) {
                    mesh.triangle(p - width - 1, p - width, p);
                    mesh.triangle(p - width - 1, p, p - 1);
                }
            }
        }
        int bottomRight = bottomLeft + width - 1;
        int topRight = mesh.vertices - 1;
        int topLeft = topRight - width + 1;
        mesh.connect(boundary[0], new Edge(topLeft, height - 1, -width, bottomLeft));
        mesh.connect(boundary[1], new Edge(bottomLeft, width - 1, 1, bottomRight));
        mesh.connect(boundary[2], new Edge(bottomRight, height - 1, width, topRight));
        mesh.connect(boundary[3], new Edge(topRight, width - 1, -1, topLeft));
        return mesh.finish();
    }

    private Builder surface(int perimeter, int interior) {
        // Euler's formula for a triangulated disk with a single boundary loop.
        return new Builder(perimeter + interior, 3 * (perimeter + 2 * interior - 2));
    }

    /** A ring closes at its first vertex, so the final endpoint may be non-contiguous. */
    private record Edge(int start, int segments, int stride, int end) {
        int at(int i) {
            return i == segments ? end : start + i * stride;
        }
    }

    private final class Builder {
        private final float[] coordinates;
        private final int[] indices;
        private int vertices;
        private int corners;

        Builder(int vertexCount, int indexCount) {
            coordinates = new float[3 * vertexCount];
            indices = new int[pointMode ? vertexCount : indexCount];
        }

        int vertex(float u, float v, float w) {
            int id = vertices++;
            coordinates[3 * id] = u;
            coordinates[3 * id + 1] = v;
            coordinates[3 * id + 2] = w;
            if (pointMode) index(id);
            return id;
        }

        void index(int id) {
            indices[corners++] = id;
        }

        void triangle(int a, int b, int c) {
            if (pointMode) return;
            index(a);
            index(clockwise ? c : b);
            index(clockwise ? b : c);
        }

        void connect(Edge outer, Edge inner) {
            if (pointMode) return;
            int i = 0;
            int j = 0;
            // Merge the segment midpoints in edge order. Each step consumes one segment,
            // including the fan case where the entire inner edge is a single vertex.
            while (i < outer.segments || j < inner.segments) {
                if (j == inner.segments
                    || i < outer.segments && (2 * i + 1) * inner.segments <= (2 * j + 1) * outer.segments) {
                    triangle(outer.at(i), outer.at(i + 1), inner.at(j));
                    i++;
                } else {
                    triangle(outer.at(i), inner.at(j + 1), inner.at(j));
                    j++;
                }
            }
        }

        Mesh finish() {
            if (3 * vertices != coordinates.length || corners != indices.length) {
                throw new IllegalStateException("Inconsistent tessellation mesh size");
            }
            return new Mesh(coordinates, indices);
        }
    }
}

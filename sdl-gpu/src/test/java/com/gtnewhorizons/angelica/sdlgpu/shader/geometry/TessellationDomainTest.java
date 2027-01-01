package com.gtnewhorizons.angelica.sdlgpu.shader.geometry;

import com.gtnewhorizons.angelica.sdlgpu.shader.geometry.TessellationDomain.Mesh;
import com.gtnewhorizons.angelica.sdlgpu.shader.geometry.TessellationDomain.Primitive;
import com.gtnewhorizons.angelica.sdlgpu.shader.geometry.TessellationDomain.Spacing;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.TreeSet;

import static com.gtnewhorizons.angelica.sdlgpu.shader.geometry.TessellationDomain.Primitive.ISOLINES;
import static com.gtnewhorizons.angelica.sdlgpu.shader.geometry.TessellationDomain.Primitive.QUADS;
import static com.gtnewhorizons.angelica.sdlgpu.shader.geometry.TessellationDomain.Primitive.TRIANGLES;
import static com.gtnewhorizons.angelica.sdlgpu.shader.geometry.TessellationDomain.Spacing.EQUAL;
import static com.gtnewhorizons.angelica.sdlgpu.shader.geometry.TessellationDomain.Spacing.FRACTIONAL_ODD;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TessellationDomainTest {
    @Test
    void discardOnlyUsesRelevantOuterLevels() {
        for (Primitive primitive : Primitive.values()) {
            var domain = new TessellationDomain(primitive, EQUAL, false, false);
            int relevant = switch (primitive) {
                case TRIANGLES -> 3;
                case QUADS -> 4;
                case ISOLINES -> 2;
            };
            for (float invalid : new float[]{0, -2, Float.NaN}) {
                for (int i = 0; i < relevant; i++) {
                    float[] levels = {2, 2, 2, 2};
                    levels[i] = invalid;
                    var mesh = domain.generate(levels[0], levels[1], levels[2], levels[3], 3, 3);
                    assertEquals(0, mesh.coordinates().length);
                    assertEquals(0, mesh.indices().length);
                }
            }
            var reference = domain.generate(1, 1, 1, 1, 1, 1);
            var patch = domain.generate(1, 1, relevant > 2 ? 1 : Float.NaN, relevant > 3 ? 1 : -1, -5, 0);
            assertArrayEquals(reference.coordinates(), patch.coordinates());
            assertArrayEquals(reference.indices(), patch.indices());
        }
    }

    @Test
    void eclipseFractionalOddPatchesMatchTransformFeedbackCounts() {
        var domain = new TessellationDomain(TRIANGLES, FRACTIONAL_ODD, false, false);
        // Captured using GL_PRIMITIVES_GENERATED with Eclipse's outer and inner levels.
        for (int[] sample : new int[][]{{1, 0, 1, 3}, {5, 7, 67, 42}, {6, 8, 115, 69}}) {
            int outer = sample[0];
            var mesh = domain.generate(outer, outer, outer, -1, sample[1], -1);
            assertEquals(sample[2], mesh.indices().length / domain.primitiveVertices());
            assertEquals(sample[3], mesh.coordinates().length / 3);
        }
    }

    @Test
    void quadsWithOneDegenerateInnerAxisKeepTheOtherAxis() {
        var domain = new TessellationDomain(QUADS, EQUAL, false, false);
        var horizontal = domain.generate(1, 1, 1, 1, 4, 2);
        var vertical = domain.generate(1, 1, 1, 1, 2, 4);
        for (float t : new float[]{0.25f, 0.5f, 0.75f}) {
            assertVertex(horizontal, t, 0.5f, 0);
            assertVertex(vertical, 0.5f, t, 0);
        }
        verifySurface(domain, horizontal);
        verifySurface(domain, vertical);
    }

    @Test
    void triangleRingsFollowPerpendicularProjections() {
        var domain = new TessellationDomain(TRIANGLES, EQUAL, false, false);
        var mesh = domain.generate(2, 3, 5, 0, 4, 0);
        assertVertex(mesh, 1f / 6, 1f / 6, 2f / 3);
        assertVertex(mesh, 1f / 6, 5f / 12, 5f / 12);
        assertVertex(mesh, 1f / 3, 1f / 3, 1f / 3);
        assertVertex(mesh, 0, 0.5f, 0.5f);
        assertVertex(mesh, 1f / 3, 0, 2f / 3);
        assertVertex(mesh, 0.2f, 0.8f, 0);
        verifySurface(domain, mesh);
    }

    @Test
    void isolineCountUsesEqualSpacingWhileSegmentsUseFractionalSpacing() {
        var domain = new TessellationDomain(ISOLINES, FRACTIONAL_ODD, false, false);
        var mesh = domain.generate(3.1f, 2.5f, Float.NaN, 0, -1, -1);
        assertEquals(12, mesh.indices().length / domain.primitiveVertices());
        float[] u = {0, 0.25f, 0.75f, 1};
        for (int row = 0; row < 4; row++) {
            for (int i = 0; i < 3; i++) {
                int line = 2 * (row * 3 + i);
                for (int end = 0; end < 2; end++) {
                    int p = 3 * mesh.indices()[line + end];
                    assertEquals(u[i + end], mesh.coordinates()[p]);
                    assertEquals(row / 4f, mesh.coordinates()[p + 1]);
                    assertEquals(0, mesh.coordinates()[p + 2]);
                }
            }
        }
    }

    @Test
    void reversedEdgesMatchAcrossDifferentDomainsAndAdjacentLevels() {
        for (Spacing spacing : Spacing.values()) {
            var quad = new TessellationDomain(QUADS, spacing, false, true);
            var triangle = new TessellationDomain(TRIANGLES, spacing, false, true);
            for (float level : new float[]{2.25f, 3.5f, 5.75f, 14.125f, 62.75f}) {
                float[] q = quad.generate(2, 4, 3, level, 3, 5).coordinates();
                float[] t = triangle.generate(3, level, 7, 0, 4, 0).coordinates();
                var top = new TreeSet<Float>();
                var bottom = new TreeSet<Float>();
                for (int i = 0; i < q.length; i += 3) if (q[i + 1] == 1) top.add(q[i]);
                for (int i = 0; i < t.length; i += 3) if (t[i + 1] == 0) bottom.add(t[i]);
                assertEquals(top, bottom);
                var forwards = top.iterator();
                var backwards = top.descendingIterator();
                while (forwards.hasNext()) assertEquals(forwards.next().floatValue(), 1f - backwards.next());
            }
        }
    }

    @Test
    void pointModePreservesDistinctInteriorVerticesOnCollapsedOddRings() {
        for (Primitive primitive : new Primitive[]{TRIANGLES, QUADS}) {
            var domain = new TessellationDomain(primitive, FRACTIONAL_ODD, false, true);
            var points = domain.generate(1, 2, 1, 1, 1, 1);
            var faces = new TessellationDomain(primitive, FRACTIONAL_ODD, false, false)
                .generate(1, 2, 1, 1, 1, 1);
            assertEquals(primitive == TRIANGLES ? 8 : 10, points.indices().length / domain.primitiveVertices());
            assertEquals(Arrays.stream(faces.indices()).distinct().count(), points.indices().length);
            assertEquals(points.indices().length, Arrays.stream(points.indices()).distinct().count());
            assertArrayEquals(faces.coordinates(), points.coordinates());
        }
    }

    @Test
    void coversTheWholePatchWithConsistentWindingAndPairedInteriorEdges() {
        for (Primitive primitive : new Primitive[]{TRIANGLES, QUADS}) {
            for (Spacing spacing : Spacing.values()) {
                for (boolean clockwise : new boolean[]{false, true}) {
                    var domain = new TessellationDomain(primitive, spacing, clockwise, false);
                    verifySurface(domain, domain.generate(1, 1, 1, 1, 1, 1));
                    verifySurface(domain, domain.generate(1, 2, 3, 4, 1, 1));
                    verifySurface(domain, domain.generate(2, 5.75f, 6.125f, 3, 4.25f, 3.75f));
                    verifySurface(domain, domain.generate(32, 1, 3.25f, 8, 17.5f, 1));
                    var large = domain.generate(70, 70, 70, 70, 70, 70);
                    var capped = domain.generate(64, 64, 64, 64, 64, 64);
                    assertArrayEquals(capped.coordinates(), large.coordinates());
                    assertArrayEquals(capped.indices(), large.indices());
                    verifySurface(domain, large);
                }
            }
        }
    }

    private static void assertVertex(Mesh mesh, float u, float v, float w) {
        float[] c = mesh.coordinates();
        for (int i = 0; i < c.length; i += 3) {
            if (Math.abs(c[i] - u) < 1e-6 && Math.abs(c[i + 1] - v) < 1e-6 && Math.abs(c[i + 2] - w) < 1e-6) return;
        }
        throw new AssertionError("Missing vertex (" + u + ", " + v + ", " + w + ")");
    }

    private record Edge(int from, int to) {}

    private static void verifySurface(TessellationDomain domain, Mesh mesh) {
        int[] indices = mesh.indices();
        float[] c = mesh.coordinates();
        boolean triangle = domain.primitive() == TRIANGLES;
        for (float coordinate : c) assertTrue(coordinate >= 0 && coordinate <= 1);
        for (int i = 0; i < c.length; i += 3) {
            if (triangle) assertEquals(1, c[i] + c[i + 1] + c[i + 2], 1e-6);
            else assertEquals(0, c[i + 2]);
        }
        double area = 0;
        Set<Edge> edges = new HashSet<>();
        for (int i = 0; i < indices.length; i += 3) {
            int a = 3 * indices[i];
            int b = 3 * indices[i + 1];
            int d = 3 * indices[i + 2];
            double twiceArea = (c[b] - c[a]) * (c[d + 1] - c[a + 1]) - (c[b + 1] - c[a + 1]) * (c[d] - c[a]);
            assertTrue(domain.clockwise() ? twiceArea <= 1e-7 : twiceArea >= -1e-7);
            area += Math.abs(twiceArea) * 0.5;
            assertTrue(edges.add(new Edge(a, b)));
            assertTrue(edges.add(new Edge(b, d)));
            assertTrue(edges.add(new Edge(d, a)));
        }
        assertEquals(triangle ? 0.5 : 1, area, 1e-6);
        for (Edge edge : edges) {
            int a = edge.from;
            int b = edge.to;
            if (edges.contains(new Edge(b, a))) continue;
            boolean left = c[a] == 0 && c[b] == 0;
            boolean bottom = c[a + 1] == 0 && c[b + 1] == 0;
            boolean right = triangle ? c[a + 2] == 0 && c[b + 2] == 0 : c[a] == 1 && c[b] == 1;
            boolean top = !triangle && c[a + 1] == 1 && c[b + 1] == 1;
            assertTrue(left || bottom || right || top);
        }
    }
}

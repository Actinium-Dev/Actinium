package com.gtnewhorizons.angelica.sdlgpu.shader.geometry;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL40;

import java.nio.ByteBuffer;

/** Assembles ordered GS inputs and indexes them into a table of distinct source vertices. */
public final class GeometryPrimitives {
    private GeometryPrimitives() {}

    public record Batch(int[] vertexIds, int[] corners) {
        /** Without a GS, adjacency-only vertices do not run the VS or contribute storage writes. */
        public Batch withoutAdjacency(GeometryShaderCompiler.Topology topology) {
            boolean lines = topology == GeometryShaderCompiler.Topology.LINES_ADJACENCY;
            if (!lines && topology != GeometryShaderCompiler.Topology.TRIANGLES_ADJACENCY) return this;
            int arity = topology.vertices();
            int[] selected = new int[corners.length / 2];
            int[] ordinals = new int[vertexIds.length];
            var vertices = new IntArrayList(Math.min(selected.length, vertexIds.length));
            int next = 0;
            for (int start = 0; start < corners.length; start += arity) {
                for (int i = 0; i < arity / 2; i++) {
                    int ordinal = corners[start + (lines ? i + 1 : i * 2)];
                    if (ordinals[ordinal] == 0) {
                        vertices.add(vertexIds[ordinal]);
                        ordinals[ordinal] = vertices.size();
                    }
                    selected[next++] = ordinals[ordinal] - 1;
                }
            }
            return new Batch(vertices.toIntArray(), selected);
        }
    }

    public static GeometryShaderCompiler.Topology topology(int mode) {
        return switch (mode) {
            case GL11.GL_POINTS -> GeometryShaderCompiler.Topology.POINTS;
            case GL11.GL_LINES, GL11.GL_LINE_LOOP, GL11.GL_LINE_STRIP -> GeometryShaderCompiler.Topology.LINES;
            case GL32.GL_LINES_ADJACENCY, GL32.GL_LINE_STRIP_ADJACENCY -> GeometryShaderCompiler.Topology.LINES_ADJACENCY;
            case GL11.GL_TRIANGLES, GL11.GL_TRIANGLE_STRIP, GL11.GL_TRIANGLE_FAN -> GeometryShaderCompiler.Topology.TRIANGLES;
            case GL32.GL_TRIANGLES_ADJACENCY, GL32.GL_TRIANGLE_STRIP_ADJACENCY -> GeometryShaderCompiler.Topology.TRIANGLES_ADJACENCY;
            default -> throw new IllegalArgumentException("Unsupported geometry draw topology 0x" + Integer.toHexString(mode));
        };
    }

    public static Batch arrays(int mode, int first, int count) {
        return arrays(mode, first, count, 3);
    }

    public static Batch arrays(int mode, int first, int count, int patchVertices) {
        int[] vertices = new int[count];
        int[] indices = new int[count];
        for (int i = 0; i < count; i++) {
            vertices[i] = Math.addExact(first, i);
            indices[i] = i;
        }
        var corners = new IntArrayList(count);
        assemble(mode, indices, count, patchVertices, corners);
        return new Batch(vertices, corners.toIntArray());
    }

    public static Batch indexed(int mode, ByteBuffer data, int type, int count, int baseVertex,
                                boolean restart, int sentinel) {
        return indexed(mode, data, type, count, baseVertex, restart, sentinel, 3);
    }

    public static Batch indexed(int mode, ByteBuffer data, int type, int count, int baseVertex,
                                boolean restart, int sentinel, int patchVertices) {
        int[] segment = new int[count];
        int minimum = Integer.MAX_VALUE;
        int maximum = Integer.MIN_VALUE;
        for (int i = 0; i < count; i++) {
            int index = switch (type) {
                case GL11.GL_UNSIGNED_BYTE -> Byte.toUnsignedInt(data.get());
                case GL11.GL_UNSIGNED_SHORT -> Short.toUnsignedInt(data.getShort());
                case GL11.GL_UNSIGNED_INT -> data.getInt();
                default -> throw new IllegalArgumentException("Invalid geometry index type " + type);
            };
            segment[i] = index;
            if (!restart || index != sentinel) {
                minimum = Math.min(minimum, index);
                maximum = Math.max(maximum, index);
            }
        }
        long span = (long) maximum - minimum + 1;
        // Dense draws need at most one ordinal slot per input index, independent of baseVertex.
        int[] ordinals = span > 0 && span <= count ? new int[(int) span] : null;
        var distinct = ordinals == null ? new Int2IntOpenHashMap(count) : null;
        if (distinct != null) distinct.defaultReturnValue(-1);
        var vertices = new IntArrayList(ordinals == null ? count : ordinals.length);
        var corners = new IntArrayList(count);
        int length = 0;
        for (int i = 0; i < count; i++) {
            int index = segment[i];
            if (restart && index == sentinel) {
                assemble(mode, segment, length, patchVertices, corners);
                length = 0;
            } else {
                int vertex = index + baseVertex;
                int ordinal;
                if (ordinals != null) {
                    int slot = index - minimum;
                    ordinal = ordinals[slot] - 1;
                    if (ordinal < 0) ordinals[slot] = vertices.size() + 1;
                } else {
                    ordinal = distinct.get(vertex);
                    if (ordinal < 0) distinct.put(vertex, vertices.size());
                }
                if (ordinal < 0) {
                    ordinal = vertices.size();
                    vertices.add(vertex);
                }
                segment[length++] = ordinal;
            }
        }
        assemble(mode, segment, length, patchVertices, corners);
        return new Batch(vertices.toIntArray(), corners.toIntArray());
    }

    private static void assemble(int mode, int[] v, int n, int patchVertices, IntArrayList result) {
        switch (mode) {
            case GL40.GL_PATCHES -> result.addElements(result.size(), v, 0, n - n % patchVertices);
            case GL11.GL_POINTS, GL11.GL_LINES, GL11.GL_TRIANGLES, GL32.GL_LINES_ADJACENCY, GL32.GL_TRIANGLES_ADJACENCY ->
                result.addElements(result.size(), v, 0, n - n % topology(mode).vertices());
            case GL11.GL_LINE_STRIP, GL11.GL_LINE_LOOP -> {
                for (int i = 1; i < n; i++) result.addElements(result.size(), v, i - 1, 2);
                if (mode == GL11.GL_LINE_LOOP && n >= 2) {
                    result.add(v[n - 1]);
                    result.add(v[0]);
                }
            }
            case GL32.GL_LINE_STRIP_ADJACENCY -> {
                for (int i = 3; i < n; i++) result.addElements(result.size(), v, i - 3, 4);
            }
            case GL11.GL_TRIANGLE_STRIP, GL11.GL_TRIANGLE_FAN -> {
                for (int i = 2; i < n; i++) {
                    boolean fan = mode == GL11.GL_TRIANGLE_FAN;
                    int odd = fan ? 0 : i & 1;
                    result.add(v[fan ? 0 : i - 2 + odd]);
                    result.add(v[i - 1 - odd]);
                    result.add(v[i]);
                }
            }
            case GL32.GL_TRIANGLE_STRIP_ADJACENCY -> {
                // OpenGL 4.6 table 10.1 orders the adjacent vertex after each edge's first endpoint.
                int triangles = n / 2 - 2;
                for (int i = 0; i < triangles; i++) {
                    int start = 2 * i;
                    boolean odd = (i & 1) != 0;
                    int adjacent = i + 1 == triangles ? 5 : 6;
                    result.add(v[start + (odd ? 2 : 0)]);
                    result.add(v[i == 0 ? 1 : start - 2]);
                    result.add(v[start + (odd ? 0 : 2)]);
                    result.add(v[start + (odd ? 3 : adjacent)]);
                    result.add(v[start + 4]);
                    result.add(v[start + (odd ? adjacent : 3)]);
                }
            }
            default -> throw new IllegalArgumentException("Unsupported geometry draw topology 0x" + Integer.toHexString(mode));
        }
    }
}

package com.gtnewhorizons.angelica.sdlgpu.shader.geometry;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** std430 storage and inter-stage locations, including the full signature of named structs. */
record GeometryType(String name, List<Integer> dimensions, List<Member> members, int alignment, int size, int locations) {
    record Member(String name, GeometryType type) {}

    private static final Pattern VECTOR = Pattern.compile("([biud]?|[iuf]32)vec([234])");
    private static final Pattern MATRIX = Pattern.compile("(d?|f32)mat([234])(?:x([234]))?");

    static GeometryType of(String name, List<Integer> dimensions) {
        // Neighboring stages need not enable the same explicit arithmetic type extensions.
        name = switch (name) {
            case "float32_t" -> "float";
            case "int32_t" -> "int";
            case "uint32_t" -> "uint";
            default -> name;
        };
        int scalar = 4;
        int rows = 1;
        int columns = 1;
        var vector = VECTOR.matcher(name);
        var matrix = MATRIX.matcher(name);
        if (vector.matches()) {
            if ("d".equals(vector.group(1))) scalar = 8;
            rows = Integer.parseInt(vector.group(2));
            name = switch (vector.group(1)) {
                case "f32" -> "vec" + rows;
                case "i32" -> "ivec" + rows;
                case "u32" -> "uvec" + rows;
                default -> name;
            };
        } else if (matrix.matches()) {
            if ("d".equals(matrix.group(1))) scalar = 8;
            columns = Integer.parseInt(matrix.group(2));
            rows = matrix.group(3) == null ? columns : Integer.parseInt(matrix.group(3));
            name = (scalar == 8 ? "dmat" : "mat") + columns + (columns == rows ? "" : "x" + rows);
        } else if (name.equals("double")) {
            scalar = 8;
        } else if (!List.of("bool", "int", "uint", "float").contains(name)) {
            throw new IllegalArgumentException("Unsupported geometry interface type " + name);
        }
        int alignment = scalar * (rows == 3 ? 4 : rows);
        int size = scalar * rows;
        int locations = columns * (size > 16 ? 2 : 1);
        if (columns > 1) size = columns * align(size, alignment);
        return new GeometryType(name, List.of(), List.of(), alignment, size, locations).array(dimensions);
    }

    static GeometryType structure(String name, List<Member> members) {
        int alignment = 1;
        int size = 0;
        int locations = 0;
        for (var member : members) {
            var type = member.type();
            alignment = Math.max(alignment, type.alignment());
            size = Math.addExact(align(size, type.alignment()), type.size());
            locations = Math.addExact(locations, type.locations());
        }
        return new GeometryType(name, List.of(), List.copyOf(members), alignment, align(size, alignment), locations);
    }

    GeometryType array(List<Integer> outer) {
        if (outer.isEmpty()) return this;
        int bytes = size;
        int slots = locations;
        for (int length : outer.reversed()) {
            if (length < 1) throw new IllegalArgumentException("Unresolved geometry array length in " + name);
            bytes = Math.multiplyExact(length, align(bytes, alignment));
            slots = Math.multiplyExact(length, slots);
        }
        var dims = new ArrayList<>(outer);
        dims.addAll(dimensions);
        return new GeometryType(name, List.copyOf(dims), members, alignment, bytes, slots);
    }

    void declareStructures(StringBuilder text, Set<String> declared) {
        if (members.isEmpty() || !declared.add(name)) return;
        for (var member : members) member.type().declareStructures(text, declared);
        text.append("struct ").append(name).append(" {\n");
        for (var member : members) {
            text.append("    ").append(member.type().name()).append(' ').append(member.name())
                .append(suffix(member.type().dimensions())).append(";\n");
        }
        text.append("};\n");
    }

    static int align(int value, int alignment) {
        return Math.addExact(value, alignment - 1) & -alignment;
    }

    static String suffix(List<Integer> dimensions) {
        var result = new StringBuilder();
        for (int length : dimensions) result.append('[').append(length).append(']');
        return result.toString();
    }
}

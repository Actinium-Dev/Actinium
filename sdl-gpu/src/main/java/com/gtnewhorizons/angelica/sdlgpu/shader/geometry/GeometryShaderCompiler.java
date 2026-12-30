package com.gtnewhorizons.angelica.sdlgpu.shader.geometry;

import java.util.ArrayList;
import java.util.List;

/** Lowers a linked VS/GS interface to indexed primitive assembly on the compute queue. */
public final class GeometryShaderCompiler {
    private GeometryShaderCompiler() {}

    /** Descriptor coordinates in the generated sources, before backend descriptor remapping. */
    public record Bindings(int inputSet, int inputBinding, int indexSet, int indexBinding,
                           int outputSet, int outputBinding, int vertexSet, int vertexBinding) {
        public Bindings {
            if (Math.min(Math.min(inputSet, inputBinding), Math.min(indexSet, indexBinding)) < 0
                || Math.min(Math.min(outputSet, outputBinding), Math.min(vertexSet, vertexBinding)) < 0) {
                throw new IllegalArgumentException("Negative geometry descriptor set or binding");
            }
            if (inputSet == indexSet && inputBinding == indexBinding
                || inputSet == outputSet && inputBinding == outputBinding
                || indexSet == outputSet && indexBinding == outputBinding) {
                throw new IllegalArgumentException("Overlapping geometry compute descriptors");
            }
        }
    }

    /** Ordered corners supplied by the host, or vertices per final independent primitive. */
    public enum Topology {
        POINTS(1), LINES(2), LINES_ADJACENCY(4), TRIANGLES(3), TRIANGLES_ADJACENCY(6);
        private final int vertices;
        Topology(int vertices) { this.vertices = vertices; }
        public int vertices() { return vertices; }
    }

    /** A std430 member. Its dimensions are ordered by control vertex, block instance, then member. */
    public record Field(String name, String source, String type, List<Integer> dimensions, int offset,
                        List<Integer> blockDimensions) {
        public Field {
            dimensions = List.copyOf(dimensions);
            blockDimensions = List.copyOf(blockDimensions);
        }

        public Field(String name, String source, String type, List<Integer> dimensions, int offset) {
            this(name, source, type, dimensions, offset, List.of());
        }

        void load(StringBuilder text, String variable, String record) {
            transfer(text, variable, record, false, blockDimensions.size());
        }

        void loadRaster(StringBuilder text, String variable, String record) {
            transfer(text, variable, record, false, 0);
        }

        void store(StringBuilder text, String record, String variable) {
            transfer(text, variable, record, true, blockDimensions.size());
        }

        private void transfer(StringBuilder text, String variable, String record, boolean store, int rank) {
            if (!blockDimensions.isEmpty()) {
                // SPIRV-Cross can give a partially indexed array load the original array's full rank.
                int first = source.contains("[$]") ? 1 : 0;
                var blocks = new StringBuilder();
                var members = new StringBuilder();
                for (int i = first; i < dimensions.size(); i++) {
                    String index = "@blockIndex" + i;
                    text.append("for (int ").append(index).append(" = 0; ").append(index).append(" < ")
                        .append(dimensions.get(i)).append("; ++").append(index).append(") ");
                    (i - first < rank ? blocks : members).append('[').append(index).append(']');
                }
                int member = variable.indexOf('.');
                variable = variable.substring(0, member) + blocks + variable.substring(member) + members;
                record = record + blocks + members;
            }
            text.append(store ? record : variable).append(" = ").append(store ? variable : record).append(";\n");
        }
    }

    /** Byte layout shared by the producer and consumer of a record array. */
    public record RecordLayout(List<Field> fields, int stride) {
        public RecordLayout { fields = List.copyOf(fields); }

        public String declaration(String structName) {
            var result = new StringBuilder("struct ").append(structName).append(" {\n");
            for (Field field : fields) {
                result.append("    ").append(field.type()).append(' ').append(field.name())
                    .append(GeometryType.suffix(field.dimensions())).append(";\n");
            }
            return result.append("};\n").toString();
        }

        static RecordLayout of(List<GeometryInterface.Variable> variables) {
            int offset = 0;
            int alignment = 1;
            var fields = new ArrayList<Field>();
            for (var variable : variables) {
                var type = variable.type();
                offset = GeometryType.align(offset, type.alignment());
                fields.add(new Field("f" + fields.size(), variable.expression(), type.name(), type.dimensions(), offset,
                    variable.blockDimensions()));
                offset = Math.addExact(offset, type.size());
                alignment = Math.max(alignment, type.alignment());
            }
            return new RecordLayout(fields, GeometryType.align(offset, alignment));
        }
    }

    /**
     * Dispatch (primitiveCount, instanceCount, invocations) workgroups. Draw the expanded buffer
     * as one non-indexed list from vertex zero. Slots are per GS invocation. Both records store
     * GL clip coordinates. Apply the normal clip-space conversion once to the returned vertex shader.
     * Per dispatch, set primitiveBaseUniform and instanceBaseUniform to the chunk origin and
     * primitiveCountUniform to the window's primitive count per instance. Set primitiveOffsetUniform
     * to the first primitive represented by the window. Set firstProvokingUniform to zero for LAST or one for FIRST.
     * If present, primitiveIdVarying is the flat integer FS input replacing gl_PrimitiveID.
     * Fragment source and vertex source share the same raster interface after block-array lowering.
     */
    public record Plan(String computeSource, String vertexSource, Topology inputTopology, Topology outputTopology,
                       int invocations, int maxVertices, int slotsPerPrimitive, RecordLayout inputRecord,
                       RecordLayout outputRecord, String primitiveIdVarying, String firstProvokingUniform,
                       String primitiveBaseUniform, String instanceBaseUniform, String primitiveCountUniform,
                       String primitiveOffsetUniform, String fragmentSource) {}

    public static Plan compile(String vertexSource, String geometrySource, Bindings bindings) {
        return GeometrySources.compile(vertexSource, geometrySource, null, bindings, null);
    }

    /** Uses the fragment input interpolation qualifiers of the linked raster program. */
    public static Plan compile(String vertexSource, String geometrySource, String fragmentSource, Bindings bindings) {
        return GeometrySources.compile(vertexSource, geometrySource, fragmentSource, bindings, null);
    }

    /** Specializes a fixed GL convention. Such a plan has no firstProvokingUniform. */
    public static Plan compile(String vertexSource, String geometrySource, Bindings bindings, boolean firstProvoking) {
        return GeometrySources.compile(vertexSource, geometrySource, null, bindings, firstProvoking);
    }
}

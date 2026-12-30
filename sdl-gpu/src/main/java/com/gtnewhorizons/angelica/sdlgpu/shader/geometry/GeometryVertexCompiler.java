package com.gtnewhorizons.angelica.sdlgpu.shader.geometry;

import com.gtnewhorizons.angelica.glsm.backend.VertexFetchFormat;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.Edit;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.shader.geometry.GeometryShaderCompiler.RecordLayout;
import dhj.embeddedt.embeddium.impl.render.shader.ShaderLoader;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.taumc.glsl.grammar.GLSLParser;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Runs the GL vertex stage once per distinct vertex and instance before primitive assembly. */
public final class GeometryVertexCompiler {
    public static final int LOCAL_SIZE = 64;
    private static final int ATTRIBUTES = ContextState.MAX_VERTEX_ATTRIBS;
    private static final int VEC4_BYTES = 16;
    private static final int DRAW_BYTES = 2 * VEC4_BYTES;
    private static final int ORIGIN_OFFSET = DRAW_BYTES + ATTRIBUTES * (3 * VEC4_BYTES + Integer.BYTES);
    private static final int IDS_OFFSET = ORIGIN_OFFSET + 2 * Integer.BYTES;
    private static final int DOUBLE_FORMAT = 12;
    private static final String FETCH = ShaderLoader.getShaderSource("angelica:include/vertex_replay_fetch.glsl");

    /** Descriptor coordinates before SDL remapping. All three bindings are SSBOs. */
    public record Bindings(int metadataSet, int metadataBinding, int vertexSet, int vertexBinding,
                           int outputSet, int outputBinding) {
        public Bindings {
            if (metadataSet < 0 || metadataBinding < 0 || vertexSet < 0 || vertexBinding < 0 || outputSet < 0 || outputBinding < 0)
                throw new IllegalArgumentException("Negative vertex compute binding");
            if (metadataSet == vertexSet && metadataBinding == vertexBinding
                || metadataSet == outputSet && metadataBinding == outputBinding
                || vertexSet == outputSet && vertexBinding == outputBinding)
                throw new IllegalArgumentException("Overlapping vertex compute bindings");
        }
    }

    /** Packed draw state and VAO descriptors uploaded as the readonly metadata SSBO. */
    public static final class Metadata {
        private final ByteBuffer bytes;

        public static int byteSize(int indexedVertexCount) {
            if (indexedVertexCount < 0) throw new IllegalArgumentException("Negative vertex count");
            return Math.addExact(IDS_OFFSET, Math.multiplyExact(indexedVertexCount, Integer.BYTES));
        }

        /**
         * Writes into the supplied slice. For indexed draws, vertexIds contains distinct effective IDs
         * (after restart removal and baseVertex addition). For arrays, pass null and the original first.
         * groupsX is the actual width of the two-dimensional vertex dispatch.
         */
        public Metadata(ByteBuffer destination, int vertexCount, int instanceCount, int first, int baseVertex,
                        int baseInstance, int drawId, int groupsX, int[] vertexIds) {
            this(destination, vertexCount, instanceCount, first, baseVertex, baseInstance, drawId, groupsX, vertexIds, 0, 0, 0);
        }

        /** A replay slice keeps draw built-ins independent of the destination page and the source ID slice. */
        public Metadata(ByteBuffer destination, int vertexCount, int instanceCount, int first, int baseVertex,
                        int baseInstance, int drawId, int groupsX, int[] vertexIds, int vertexOffset,
                        int firstInstance, int firstRecord) {
            if (vertexCount < 0 || instanceCount < 0 || groupsX <= 0 || firstInstance < 0 || firstRecord < 0)
                throw new IllegalArgumentException("Invalid vertex compute draw dimensions");
            Math.addExact(firstRecord, Math.multiplyExact(vertexCount, instanceCount));
            int size = byteSize(vertexIds == null ? 0 : vertexCount);
            bytes = destination.slice(destination.position(), size).order(ByteOrder.nativeOrder());
            bytes.putInt(vertexCount).putInt(instanceCount).putInt(first).putInt(baseVertex);
            bytes.putInt(baseInstance).putInt(drawId).putInt(vertexIds == null ? 0 : 1).putInt(groupsX);
            while (bytes.position() < ORIGIN_OFFSET) bytes.putInt(0);
            bytes.putInt(firstInstance).putInt(firstRecord);
            if (vertexIds != null) bytes.asIntBuffer().put(vertexIds, vertexOffset, vertexCount);
            bytes.position(0);
        }

        public ByteBuffer bytes() { return bytes.duplicate().order(bytes.order()); }

        /** Size of one VAO element for range validation and tightly packed glVertexAttribPointer arrays. */
        public static int elementBytes(int glType, int components) {
            int count = components == GL12.GL_BGRA ? 4 : components;
            if (count < 1 || count > 4) throw new IllegalArgumentException("Invalid geometry vertex size " + components);
            return switch (glType == GL11.GL_DOUBLE ? DOUBLE_FORMAT : VertexFetchFormat.componentType(glType)) {
                case 0, 6, 7, 8 -> count * 4;
                case 1, 4, 5 -> count * 2;
                case 2, 3 -> count;
                case 9, 10, 11 -> 4;
                case DOUBLE_FORMAT -> count * 8;
                default -> throw new IllegalArgumentException("Unsupported geometry vertex type " + glType);
            };
        }

        /**
         * byteOffset includes the VBO base in the packed vertex buffer, the binding offset and the relative offset.
         * stride is the effective byte stride (including a literal zero for glBindVertexBuffer).
         */
        public void array(int location, int glType, int components, boolean normalized, boolean integer,
                          int byteOffset, int stride, int divisor) {
            int type = glType == GL11.GL_DOUBLE ? DOUBLE_FORMAT : VertexFetchFormat.componentType(glType);
            boolean bgra = components == GL12.GL_BGRA;
            int count = bgra ? 4 : components;
            if (type < 0 || count < 1 || count > 4 || stride < 0)
                throw new IllegalArgumentException("Invalid VAO format at location " + location + ": GL type " + glType);
            int d = descriptor(location);
            int format = VertexFetchFormat.enabled(type, count, normalized, integer) | (bgra ? 0x4000 : 0);
            bytes.putInt(d, format).putInt(d + 4, byteOffset).putInt(d + 8, stride).putInt(d + 12, -1);
            bytes.putInt(ORIGIN_OFFSET - (ATTRIBUTES - location) * Integer.BYTES, divisor);
        }

        /** The four words are the current generic value in the linked input's scalar representation. */
        public void constant(int location, int x, int y, int z, int w) {
            int d = descriptor(location);
            bytes.putInt(d, 1);
            int c = d + ATTRIBUTES * VEC4_BYTES;
            bytes.putInt(c, x).putInt(c + 4, y).putInt(c + 8, z).putInt(c + 12, w);
        }

        /** Writes a current value captured by glVertexAttrib*f, including all float-to-input conversions. */
        public void constantFloat(int location, float x, float y, float z, float w) {
            constant(location, Float.floatToRawIntBits(x), Float.floatToRawIntBits(y),
                Float.floatToRawIntBits(z), Float.floatToRawIntBits(w));
            bytes.putInt(descriptor(location), 2);
        }

        public void constantDouble(int location, double x, double y, double z, double w) {
            int d = descriptor(location);
            bytes.putInt(d, 1);
            int c = d + ATTRIBUTES * VEC4_BYTES;
            for (double value : new double[]{x, y, z, w}) {
                long bits = Double.doubleToRawLongBits(value);
                bytes.putInt(c, (int) bits).putInt(c + ATTRIBUTES * VEC4_BYTES, (int) (bits >>> 32));
                c += Integer.BYTES;
            }
        }

        private static int descriptor(int location) {
            return DRAW_BYTES + VEC4_BYTES * Objects.checkIndex(location, ATTRIBUTES);
        }
    }

    private final GeometryInterface vs;
    private final String p;
    private final List<Edit> edits = new ArrayList<>();
    private final GeometryConstants constants = new GeometryConstants();
    private final Map<String, Integer> locations;
    private final StringBuilder fetches = new StringBuilder();
    private boolean needsDouble;

    private GeometryVertexCompiler(String source, Map<String, Integer> locations) {
        vs = new GeometryInterface(source, false, "sdlVertex");
        String prefix = "sdlVertex";
        while (vs.index.source().contains(prefix)) prefix += "_";
        p = prefix;
        this.locations = locations;
    }

    /**
     * vertexSource is the graphics VS before Vulkan identifier and clip-space edits. Locations come
     * from linking that VS. output is the GS plan's inputRecord. Dispatch enough 64-lane workgroups
     * to cover vertexCount * instanceCount, in X-major order across X, Y and Z.
     */
    public static String compile(String vertexSource, RecordLayout output, Map<String, Integer> attributeLocations,
                                 Bindings bindings) {
        return new GeometryVertexCompiler(vertexSource, attributeLocations).generate(output, bindings);
    }

    private String generate(RecordLayout output, Bindings bindings) {
        for (var decl : vs.index.globalDeclarations()) lowerDeclaration(decl);
        var builtins = new HashMap<>(vs.outputBuiltins);
        for (var field : output.fields()) {
            if (field.source().startsWith("gl_")) {
                int length = field.dimensions().isEmpty() ? 0 : field.dimensions().getFirst();
                builtins.merge(field.source(), length, Math::max);
            }
        }
        var header = new StringBuilder("\nlayout(local_size_x=").append(LOCAL_SIZE).append(") in;\n")
            .append(layout(bindings.metadataSet(), bindings.metadataBinding())).append("""
                 readonly buffer @Metadata {
                    uvec4 @draw, @parameters;
                    uvec4 @layout[%1$d], @constants[%1$d], @high[%1$d];
                    uint @divisors[%1$d];
                    uint @firstInstance, @firstRecord;
                    int @ids[];
                };
                """.formatted(ATTRIBUTES))
            .append(layout(bindings.vertexSet(), bindings.vertexBinding())).append(" readonly buffer @Bytes { uint data[]; } @vbuf;\n")
            .append("int @VertexID, @InstanceID;\n");
        for (var entry : builtins.entrySet()) {
            String name = entry.getKey();
            String type = switch (name) {
                case "gl_Position" -> "vec4";
                case "gl_PointSize", "gl_ClipDistance", "gl_CullDistance" -> "float";
                case "gl_Layer", "gl_ViewportIndex" -> "int";
                default -> throw new IllegalArgumentException("Unsupported vertex built-in " + name);
            };
            header.append(type).append(' ').append(builtin(name));
            if (name.endsWith("Distance")) {
                if (entry.getValue() <= 0) throw new IllegalArgumentException("Unresolved VS array size for " + name);
                header.append('[').append(entry.getValue()).append(']');
            }
            header.append(";\n");
            rename(name, builtin(name));
        }
        rename("gl_VertexID", p + "VertexID");
        rename("gl_VertexIndex", p + "VertexID");
        rename("gl_InstanceID", p + "InstanceID");
        rename("gl_InstanceIndex", "(int(uint(" + p + "InstanceID) + " + p + "parameters.x))");
        for (var suffix : List.of("", "ARB")) {
            rename("gl_BaseVertex" + suffix, "int(" + p + "draw.w)");
            rename("gl_BaseInstance" + suffix, "int(" + p + "parameters.x)");
            rename("gl_DrawID" + suffix, "int(" + p + "parameters.y)");
        }
        if (vs.index.occurrences("main").isEmpty()) throw new IllegalArgumentException("Missing vertex main");
        rename("main", p + "Main");

        int first = vs.index.root().external_declaration().getFirst().getStart().getStartIndex();
        edits.add(new Edit(first, first - 1, header.toString().replace("@", p)));
        String body = GlslVulkanPreprocess.applyEdits(vs.index.source(), edits);
        body = body.replaceFirst("(?m)^[ \\t]*#\\s*version[^\\r\\n]*", "#version 460 core");
        var wrapper = new StringBuilder("\n").append(output.declaration(p + "Record"))
            .append(layout(bindings.outputSet(), bindings.outputBinding()))
            .append(" writeonly buffer @Result { @Record @records[]; };\n")
            .append("#define @CHUNK_FETCH\n")
            .append(FETCH.replace("_VG_", "@").replace("_vg_", "@")).append("\n")
            .append(FETCH_INPUTS);
        if (needsDouble) wrapper.append(DOUBLE_INPUT);
        wrapper.append("""
            void main() {
                uint @group = gl_WorkGroupID.x + @parameters.w * gl_WorkGroupID.y;
                uint @record = @group * gl_WorkGroupSize.x + gl_LocalInvocationID.x;
                if (@record >= @draw.x * @draw.y) return;
                uint @slot = @record % @draw.x;
                @VertexID = @parameters.z != 0u ? @ids[@slot] : int(@draw.z + @slot);
                @InstanceID = int(@firstInstance + @record / @draw.x);
                @record += @firstRecord;
            """).append(fetches).append("    @Main();\n");
        for (var field : output.fields()) {
            String source = field.source();
            field.store(wrapper.append("    "), "@records[@record]." + field.name(),
                builtins.containsKey(source) ? builtin(source) : source);
        }
        return body + wrapper.append("}\n").toString().replace("@", p);
    }

    private static String layout(int set, int binding) {
        return "layout(std430,column_major," + (set == 0 ? "" : "set=" + set + ",") + "binding=" + binding + ")";
    }

    private String builtin(String name) { return p + name.substring(3); }

    private void rename(String name, String replacement) {
        for (var token : vs.index.occurrences(name))
            edits.add(new Edit(token.getStartIndex(), token.getStopIndex(), replacement));
    }

    private void lowerDeclaration(GLSLParser.DeclarationContext decl) {
        final String declarationText = decl.getText();
        if (declarationText.startsWith("invariant")) {
            final String remainder = declarationText.substring("invariant".length());
            if (!remainder.startsWith("out") && !remainder.startsWith("in") && !remainder.startsWith("varying")) {
                edits.add(GeometryInterface.edit(decl, ""));
                return;
            }
        }
        if (decl.type_qualifier() != null && decl.type_qualifier().getText().equals("invariant")) {
            edits.add(GeometryInterface.edit(decl, ""));
            return;
        }
        var list = decl.init_declarator_list();
        if (list == null || list.single_declaration() == null) {
            if (ShaderIndex.hasStorageQualifier(decl.type_qualifier(), "out") && decl.struct_declaration_list() != null)
                lowerBlock(decl);
            else if (decl.type_qualifier() != null && decl.type_qualifier().getText().equals("invariant"))
                edits.add(GeometryInterface.edit(decl, ""));
            return;
        }
        var type = list.single_declaration().fully_specified_type();
        if (type == null) return;
        var q = type.type_qualifier();
        if (ShaderIndex.hasStorageQualifier(q, "const")) {
            for (var n : ShaderIndex.declarators(list)) {
                if (n.initializer() != null) constants.definitions.put(n.IDENTIFIER().getText(), n.initializer());
            }
            return;
        }
        boolean input = ShaderIndex.hasStorageQualifier(q, "in") || ShaderIndex.hasStorageQualifier(q, "attribute");
        if (!input && !ShaderIndex.hasStorageQualifier(q, "out") && !ShaderIndex.hasStorageQualifier(q, "varying")) return;
        var privateDecl = new StringBuilder();
        var spec = type.type_specifier();
        String base = vs.typeName(spec, privateDecl);
        for (var variable : ShaderIndex.declarators(list)) {
            String name = variable.IDENTIFIER().getText();
            if (name.startsWith("gl_")) continue;
            var dims = new ArrayList<Integer>();
            dimensions(variable.array_specifier(), dims);
            dimensions(spec.array_specifier(), dims);
            privateDecl.append(base).append(' ').append(name).append(GeometryType.suffix(dims)).append(";\n");
            if (input && locations.containsKey(name)) {
                int location = locations.get(name);
                if (location >= 0) {
                    int slots = GeometryType.of(base, dims).locations();
                    if (location > ATTRIBUTES - slots) throw new IllegalArgumentException("VS input exceeds VAO locations: " + name);
                    appendFetch(name, base, dims, location);
                }
            }
        }
        edits.add(GeometryInterface.edit(decl, privateDecl.toString()));
    }

    private void lowerBlock(GLSLParser.DeclarationContext decl) {
        String block = decl.IDENTIFIER(0).getText();
        var text = new StringBuilder();
        if (!block.equals("gl_PerVertex")) {
            boolean named = decl.IDENTIFIER().size() > 1;
            if (named) text.append("struct ").append(p).append("Block").append(block).append(" {\n");
            for (var field : vs.outputs) {
                if (!field.key().startsWith(block + ".")) continue;
                var dims = field.type().dimensions();
                text.append(field.type().name()).append(' ').append(field.key().substring(block.length() + 1))
                    .append(GeometryType.suffix(dims.subList(field.blockDimensions().size(), dims.size()))).append(";\n");
            }
            if (named) {
                var dims = new ArrayList<Integer>();
                dimensions(decl.array_specifier(), dims);
                text.append("} ").append(decl.IDENTIFIER(1).getText()).append(GeometryType.suffix(dims)).append(";\n");
            }
        }
        edits.add(GeometryInterface.edit(decl, text.toString()));
    }

    private void dimensions(GLSLParser.Array_specifierContext array, List<Integer> dims) {
        if (array != null) for (var dim : array.dimension()) dims.add(constants.value(dim.constant_expression()));
    }

    private int appendFetch(String expression, String type, List<Integer> dims, int location) {
        if (!dims.isEmpty()) {
            for (int i = 0; i < dims.getFirst(); i++)
                location = appendFetch(expression + "[" + i + "]", type, dims.subList(1, dims.size()), location);
            return location;
        }
        int mat = type.indexOf("mat");
        if (mat >= 0) {
            int columns = Character.digit(type.charAt(mat + 3), 10);
            int rows = type.endsWith("mat" + columns) ? columns : Character.digit(type.charAt(type.length() - 1), 10);
            String columnType = type.substring(0, mat) + "vec" + rows;
            for (int i = 0; i < columns; i++)
                location = appendFetch(expression + "[" + i + "]", columnType, List.of(), location);
            return location;
        }
        String scalar = switch (type.charAt(0)) {
            case 'i' -> "Int";
            case 'u' -> "Uint";
            case 'd' -> "Double";
            case 'f', 'v' -> "Float";
            default -> throw new IllegalArgumentException("Unsupported VS attribute " + type);
        };
        needsDouble |= scalar.equals("Double");
        int n = type.contains("vec") ? Character.digit(type.charAt(type.length() - 1), 10) : 1;
        fetches.append("    ").append(expression).append(" = @read").append(scalar).append('(')
            .append(location).append("u).").append("xyzw", 0, n).append(";\n");
        return location + GeometryType.of(type, List.of()).locations();
    }

    private static final String FETCH_INPUTS = """
        uint @elementIndex(uint a) {
            uint divisor = @divisors[a];
            return divisor == 0u ? uint(@VertexID) : @parameters.x + uint(@InstanceID) / divisor;
        }
        uvec2 @doubleBits(uint a, uint element, uint component) {
            uint at = @layout[a].y + element * @layout[a].z + component * 8u;
            return uvec2(@read(0u, at, 4u), @read(0u, at + 4u, 4u));
        }
        // Round a binary64 VAO component to binary32 without requiring shaderFloat64 on the device.
        float @narrow(uvec2 b) {
            uint sign = b.y & 0x80000000u;
            int exp = int((b.y >> 20u) & 2047u) - 1023;
            uint high = b.y & 0xfffffu;
            if (exp == 1024) return uintBitsToFloat(sign | ((high | b.x) == 0u ? 0x7f800000u : 0x7fc00000u));
            if (exp > 127) return uintBitsToFloat(sign | 0x7f800000u);
            if (exp < -150) return uintBitsToFloat(sign);
            high |= 0x100000u;
            // Retain the top 24 bits and one guard bit. Fold all discarded bits into sticky.
            uint top = (high << 4u) | (b.x >> 28u);
            uint shift = uint(max(-126 - exp, 0)) + 1u;
            uint mantissa = top >> shift;
            uint guard = 1u << (shift - 1u);
            bool sticky = (top & (guard - 1u)) != 0u || (b.x & 0xfffffffu) != 0u;
            if ((top & guard) != 0u && (sticky || (mantissa & 1u) != 0u)) ++mantissa;
            return uintBitsToFloat(sign | ((uint(max(exp + 126, 0)) << 23u) + mantissa));
        }
        vec4 @readFloat(uint a) {
            if (!@enabled(a)) return @layout[a].x == 0u ? vec4(0,0,0,1) : uintBitsToFloat(@constants[a]);
            uint element = @elementIndex(a);
            if (((@layout[a].x >> 4u) & 15u) != 12u) return @float(a, element, 0u);
            vec4 v = vec4(0,0,0,1);
            for (uint c = 0u; c < ((@layout[a].x >> 8u) & 7u); ++c) v[c] = @narrow(@doubleBits(a, element, c));
            return v;
        }
        ivec4 @readInt(uint a) {
            if (@layout[a].x == 2u) return ivec4(uintBitsToFloat(@constants[a]));
            if (!@enabled(a)) return @layout[a].x == 0u ? ivec4(0,0,0,1) : ivec4(@constants[a]);
            return @int(a, @elementIndex(a), 0u);
        }
        uvec4 @readUint(uint a) {
            if (@layout[a].x == 2u) return uvec4(uintBitsToFloat(@constants[a]));
            if (!@enabled(a)) return @layout[a].x == 0u ? uvec4(0,0,0,1) : @constants[a];
            return @uint(a, @elementIndex(a), 0u);
        }
        """;

    private static final String DOUBLE_INPUT = """
        dvec4 @readDouble(uint a) {
            if (@layout[a].x == 2u) return dvec4(uintBitsToFloat(@constants[a]));
            dvec4 v = dvec4(0,0,0,1);
            if (!@enabled(a)) {
                if (@layout[a].x != 0u) {
                    for (int c = 0; c < 4; ++c) v[c] = packDouble2x32(uvec2(@constants[a][c], @high[a][c]));
                }
                return v;
            }
            uint element = @elementIndex(a);
            for (uint c = 0u; c < ((@layout[a].x >> 8u) & 7u); ++c) v[c] = packDouble2x32(@doubleBits(a, element, c));
            return v;
        }
        """;
}

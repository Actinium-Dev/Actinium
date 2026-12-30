package com.gtnewhorizons.angelica.sdlgpu.shader.geometry;

import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.shader.ConstantInts;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.Edit;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.tree.ParseTree;
import org.lwjgl.util.shaderc.Shaderc;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import static com.gtnewhorizons.angelica.sdlgpu.shader.geometry.GeometryShaderCompiler.Topology;

/** Reads the stage interface and preserves block names when array members are transposed for raster I/O. */
final class GeometryInterface {
    private static final Pattern INVARIANT_NAMES = Pattern.compile("invariant\\s+\\w+(?:\\s*,\\s*\\w+)*\\s*;");
    record Variable(String key, String expression, GeometryType type, int location, int component, boolean flat,
                    boolean patch, List<Integer> blockDimensions) {
        Variable(String key, String expression, GeometryType type, int location, int component, boolean flat) {
            this(key, expression, type, location, component, flat, false, List.of());
        }
    }

    private record Block(String name, String instance, int location, boolean patch, List<Integer> dimensions,
                         List<GeometryType.Member> members) {}

    final List<Variable> inputs = new ArrayList<>();
    final List<Variable> outputs = new ArrayList<>();
    final List<Edit> edits = new ArrayList<>();
    final StringBuilder vertexDeclarations = new StringBuilder();
    final Map<String, Integer> inputBuiltins = new LinkedHashMap<>();
    final Map<String, Integer> outputBuiltins = new LinkedHashMap<>();
    final ShaderIndex index;
    final String prefix;
    private final boolean geometry;
    private final boolean fragment;
    private final boolean directRaster;
    final boolean control;
    final boolean evaluation;
    private final boolean compute;
    final Map<String, Integer> tessellationModes = new LinkedHashMap<>();
    private final Set<String> references = new HashSet<>();
    private final Set<String> wholeReferences = new HashSet<>();
    private final Set<String> inputBuiltinUses = new HashSet<>();
    private final Set<String> outputBuiltinUses = new HashSet<>();
    private final GeometryConstants constants = new GeometryConstants();
    private final Map<String, GLSLParser.Struct_specifierContext> structures = new LinkedHashMap<>();
    private final Map<String, GeometryType> resolved = new LinkedHashMap<>();
    private final Map<String, String> fragmentArrays = new LinkedHashMap<>();
    private final List<Block> inputBlocks = new ArrayList<>();
    private final List<Block> outputBlocks = new ArrayList<>();
    private int blockNumber;
    Topology inputTopology;
    Topology outputTopology;
    int invocations = 1;
    int maxVertices;
    int controlVertices;

    GeometryInterface(String source, boolean geometry, String prefix) {
        this(source, geometry ? Shaderc.shaderc_geometry_shader : Shaderc.shaderc_vertex_shader, prefix);
    }

    GeometryInterface(String source, int stage, String prefix) {
        this(source, stage, prefix, false);
    }

    GeometryInterface(String source, int stage, String prefix, boolean directRaster) {
        this.directRaster = directRaster;
        geometry = stage == Shaderc.shaderc_geometry_shader;
        fragment = stage == Shaderc.shaderc_fragment_shader;
        control = stage == Shaderc.shaderc_tess_control_shader;
        evaluation = stage == Shaderc.shaderc_tess_evaluation_shader;
        compute = geometry || control || evaluation;
        this.prefix = prefix;
        String preprocessed = SpirvCompiler.preprocess(source, stage, "geometry interface", SpirvCompiler.Options.vulkanForced460Core());
        if (preprocessed == null) throw new IllegalArgumentException("Preprocessing failed for shader stage " + stage);
        index = new ShaderIndex(GlslTransformUtils.parseFullQuiet(preprocessed), preprocessed);
        for (var declaration : index.globalDeclarations()) {
            var list = declaration.init_declarator_list();
            if (list != null && list.single_declaration() != null) {
                var type = list.single_declaration().fully_specified_type();
                if (type == null) continue;
                var structure = type.type_specifier().type_specifier_nonarray().struct_specifier();
                if (structure != null && structure.IDENTIFIER() != null)
                    structures.put(structure.IDENTIFIER().getText(), structure);
                if (ShaderIndex.hasStorageQualifier(type.type_qualifier(), "const")) {
                    for (var name : ShaderIndex.declarators(list)) {
                        if (name.initializer() != null) constants.definitions.put(name.IDENTIFIER().getText(), name.initializer());
                    }
                }
            } else if (compute && declaration.type_qualifier() != null && declaration.LEFT_BRACE() == null) {
                readMode(declaration);
            }
        }
        if (geometry && (inputTopology == null || outputTopology == null || maxVertices <= 0 || invocations <= 0))
            throw new IllegalArgumentException("Incomplete GS input/output topology, invocations or max_vertices");
        if (control && (controlVertices < 1 || controlVertices > ConstantInts.MAX_PATCH_VERTICES))
            throw new IllegalArgumentException("Invalid TCS output vertex count " + controlVertices);
        for (var declaration : index.globalDeclarations()) readInterface(declaration);
        collectUses(index.root(), Set.of(), false);
        inputBuiltins.entrySet().removeIf(e -> e.getValue() < 0 && !inputBuiltinUses.contains(e.getKey()));
        outputBuiltins.entrySet().removeIf(e -> e.getValue() < 0 && !outputBuiltinUses.contains(e.getKey()));
    }

    private Map<String, Integer> layouts(GLSLParser.Type_qualifierContext qualifiers) {
        var result = new LinkedHashMap<String, Integer>();
        if (qualifiers != null) for (var q : qualifiers.single_type_qualifier()) {
            if (q.layout_qualifier() == null) continue;
            for (var id : q.layout_qualifier().layout_qualifier_id_list().layout_qualifier_id()) {
                String name = id.getChild(0).getText();
                result.put(name, id.constant_expression() == null ? -1 : constants.value(id.constant_expression()));
            }
        }
        return result;
    }

    private void readMode(GLSLParser.DeclarationContext declaration) {
        var q = declaration.type_qualifier();
        boolean input = ShaderIndex.hasStorageQualifier(q, "in");
        if (!input && !ShaderIndex.hasStorageQualifier(q, "out")) return;
        for (var mode : layouts(q).entrySet()) {
            if (control) {
                int count = mode.getValue();
                if (input || !mode.getKey().equals("vertices") || controlVertices != 0 && controlVertices != count)
                    throw new IllegalArgumentException("Invalid TCS execution layout " + mode);
                controlVertices = count;
                continue;
            }
            if (evaluation) {
                if (!input) throw new IllegalArgumentException("Invalid TES output layout " + mode);
                tessellationModes.put(mode.getKey(), mode.getValue());
                continue;
            }
            switch (mode.getKey()) {
                case "points" -> { if (input) inputTopology = Topology.POINTS; else outputTopology = Topology.POINTS; }
                case "lines" -> inputTopology = Topology.LINES;
                case "lines_adjacency" -> inputTopology = Topology.LINES_ADJACENCY;
                case "triangles" -> inputTopology = Topology.TRIANGLES;
                case "triangles_adjacency" -> inputTopology = Topology.TRIANGLES_ADJACENCY;
                case "line_strip" -> outputTopology = Topology.LINES;
                case "triangle_strip" -> outputTopology = Topology.TRIANGLES;
                case "max_vertices" -> maxVertices = mode.getValue();
                case "invocations" -> invocations = mode.getValue();
                case "stream" -> requireStreamZero(mode.getValue());
                default -> throw new IllegalArgumentException("Unsupported GS execution layout " + mode.getKey());
            }
        }
        edits.add(edit(declaration, ""));
    }

    private List<Integer> dimensions(GLSLParser.Array_specifierContext arrays) {
        var result = new ArrayList<Integer>();
        if (arrays != null) for (var dim : arrays.dimension()) {
            result.add(dim.constant_expression() == null ? -1 : constants.value(dim.constant_expression()));
        }
        return result;
    }

    String typeName(GLSLParser.Type_specifierContext spec, StringBuilder replacement) {
        var base = spec.type_specifier_nonarray();
        var structure = base.struct_specifier();
        if (structure == null) return base.getText();
        if (structure.IDENTIFIER() == null)
            throw new IllegalArgumentException("Shader interface structure requires a type name");
        replacement.append(index.source(), structure.getStart().getStartIndex(), structure.getStop().getStopIndex() + 1)
            .append(";\n");
        return structure.IDENTIFIER().getText();
    }

    private GeometryType interfaceType(String name, List<Integer> dimensions) {
        var type = resolved.get(name);
        if (type != null) return type.array(dimensions);
        // Only resolve interface types. Other structs can contain opaque resources.
        var structure = structures.remove(name);
        if (structure == null) return GeometryType.of(name, dimensions);
        var members = new ArrayList<GeometryType.Member>();
        for (var member : structure.struct_declaration_list().struct_declaration()) {
            var spec = member.type_specifier();
            for (var declarator : member.struct_declarator_list().struct_declarator()) {
                var dims = dimensions(declarator.array_specifier());
                dims.addAll(dimensions(spec.array_specifier()));
                var memberType = interfaceType(spec.type_specifier_nonarray().getText(), dims);
                members.add(new GeometryType.Member(declarator.IDENTIFIER().getText(), memberType));
            }
        }
        type = GeometryType.structure(name, members);
        resolved.put(name, type);
        return type.array(dimensions);
    }

    void declareOutputStructures(StringBuilder text) {
        var declared = new HashSet<String>();
        for (var output : outputs) output.type().declareStructures(text, declared);
    }

    private int perVertexLength(boolean input, boolean patch, List<Integer> dims) {
        if (!compute || patch || !input && !control) return 0;
        if (dims.isEmpty()) throw new IllegalArgumentException("Missing per-vertex array dimension");
        int outer = dims.removeFirst();
        int expected = geometry ? inputTopology.vertices() : input ? ConstantInts.MAX_PATCH_VERTICES : controlVertices;
        if (outer != -1 && outer != expected)
            throw new IllegalArgumentException("Per-vertex array length " + outer + " conflicts with " + expected);
        return expected;
    }

    private static void requireStreamZero(int stream) {
        if (stream != 0) throw new IllegalArgumentException("GS output stream " + stream + " requires transform feedback");
    }

    private String rasterQualifiers(GLSLParser.Type_qualifierContext q) {
        var result = new StringBuilder();
        if (q != null) for (var part : q.single_type_qualifier()) {
            if (part.layout_qualifier() == null) {
                result.append(part.getText()).append(' ');
            } else {
                for (var id : part.layout_qualifier().layout_qualifier_id_list().layout_qualifier_id()) {
                    String key = id.getChild(0).getText();
                    int value = constants.value(id.constant_expression());
                    if (key.equals("stream")) requireStreamZero(value);
                    else if (key.equals("location") || key.equals("component"))
                        result.append("layout(").append(key).append('=').append(value).append(") ");
                    else throw new IllegalArgumentException("Unsupported geometry output layout " + key);
                }
            }
        }
        return result.toString();
    }

    private void readInterface(GLSLParser.DeclarationContext decl) {
        if ((compute || directRaster) && "invariant".equals(decl.getStart().getText())) {
            String declaration = index.source().substring(decl.getStart().getStartIndex(), decl.getStop().getStopIndex() + 1);
            if (INVARIANT_NAMES.matcher(declaration).matches()) {
                if (!control) vertexDeclarations.append(declaration).append('\n');
                edits.add(edit(decl, ""));
                return;
            }
        }
        var list = decl.init_declarator_list();
        if (list == null) {
            if (decl.struct_declaration_list() != null) readBlock(decl);
            return;
        }
        var single = list.single_declaration();
        if (single == null || single.fully_specified_type() == null) return;
        var fst = single.fully_specified_type();
        var q = fst.type_qualifier();
        boolean input = (compute || fragment) && ShaderIndex.hasStorageQualifier(q, "in");
        if (!input && (fragment || !ShaderIndex.hasStorageQualifier(q, "out") && !ShaderIndex.hasStorageQualifier(q, "varying"))) return;
        boolean patch = ShaderIndex.hasStorageQualifier(q, "patch");
        var spec = fst.type_specifier();
        var layout = layouts(q);
        int location = layout.getOrDefault("location", -1);
        var replacement = new StringBuilder();
        String base = typeName(spec, replacement);
        for (var nameDecl : ShaderIndex.declarators(list)) {
            String name = nameDecl.IDENTIFIER().getText();
            var dims = dimensions(nameDecl.array_specifier());
            dims.addAll(dimensions(spec.array_specifier()));
            if (name.startsWith("gl_")) {
                if (!tessellationBuiltin(name)) recordBuiltin(input, name, dims);
                continue;
            }
            int vertexLength = perVertexLength(input, patch, dims);
            var type = interfaceType(base, dims);
            String expression = vertexLength != 0 ? name + "[$]" : name;
            (input ? inputs : outputs).add(new Variable(name, expression, type, location,
                layout.getOrDefault("component", 0), hasFlat(q), patch, List.of()));
            if (compute || directRaster) {
                if (control && !input) replacement.append("shared ");
                replacement.append(privateQualifiers(q)).append(type.name()).append(' ').append(name);
                if (vertexLength != 0) replacement.append('[').append(vertexLength).append(']');
                replacement.append(GeometryType.suffix(dims)).append(";\n");
                if (!input && !control) {
                    String qualifiers = rasterQualifiers(q);
                    if (layout.containsKey("location"))
                        qualifiers = qualifiers.replace("layout(location=" + layout.get("location") + ")",
                            "layout(location=" + location + ")");
                    vertexDeclarations.append(qualifiers).append(type.name()).append(' ').append(name)
                        .append(GeometryType.suffix(dims)).append(";\n");
                }
            }
            if (location >= 0) location = Math.addExact(location, type.locations());
        }
        if (compute) edits.add(edit(decl, replacement.toString()));
    }

    private void readBlock(GLSLParser.DeclarationContext decl) {
        var q = decl.type_qualifier();
        boolean input = (compute || fragment) && ShaderIndex.hasStorageQualifier(q, "in");
        if (!input && (fragment || !ShaderIndex.hasStorageQualifier(q, "out"))) return;
        boolean patch = ShaderIndex.hasStorageQualifier(q, "patch");
        boolean shared = control && !input;
        boolean rasterOutput = (compute || directRaster) && !control && !input;
        String block = decl.IDENTIFIER(0).getText();
        String instance = decl.IDENTIFIER().size() > 1 ? decl.IDENTIFIER(1).getText() : "";
        boolean builtin = block.equals("gl_PerVertex");
        var dims = dimensions(decl.array_specifier());
        int vertexLength = perVertexLength(input, patch, dims);
        var blockDimensions = List.copyOf(dims);
        boolean rasterInput = fragment && !blockDimensions.isEmpty();
        var privateDecl = new StringBuilder();
        var raster = new StringBuilder();
        String struct = prefix + "Block" + blockNumber++;
        if (!instance.isEmpty()) privateDecl.append("struct ").append(struct).append(" {\n");
        if ((rasterOutput || rasterInput) && !builtin) raster.append(rasterQualifiers(q)).append(block).append(" {\n");
        int start = layouts(q).getOrDefault("location", -1);
        int location = start;
        var members = new ArrayList<GeometryType.Member>();
        for (var member : decl.struct_declaration_list().struct_declaration()) {
            var spec = member.type_specifier();
            var mq = member.type_qualifier();
            var layout = layouts(mq);
            if (!blockDimensions.isEmpty() && layout.containsKey("location"))
                throw new IllegalArgumentException("Arrayed interface block " + block + " requires block-level locations");
            location = layout.getOrDefault("location", location);
            for (var declarator : member.struct_declarator_list().struct_declarator()) {
                String name = declarator.IDENTIFIER().getText();
                var memberDims = dimensions(declarator.array_specifier());
                memberDims.addAll(dimensions(spec.array_specifier()));
                if (builtin) {
                    recordBuiltin(input, name, memberDims);
                    continue;
                }
                var type = interfaceType(spec.type_specifier_nonarray().getText(), memberDims);
                members.add(new GeometryType.Member(name, type));
                String expression = instance.isEmpty() ? name : instance + (vertexLength != 0 ? "[$]" : "") + "." + name;
                var storage = type.array(blockDimensions);
                (input ? inputs : outputs).add(new Variable(block + "." + name, expression, storage,
                    location, layout.getOrDefault("component", 0), hasFlat(mq) || hasFlat(q), patch, blockDimensions));
                String field = type.name() + " " + name + GeometryType.suffix(memberDims) + ";\n";
                if (shared && instance.isEmpty()) privateDecl.append("shared ");
                privateDecl.append(privateQualifiers(mq)).append(field);
                if (rasterInput) fragmentArrays.putIfAbsent(instance, name);
                if (rasterOutput || rasterInput) {
                    // HLSL stage I/O requires a single block instance with array members.
                    raster.append(rasterQualifiers(mq)).append(type.name()).append(' ').append(name)
                        .append(GeometryType.suffix(storage.dimensions())).append(";\n");
                }
                if (location >= 0) location = Math.addExact(location, type.locations());
            }
        }
        if (!builtin) {
            (input ? inputBlocks : outputBlocks).add(new Block(block, instance, start, patch, blockDimensions, members));
        }
        if (!instance.isEmpty()) {
            privateDecl.append("};\n");
            if (shared) privateDecl.append("shared ");
            privateDecl.append(struct).append(' ').append(instance);
            if (vertexLength != 0) privateDecl.append('[').append(vertexLength).append(']');
            privateDecl.append(GeometryType.suffix(blockDimensions)).append(";\n");
        }
        if (rasterOutput && !builtin) vertexDeclarations.append(raster).append("} ").append(instance).append(";\n");
        if (rasterInput) edits.add(edit(decl, raster.append("} ").append(instance).append(";\n").toString()));
        if (compute) edits.add(edit(decl, builtin ? "" : privateDecl.toString()));
    }

    private boolean tessellationBuiltin(String name) {
        return (control || evaluation) && switch (name) {
            case "gl_PrimitiveID", "gl_InvocationID", "gl_PatchVerticesIn", "gl_TessCoord",
                 "gl_TessLevelOuter", "gl_TessLevelInner" -> true;
            default -> false;
        };
    }

    private static boolean hasFlat(GLSLParser.Type_qualifierContext q) {
        return q != null && q.single_type_qualifier().stream().anyMatch(p -> p.getText().equals("flat"));
    }

    private static String privateQualifiers(GLSLParser.Type_qualifierContext q) {
        var text = new StringBuilder();
        if (q != null) for (var part : q.single_type_qualifier()) {
            if (part.precision_qualifier() != null || part.getText().equals("precise"))
                text.append(part.getText()).append(' ');
        }
        return text.toString();
    }

    private void recordBuiltin(boolean input, String name, List<Integer> dims) {
        (input ? inputBuiltins : outputBuiltins).merge(name, dims.isEmpty() ? 0 : dims.getFirst(), Math::max);
    }

    private void collectUses(ParseTree node, Set<String> hidden, boolean local) {
        if (node instanceof GLSLParser.Function_definitionContext
            || node instanceof GLSLParser.Compound_statementContext
            || node instanceof GLSLParser.Compound_statement_no_new_scopeContext
            || node instanceof GLSLParser.Iteration_statementContext
            || node instanceof GLSLParser.Selection_statementContext) {
            hidden = new HashSet<>(hidden);
            local = true;
        }
        if (local && node instanceof GLSLParser.Parameter_declaratorContext param && param.IDENTIFIER() != null)
            hidden.add(param.IDENTIFIER().getText());
        if (local && node instanceof GLSLParser.Typeless_declarationContext decl && decl.IDENTIFIER() != null)
            hidden.add(decl.IDENTIFIER().getText());
        if (node instanceof GLSLParser.Postfix_expressionContext p) {
            var field = p.field_selection();
            String name = field != null ? field.getText() : p.primary_expression() != null ? p.primary_expression().getText() : "";
            if ((compute || fragmentArrays.containsKey(name)) && p.primary_expression() != null
                && p.primary_expression().variable_identifier() != null && !hidden.contains(name)) {
                var access = indexedVariable(p);
                var selection = access.getParent() instanceof GLSLParser.Postfix_expressionContext next
                    && next.field_selection() != null ? next : null;
                String member = selection == null ? null : selection.field_selection().getText();
                boolean length = "length".equals(member) && selection.getParent() instanceof GLSLParser.Postfix_expressionContext call
                    && call.LEFT_PAREN() != null;
                if (fragment && selection != null) moveBlockIndex(p, selection, length);
                if (!length) {
                    references.add(name);
                    if (member == null) wholeReferences.add(name);
                    else references.add(name + "." + member);
                }
            }
            if (!tessellationBuiltin(name) && (name.equals("gl_PointSize") || name.equals("gl_Position") || name.equals("gl_ClipDistance")
                || name.equals("gl_CullDistance") || name.equals("gl_PrimitiveID") || name.equals("gl_Layer")
                || name.equals("gl_ViewportIndex"))) {
                boolean input = field != null && !(control && p.getStart().getText().equals("gl_out"));
                (input ? inputBuiltinUses : outputBuiltinUses).add(name);
                int length = 0;
                if (name.endsWith("Distance")) {
                    length = -1;
                    if (p.getParent() instanceof GLSLParser.Postfix_expressionContext sub && sub.integer_expression() != null) {
                        try {
                            length = Math.addExact(constants.value(sub.integer_expression()), 1);
                        } catch (IllegalArgumentException dynamicIndex) {
                            // Dynamic indexing takes its extent from the gl_PerVertex redeclaration.
                        }
                    }
                }
                (input ? inputBuiltins : outputBuiltins).merge(name, length, Math::max);
            }
        }
        for (int i = 0; i < node.getChildCount(); i++) collectUses(node.getChild(i), hidden, local);
    }

    static Edit edit(ParserRuleContext node, String replacement) {
        return new Edit(node.getStart().getStartIndex(), node.getStop().getStopIndex(), replacement);
    }

    private GLSLParser.Postfix_expressionContext indexedVariable(GLSLParser.Postfix_expressionContext access) {
        while (true) {
            if (access.getParent() instanceof GLSLParser.Postfix_expressionContext next && next.LEFT_BRACKET() != null) {
                access = next;
                continue;
            }
            if (!fragment) return access;
            ParseTree parent = access.getParent();
            while (parent != null && parent.getChildCount() == 1) parent = parent.getParent();
            if (parent instanceof GLSLParser.Primary_expressionContext group && group.LEFT_PAREN() != null
                && group.getParent() instanceof GLSLParser.Postfix_expressionContext grouped) access = grouped;
            else return access;
        }
    }

    private void moveBlockIndex(GLSLParser.Postfix_expressionContext instance,
                                GLSLParser.Postfix_expressionContext selection, boolean length) {
        // Move the selector, leaving the original index expressions and any edits inside them intact.
        int start = instance.getStop().getStopIndex() + 1;
        if (length) {
            edits.add(new Edit(start, start - 1, "." + fragmentArrays.get(instance.getText())));
            return;
        }
        edits.add(new Edit(start, start - 1, "." + selection.field_selection().getText()));
        edits.add(new Edit(selection.DOT().getSymbol().getStartIndex(), selection.getStop().getStopIndex(), ""));
    }

    void validateBlockArrays(GeometryInterface producer) {
        for (var input : inputBlocks) {
            boolean matched = false;
            for (var output : producer.outputBlocks) {
                if (input.patch() != output.patch() || input.dimensions().isEmpty() && output.dimensions().isEmpty()) continue;
                boolean byLocation = input.location() >= 0 && output.location() >= 0;
                if (byLocation ? input.location() != output.location() : !input.name().equals(output.name())) continue;
                if (!input.dimensions().equals(output.dimensions()) || !input.members().equals(output.members()))
                    throw new IllegalArgumentException("Incompatible shader interface block " + input.name());
                matched = true;
                break;
            }
            if (!matched && !input.dimensions().isEmpty() && references.contains(input.instance()))
                throw new IllegalArgumentException("Missing producer for shader interface block " + input.name());
        }
    }

    boolean reads(Variable input) {
        String expression = input.expression().replace("[$]", "");
        int member = expression.indexOf('.');
        return references.contains(expression) || member >= 0 && wholeReferences.contains(expression.substring(0, member));
    }

    private static boolean matches(Variable input, Variable output) {
        if (input.patch() != output.patch()) return false;
        if (input.location() >= 0 && output.location() >= 0)
            return input.location() == output.location() && input.component() == output.component();
        return input.key().equals(output.key());
    }

    boolean flatAtRaster(Variable output) {
        for (var input : inputs) if (matches(input, output)) return input.flat();
        return output.flat();
    }

    Variable producer(Variable input) {
        Variable match = null;
        for (var output : outputs) {
            if (!matches(input, output)) continue;
            if (!input.type().equals(output.type()) || !input.blockDimensions().equals(output.blockDimensions()) || match != null)
                throw new IllegalArgumentException("Incompatible producer for shader input " + input.key());
            match = output;
        }
        if (match == null) throw new IllegalArgumentException("Missing producer for shader input " + input.key());
        return match;
    }
}

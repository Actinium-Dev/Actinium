package com.gtnewhorizons.angelica.sdlgpu.shader.geometry;

import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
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

/** Reads the actual stage interface, retaining the user's block names at the raster interface. */
final class GeometryInterface {
    private static final Pattern INVARIANT_NAMES = Pattern.compile("invariant\\s+\\w+(?:\\s*,\\s*\\w+)*\\s*;");
    record Variable(String key, String expression, GeometryType type, int location, int component, boolean flat) {}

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
    private final Set<String> references = new HashSet<>();
    private final Set<String> wholeReferences = new HashSet<>();
    private final Set<String> inputBuiltinUses = new HashSet<>();
    private final Set<String> outputBuiltinUses = new HashSet<>();
    private final GeometryConstants constants = new GeometryConstants();
    private int blockNumber;
    Topology inputTopology;
    Topology outputTopology;
    int invocations = 1;
    int maxVertices;

    GeometryInterface(String source, boolean geometry, String prefix) {
        this(source, geometry ? Shaderc.shaderc_geometry_shader : Shaderc.shaderc_vertex_shader, prefix);
    }

    GeometryInterface(String source, int stage, String prefix) {
        geometry = stage == Shaderc.shaderc_geometry_shader;
        fragment = stage == Shaderc.shaderc_fragment_shader;
        this.prefix = prefix;
        String preprocessed = SpirvCompiler.preprocess(source, stage, "geometry interface", SpirvCompiler.Options.vulkanForced460Core());
        if (preprocessed == null) throw new IllegalArgumentException("Preprocessing failed for " + (geometry ? "GS" : fragment ? "FS" : "VS"));
        index = new ShaderIndex(GlslTransformUtils.parseFullQuiet(preprocessed), preprocessed);
        for (var declaration : index.globalDeclarations()) {
            var list = declaration.init_declarator_list();
            if (list != null && list.single_declaration() != null) {
                var type = list.single_declaration().fully_specified_type();
                if (type != null && ShaderIndex.hasStorageQualifier(type.type_qualifier(), "const")) {
                    for (var name : ShaderIndex.declarators(list)) {
                        if (name.initializer() != null) constants.definitions.put(name.IDENTIFIER().getText(), name.initializer());
                    }
                }
            } else if (geometry && declaration.type_qualifier() != null && declaration.LEFT_BRACE() == null) {
                readMode(declaration);
            }
        }
        if (geometry && (inputTopology == null || outputTopology == null || maxVertices <= 0 || invocations <= 0))
            throw new IllegalArgumentException("Incomplete GS input/output topology, invocations or max_vertices");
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

    private void stripCorner(List<Integer> dims) {
        if (dims.isEmpty()) throw new IllegalArgumentException("GS input requires a per-vertex array dimension");
        int outer = dims.removeFirst();
        if (outer != -1 && outer != inputTopology.vertices())
            throw new IllegalArgumentException("GS input array length " + outer + " conflicts with " + inputTopology);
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
        if (geometry && "invariant".equals(decl.getStart().getText())) {
            String declaration = index.source().substring(decl.getStart().getStartIndex(), decl.getStop().getStopIndex() + 1);
            if (INVARIANT_NAMES.matcher(declaration).matches()) {
                vertexDeclarations.append(declaration).append('\n');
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
        boolean input = (geometry || fragment) && ShaderIndex.hasStorageQualifier(q, "in");
        if (!input && (fragment || !ShaderIndex.hasStorageQualifier(q, "out") && !ShaderIndex.hasStorageQualifier(q, "varying"))) return;
        var spec = fst.type_specifier();
        var layout = layouts(q);
        int location = layout.getOrDefault("location", -1);
        var replacement = new StringBuilder();
        for (var nameDecl : ShaderIndex.declarators(list)) {
            String name = nameDecl.IDENTIFIER().getText();
            var dims = dimensions(nameDecl.array_specifier());
            dims.addAll(dimensions(spec.array_specifier()));
            if (geometry && input) stripCorner(dims);
            if (name.startsWith("gl_")) {
                recordBuiltin(input, name, dims);
                continue;
            }
            var type = GeometryType.of(spec.type_specifier_nonarray().getText(), dims);
            String expression = geometry && input ? name + "[$]" : name;
            (input ? inputs : outputs).add(new Variable(name, expression, type, location,
                layout.getOrDefault("component", 0), hasFlat(q)));
            if (geometry) {
                replacement.append(privateQualifiers(q)).append(type.name()).append(' ').append(name);
                if (input) replacement.append('[').append(inputTopology.vertices()).append(']');
                replacement.append(GeometryType.suffix(dims)).append(";\n");
                if (!input) {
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
        if (geometry) edits.add(edit(decl, replacement.toString()));
    }

    private void readBlock(GLSLParser.DeclarationContext decl) {
        var q = decl.type_qualifier();
        boolean input = (geometry || fragment) && ShaderIndex.hasStorageQualifier(q, "in");
        if (!input && (fragment || !ShaderIndex.hasStorageQualifier(q, "out"))) return;
        String block = decl.IDENTIFIER(0).getText();
        String instance = decl.IDENTIFIER().size() > 1 ? decl.IDENTIFIER(1).getText() : "";
        boolean builtin = block.equals("gl_PerVertex");
        var dims = dimensions(decl.array_specifier());
        if (geometry && input) stripCorner(dims);
        if (!dims.isEmpty()) throw new IllegalArgumentException("Unsupported array of geometry interface blocks " + block);
        var privateDecl = new StringBuilder();
        var raster = new StringBuilder();
        if (!instance.isEmpty()) privateDecl.append("struct ").append(prefix).append("Block").append(blockNumber++).append(" {\n");
        if (geometry && !input && !builtin) raster.append(rasterQualifiers(q)).append(block).append(" {\n");
        int location = layouts(q).getOrDefault("location", -1);
        for (var member : decl.struct_declaration_list().struct_declaration()) {
            var spec = member.type_specifier();
            var mq = member.type_qualifier();
            var layout = layouts(mq);
            location = layout.getOrDefault("location", location);
            for (var declarator : member.struct_declarator_list().struct_declarator()) {
                String name = declarator.IDENTIFIER().getText();
                var memberDims = dimensions(declarator.array_specifier());
                memberDims.addAll(dimensions(spec.array_specifier()));
                if (builtin) {
                    recordBuiltin(input, name, memberDims);
                    continue;
                }
                var type = GeometryType.of(spec.type_specifier_nonarray().getText(), memberDims);
                String expression = instance.isEmpty() ? name : instance + (geometry && input ? "[$]" : "") + "." + name;
                (input ? inputs : outputs).add(new Variable(block + "." + name, expression, type, location,
                    layout.getOrDefault("component", 0), hasFlat(mq) || hasFlat(q)));
                String field = type.name() + " " + name + GeometryType.suffix(memberDims) + ";\n";
                privateDecl.append(privateQualifiers(mq)).append(field);
                if (geometry && !input) raster.append(rasterQualifiers(mq)).append(field);
                if (location >= 0) location = Math.addExact(location, type.locations());
            }
        }
        if (!instance.isEmpty()) {
            privateDecl.append("} ").append(instance);
            if (geometry && input) privateDecl.append('[').append(inputTopology.vertices()).append(']');
            privateDecl.append(";\n");
        }
        if (geometry && !input && !builtin) vertexDeclarations.append(raster).append("} ").append(instance).append(";\n");
        if (geometry) edits.add(edit(decl, builtin ? "" : privateDecl.toString()));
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
            if (geometry && p.primary_expression() != null && p.primary_expression().variable_identifier() != null
                && !hidden.contains(name)) {
                var access = p;
                while (access.getParent() instanceof GLSLParser.Postfix_expressionContext next && next.LEFT_BRACKET() != null)
                    access = next;
                String member = access.getParent() instanceof GLSLParser.Postfix_expressionContext next && next.field_selection() != null
                    ? next.field_selection().getText() : null;
                if (!"length".equals(member)) {
                    references.add(name);
                    if (member == null) wholeReferences.add(name);
                    else references.add(name + "." + member);
                }
            }
            if (name.equals("gl_PointSize") || name.equals("gl_Position") || name.equals("gl_ClipDistance")
                || name.equals("gl_CullDistance") || name.equals("gl_PrimitiveID") || name.equals("gl_Layer")
                || name.equals("gl_ViewportIndex")) {
                (field != null ? inputBuiltinUses : outputBuiltinUses).add(name);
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
                (field != null ? inputBuiltins : outputBuiltins).merge(name, length, Math::max);
            }
        }
        for (int i = 0; i < node.getChildCount(); i++) collectUses(node.getChild(i), hidden, local);
    }

    static Edit edit(ParserRuleContext node, String replacement) {
        return new Edit(node.getStart().getStartIndex(), node.getStop().getStopIndex(), replacement);
    }

    boolean reads(Variable input) {
        String expression = input.expression().replace("[$]", "");
        int member = expression.indexOf('.');
        return references.contains(expression) || member >= 0 && wholeReferences.contains(expression.substring(0, member));
    }

    private static boolean matches(Variable input, Variable output) {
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
            if (!input.type().equals(output.type()) || match != null)
                throw new IllegalArgumentException("Incompatible VS output for GS input " + input.key());
            match = output;
        }
        if (match == null) throw new IllegalArgumentException("Missing VS output for GS input " + input.key());
        return match;
    }
}

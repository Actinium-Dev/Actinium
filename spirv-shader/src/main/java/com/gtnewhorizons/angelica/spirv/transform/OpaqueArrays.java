package com.gtnewhorizons.angelica.spirv.transform;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.shader.ConstantInts;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.Edit;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.spirv.util.SpirvWords;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.tree.ParseTree;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.util.spvc.Spv;
import org.taumc.glsl.grammar.GLSLParser;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

import static com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.startIdx;
import static com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.stopIdx;
import static com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.ungroup;

/** Splits GL sampler and image arrays for backends with one descriptor per binding. */
public final class OpaqueArrays {
    private static final Pattern TYPE = Pattern.compile(
        "[iu]?(?:sampler|image|texture)(?:[123]D(?:MS)?(?:Array|Rect)?|Cube(?:Array)?|Buffer)(?:Shadow)?");
    private static final Pattern DECLARATION = Pattern.compile("\\b" + TYPE + "\\s*(?:\\[|\\b\\w+(?:\\s*,\\s*\\w+)*\\s*\\[)");

    /** The compute alias compiler needs the same identifiers as the expanded shader. */
    public record Expansion(String source, Map<String, String> uniforms) {
        public String identifier(String name) {
            for (var entry : uniforms.entrySet()) if (entry.getValue().equals(name)) return entry.getKey();
            return name;
        }

        public SpirvCompiler.Result restore(SpirvCompiler.Result result) {
            ByteBuffer module = result.spirv();
            if (module == null || uniforms.isEmpty()) return result;
            var words = module.asIntBuffer();
            for (int i = SpirvWords.HEADER_WORDS; i < words.limit(); i = SpirvWords.next(words, i)) {
                int op = SpirvWords.opcode(words, i);
                if (op == Spv.SpvOpFunction) break;
                if (op != Spv.SpvOpName) continue;
                String name = MemoryUtilities.memUTF8(MemoryUtilities.memAddress(words, i + 2));
                String element = uniforms.get(name);
                // GLSL identifiers and their indexed GL names have identical byte lengths.
                if (element != null) module.put((i + 2) * Integer.BYTES, element.getBytes(StandardCharsets.UTF_8));
            }
            return result;
        }
    }

    public static SpirvCompiler.Result compile(String source, int shaderKind, String label, SpirvCompiler.Options options,
                                                boolean diskCache) {
        if (!mayHaveArrays(source)) return SpirvCompiler.compile(source, shaderKind, label, options, diskCache);
        final Expansion expansion;
        try {
            expansion = new OpaqueArrays(source).expand();
        } catch (IllegalArgumentException error) {
            return new SpirvCompiler.Result(null, "Opaque array: " + error.getMessage(), null);
        }
        return expansion.restore(SpirvCompiler.compile(expansion.source(), shaderKind, label, options, diskCache));
    }

    public static Expansion expand(String source) {
        return mayHaveArrays(source) ? new OpaqueArrays(source).expand() : new Expansion(source, Map.of());
    }

    private static boolean mayHaveArrays(String source) {
        int bracket = source.indexOf('[');
        if (bracket < 0) return false;
        for (int i = source.indexOf("uniform"); i >= 0; i = source.indexOf("uniform", i + "uniform".length())) {
            int end = source.indexOf(';', i);
            if (end < 0) break;
            if (bracket < i) bracket = source.indexOf('[', i);
            if (bracket < 0) break;
            if (bracket < end && DECLARATION.matcher(source).region(i, end).find()) return true;
        }
        return false;
    }

    private record Array(List<Integer> dimensions, String[] elements) {}
    private record Use(Array array, List<GLSLParser.Integer_expressionContext> indices) {}
    private record Argument(String selector, List<String> values) {}

    private final String source;
    private final ShaderIndex index;
    private final ConstantInts constants;
    private final Map<String, String> uniforms = new HashMap<>();
    private final Map<GLSLParser.Type_specifierContext, Map<String, Array>> arrays = new HashMap<>();
    private final Map<String, String> overloads = new HashMap<>();
    private final Set<String> reserved = new HashSet<>();
    private final Set<String> names = new HashSet<>();
    private final List<String> selectors = new ArrayList<>();
    private final NavigableMap<Integer, Edit> edits = new TreeMap<>();
    private int nextName;

    private OpaqueArrays(String source) {
        this.source = source;
        index = new ShaderIndex(GlslTransformUtils.parseFullQuiet(source), source);
        constants = new ConstantInts(index);
    }

    private Expansion expand() {
        for (var declaration : TextureDeclarations.collect(index)) {
            if (TYPE.matcher(declaration.type().getText()).matches()
                && (declaration.array() || declaration.declarators().stream().anyMatch(d -> d.array_specifier() != null)))
                uniform(declaration);
        }
        if (arrays.isEmpty()) return new Expansion(source, Map.of());
        for (var external : index.root().external_declaration()) {
            var function = external.function_definition() != null ? external.function_definition().function_prototype()
                : external.declaration() != null ? external.declaration().function_prototype() : null;
            if (function != null && function.function_parameters() != null) parameters(function);
        }
        visit(index.root());
        var changes = new ArrayList<>(edits.values());
        if (!selectors.isEmpty()) {
            int start = startIdx(index.root().external_declaration(0));
            changes.add(new Edit(start, start - 1, "int " + String.join(", ", selectors) + ";\n"));
        }
        return new Expansion(GlslVulkanPreprocess.applyEdits(source, changes), uniforms);
    }

    private void uniform(TextureDeclarations.Declaration declaration) {
        var type = (GLSLParser.Type_specifierContext) declaration.type().getParent();
        var qualifiers = ((GLSLParser.Fully_specified_typeContext) type.getParent()).type_qualifier();
        var offsets = new ArrayList<GLSLParser.Constant_expressionContext>();
        for (var qualifier : qualifiers.single_type_qualifier()) {
            if (qualifier.layout_qualifier() == null) continue;
            for (var layout : qualifier.layout_qualifier().layout_qualifier_id_list().layout_qualifier_id()) {
                String name = layout.getStart().getText();
                if ("binding".equals(name) || "location".equals(name)) offsets.add(layout.constant_expression());
            }
        }
        var split = new StringBuilder();
        for (var variable : declaration.declarators()) {
            String name = variable.IDENTIFIER().getText();
            var field = array(type, variable.array_specifier(), name, true);
            if (field != null && field.elements().length == 1 && field.dimensions().size() == 1) {
                split.append(source, declaration.start(), stopIdx(declaration.type()) + 1).append(' ').append(name).append("[1];\n");
                continue;
            }
            String[] elements = field == null ? new String[]{name} : field.elements();
            for (int i = 0; i < elements.length; i++) {
                int start = declaration.start();
                if (i > 0) for (var offset : offsets) {
                    split.append(source, start, startIdx(offset)).append('(').append(text(offset)).append(") + ").append(i);
                    start = stopIdx(offset) + 1;
                }
                split.append(source, start, stopIdx(declaration.type()) + 1).append(' ').append(elements[i]).append(";\n");
            }
        }
        edits.put(declaration.start(), new Edit(declaration.start(), declaration.stop(), split.toString()));
    }

    private void parameters(GLSLParser.Function_prototypeContext function) {
        var params = function.function_parameters().parameter_declaration();
        StringBuilder shape = new StringBuilder();
        for (int i = 0; i < params.size(); i++) {
            var param = params.get(i);
            var decl = param.parameter_declarator();
            var type = decl == null ? param.parameter_type_specifier().type_specifier() : decl.type_specifier();
            var base = type.type_specifier_nonarray();
            if (!TYPE.matcher(base.getText()).matches()) continue;
            String name = decl == null ? "" : decl.IDENTIFIER().getText();
            Array field = array(type, decl == null ? null : decl.array_specifier(), name, false);
            if (field == null) continue;
            shape.append(i).append(field.dimensions());
            String prefix = source.substring(startIdx(param), stopIdx(base) + 1) + " ";
            replace(param, prefix + String.join(", " + prefix, field.elements()));
        }
        if (shape.isEmpty()) return;
        // Distinct overloads such as f(sampler2D[2]) and f(sampler2D, sampler2D) now have the same types.
        var identifier = function.IDENTIFIER().getSymbol();
        String name = overloads.computeIfAbsent(identifier.getText() + shape, key -> temporary());
        edits.put(identifier.getStartIndex(), new Edit(identifier.getStartIndex(), identifier.getStopIndex(), name));
    }

    private @Nullable Array array(GLSLParser.Type_specifierContext type, GLSLParser.Array_specifierContext suffix,
                                  String name, boolean global) {
        if (type.array_specifier() == null && suffix == null) return null;
        List<Integer> dimensions = new ShaderIndex.Variable(type, suffix, global).dimensions(constants);
        if (dimensions == null) throw new IllegalArgumentException("Cannot determine dimensions of " + name);
        int count = 1;
        for (int size : dimensions) {
            if (size <= 0 || size > Integer.SIZE / count)
                throw new IllegalArgumentException(name + " must have fixed dimensions within the texture binding mask");
            count *= size;
        }
        String[] elements = new String[count];
        for (int i = 0; i < count; i++) {
            if (!global) {
                elements[i] = name.isEmpty() ? "" : temporary();
                continue;
            }
            String element = elementName(name, dimensions, i);
            if (count == 1 && dimensions.size() == 1) {
                elements[i] = element;
                continue;
            }
            String candidate = element.replace('[', 'A').replace(']', 'X');
            while (!reserve(candidate)) {
                String number = Integer.toString(nextName++, Character.MAX_RADIX);
                candidate = "a" + "0".repeat(element.length() - 1 - number.length()) + number;
            }
            elements[i] = candidate;
            uniforms.put(candidate, element);
        }
        var field = new Array(dimensions, elements);
        arrays.computeIfAbsent(type, key -> new HashMap<>()).put(name, field);
        names.add(name);
        return field;
    }

    /** The last subscript advances first, including for declarations with dimensions on the type. */
    public static String elementName(String name, List<Integer> dimensions, int element) {
        String suffix = "";
        for (int k = dimensions.size() - 1; k >= 0; k--) {
            int size = dimensions.get(k);
            suffix = "[" + element % size + "]" + suffix;
            element /= size;
        }
        return name + suffix;
    }

    private boolean reserve(String candidate) {
        return index.occurrences(candidate).isEmpty() && reserved.add(candidate);
    }

    private String temporary() {
        String name;
        do name = "actiniumOpaque" + nextName++;
        while (!reserve(name));
        return name;
    }

    private @Nullable Array resolve(ParserRuleContext use, String name) {
        if (!names.contains(name)) return null;
        var variable = ShaderIndex.variableAt(use, name);
        if (variable == null) return null;
        var candidates = arrays.get(variable.type());
        return candidates == null ? null : candidates.get(name);
    }

    private @Nullable Use use(ParserRuleContext argument) {
        var base = ungroup(argument);
        List<GLSLParser.Integer_expressionContext> indices = new ArrayList<>();
        while (base instanceof GLSLParser.Postfix_expressionContext p && p.integer_expression() != null) {
            indices.add(0, p.integer_expression());
            base = ungroup(p.postfix_expression());
        }
        if (base.getStart() != base.getStop()) return null;
        Array array = resolve(base, base.getStart().getText());
        if (array == null) return null;
        if (indices.size() > array.dimensions().size()) throw new IllegalArgumentException("Too many subscripts for " + base.getText());
        return new Use(array, indices);
    }

    private void visit(ParseTree tree) {
        for (int i = 0; i < tree.getChildCount(); i++) visit(tree.getChild(i));
        if (tree instanceof GLSLParser.Type_specifierContext type && type.array_specifier() != null
            && resolve(type, type.type_specifier_nonarray().getText()) != null) {
            // The grammar parses a discarded access like a[i++] as an unnamed declaration.
            List<String> effects = new ArrayList<>();
            for (var dimension : type.array_specifier().dimension()) effects.add(text(dimension.constant_expression()));
            replace(type, "(" + String.join(", ", effects) + ")");
        }
        if (!(tree instanceof GLSLParser.Postfix_expressionContext call) || call.LEFT_PAREN() == null) return;
        var field = call.postfix_expression();
        if (field != null && field.field_selection() != null && "length".equals(field.field_selection().getText())) {
            var use = use(field.postfix_expression());
            if (use != null && use.indices().size() < use.array().dimensions().size())
                replace(call, Integer.toString(use.array().dimensions().get(use.indices().size())));
            return;
        }
        if (call.function_call_parameters() == null) return;
        var args = call.function_call_parameters().assignment_expression();
        var arguments = new Argument[args.size()];
        StringBuilder shape = new StringBuilder();
        boolean changed = false;
        for (int i = 0; i < args.size(); i++) {
            Use use = use(args.get(i));
            if (use == null) continue;
            var dims = use.array().dimensions();
            if (use.indices().size() < dims.size()) shape.append(i).append(dims.subList(use.indices().size(), dims.size()));
            arguments[i] = argument(use);
            changed = true;
        }
        if (!changed) return;
        String callee = ShaderIndex.calleeName(call);
        if (!shape.isEmpty()) callee = overloads.getOrDefault(callee + shape, callee);
        var expression = new StringBuilder();
        var values = new String[args.size()];
        for (int i = 0; i < args.size(); i++) {
            Argument argument = arguments[i];
            if (argument == null) {
                values[i] = text(args.get(i));
            } else if (argument.selector().isEmpty()) {
                values[i] = argument.values().get(0);
            } else {
                String selector = temporary();
                selectors.add(selector);
                if (expression.isEmpty()) expression.append('(');
                expression.append(selector).append(" = ").append(argument.selector()).append(", ");
                arguments[i] = new Argument(selector, argument.values());
            }
        }
        boolean dynamic = !expression.isEmpty();
        call(expression, callee, arguments, 0, values);
        if (dynamic) expression.append(')');
        replace(call, expression.toString());
    }

    private Argument argument(Use use) {
        var elements = use.array().elements();
        int stride = elements.length;
        var offsets = new IntArrayList();
        offsets.add(0);
        String selector = "";
        for (int k = 0; k < use.indices().size(); k++) {
            int size = use.array().dimensions().get(k);
            stride /= size;
            var expr = use.indices().get(k);
            Integer constant = constants.value(expr);
            if (constant != null) {
                if (constant < 0 || constant >= size) throw new IllegalArgumentException("Index outside opaque array: " + expr.getText());
                for (int i = 0; i < offsets.size(); i++) offsets.set(i, offsets.getInt(i) + constant * stride);
            } else {
                var next = new IntArrayList();
                for (int offset : offsets) for (int j = 0; j < size; j++) next.add(offset + j * stride);
                offsets = next;
                ParserRuleContext index = expr;
                if (ungroup(expr) instanceof GLSLParser.Postfix_expressionContext qualifier
                    && "nonuniformEXT".equals(ShaderIndex.calleeName(qualifier))
                    && qualifier.function_call_parameters() != null) {
                    // Only the descriptor index needs this decoration, not the resulting integer comparison.
                    index = qualifier.function_call_parameters();
                }
                selector = (selector.isEmpty() ? "" : "(" + selector + ") * " + size + " + ") + "int(" + text(index) + ")";
            }
        }
        var values = new ArrayList<String>(offsets.size());
        for (int start : offsets) values.add(String.join(", ", Arrays.copyOfRange(elements, start, start + stride)));
        return new Argument(selector, values);
    }

    /** GLSL cannot select an opaque value. Branch around the call after evaluating each index once. */
    private static void call(StringBuilder out, String callee, Argument[] arguments, int i, String[] values) {
        while (i < arguments.length && (arguments[i] == null || arguments[i].selector().isEmpty())) i++;
        if (i == arguments.length) {
            out.append(callee).append('(').append(String.join(", ", values)).append(')');
            return;
        }
        Argument argument = arguments[i];
        out.append('(');
        for (int n = 0; n < argument.values().size(); n++) {
            if (n > 0) out.append(" : ");
            if (n + 1 < argument.values().size()) out.append(argument.selector()).append(" == ").append(n).append(" ? ");
            values[i] = argument.values().get(n);
            call(out, callee, arguments, i + 1, values);
        }
        out.append(')');
    }

    private String text(ParserRuleContext node) {
        int start = startIdx(node);
        int end = stopIdx(node);
        var out = new StringBuilder();
        for (var edit : edits.subMap(start, true, end, true).values()) {
            out.append(source, start, edit.startIdx()).append(edit.replacement());
            start = edit.stopIdx() + 1;
        }
        return out.append(source, start, end + 1).toString();
    }

    private void replace(ParserRuleContext node, String replacement) {
        int start = startIdx(node);
        int end = stopIdx(node);
        edits.subMap(start, true, end, true).clear();
        edits.put(start, new Edit(start, end, replacement));
    }
}

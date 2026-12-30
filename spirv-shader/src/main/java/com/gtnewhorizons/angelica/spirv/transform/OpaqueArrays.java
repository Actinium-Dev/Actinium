package com.gtnewhorizons.angelica.spirv.transform;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.debug.GLSMDebug;
import com.gtnewhorizons.angelica.glsm.shader.ConstantInts;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.Edit;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.spirv.util.SpirvWords;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.Token;
import org.antlr.v4.runtime.tree.ParseTree;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.util.shaderc.Shaderc;
import org.lwjgl.util.spvc.Spv;
import org.taumc.glsl.grammar.GLSLParser;

import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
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
    private static final Logger LOG = LogManager.getLogger("Actinium-SPIRV");
    private static final Pattern TYPE = Pattern.compile(
        "[iu]?(?:sampler|image|texture)(?:[123]D(?:MS)?(?:Array|Rect)?|Cube(?:Array)?|Buffer)(?:Shadow)?");
    private static final Pattern DECLARATION = Pattern.compile("\\b" + TYPE + "\\s*(?:\\[|\\b\\w+(?:\\s*,\\s*\\w+)*\\s*\\[)");
    private static final Pattern FIELD = Pattern.compile("\\b" + TYPE + "\\b");
    private static final Set<String> IMPLICIT_LOD = Set.of("texture", "textureOffset", "textureProj", "textureProjOffset", "textureQueryLod");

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
                if (op != Spv.SpvOpName && op != Spv.SpvOpMemberName) continue;
                int word = i + (op == Spv.SpvOpName ? 2 : 3);
                String name = MemoryUtilities.memUTF8(MemoryUtilities.memAddress(words, word));
                String element = uniforms.get(SamplerOverflow.originalName(name));
                if (element != null && SamplerOverflow.isMoved(name)) element = SamplerOverflow.PREFIX + element;
                // GLSL identifiers and their indexed GL names have identical byte lengths.
                if (element != null) module.put(word * Integer.BYTES, element.getBytes(StandardCharsets.UTF_8));
            }
            return result;
        }
    }

    public static SpirvCompiler.Result compile(String source, int shaderKind, String label, TransformOptions options,
                                                boolean diskCache) {
        if (!mayHaveArrays(source)) return SpirvCompiler.compile(source, shaderKind, label, options.compileOptions(), diskCache);
        final Expansion expansion;
        try {
            expansion = new OpaqueArrays(source).expand(label, shaderKind == Shaderc.shaderc_compute_shader, options);
        } catch (IllegalArgumentException error) {
            return new SpirvCompiler.Result(null, "Opaque array: " + error.getMessage(), null);
        }
        return expansion.restore(SpirvCompiler.compile(expansion.source(), shaderKind, label, options.compileOptions(), diskCache));
    }

    public static Expansion expandCompute(String source, String label, TransformOptions options) {
        return mayHaveArrays(source) ? new OpaqueArrays(source).expand(label, true, options) : new Expansion(source, Map.of());
    }

    private static boolean mayHaveArrays(String source) {
        int bracket = source.indexOf('[');
        if (bracket < 0) return false;
        for (int i = source.indexOf("struct"); i >= 0; i = source.indexOf("struct", i + "struct".length())) {
            int end = source.indexOf('}', i);
            if (end < 0) break;
            if (FIELD.matcher(source).region(i, end).find()) return true;
        }
        for (int i = source.indexOf("uniform"); i >= 0; i = source.indexOf("uniform", i + "uniform".length())) {
            int end = source.indexOf(';', i);
            if (end < 0) break;
            if (bracket < i) bracket = source.indexOf('[', i);
            if (bracket < 0) break;
            if (bracket < end && DECLARATION.matcher(source).region(i, end).find()) return true;
        }
        return false;
    }

    private record Array(String type, List<Integer> dimensions, String[] elements, List<Array> resources) {
        Array(String type, List<Integer> dimensions, String[] elements) {
            this(type, dimensions, elements, List.of());
        }

        String argument(int start, int stride, int indexed) {
            if (resources.isEmpty()) return String.join(", ", Arrays.copyOfRange(elements, start, start + stride));
            String name = elements[start];
            for (int i = indexed; i < dimensions.size(); i++) name = name.substring(0, name.lastIndexOf('['));
            var argument = new StringBuilder(name);
            for (var resource : resources) {
                int size = resource.elements().length / elements.length;
                for (int i = start * size; i < (start + stride) * size; i++) argument.append(", ").append(resource.elements()[i]);
            }
            return argument.toString();
        }
    }
    private record FieldPath(String key, List<Integer> dimensions, String[] elements) {}
    private record Use(Array array, List<GLSLParser.Integer_expressionContext> indices) {}
    private record Argument(String selector, List<String> values, @Nullable String nonUniformSampler) {}

    private final String source;
    private final ShaderIndex index;
    private final ConstantInts constants;
    private final Map<String, String> uniforms = new HashMap<>();
    private final Map<GLSLParser.Type_specifierContext, Map<String, Array>> arrays = new HashMap<>();
    private final Map<String, GLSLParser.Struct_specifierContext> structures = new HashMap<>();
    private final Map<String, BitSet> indexedCalls = new HashMap<>();
    private final Map<GLSLParser.Type_specifierContext, Argument> indexedParameters = new HashMap<>();
    private final Map<String, String> overloads = new HashMap<>();
    private final Set<String> reserved = new HashSet<>();
    private final Set<String> names = new HashSet<>();
    private final StringBuilder declarations = new StringBuilder();
    private final Map<String, String> projections = new HashMap<>();
    private final List<Token> nonUniform;
    private final NavigableMap<Integer, Edit> edits = new TreeMap<>();
    private final NavigableMap<Integer, Integer> nestedBranches = new TreeMap<>();
    private int branches;
    private int nextName;
    private int samplerCount;

    private OpaqueArrays(String source) {
        this.source = source;
        index = new ShaderIndex(GlslTransformUtils.parseFullQuiet(source), source);
        constants = new ConstantInts(index);
        nonUniform = index.occurrences("nonuniformEXT");
    }

    private Expansion expand(String label, boolean compute, TransformOptions options) {
        if (source.contains("struct")) structures();
        for (var declaration : TextureDeclarations.collect(index)) {
            if (declaration.sampler()) samplerCount += declaration.names().size();
            if (TYPE.matcher(declaration.type().getText()).matches()
                && (declaration.array() || declaration.declarators().stream().anyMatch(d -> d.array_specifier() != null)))
                uniform(declaration);
        }
        if (arrays.isEmpty()) return new Expansion(source, Map.of());
        if (nonUniform.isEmpty()) {
            for (var external : index.root().external_declaration()) {
                var function = external.function_definition();
                if (function != null) selectAtUse(function.function_prototype());
            }
        }
        for (var external : index.root().external_declaration()) {
            var function = external.function_definition() != null ? external.function_definition().function_prototype()
                : external.declaration() != null ? external.declaration().function_prototype() : null;
            if (function != null && function.function_parameters() != null) parameters(function);
        }
        visit(index.root());
        var changes = new ArrayList<>(edits.values());
        if (!declarations.isEmpty()) {
            int start = startIdx(index.root().external_declaration(0));
            changes.add(new Edit(start, start - 1, declarations.toString()));
        }
        String expanded = GlslVulkanPreprocess.applyEdits(source, changes);
        if (samplerCount > options.samplerSlots()) {
            // Each element now has independent uses. Only move those that never require a filtering sampler.
            var split = new ShaderIndex(GlslTransformUtils.parseFullQuiet(expanded), expanded);
            changes.clear();
            if (SamplerOverflow.collectEdits(split, TextureDeclarations.collect(split), Set.of(), compute, label,
                options.samplerSlots(), options.textureSlots(), changes)) {
                if (!expanded.contains(GlslVulkanPreprocess.SAMPLERLESS_EXTENSION))
                    GlslVulkanPreprocess.addSamplerlessExtension(split, changes);
                expanded = GlslVulkanPreprocess.applyEdits(expanded, changes);
            }
        }
        return new Expansion(expanded, uniforms);
    }

    private void structures() {
        for (var declaration : index.globalDeclarations()) {
            var list = declaration.init_declarator_list();
            if (list == null || list.single_declaration() == null) continue;
            var type = list.single_declaration().fully_specified_type();
            if (type == null || type.type_specifier() == null) continue;
            var base = type.type_specifier().type_specifier_nonarray();
            var structure = base.struct_specifier();
            if (structure == null) {
                structure = structures.get(base.getText());
            } else {
                if (structure.struct_declaration_list().struct_declaration().stream().noneMatch(member -> {
                    String kind = member.type_specifier().type_specifier_nonarray().getText();
                    return structures.containsKey(kind) || TYPE.matcher(kind).matches();
                })) continue;
                if (structure.IDENTIFIER() != null) structures.put(structure.IDENTIFIER().getText(), structure);
            }
            if (structure == null || !ShaderIndex.hasStorageQualifier(type.type_qualifier(), "uniform")) continue;
            for (var variable : ShaderIndex.declarators(list)) {
                String name = variable.IDENTIFIER().getText();
                var root = new ShaderIndex.Variable(type.type_specifier(), variable.array_specifier(), true);
                names.add(name);
                fields(root.type(), structure, path(null, name, root), null);
            }
        }
    }

    private FieldPath path(@Nullable FieldPath parent, String field, ShaderIndex.Variable variable) {
        String suffix = parent == null ? field : "." + field;
        String key = parent == null ? field : parent.key() + suffix;
        List<Integer> sizes = variable.dimensions(constants);
        if (sizes == null) throw new IllegalArgumentException("Cannot determine dimensions of " + key);
        var dimensions = new ArrayList<Integer>();
        if (parent != null) dimensions.addAll(parent.dimensions());
        dimensions.addAll(sizes);
        String[] elements = new String[elementCount(key, dimensions)];
        int count = parent == null ? elements.length : elements.length / parent.elements().length;
        for (int i = 0; i < elements.length; i++) {
            String prefix = parent == null ? "" : parent.elements()[i / count];
            elements[i] = elementName(prefix + suffix, sizes, i % count);
        }
        return new FieldPath(key, dimensions, elements);
    }

    /** Flatten the resources in declaration order for both uniform accesses and whole-structure arguments. */
    private Array fields(GLSLParser.Type_specifierContext root, GLSLParser.Struct_specifierContext structure,
                         FieldPath parent, @Nullable StringBuilder parameters) {
        var resources = new ArrayList<Array>();
        var paths = arrays.computeIfAbsent(root, key -> new HashMap<>());
        for (var member : structure.struct_declaration_list().struct_declaration()) {
            var type = member.type_specifier();
            var base = type.type_specifier_nonarray();
            String kind = base.getText();
            var nested = structures.get(kind);
            if (nested == null && !TYPE.matcher(kind).matches()) continue;
            for (var field : member.struct_declarator_list().struct_declarator()) {
                var token = field.IDENTIFIER().getSymbol();
                var child = new ShaderIndex.Variable(type, field.array_specifier(), parameters == null);
                var path = path(parent, token.getText(), child);
                if (nested != null) {
                    resources.addAll(fields(root, nested, path, parameters).resources());
                    continue;
                }
                // Match glslang's default-block layout and field labels while exposing a scalar descriptor per element.
                if (!edits.containsKey(startIdx(base))) replace(base, "int");
                if (!edits.containsKey(token.getStartIndex())) {
                    String marker = identifier("/*" + token.getText() + "*/");
                    edits.put(token.getStartIndex(), new Edit(token.getStartIndex(), token.getStopIndex(), marker));
                }
                var identifiers = new String[path.elements().length];
                for (int i = 0; i < identifiers.length; i++) {
                    if (parameters == null) {
                        identifiers[i] = identifier(path.elements()[i]);
                        declarations.append("uniform ").append(kind).append(' ').append(identifiers[i]).append(";\n");
                    } else {
                        identifiers[i] = temporary();
                        parameters.append(", ").append(kind).append(' ').append(identifiers[i]);
                    }
                }
                if (parameters == null && kind.contains("sampler")) samplerCount += identifiers.length;
                var resource = new Array(kind, path.dimensions(), identifiers);
                paths.put(path.key(), resource);
                resources.add(resource);
            }
        }
        String name = structure.IDENTIFIER() == null ? "" : structure.IDENTIFIER().getText();
        var array = new Array(name, parent.dimensions(), parent.elements(), resources);
        paths.put(parent.key(), array);
        return array;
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
            if (declaration.sampler()) samplerCount += elements.length - 1;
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

    /** Move independent selections to the uses of scalar sampler parameters when every caller supplies the same descriptors. */
    private void selectAtUse(GLSLParser.Function_prototypeContext function) {
        if (function.function_parameters() == null || function.IDENTIFIER() == null) return;
        var params = function.function_parameters().parameter_declaration();
        if (params.size() < 2) return;
        String name = function.IDENTIFIER().getText();
        var calls = index.callsTo(name);
        if (calls.isEmpty() || index.occurrences(name).size() != calls.size() + 1) return;
        var selected = new BitSet();
        var selectors = new Argument[params.size()];
        nextParameter:
        for (int i = 0; i < params.size(); i++) {
            var decl = params.get(i).parameter_declarator();
            if (decl == null || decl.array_specifier() != null || decl.type_specifier().array_specifier() != null) continue;
            String type = decl.type_specifier().getText();
            if (!type.contains("sampler") || !TYPE.matcher(type).matches()) continue;
            for (var call : calls) {
                if (call.function_call_parameters() == null) return;
                var args = call.function_call_parameters().assignment_expression();
                if (args.size() != params.size()) return;
                var arg = args.get(i);
                var use = use(arg);
                if (use == null || !type.equals(use.array().type()) || use.indices().size() != use.array().dimensions().size()
                    || ShaderIndex.variableAt(function, GlslVulkanPreprocess.imageIdentifier(arg)) == null) continue nextParameter;
                var candidate = argument(use);
                if (candidate.selector().isEmpty() || selectors[i] != null && !selectors[i].values().equals(candidate.values()))
                    continue nextParameter;
                selectors[i] = new Argument(decl.IDENTIFIER().getText(), candidate.values(), null);
            }
            selected.set(i);
        }
        if (selected.cardinality() < 2) return;
        indexedCalls.put(name, selected);
        for (int i = selected.nextSetBit(0); i >= 0; i = selected.nextSetBit(i + 1)) {
            var decl = params.get(i).parameter_declarator();
            indexedParameters.put(decl.type_specifier(), selectors[i]);
            replace(decl.type_specifier(), "int");
        }
    }

    private @Nullable Argument indexedParameter(ParserRuleContext arg) {
        if (indexedParameters.isEmpty()) return null;
        var id = ungroup(arg);
        if (id.getStart() != id.getStop()) return null;
        var variable = ShaderIndex.variableAt(id, id.getText());
        return variable == null ? null : indexedParameters.get(variable.type());
    }

    private void parameters(GLSLParser.Function_prototypeContext function) {
        var params = function.function_parameters().parameter_declaration();
        StringBuilder shape = new StringBuilder();
        for (int i = 0; i < params.size(); i++) {
            var param = params.get(i);
            var decl = param.parameter_declarator();
            var type = decl == null ? param.parameter_type_specifier().type_specifier() : decl.type_specifier();
            var base = type.type_specifier_nonarray();
            String name = decl == null ? "" : decl.IDENTIFIER().getText();
            var structure = structures.get(base.getText());
            if (structure != null) {
                names.add(name);
                var variable = new ShaderIndex.Variable(type, decl == null ? null : decl.array_specifier(), false);
                var parameters = new StringBuilder(text(param));
                var array = fields(type, structure, path(null, name, variable), parameters);
                shape.append(i).append(':').append(array.type()).append(array.dimensions());
                replace(param, parameters.toString());
                continue;
            }
            if (!TYPE.matcher(base.getText()).matches()) continue;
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
        int count = elementCount(name, dimensions);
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
            elements[i] = identifier(element);
        }
        var field = new Array(type.type_specifier_nonarray().getText(), dimensions, elements);
        arrays.computeIfAbsent(type, key -> new HashMap<>()).put(name, field);
        names.add(name);
        return field;
    }

    private static int elementCount(String name, List<Integer> dimensions) {
        int count = 1;
        for (int size : dimensions) {
            if (size <= 0 || size > Integer.SIZE / count)
                throw new IllegalArgumentException(name + " must have fixed dimensions within the texture binding mask");
            count *= size;
        }
        return count;
    }

    private String identifier(String element) {
        String candidate = element.replace('[', 'A').replace(']', 'X').replace('.', 'F').replace('/', 'S').replace('*', 'T');
        while (!reserve(candidate)) {
            String number = Integer.toString(nextName++, Character.MAX_RADIX);
            candidate = "a" + "0".repeat(element.length() - 1 - number.length()) + number;
        }
        uniforms.put(candidate, element);
        return candidate;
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

    private @Nullable Array resolve(ParserRuleContext use, String name, String suffix) {
        if (!names.contains(name)) return null;
        var variable = ShaderIndex.variableAt(use, name);
        if (variable == null) return null;
        var candidates = arrays.get(variable.type());
        return candidates == null ? null : candidates.get(name + suffix);
    }

    private @Nullable Use use(ParserRuleContext argument) {
        var base = ungroup(argument);
        List<GLSLParser.Integer_expressionContext> indices = new ArrayList<>();
        String suffix = "";
        while (base instanceof GLSLParser.Postfix_expressionContext p) {
            if (p.integer_expression() != null) indices.add(0, p.integer_expression());
            else if (p.field_selection() != null && p.LEFT_PAREN() == null) suffix = "." + p.field_selection().getText() + suffix;
            else break;
            base = ungroup(p.postfix_expression());
        }
        if (base.getStart() != base.getStop()) return null;
        Array array = resolve(base, base.getStart().getText(), suffix);
        if (array == null) return null;
        if (indices.size() > array.dimensions().size()) throw new IllegalArgumentException("Too many subscripts for " + base.getText());
        return new Use(array, indices);
    }

    private void visit(ParseTree tree) {
        for (int i = 0; i < tree.getChildCount(); i++) visit(tree.getChild(i));
        if (tree instanceof GLSLParser.Type_specifierContext type && type.array_specifier() != null
            && resolve(type, type.type_specifier_nonarray().getText(), "") != null) {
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
            if (use == null) {
                arguments[i] = indexedParameter(args.get(i));
                changed |= arguments[i] != null;
                continue;
            }
            var dims = use.array().dimensions();
            if (!use.array().resources().isEmpty()) {
                shape.append(i).append(':').append(use.array().type()).append(dims.subList(use.indices().size(), dims.size()));
            } else if (use.indices().size() < dims.size()) shape.append(i).append(dims.subList(use.indices().size(), dims.size()));
            arguments[i] = argument(use);
            changed = true;
        }
        if (!changed) return;
        String callee = ShaderIndex.calleeName(call);
        var selected = indexedCalls.get(callee);
        if (selected != null && GLSMDebug.isEnabled()) {
            LOG.info("[IrisOpaqueArrays] function={} indexedParameters={} callsBefore={} callsAfter={}",
                callee, selected.cardinality(), combinations(arguments, null), combinations(arguments, selected));
        }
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
                String selector = capture(expression, "int", argument.selector());
                if (selected != null && selected.get(i)) {
                    values[i] = selector;
                    arguments[i] = null;
                } else {
                    arguments[i] = new Argument(selector, argument.values(), argument.nonUniformSampler());
                }
            }
        }
        boolean dynamic = !expression.isEmpty();
        if (arguments[0] != null && arguments[0].nonUniformSampler() != null && IMPLICIT_LOD.contains(callee)) {
            sample(expression, callee, arguments[0], values);
        } else {
            checkExpansion(call, arguments, selected);
            call(expression, callee, arguments, 0, values);
        }
        if (dynamic) expression.append(')');
        replace(call, expression.toString());
    }

    private static BigInteger combinations(Argument[] arguments, @Nullable BitSet selected) {
        var count = BigInteger.ONE;
        for (int i = 0; i < arguments.length; i++) {
            if (arguments[i] != null && (selected == null || !selected.get(i)))
                count = count.multiply(BigInteger.valueOf(arguments[i].values().size()));
        }
        return count;
    }

    private void checkExpansion(GLSLParser.Postfix_expressionContext call, Argument[] arguments, @Nullable BitSet selected) {
        long count = 1;
        for (var arg : arguments) {
            if (arg == null) continue;
            count *= arg.values().size();
            if (count > SpirvWords.MAX_ID_BOUND) break;
        }
        if (count == 1) return;
        // Each ordinary argument is duplicated in every branch. Captured selector expressions run once.
        int start = startIdx(call);
        var children = nestedBranches.subMap(start, true, stopIdx(call), true);
        int nested = 0, repeated = 0;
        if (!children.isEmpty()) {
            for (int value : children.values()) nested += value;
            var args = call.function_call_parameters().assignment_expression();
            for (int i = 0; i < arguments.length; i++) {
                if (arguments[i] != null || selected != null && selected.get(i)) continue;
                for (int value : children.subMap(startIdx(args.get(i)), true, stopIdx(args.get(i)), true).values()) repeated += value;
            }
        }
        long added = (count - 1) * (repeated + 1);
        // Each conditional in shaderc uses three block labels, a selector load and an equality result.
        if ((branches + added) * 5 >= SpirvWords.MAX_ID_BOUND) {
            throw new IllegalArgumentException(ShaderIndex.calleeName(call) + " requires " + combinations(arguments, null)
                + " descriptor combinations with " + repeated + " nested branches each, exceeding the SPIR-V id bound of "
                + SpirvWords.MAX_ID_BOUND);
        }
        branches += (int) added;
        children.clear();
        nestedBranches.put(start, nested + (int) added);
    }

    private Argument argument(Use use) {
        var elements = use.array().elements();
        int stride = elements.length;
        var offsets = new IntArrayList();
        offsets.add(0);
        String selector = "";
        boolean divergent = false;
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
                if (!nonUniform.isEmpty()) divergent |= stripNonUniform(expr);
                selector = (selector.isEmpty() ? "" : "(" + selector + ") * " + size + " + ") + "int(" + text(expr) + ")";
            }
        }
        var values = new ArrayList<String>(offsets.size());
        for (int start : offsets) values.add(use.array().argument(start, stride, use.indices().size()));
        return new Argument(selector, values, divergent && stride == 1 && use.array().type().contains("sampler") ? use.array().type() : null);
    }

    /** Descriptor decorations are redundant once the subscript selects ordinary values. */
    private boolean stripNonUniform(ParseTree node) {
        if (node instanceof GLSLParser.Variable_identifierContext id && id.getParent() instanceof GLSLParser.Primary_expressionContext) {
            if ("nonuniformEXT".equals(id.getText())) {
                replace(id, "");
                return true;
            }
            var variable = ShaderIndex.variableAt(id, id.getText());
            if (variable == null) return false;
            int start = startIdx(variable.type().getParent());
            for (var marker : nonUniform) {
                int end = marker.getStopIndex() + 1;
                if (end > start) break;
                if (source.substring(end, start).isBlank()) {
                    edits.put(marker.getStartIndex(), new Edit(marker.getStartIndex(), marker.getStopIndex(), ""));
                    return true;
                }
            }
        }
        if (node instanceof ParserRuleContext ctx && edits.containsKey(startIdx(ctx))) return false;
        boolean found = false;
        for (int i = 0; i < node.getChildCount(); i++) found |= stripNonUniform(node.getChild(i));
        return found;
    }

    private String capture(StringBuilder out, String type, String value) {
        String name = temporary();
        declarations.append(type).append(' ').append(name).append(";\n");
        if (out.isEmpty()) out.append('(');
        out.append(name).append(" = ").append(value).append(", ");
        return name;
    }

    /** Implicit gradients require every lane in the quad to sample before selecting its result. */
    private void sample(StringBuilder out, String callee, Argument argument, String[] values) {
        String sampler = argument.nonUniformSampler();
        String dimension = sampler.substring(sampler.indexOf("sampler") + "sampler".length());
        boolean query = "textureQueryLod".equals(callee);
        String result = query ? "vec2" : dimension.endsWith("Shadow") ? "float" : sampler.substring(0, sampler.indexOf("sampler")) + "vec4";
        String coordinate;
        if (query) {
            coordinate = dimension.startsWith("1D") ? "float" : dimension.startsWith("2D") ? "vec2" : "vec3";
        } else if (callee.startsWith("textureProj")) {
            coordinate = "vec4";
            if (dimension.equals("1D") || dimension.equals("2D") || dimension.equals("2DRect")) {
                String adapter = projections.computeIfAbsent(dimension, this::projection);
                values[1] = adapter + "(" + values[1] + ")";
            }
        } else {
            coordinate = switch (dimension) {
                case "1D" -> "float";
                case "2D", "2DRect", "1DArray" -> "vec2";
                case "CubeArray", "CubeShadow", "CubeArrayShadow", "2DArrayShadow" -> "vec4";
                default -> "vec3";
            };
        }
        values[1] = capture(out, coordinate, values[1]);
        // Offsets must stay constant expressions. Bias and the separate cube comparison may have side effects.
        int extra = callee.endsWith("Offset") ? 3 : 2;
        if (extra < values.length) values[extra] = capture(out, "float", values[extra]);
        out.append(result).append('[').append(argument.values().size()).append("](");
        for (int i = 0; i < argument.values().size(); i++) {
            if (i > 0) out.append(", ");
            values[0] = argument.values().get(i);
            out.append(callee).append('(').append(String.join(", ", values)).append(')');
        }
        out.append(")[").append(argument.selector()).append(']');
    }

    /** The short and long projection overloads both divide by the last coordinate. */
    private String projection(String dimension) {
        String name = temporary();
        declarations.append("vec4 ").append(name).append("(vec4 p) { return p; }\n");
        declarations.append("vec4 ").append(name).append(dimension.equals("1D")
            ? "(vec2 p) { return vec4(p.x, 0, 0, p.y); }\n" : "(vec3 p) { return vec4(p.xy, 0, p.z); }\n");
        return name;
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

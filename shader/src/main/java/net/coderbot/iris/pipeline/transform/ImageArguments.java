package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.shader.ConstantInts;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectLinkedOpenHashSet;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import org.antlr.v4.runtime.ParserRuleContext;
import org.taumc.glsl.grammar.GLSLLexer;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.imageIdentifier;
import static com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.ungroup;

/** Follows image uniforms through parameter declarations, including calls that forward another parameter. */
final class ImageArguments {
    private static final class Image {
        final List<Image> targets = new ObjectArrayList<>();
        final List<GLSLParser.Postfix_expressionContext> writes = new ObjectArrayList<>();
        boolean read;
        boolean size;
        boolean atomic;
        boolean requiresRead;
        boolean written;
    }

    private record Signature(String name, int arity) {}
    private record Function(List<String> types, List<GLSLParser.Parameter_declarationContext> params) {}

    final Set<String> written = new ObjectLinkedOpenHashSet<>();
    final Set<String> loaded = new ObjectLinkedOpenHashSet<>();
    final Set<String> nonWriteonly = new ObjectLinkedOpenHashSet<>();
    final Set<String> atomics = new ObjectLinkedOpenHashSet<>();
    final Set<String> raster = new ObjectLinkedOpenHashSet<>();
    final Map<GLSLParser.Postfix_expressionContext, String> stores = new Object2ObjectOpenHashMap<>();
    final Map<GLSLParser.Parameter_declarationContext, Boolean> parameters = new Object2ObjectOpenHashMap<>();
    final Set<String> unused = new ObjectOpenHashSet<>();
    private final Map<String, Image> uniforms = new Object2ObjectOpenHashMap<>();
    private final Map<GLSLParser.Type_specifierContext, Image> formals = new Object2ObjectOpenHashMap<>();
    private final Map<Signature, List<Function>> functions = new Object2ObjectOpenHashMap<>();
    private final GLSLParser.Translation_unitContext root;
    private final String source;
    private ConstantInts constants;

    ImageArguments(GLSLParser.Translation_unitContext root, String source, Set<String> declared,
                   List<GLSLParser.Postfix_expressionContext> expressions) {
        this.root = root;
        this.source = source;
        if (declared.isEmpty()) return;
        unused.addAll(declared);
        for (String name : declared) uniforms.put(name, new Image());
        for (var external : root.external_declaration()) {
            var prototype = external.function_definition() != null ? external.function_definition().function_prototype()
                : external.declaration() == null ? null : external.declaration().function_prototype();
            if (prototype == null || prototype.function_parameters() == null) continue;
            var params = prototype.function_parameters().parameter_declaration();
            if (params.stream().noneMatch(ImageArguments::isImage)) continue;
            var signature = new Signature(prototype.IDENTIFIER().getText(), params.size());
            var types = params.stream().map(p -> type(variable(p), 0)).toList();
            var overloads = functions.computeIfAbsent(signature, key -> new ObjectArrayList<>());
            var function = overloads.stream().filter(f -> f.types.equals(types)).findFirst().orElse(null);
            if (function == null) {
                function = new Function(types, params);
                overloads.add(function);
            }
            for (int i = 0; i < params.size(); i++) {
                if (!isImage(params.get(i))) continue;
                // A prototype and its definition may use unrelated parameter names.
                var image = formals.computeIfAbsent(variable(function.params.get(i)).type(), key -> new Image());
                formals.put(variable(params.get(i)).type(), image);
            }
        }
        for (var expr : expressions) {
            var primary = expr.primary_expression();
            if (primary != null && primary.variable_identifier() != null) {
                String identifier = primary.variable_identifier().getText();
                if (uniforms.containsKey(identifier)) {
                    var variable = ShaderIndex.variableAt(expr, identifier);
                    if (variable != null && variable.global()) {
                        unused.remove(identifier);
                        if (expr.getParent() instanceof GLSLParser.Postfix_expressionContext p && p.DOT() != null) {
                            uniforms.get(identifier).size = true;
                        }
                    }
                }
            }
            var name = GlslAstHelpers.extractCallName(expr);
            if (name != null && expr.function_call_parameters() != null) analyze(expr, name);
        }
        var reachable = new ObjectOpenHashSet<Image>();
        for (var entry : uniforms.entrySet()) {
            var image = entry.getValue();
            if (image.read || image.size || !image.targets.isEmpty()) raster.add(entry.getKey());
            if (image.read || image.requiresRead || image.atomic) nonWriteonly.add(entry.getKey());
            var visited = new ObjectOpenHashSet<Image>();
            collect(entry.getKey(), image, visited);
            reachable.addAll(visited);
        }
        for (var entry : formals.entrySet()) {
            if (!reachable.contains(entry.getValue())) continue;
            var parameter = GlslAstHelpers.enclosingOfType(entry.getKey(), GLSLParser.Parameter_declarationContext.class);
            if (!ShaderIndex.hasStorageQualifier(parameter.type_qualifier(), "readonly")) parameters.put(parameter, entry.getValue().written);
        }
    }

    boolean requiresDeclaredFormat(String name) {
        return uniforms.get(name).requiresRead;
    }

    private void collect(String name, Image image, Set<Image> visited) {
        if (!visited.add(image)) return;
        if (image.read) loaded.add(name);
        if (image.atomic) {
            atomics.add(name);
            nonWriteonly.add(name);
        }
        if (!image.writes.isEmpty()) {
            written.add(name);
            image.written = true;
            for (var call : image.writes) stores.put(call, name);
        }
        for (var target : image.targets) {
            collect(name, target, visited);
            image.written |= target.written;
        }
    }

    private void analyze(GLSLParser.Postfix_expressionContext call, String name) {
        boolean writes = RwImageStoreExtractor.RW_CALLS.contains(name);
        boolean builtin = writes || name.equals("imageLoad") || name.equals("imageAtomicLoad") || name.equals("imageSize");
        if (!builtin && functions.isEmpty()) return;
        var args = GlslAstHelpers.argsOf(call);
        if (args.isEmpty()) return;
        var overloads = functions.get(new Signature(name, args.size()));
        if (overloads != null) {
            var function = resolve(overloads, args, builtin);
            if (function != null) {
                for (int i = 0; i < args.size(); i++) {
                    var param = function.params.get(i);
                    var formal = formals.get(variable(param).type());
                    if (formal == null) continue;
                    var actual = image(args.get(i));
                    if (actual == null) continue;
                    actual.targets.add(formal);
                    if (!ShaderIndex.hasStorageQualifier(param.type_qualifier(), "writeonly")) actual.requiresRead = true;
                }
                return;
            }
        }
        if (!builtin) return;
        var image = image(args.get(0));
        if (image == null) return;
        if (writes) {
            image.writes.add(call);
            if (!name.equals("imageStore")) image.atomic = true;
        } else if (name.equals("imageSize")) {
            image.size = true;
        } else {
            image.read = true;
        }
    }

    private Image image(ParserRuleContext arg) {
        String name = imageIdentifier(arg);
        if (name.isEmpty()) return null;
        var variable = ShaderIndex.variableAt(arg, name);
        if (variable == null) return null;
        return variable.global() ? uniforms.get(name) : formals.get(variable.type());
    }

    private static boolean isImage(GLSLParser.Parameter_declarationContext param) {
        return RwImageStoreExtractor.isImageToken(variable(param).type().getStart().getType());
    }

    private static ShaderIndex.Variable variable(GLSLParser.Parameter_declarationContext param) {
        var declaration = param.parameter_declarator();
        return declaration == null ? new ShaderIndex.Variable(param.parameter_type_specifier().type_specifier(), null, false)
            : new ShaderIndex.Variable(declaration.type_specifier(), declaration.array_specifier(), false);
    }

    private String type(ShaderIndex.Variable variable, int subscripts) {
        String base = variable.type().type_specifier_nonarray().getText();
        if (!variable.array()) return base;
        if (constants == null) constants = new ConstantInts(new ShaderIndex(root, source));
        var dimensions = variable.dimensions(constants);
        if (dimensions == null || dimensions.size() < subscripts) return null;
        return subscripts == dimensions.size() ? base : base + dimensions.subList(subscripts, dimensions.size());
    }

    private Function resolve(List<Function> overloads, List<GLSLParser.Assignment_expressionContext> args, boolean builtin) {
        if (overloads.size() == 1 && !builtin) return overloads.get(0);
        var types = args.stream().map(this::argumentType).toList();
        Function match = null;
        for (var candidate : overloads) {
            if (candidate.types.equals(types)) return candidate;
            int i = 0;
            while (i < types.size() && (types.get(i) == null || types.get(i).equals(candidate.types.get(i)))) i++;
            if (i != types.size()) continue;
            if (match != null) throw new IllegalArgumentException("Ambiguous image overload at line " + args.get(0).getStart().getLine());
            match = candidate;
        }
        return match;
    }

    private String argumentType(ParserRuleContext argument) {
        var operand = ungroup(argument);
        int subscripts = 0;
        while (operand instanceof GLSLParser.Postfix_expressionContext p && p.LEFT_BRACKET() != null) {
            subscripts++;
            operand = ungroup(p.postfix_expression());
        }
        if (operand instanceof GLSLParser.Postfix_expressionContext p) {
            if (p.type_specifier() != null) return p.type_specifier().getText();
            if (p.INC_OP() != null || p.DEC_OP() != null) return argumentType(p.postfix_expression());
        }
        if (operand instanceof GLSLParser.Unary_expressionContext u && u.unary_expression() != null) return argumentType(u.unary_expression());
        if (operand instanceof GLSLParser.Binary_expressionContext b && b.binary_expression().size() == 2) {
            String left = argumentType(b.binary_expression(0));
            String right = argumentType(b.binary_expression(1));
            if (left == null || right == null) return null;
            return switch (b.getChild(1).getText()) {
                case "==", "!=", "<", ">", "<=", ">=", "&&", "||", "^^" -> "bool";
                case "<<", ">>" -> left;
                default -> left.equals(right) ? left : null;
            };
        }
        if (operand.getStart() != operand.getStop()) return null;
        return switch (operand.getStart().getType()) {
            case GLSLLexer.FLOATCONSTANT -> "float";
            case GLSLLexer.DOUBLECONSTANT -> "double";
            case GLSLLexer.INTCONSTANT -> "int";
            case GLSLLexer.UINTCONSTANT -> "uint";
            case GLSLLexer.TRUE, GLSLLexer.FALSE -> "bool";
            default -> {
                if ("gl_VertexID".equals(operand.getText()) || "gl_InstanceID".equals(operand.getText())) yield "int";
                var variable = ShaderIndex.variableAt(operand, operand.getText());
                yield variable == null ? null : type(variable, subscripts);
            }
        };
    }
}

package com.gtnewhorizons.angelica.glsm.shader;

import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.Edit;
import it.unimi.dsi.fastutil.objects.Object2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import org.antlr.v4.runtime.ParserRuleContext;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.imageIdentifier;
import static com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.separateTextureTypeForImage;
import static com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.startIdx;
import static com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.stopIdx;
import static com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.ungroup;

/** One GLSL image parameter can receive a sampled texture and a writable storage image in different calls. */
final class ReadOnlyImageOverloads {
    private static final Logger LOGGER = LogManager.getLogger(ReadOnlyImageOverloads.class);
    private static final Set<String> MEMORY_QUALIFIERS = Set.of("readonly", "coherent", "restrict", "volatile");
    private static final Map<String, String> READS = Map.of("imageLoad", "texelFetch", "imageSize", "textureSize");

    private record Texture(String type, boolean array) {}

    private record Function(GLSLParser.External_declarationContext source, GLSLParser.Function_prototypeContext prototype,
                            List<GLSLParser.Parameter_declarationContext> parameters, List<Texture> textures) {}

    // Keep overload resolution for the untouched arguments in the GLSL compiler.
    private record Variant(String function, List<Texture> textures) {
        boolean accepts(Function candidate) {
            if (candidate.parameters().size() != textures.size()) return false;
            for (int i = 0; i < textures.size(); i++) {
                final Texture texture = textures.get(i);
                if (texture != null && !texture.equals(candidate.textures().get(i))) return false;
            }
            return true;
        }
    }

    private final ShaderIndex index;
    private final ConstantInts constants;
    private final Map<String, List<Function>> functions = new Object2ObjectLinkedOpenHashMap<>();
    private final Map<Variant, String> names = new Object2ObjectLinkedOpenHashMap<>();
    private final ArrayDeque<Variant> pending = new ArrayDeque<>();
    private int nextName;

    private ReadOnlyImageOverloads(ShaderIndex index) {
        this.index = index;
        this.constants = new ConstantInts(index);
        functions.put("imageLoad", new ObjectArrayList<>());
        functions.put("imageSize", new ObjectArrayList<>());
        for (var external : index.root().external_declaration()) {
            final var prototype = external.function_definition() != null ? external.function_definition().function_prototype()
                : external.declaration() != null ? external.declaration().function_prototype() : null;
            if (prototype == null || prototype.function_parameters() == null) continue;
            final var params = prototype.function_parameters().parameter_declaration();
            if (params.stream().noneMatch(p -> ShaderIndex.hasStorageQualifier(p.type_qualifier(), "readonly"))) continue;
            final List<Texture> textures = new ObjectArrayList<>(params.size());
            for (var param : params) textures.add(textureType(param));
            functions.computeIfAbsent(prototype.IDENTIFIER().getText(), key -> new ObjectArrayList<>())
                .add(new Function(external, prototype, params, textures));
        }
    }

    static List<Edit> expand(ShaderIndex index, List<Edit> original) {
        final var overloads = new ReadOnlyImageOverloads(index);
        final List<Edit> edits = new ObjectArrayList<>();
        overloads.rewriteCalls(0, index.source().length(), Set.of(), edits);
        if (edits.isEmpty()) return original;
        while (!overloads.pending.isEmpty()) {
            final Variant variant = overloads.pending.remove();
            final var candidates = overloads.functions.get(variant.function()).stream().filter(variant::accepts).collect(Collectors.toList());
            overloads.includeBuiltinOverload(variant, candidates, edits);
            for (Function function : candidates) {
                final int end = stopIdx(function.source());
                edits.add(new Edit(end + 1, end, "\n" + overloads.copy(variant, function, original)));
            }
        }
        edits.addAll(original);
        return edits;
    }

    private static GLSLParser.Type_specifierContext typeOf(GLSLParser.Parameter_declarationContext parameter) {
        final var declarator = parameter.parameter_declarator();
        return declarator != null ? declarator.type_specifier() : parameter.parameter_type_specifier().type_specifier();
    }

    private static ShaderIndex.Variable parameterType(GLSLParser.Parameter_declarationContext parameter) {
        final var declarator = parameter.parameter_declarator();
        return new ShaderIndex.Variable(typeOf(parameter), declarator == null ? null : declarator.array_specifier(), false);
    }

    private @Nullable Texture textureType(GLSLParser.Parameter_declarationContext parameter) {
        if (!ShaderIndex.hasStorageQualifier(parameter.type_qualifier(), "readonly")) return null;
        final var variable = parameterType(parameter);
        if (variable.array() && !variable.singleElement(constants)) return null;
        final String texture = separateTextureTypeForImage(variable.type().type_specifier_nonarray().getText());
        return texture == null ? null : new Texture(texture, variable.array());
    }

    // A pack may overload imageLoad for another coordinate type or replace its built-in signature.
    private void includeBuiltinOverload(Variant variant, List<Function> candidates, List<Edit> edits) {
        if (!"imageLoad".equals(variant.function()) || variant.textures().size() != 2) return;
        final Texture first = variant.textures().get(0);
        if (first == null || first.array() || variant.textures().get(1) != null) return;
        final String texture = first.type();
        final char dimension = texture.charAt(texture.length() - 2);
        final String coordinate = dimension == '1' ? "int" : "ivec" + dimension;
        for (var candidate : candidates) {
            final var second = parameterType(candidate.parameters().get(1));
            if (!second.array() && second.type().getText().equals(coordinate)) return;
        }
        final String result = texture.substring(0, texture.indexOf("texture")) + "vec4";
        final String declaration = result + " " + names.get(variant) + "(" + texture + " img, " + coordinate
            + " pixel) { return texelFetch(img, pixel, 0); }\n";
        final int at = startIdx(candidates.get(0).source());
        edits.add(new Edit(at, at - 1, declaration));
    }

    private void rewriteCalls(int start, int end, Set<GLSLParser.Type_specifierContext> converted, List<Edit> edits) {
        for (String name : functions.keySet()) {
            final List<Function> candidates = functions.get(name);
            for (var call : index.callsTo(name)) {
                if (startIdx(call) < start || stopIdx(call) > end || call.function_call_parameters() == null) continue;
                final var args = call.function_call_parameters().assignment_expression();
                if (args.isEmpty()) continue;
                final var callee = (ParserRuleContext) call.getChild(0);
                final Texture first = textureAt(args.get(0), converted);
                if (!candidates.isEmpty() && rewriteHelper(callee, args, first, converted, edits)) continue;
                if (first != null && READS.containsKey(name)) {
                    edits.add(new Edit(startIdx(callee), stopIdx(callee), READS.get(name)));
                    final int rparen = call.RIGHT_PAREN().getSymbol().getStartIndex();
                    edits.add(new Edit(rparen, rparen - 1, ", 0"));
                }
            }
        }
    }

    private boolean rewriteHelper(ParserRuleContext callee, List<GLSLParser.Assignment_expressionContext> args,
                                  @Nullable Texture first, Set<GLSLParser.Type_specifierContext> converted, List<Edit> edits) {
        final List<Texture> textures = new ObjectArrayList<>(args.size());
        textures.add(first);
        for (int i = 1; i < args.size(); i++) textures.add(textureAt(args.get(i), converted));
        if (textures.stream().allMatch(t -> t == null)) return false;
        final Variant variant = new Variant(callee.getText(), textures);
        final var candidates = functions.get(variant.function());
        if (candidates.stream().noneMatch(f -> startIdx(f.source()) < startIdx(callee) && variant.accepts(f))) return false;
        edits.add(new Edit(startIdx(callee), stopIdx(callee), names.computeIfAbsent(variant, this::reserveName)));
        for (int i = 0; i < args.size(); i++) {
            final Texture texture = textures.get(i);
            if (texture == null || !texture.array()) continue;
            final var arg = args.get(i);
            final var variable = ShaderIndex.variableAt(arg, imageIdentifier(arg));
            if (variable.global()) edits.add(new Edit(stopIdx(arg) + 1, stopIdx(arg), "[0]"));
        }
        return true;
    }

    private @Nullable Texture textureAt(ParserRuleContext arg, Set<GLSLParser.Type_specifierContext> converted) {
        final String name = imageIdentifier(arg);
        if (index.occurrences(name).isEmpty()) return null;
        final var variable = ShaderIndex.variableAt(arg, name);
        if (variable == null || !converted.contains(variable.type()) && !isReadOnlyUniform(variable)) return null;
        final String texture = separateTextureTypeForImage(variable.type().type_specifier_nonarray().getText());
        if (texture == null) return null;
        final var operand = ungroup(arg);
        final boolean array = variable.array() && operand.getStart() == operand.getStop();
        if (array && !variable.singleElement(constants)) {
            LOGGER.warn("Passing the whole read-only image array '{}' requires a one-dimensional array of length one", name);
            return null;
        }
        return new Texture(texture, array);
    }

    private static boolean isReadOnlyUniform(ShaderIndex.Variable variable) {
        return variable.global() && variable.type().getParent() instanceof GLSLParser.Fully_specified_typeContext type
            && ShaderIndex.hasStorageQualifier(type.type_qualifier(), "uniform")
            && ShaderIndex.hasStorageQualifier(type.type_qualifier(), "readonly");
    }

    private String reserveName(Variant variant) {
        pending.add(variant);
        // A pack may already overload the function for texture2D.
        String name;
        do {
            name = "actinium_image_" + nextName++;
        } while (!index.occurrences(name).isEmpty() || index.directives().definedMacros().contains(name));
        return name;
    }

    private String copy(Variant variant, Function function, List<Edit> original) {
        final int start = startIdx(function.source());
        final int end = stopIdx(function.source());
        final List<Edit> edits = new ObjectArrayList<>();
        final var name = function.prototype().IDENTIFIER().getSymbol();
        edits.add(new Edit(name.getStartIndex(), name.getStopIndex(), names.get(variant)));
        final Set<GLSLParser.Type_specifierContext> converted = new ObjectOpenHashSet<>();
        boolean array = false;
        for (int i = 0; i < function.parameters().size(); i++) {
            final Texture texture = variant.textures().get(i);
            if (texture == null) continue;
            final var parameter = function.parameters().get(i);
            final var type = typeOf(parameter);
            converted.add(type);
            final var base = type.type_specifier_nonarray();
            edits.add(new Edit(startIdx(base), stopIdx(base), texture.type()));
            if (texture.array()) {
                array = true;
                final var suffix = type.array_specifier() != null ? type.array_specifier() : parameter.parameter_declarator().array_specifier();
                edits.add(new Edit(startIdx(suffix), stopIdx(suffix), ""));
            }
            for (var qualifier : parameter.type_qualifier().single_type_qualifier()) {
                if (MEMORY_QUALIFIERS.contains(qualifier.getText())) edits.add(new Edit(startIdx(qualifier), stopIdx(qualifier), ""));
            }
        }
        if (function.source().function_definition() != null) {
            rewriteCalls(start, end, converted, edits);
        }
        for (var edit : original) {
            if (edit.startIdx() >= start && edit.startIdx() <= end && edit.stopIdx() >= start && edit.stopIdx() <= end) edits.add(edit);
        }
        if (array) lowerArrayAccess(function.source(), converted, edits);
        return edited(function.source(), edits);
    }

    // Under relaxed Vulkan rules glslang emits an unbound global for a subscript on an opaque parameter.
    private void lowerArrayAccess(ParserRuleContext node, Set<GLSLParser.Type_specifierContext> converted, List<Edit> edits) {
        for (int i = 0; i < node.getChildCount(); i++) {
            if (node.getChild(i) instanceof ParserRuleContext child) lowerArrayAccess(child, converted, edits);
        }
        // The GLSL grammar parses a standalone "img[i++];" as a type-only declaration.
        if (node instanceof GLSLParser.Type_specifierContext type && type.array_specifier() != null) {
            final var variable = ShaderIndex.variableAt(type, type.type_specifier_nonarray().getText());
            if (variable != null && variable.array() && converted.contains(variable.type())) {
                final var subscript = type.array_specifier().dimension(0).constant_expression();
                edits.add(new Edit(startIdx(type), stopIdx(type), edited(subscript, edits)));
            }
            return;
        }
        if (!(node instanceof GLSLParser.Postfix_expressionContext access)) return;
        final var receiver = access.postfix_expression();
        if (receiver == null) return;
        final boolean length = access.LEFT_PAREN() != null && receiver.DOT() != null && "length".equals(receiver.getStop().getText());
        if (!length && access.LEFT_BRACKET() == null) return;
        final var operand = length ? receiver.postfix_expression() : receiver;
        final var variable = ShaderIndex.variableAt(operand, imageIdentifier(operand));
        if (variable == null || !variable.array() || !converted.contains(variable.type())) return;
        if (length) {
            edits.add(new Edit(startIdx(access), stopIdx(access), "1"));
            return;
        }
        final var subscript = access.integer_expression();
        if (constants.value(subscript) == null) {
            // Preserve side effects on the enclosing call. Comma expressions returning textures also become unbound globals.
            ParserRuleContext parent = access.getParent();
            while (parent != null && !(parent instanceof GLSLParser.Function_call_parametersContext)) parent = parent.getParent();
            if (parent == null) {
                edits.add(new Edit(startIdx(access), stopIdx(access), edited(subscript, edits)));
                return;
            }
            final var call = parent.getParent();
            edits.add(new Edit(startIdx(call), startIdx(call) - 1, "((" + edited(subscript, edits) + "), "));
            edits.add(new Edit(stopIdx(call) + 1, stopIdx(call), ")"));
        }
        edits.add(new Edit(access.LEFT_BRACKET().getSymbol().getStartIndex(), stopIdx(access), ""));
    }

    private String edited(ParserRuleContext range, List<Edit> edits) {
        final int start = startIdx(range);
        final int end = stopIdx(range);
        final List<Edit> local = new ObjectArrayList<>();
        for (var edit : edits) {
            if (edit.startIdx() >= start && edit.stopIdx() <= end) {
                local.add(new Edit(edit.startIdx() - start, edit.stopIdx() - start, edit.replacement()));
            }
        }
        return GlslVulkanPreprocess.applyEdits(index.source().substring(start, end + 1), local);
    }
}

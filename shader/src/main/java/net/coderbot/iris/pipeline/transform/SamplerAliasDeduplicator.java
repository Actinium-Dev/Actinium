package net.coderbot.iris.pipeline.transform;

import net.coderbot.iris.pipeline.transform.parameter.Parameters;
import org.antlr.v4.runtime.WritableToken;
import org.antlr.v4.runtime.tree.ParseTree;
import org.antlr.v4.runtime.tree.TerminalNode;
import org.taumc.glsl.Transformer;
import org.taumc.glsl.grammar.GLSLLexer;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

final class SamplerAliasDeduplicator {

    private static final String LOCAL_PREFIX = "iris_local_";
    private static final List<List<String>> GROUPS = List.of(
        List.of("tex", "gtexture", "texture", CommonTransformer.LEGACY_TEXTURE),
        List.of("depthtex0", "gdepthtex"),
        List.of("dhDepthTex0", "dhDepthTex")
    );
    private static final Set<String> NAMES = GROUPS.stream().flatMap(List::stream).collect(Collectors.toUnmodifiableSet());

    private SamplerAliasDeduplicator() {}

    static void transformGrouped(Map<PatchShaderType, Transformer> trees, Parameters parameters) {
        Map<Transformer, Bindings> stages = new HashMap<>();
        for (Transformer tree : trees.values()) {
            if (tree == null) continue;
            Bindings bindings = new Bindings();
            tree.mutateTree(bindings::inspect);
            stages.put(tree, bindings);
        }
        for (List<String> group : GROUPS) {
            applyGroup(stages, group);
        }
    }

    private static void applyGroup(Map<Transformer, Bindings> stages, List<String> group) {
        Set<String> types = new HashSet<>();
        for (Bindings bindings : stages.values()) {
            for (String name : group) {
                Uniform uniform = bindings.uniforms.get(name);
                if (uniform != null) types.add(uniform.type());
            }
        }
        if (types.size() != 1) return;
        String target = group.stream()
            .filter(name -> stages.values().stream().noneMatch(bindings -> bindings.occupied.contains(name)))
            .filter(name -> name.equals(group.getFirst()) || stages.values().stream().anyMatch(b -> b.uniforms.containsKey(name)))
            .findFirst().orElse(null);
        if (target == null) return;
        stages.forEach((tree, bindings) -> {
            List<String> aliases = group.stream().filter(name -> !name.equals(target))
                .filter(name -> bindings.uniforms.containsKey(name) && !bindings.occupied.contains(name)).toList();
            if (aliases.isEmpty()) return;
            Map<String, String> names = new HashMap<>();
            names.put(target, target);
            for (String alias : aliases) names.put(alias, target);
            tree.mutateTree(root -> renameScoped(root, names, bindings.generatedNames));
            boolean declared = bindings.uniforms.containsKey(target);
            for (String name : aliases) {
                Uniform uniform = bindings.uniforms.get(name);
                if (!declared) {
                    setName(uniform.variable().IDENTIFIER(), target);
                } else if (uniform.list().typeless_declaration().isEmpty()) {
                    tree.removeVariable(name);
                } else {
                    GlslAstHelpers.removeGlobalDeclarator(uniform.external(), uniform.list(), uniform.variable());
                }
                declared = true;
            }
        });
    }

    private static Map<String, String> renameScoped(ParseTree node, Map<String, String> names, Set<String> generated) {
        if (node instanceof GLSLParser.Field_selectionContext) return names;
        if (node instanceof GLSLParser.Variable_identifierContext use) {
            String replacement = names.get(use.getText());
            if (replacement != null && !isFunctionCall(use)) setName(use.IDENTIFIER(), replacement);
            return names;
        }
        // A declaration only shadows the sampler after its initializer has been evaluated.
        Map<String, String> current = names;
        for (int i = 0; i < node.getChildCount(); i++) current = renameScoped(node.getChild(i), current, generated);
        TerminalNode declaration = GlslAstHelpers.declaredVariable(node);
        if (declaration != null && names.containsKey(declaration.getText())
            && GlslAstHelpers.enclosingOfType(node, GLSLParser.Function_definitionContext.class) != null) {
            String name = declaration.getText();
            String stem = LOCAL_PREFIX + name;
            String replacement = stem;
            for (int suffix = 1; !generated.add(replacement); suffix++) replacement = stem + "_" + suffix;
            setName(declaration, replacement);
            current = new HashMap<>(current);
            current.put(name, replacement);
        }

        if (node instanceof GLSLParser.Function_definitionContext || node instanceof GLSLParser.Compound_statementContext
            || node instanceof GLSLParser.Iteration_statementContext || node instanceof GLSLParser.Switch_statementContext) return names;
        if (node instanceof GLSLParser.StatementContext && (node.getParent() instanceof GLSLParser.Selection_rest_statementContext
            || node.getParent() instanceof GLSLParser.Iteration_statementContext)) return names;
        return current;
    }

    private static void setName(TerminalNode node, String name) {
        ((WritableToken) node.getSymbol()).setText(name);
    }

    private static boolean isFunctionCall(ParseTree identifier) {
        ParseTree expression = identifier.getParent().getParent();
        return expression.getParent() instanceof GLSLParser.Postfix_expressionContext call
            && call.LEFT_PAREN() != null && call.postfix_expression() == expression;
    }

    private record Uniform(String type, GLSLParser.External_declarationContext external,
                           GLSLParser.Init_declarator_listContext list, GLSLParser.Typeless_declarationContext variable) {}

    private static final class Bindings {
        private final Map<String, Uniform> uniforms = new HashMap<>();
        private final Set<String> occupied = new HashSet<>();
        private final Set<String> generatedNames = new HashSet<>();

        private void inspect(ParseTree node) {
            if (node instanceof TerminalNode terminal) {
                String name = terminal.getText();
                if (name.startsWith(LOCAL_PREFIX)) generatedNames.add(name);
                if (!NAMES.contains(name)) return;
                ParseTree parent = node.getParent();
                if (parent instanceof GLSLParser.Variable_identifierContext && !isFunctionCall(parent)
                    || parent instanceof GLSLParser.Field_selectionContext
                    || parent instanceof GLSLParser.Struct_declaratorContext
                    && GlslAstHelpers.enclosingOfType(parent, GLSLParser.Struct_specifierContext.class) != null) return;
                if (GlslAstHelpers.declaredVariable(parent) == terminal && (parent instanceof GLSLParser.Parameter_declaratorContext
                    || GlslAstHelpers.enclosingOfType(parent, GLSLParser.Function_definitionContext.class) != null)) return;
                if (parent instanceof GLSLParser.Typeless_declarationContext variable && variable.getChildCount() == 1) {
                    var list = GlslAstHelpers.enclosingOfType(variable, GLSLParser.Init_declarator_listContext.class);
                    var type = list.single_declaration().fully_specified_type();
                    int token = type.type_specifier().getStart().getType();
                    if (type.type_qualifier() != null && "uniform".equals(type.type_qualifier().getText())
                        && (token >= GLSLLexer.SAMPLER1D && token <= GLSLLexer.SAMPLERSHADOW
                            || token >= GLSLLexer.ISAMPLER1D && token <= GLSLLexer.ISAMPLERCUBEARRAY
                            || token >= GLSLLexer.USAMPLER1D && token <= GLSLLexer.USAMPLERCUBEARRAY)
                        && type.type_specifier().array_specifier() == null) {
                        var external = GlslAstHelpers.enclosingOfType(list, GLSLParser.External_declarationContext.class);
                        uniforms.put(name, new Uniform(type.type_specifier().getText(), external, list, variable));
                        return;
                    }
                }
                occupied.add(name);
                return;
            }
            for (int i = 0; i < node.getChildCount(); i++) inspect(node.getChild(i));
        }
    }
}

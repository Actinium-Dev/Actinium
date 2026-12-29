package net.coderbot.iris.pipeline.transform;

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
import java.util.stream.Stream;

final class SamplerAliasDeduplicator {

    private static final List<List<String>> WORLD = List.of(
        List.of("tex", "gtexture", "texture", "u_MainSampler", "Sampler0"),
        List.of("iris_overlay", "Sampler1"),
        List.of("lightmap", "Sampler2")
    );
    private static final List<List<String>> COMMON = List.of(
        List.of("shadowcolor", "shadowcolor0"),
        List.of("depthtex0", "gdepthtex"),
        List.of("dhDepthTex0", "dhDepthTex")
    );
    private static final Set<String> NAMES = Stream.concat(COMMON.stream(), WORLD.stream())
        .flatMap(List::stream).collect(Collectors.toUnmodifiableSet());

    private SamplerAliasDeduplicator() {}

    static void transformGrouped(Map<PatchShaderType, Transformer> trees, Patch patch) {
        Map<Transformer, Bindings> stages = new HashMap<>();
        for (Transformer tree : trees.values()) {
            if (tree == null) continue;
            Bindings bindings = new Bindings();
            tree.mutateTree(bindings::inspect);
            stages.put(tree, bindings);
        }
        COMMON.forEach(group -> applyGroup(stages, group));
        if (patch != Patch.COMPOSITE && patch != Patch.COMPUTE) {
            WORLD.forEach(group -> applyGroup(stages, group));
        }
    }

    private static void applyGroup(Map<Transformer, Bindings> stages, List<String> group) {
        Set<String> types = new HashSet<>();
        for (Bindings bindings : stages.values()) {
            for (String name : group) {
                String type = bindings.uniforms.get(name);
                if (type != null) types.add(type);
            }
        }
        if (types.size() != 1) return;
        String target = group.stream()
            .filter(name -> stages.values().stream().noneMatch(bindings -> bindings.occupied.contains(name)))
            .filter(name -> name.equals(group.getFirst()) || stages.values().stream().anyMatch(b -> b.uniforms.containsKey(name)))
            .findFirst().orElse(null);
        if (target == null) return;
        stages.forEach((tree, bindings) -> {
            boolean declared = bindings.uniforms.containsKey(target);
            for (String name : group) {
                if (name.equals(target) || !bindings.uniforms.containsKey(name) || bindings.occupied.contains(name)) continue;
                if (declared) tree.removeVariable(name);
                tree.rename(name, target);
                declared = true;
            }
        });
    }

    private static final class Bindings {
        private final Map<String, String> uniforms = new HashMap<>();
        private final Set<String> occupied = new HashSet<>();

        private void inspect(ParseTree node) {
            if (node instanceof TerminalNode terminal) {
                String name = terminal.getText();
                if (!NAMES.contains(name)) return;
                ParseTree parent = node.getParent();
                if (parent instanceof GLSLParser.Variable_identifierContext) {
                    ParseTree expression = parent.getParent().getParent();
                    if (!(expression.getParent() instanceof GLSLParser.Postfix_expressionContext call)
                        || call.LEFT_PAREN() == null || call.postfix_expression() != expression) return;
                }
                if (parent instanceof GLSLParser.Typeless_declarationContext variable
                    && variable.getChildCount() == 1
                    && parent.getParent() instanceof GLSLParser.Single_declarationContext declaration
                    && declaration.getParent() instanceof GLSLParser.Init_declarator_listContext list
                    && list.getChildCount() == 1 && list.getParent().getParent() instanceof GLSLParser.External_declarationContext) {
                    var type = declaration.fully_specified_type();
                    int token = type.type_specifier().getStart().getType();
                    if (type.type_qualifier() != null && "uniform".equals(type.type_qualifier().getText())
                        && (token >= GLSLLexer.SAMPLER1D && token <= GLSLLexer.SAMPLERSHADOW
                            || token >= GLSLLexer.ISAMPLER1D && token <= GLSLLexer.ISAMPLERCUBEARRAY
                            || token >= GLSLLexer.USAMPLER1D && token <= GLSLLexer.USAMPLERCUBEARRAY)
                        && type.type_specifier().array_specifier() == null) {
                        uniforms.put(name, type.type_specifier().getText());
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

package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.shader.ConstantInts;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import com.gtnewhorizons.angelica.glsm.shader.ZeroValues;
import net.coderbot.iris.Iris;
import org.antlr.v4.runtime.tree.ParseTree;
import org.antlr.v4.runtime.tree.TerminalNode;
import org.taumc.glsl.ShaderParser;
import org.taumc.glsl.Transformer;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.Map;

final class ZeroInitTransformer {
    private final GLSLParser.Translation_unitContext root;
    private ZeroValues zeros;

    private ZeroInitTransformer(GLSLParser.Translation_unitContext root) {
        this.root = root;
    }

    static void transform(Transformer transformer) {
        transformer.mutateTree(root -> new ZeroInitTransformer(root).walk(root));
    }

    private void walk(ParseTree node) {
        if (node instanceof GLSLParser.ExpressionContext) return;
        if (node instanceof GLSLParser.DeclarationContext declaration) {
            initialize(declaration.init_declarator_list());
            return;
        }
        for (int i = 0; i < node.getChildCount(); i++) walk(node.getChild(i));
    }

    private void initialize(GLSLParser.Init_declarator_listContext list) {
        if (list == null || list.single_declaration() == null) return;
        var type = list.single_declaration().fully_specified_type();
        if (type == null || type.type_qualifier() != null || type.type_specifier().array_specifier() != null) return;

        String zero = null;
        for (var declarator : ShaderIndex.declarators(list)) {
            if (declarator.IDENTIFIER() == null || declarator.initializer() != null || declarator.array_specifier() != null) continue;
            if (zero == null) {
                try {
                    zero = zero(type.type_specifier());
                } catch (UnsupportedOperationException e) {
                    Iris.logger.debug("Left a GLSL variable uninitialized: {}", e.getMessage());
                    return;
                }
            }
            var replacement = ShaderParser.parseSnippet(declarator.IDENTIFIER().getText() + " = " + zero, GLSLParser::typeless_declaration);
            GlslAstHelpers.replaceNode(declarator, replacement);
        }
    }

    private String zero(GLSLParser.Type_specifierContext type) {
        var base = type.type_specifier_nonarray();
        if (base.type_name() == null && base.struct_specifier() == null) return base.getText() + "(0)";
        if (zeros == null) {
            var index = new ShaderIndex(root, "");
            // A variable or a second struct can hide the constructor at the insertion point.
            dropShadowedStructs(root, index.structs());
            zeros = new ZeroValues(index, new ConstantInts(index));
        }
        return zeros.zero(zeros.typeName(type));
    }

    private static void dropShadowedStructs(ParseTree node, Map<String, GLSLParser.Struct_specifierContext> structs) {
        TerminalNode name = node instanceof GLSLParser.Struct_specifierContext struct
            ? struct.IDENTIFIER() : GlslAstHelpers.declaredVariable(node);
        if (name != null && structs.get(name.getText()) != node) structs.remove(name.getText());
        for (int i = 0; i < node.getChildCount(); i++) dropShadowedStructs(node.getChild(i), structs);
    }
}

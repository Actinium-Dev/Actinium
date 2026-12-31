package com.gtnewhorizons.angelica.glsm.shader;

import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.Edit;
import org.antlr.v4.runtime.ParserRuleContext;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Splits a same-pixel, positive depth reduction into a color shader and a MIN blend shader. */
public record FragmentDepthMinimum(String image, String colorSource, String minimumSource) {
    private static final Pattern UNSUPPORTED = Pattern.compile(
        "\\b(?:early_fragment_tests|origin_upper_left|pixel_center_integer|gl_FragDepth|gl_PrimitiveID|gl_SampleMask\\w*"
            + "|buffer|atomic_uint|atomicCounter\\w*|imageStore|imageAtomic(?!Min\\b)\\w+)\\b");
    private static final Pattern LINEAR_DEPTH = Pattern.compile(
        "float(\\w+)\\(float(\\w+)\\)\\{\\2=\\2\\*2\\.0-1\\.0;return1\\.0/\\(\\2\\*(\\w+)\\.([xz])\\+\\3\\.([yw])\\);}");

    /** The caller must also verify that the image is backed by an R32F depth texture. */
    public static FragmentDepthMinimum split(String source) {
        if (source == null || !source.contains("imageAtomicMin") || UNSUPPORTED.matcher(source).find()) return null;
        var index = new ShaderIndex(GlslTransformUtils.parseFullQuiet(source), source);
        var calls = index.callsTo("imageAtomicMin");
        if (calls.size() != 1) return null;
        var call = calls.getFirst();
        var arguments = call.function_call_parameters().assignment_expression();
        if (arguments.size() != 3 || !arguments.get(1).getText().equals("ivec2(gl_FragCoord.xy)")) return null;
        String image = arguments.getFirst().getText();
        if (index.occurrences(image).size() != 2) return null;
        String bits = arguments.get(2).getText();
        if (!bits.startsWith("floatBitsToUint(") || !bits.endsWith(")")) return null;
        String depth = bits.substring("floatBitsToUint(".length(), bits.length() - 1);
        if (!isDepth(index, depth)) return null;

        ParserRuleContext node = call;
        while (node != null && !(node instanceof GLSLParser.Expression_statementContext)) node = node.getParent();
        if (node == null || !node.getText().equals(call.getText() + ";")) return null;
        var statement = node;
        while (node != null && !(node instanceof GLSLParser.Function_definitionContext)) {
            if (node instanceof GLSLParser.Iteration_statementContext) return null;
            node = node.getParent();
        }
        if (!(node instanceof GLSLParser.Function_definitionContext function)
            || !function.function_prototype().IDENTIFIER().getText().equals("main")
            || function.getText().contains("return;")) return null;

        String result = "sdlFragmentMinimum";
        while (source.contains(result)) result += "_";
        var edits = new ArrayList<Edit>();
        GLSLParser.DeclarationContext target = null;
        for (var declaration : index.globalDeclarations()) {
            var list = declaration.init_declarator_list();
            if (list == null || list.single_declaration() == null) {
                if (ShaderIndex.hasStorageQualifier(declaration.type_qualifier(), "out")) return null;
                continue;
            }
            var type = list.single_declaration().fully_specified_type();
            if (type == null) continue;
            var qualifier = type.type_qualifier();
            if (ShaderIndex.hasStorageQualifier(qualifier, "out")) edits.add(edit(qualifier, ""));
            if (!ShaderIndex.hasStorageQualifier(qualifier, "uniform")
                || !type.type_specifier().getText().equals("uimage2D")) continue;
            var variables = ShaderIndex.declarators(list);
            if (variables.size() == 1 && variables.getFirst().getText().equals(image)
                && qualifier.getText().contains("r32ui")) target = declaration;
        }
        if (target == null) return null;
        var color = GlslVulkanPreprocess.applyEdits(source, List.of(edit(target, ""), edit(statement, ";")));
        edits.add(edit(target, "layout(location=0) out float " + result + ";"));
        // Return at the store. A later discard does not undo an earlier atomic write.
        edits.add(edit(statement, "{ " + result + " = " + depth + "; if (!(" + result + " >= 0.0)) discard; return; }"));
        int end = function.getStop().getStartIndex();
        edits.add(new Edit(end, end - 1, "discard;\n"));
        return new FragmentDepthMinimum(image, color, GlslVulkanPreprocess.applyEdits(source, edits));
    }

    private static boolean isDepth(ShaderIndex index, String depth) {
        if (depth.equals("gl_FragCoord.z")) return true;
        for (var external : index.root().external_declaration()) {
            var fn = external.function_definition();
            if (fn == null || !depth.equals(fn.function_prototype().IDENTIFIER().getText() + "(gl_FragCoord.z)")) continue;
            var match = LINEAR_DEPTH.matcher(fn.getText());
            if (!match.matches()) return false;
            String components = match.group(4) + match.group(5);
            return components.equals("xy") || components.equals("zw");
        }
        return false;
    }

    private static Edit edit(ParserRuleContext node, String text) {
        return new Edit(node.getStart().getStartIndex(), node.getStop().getStopIndex(), text);
    }
}

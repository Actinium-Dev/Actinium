package com.gtnewhorizons.angelica.sdlgpu.shader.geometry;

import com.gtnewhorizons.angelica.glsm.shader.ConstantInts;
import org.antlr.v4.runtime.tree.ParseTree;

import java.util.HashMap;
import java.util.Map;

/** Evaluates integer layout and dimension expressions in their declaration scope. */
final class GeometryConstants {
    final Map<String, ParseTree> definitions = new HashMap<>();

    int value(ParseTree node) {
        if (node == null) throw new IllegalArgumentException("Missing geometry layout constant");
        return evaluate(node, 0);
    }

    private int evaluate(ParseTree node, int depth) {
        if (depth > 128) throw new IllegalArgumentException("Recursive geometry layout constant");
        int children = node.getChildCount();
        if (children == 0) {
            String token = node.getText();
            if (token.equals("gl_MaxPatchVertices")) return ConstantInts.MAX_PATCH_VERTICES;
            var definition = definitions.get(token);
            if (definition != null) return evaluate(definition, depth + 1);
            try {
                return Long.decode(token.replaceFirst("[uU]$", "")).intValue();
            } catch (NumberFormatException error) {
                throw new IllegalArgumentException("Unresolved geometry layout constant " + token, error);
            }
        }
        if (children == 1) return evaluate(node.getChild(0), depth + 1);
        String first = node.getChild(0).getText();
        if (children == 2) {
            int operand = evaluate(node.getChild(1), depth + 1);
            return switch (first) {
                case "+" -> operand;
                case "-" -> -operand;
                case "~" -> ~operand;
                case "!" -> operand == 0 ? 1 : 0;
                default -> throw unsupported(node);
            };
        }
        if (children == 3) {
            if (first.equals("(")) return evaluate(node.getChild(1), depth + 1);
            int a = evaluate(node.getChild(0), depth + 1);
            int b = evaluate(node.getChild(2), depth + 1);
            return switch (node.getChild(1).getText()) {
                case "+" -> a + b;
                case "-" -> a - b;
                case "*" -> a * b;
                case "/" -> a / b;
                case "%" -> a % b;
                case "<<" -> a << b;
                case ">>" -> a >> b;
                case "|" -> a | b;
                case "&" -> a & b;
                case "^" -> a ^ b;
                case "<" -> a < b ? 1 : 0;
                case ">" -> a > b ? 1 : 0;
                case "<=" -> a <= b ? 1 : 0;
                case ">=" -> a >= b ? 1 : 0;
                case "==" -> a == b ? 1 : 0;
                case "!=" -> a != b ? 1 : 0;
                default -> throw unsupported(node);
            };
        }
        if (children == 5 && node.getChild(1).getText().equals("?"))
            return evaluate(node.getChild(evaluate(node.getChild(0), depth + 1) != 0 ? 2 : 4), depth + 1);
        throw unsupported(node);
    }

    private static IllegalArgumentException unsupported(ParseTree node) {
        return new IllegalArgumentException("Unsupported geometry layout expression " + node.getText());
    }
}

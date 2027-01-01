package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.Edit;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import com.gtnewhorizons.angelica.spirv.reflect.StageVariable;
import dhj.embeddedt.embeddium.impl.render.shader.ShaderLoader;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.antlr.v4.runtime.Token;
import org.lwjgl.util.spvc.Spvc;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.HashSet;
import java.util.List;

import static com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.applyEdits;

public final class LogicOpLowering {

    public static final int MAX_LOCATIONS = 8;
    public static final String DST_SAMPLER_PREFIX = "angelica_LogicOpDst";

    private static final String MAIN_RENAME = "angelica_logicOpMain";
    private static final String SNIPPET = ShaderLoader.getShaderSource("angelica:sdlgpu/logic_op.glsl");

    private record Output(String name, int location, int arrayLen, int vecSize) {}

    private LogicOpLowering() {}

    static String clampPackedOutputs(String source, List<StageVariable> outputs, int slots) {
        final var root = GlslTransformUtils.parseFullQuiet(source);
        final var edits = new ObjectArrayList<Edit>();
        final var arrays = new HashSet<String>();
        for (var external : root.external_declaration()) {
            var function = external.function_definition();
            if (function != null) renameMain(function.function_prototype(), edits);
            var declaration = external.declaration();
            if (declaration == null) continue;
            renameMain(declaration.function_prototype(), edits);
            var list = declaration.init_declarator_list();
            if (list == null || list.single_declaration().typeless_declaration() == null) continue;
            var type = list.single_declaration().fully_specified_type();
            if (!ShaderIndex.hasStorageQualifier(type.type_qualifier(), "out")) continue;
            for (var variable : ShaderIndex.declarators(list)) {
                if (variable.array_specifier() != null || type.type_specifier().array_specifier() != null)
                    arrays.add(variable.IDENTIFIER().getText());
            }
        }
        if (edits.isEmpty()) throw new IllegalStateException("Missing fragment entry point for RGB10_A2UI outputs");
        final var result = new StringBuilder(applyEdits(source, edits));
        result.append("\nvoid main() {\n    ").append(MAIN_RENAME).append("();\n");
        for (var output : outputs) {
            if (output.baseType() != Spvc.SPVC_BASETYPE_UINT32) continue;
            for (int i = 0; i < output.locationCount(); i++) {
                if ((slots & 1 << (output.location() + i)) == 0) continue;
                String target = output.name() + (arrays.contains(output.name()) ? "[" + i + "]" : "");
                result.append("    ").append(target).append(" = min(").append(target)
                    .append(", uvec4(1023u, 1023u, 1023u, 3u)").append(narrow(output.vecSize())).append(");\n");
            }
        }
        return result.append("}\n").toString();
    }

    public static String lower(String preprocessedFragmentSource, long key, int program) {
        final GLSLParser.Translation_unitContext root = GlslTransformUtils.parseFullQuiet(preprocessedFragmentSource);
        final List<Edit> edits = new ObjectArrayList<>();
        final ObjectArrayList<Output> outputs = new ObjectArrayList<>();
        boolean renamed = false;

        for (GLSLParser.External_declarationContext ext : root.external_declaration()) {
            final GLSLParser.Function_definitionContext fn = ext.function_definition();
            if (fn != null) {
                renamed |= renameMain(fn.function_prototype(), edits);
                continue;
            }
            final GLSLParser.DeclarationContext decl = ext.declaration();
            if (decl == null) continue;
            if (decl.function_prototype() != null) {
                renameMain(decl.function_prototype(), edits);
                continue;
            }
            collectOutputs(decl, outputs, program);
        }
        if (!renamed) throw new IllegalStateException("glLogicOp lowering: program " + program + " fragment shader has no main()");

        final String[] exprByLoc = new String[MAX_LOCATIONS];
        final int[] sizeByLoc = new int[MAX_LOCATIONS];
        resolveLocations(outputs, exprByLoc, sizeByLoc, program);

        final int op = LogicOpFormats.opOf(key);
        final StringBuilder sb = new StringBuilder(applyEdits(preprocessedFragmentSource, edits));
        sb.append("\n#define ANGELICA_LOGIC_OP ").append(op).append("u\n");
        sb.append(SNIPPET).append('\n');
        for (int loc = 0; loc < MAX_LOCATIONS; loc++) {
            if (LogicOpFormats.classAt(key, loc) == 0) continue;
            if (exprByLoc[loc] == null) continue;
            if (sizeByLoc[loc] == 0) throw new IllegalStateException("glLogicOp lowering: program " + program + " output at location " + loc + " is not a float vector");
            sb.append("uniform sampler2D ").append(DST_SAMPLER_PREFIX).append(loc).append(";\n");
        }
        sb.append("void main() {\n    ").append(MAIN_RENAME).append("();\n");
        for (int loc = 0; loc < MAX_LOCATIONS; loc++) {
            final int cls = LogicOpFormats.classAt(key, loc);
            if (cls == 0 || exprByLoc[loc] == null) continue;
            final String out = exprByLoc[loc];
            final int n = sizeByLoc[loc];
            sb.append("    ").append(out).append(" = ");
            sb.append("angelica_logicOp(").append(widen(out, n)).append(", ").append(DST_SAMPLER_PREFIX).append(loc).append(", vec4(");
            for (int c = 0; c < 4; c++) {
                if (c > 0) sb.append(", ");
                sb.append(LogicOpFormats.channelMax(cls, c));
            }
            sb.append("))").append(narrow(n)).append(";\n");
        }
        sb.append("}\n");
        return sb.toString();
    }

    private static boolean renameMain(GLSLParser.Function_prototypeContext proto, List<Edit> edits) {
        if (proto == null || proto.IDENTIFIER() == null || !"main".equals(proto.IDENTIFIER().getText())) return false;
        final Token t = proto.IDENTIFIER().getSymbol();
        edits.add(new Edit(t.getStartIndex(), t.getStopIndex(), MAIN_RENAME));
        return true;
    }

    private static void collectOutputs(GLSLParser.DeclarationContext decl, List<Output> outputs, int program) {
        final GLSLParser.Init_declarator_listContext idl = decl.init_declarator_list();
        if (idl == null) return;
        final GLSLParser.Single_declarationContext single = idl.single_declaration();
        if (single == null || single.fully_specified_type() == null) return;
        final GLSLParser.Fully_specified_typeContext fst = single.fully_specified_type();
        if (fst.type_qualifier() == null) return;

        boolean isOut = false;
        int location = -1;
        int index = 0;
        for (GLSLParser.Single_type_qualifierContext stq : fst.type_qualifier().single_type_qualifier()) {
            if (stq.storage_qualifier() != null && stq.storage_qualifier().OUT() != null) isOut = true;
            final GLSLParser.Layout_qualifierContext lq = stq.layout_qualifier();
            if (lq == null) continue;
            for (GLSLParser.Layout_qualifier_idContext id : lq.layout_qualifier_id_list().layout_qualifier_id()) {
                if (id.IDENTIFIER() == null || id.constant_expression() == null) continue;
                final String qname = id.IDENTIFIER().getText();
                if ("location".equals(qname)) location = parseInt(id.constant_expression().getText(), program);
                else if ("index".equals(qname)) index = parseInt(id.constant_expression().getText(), program);
            }
        }
        if (!isOut || index != 0) return;

        final GLSLParser.Type_specifierContext ts = fst.type_specifier();
        final int vecSize = floatVecSize(ts.type_specifier_nonarray().getText());
        final int typeArrayLen = ts.array_specifier() != null ? arrayLen(ts.array_specifier(), program) : 0;

        int nextLocation = location;
        for (GLSLParser.Typeless_declarationContext td : ShaderIndex.declarators(idl)) {
            final int len = td.array_specifier() != null ? arrayLen(td.array_specifier(), program) : typeArrayLen;
            outputs.add(new Output(td.IDENTIFIER().getText(), nextLocation, len, vecSize));
            if (nextLocation >= 0) nextLocation += Math.max(len, 1);
        }
    }

    private static void resolveLocations(ObjectArrayList<Output> outputs, String[] exprByLoc, int[] sizeByLoc, int program) {
        int unlocated = 0;
        final var outputs1Size = outputs.size();
        final Object[] outputs1Array = outputs.elements();
        for (int outputs1Index = 0; outputs1Index < outputs1Size; outputs1Index++) {
            Output o = (Output) outputs1Array[outputs1Index];
            if (o.location() < 0) unlocated++;
        }
        if (unlocated > 0 && outputs.size() > 1) {
            throw new IllegalStateException("glLogicOp lowering: program " + program + " declares " + outputs.size() + " fragment outputs without explicit locations");
        }
        final var outputs2Size = outputs.size();
        final Object[] outputs2Array = outputs.elements();
        for (int outputs2Index = 0; outputs2Index < outputs2Size; outputs2Index++) {
            Output o = (Output) outputs2Array[outputs2Index];
            final int base = Math.max(o.location(), 0);
            final int count = Math.max(o.arrayLen(), 1);
            for (int k = 0; k < count; k++) {
                final int loc = base + k;
                if (loc >= MAX_LOCATIONS) throw new IllegalStateException("glLogicOp lowering: program " + program + " output " + o.name() + " exceeds location " + (MAX_LOCATIONS - 1));
                if (exprByLoc[loc] != null) throw new IllegalStateException("glLogicOp lowering: program " + program + " has two outputs at location " + loc);
                exprByLoc[loc] = o.arrayLen() > 0 ? o.name() + "[" + k + "]" : o.name();
                sizeByLoc[loc] = o.vecSize();
            }
        }
    }

    private static int arrayLen(GLSLParser.Array_specifierContext spec, int program) {
        final List<GLSLParser.DimensionContext> dims = spec.dimension();
        if (dims.size() != 1 || dims.get(0).constant_expression() == null) {
            throw new IllegalStateException("glLogicOp lowering: program " + program + " has an unsized or multidimensional fragment output array");
        }
        return parseInt(dims.get(0).constant_expression().getText(), program);
    }

    private static int parseInt(String text, int program) {
        final String t = text.endsWith("u") || text.endsWith("U") ? text.substring(0, text.length() - 1) : text;
        try {
            return Integer.decode(t);
        } catch (NumberFormatException e) {
            throw new IllegalStateException("glLogicOp lowering: program " + program + " uses non-literal constant '" + text + "' in a fragment output declaration");
        }
    }

    private static int floatVecSize(String type) {
        return switch (type) {
            case "float" -> 1;
            case "vec2" -> 2;
            case "vec3" -> 3;
            case "vec4" -> 4;
            default -> 0;
        };
    }

    private static String widen(String expr, int n) {
        return switch (n) {
            case 1 -> "vec4(" + expr + ", 0.0, 0.0, 0.0)";
            case 2 -> "vec4(" + expr + ", 0.0, 0.0)";
            case 3 -> "vec4(" + expr + ", 0.0)";
            default -> expr;
        };
    }

    private static String narrow(int n) {
        return switch (n) {
            case 1 -> ".x";
            case 2 -> ".xy";
            case 3 -> ".xyz";
            default -> "";
        };
    }
}

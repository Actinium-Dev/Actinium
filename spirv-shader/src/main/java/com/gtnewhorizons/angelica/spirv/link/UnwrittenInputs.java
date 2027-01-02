package com.gtnewhorizons.angelica.spirv.link;

import com.gtnewhorizons.angelica.glsm.CompatShaderTransformer;
import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.Edit;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.spirv.transform.ShaderTransform;
import org.jetbrains.annotations.Nullable;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.List;
import java.util.Set;

import static com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.startIdx;
import static com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.stopIdx;

public final class UnwrittenInputs {

    private static final int STRICT_VERSION = 420;
    private static final String[] INTERPOLATE_CALLS = { "interpolateAtCentroid", "interpolateAtSample", "interpolateAtOffset" };

    private UnwrittenInputs() {}

    public static @Nullable String rejection(String consumer, String name, boolean block, int glslVersion) {
        if (block) return "input block '" + name + "' is not an output of the previous stage";
        if (glslVersion < STRICT_VERSION || CompatShaderTransformer.isBuiltinVarying(name)) return null;
        return consumer + " shader input '" + name + "' has no matching output in the previous stage";
    }

    public static ShaderIndex index(String source, ShaderType stage) {
        final String preprocessed = SpirvCompiler.preprocess(source, ShaderTransform.shaderKindFor(stage.id), "unwritten", SpirvCompiler.Options.vulkanForced460Core());
        if (preprocessed == null) throw new UnsupportedOperationException("the " + stage + " source does not preprocess");
        return new ShaderIndex(GlslTransformUtils.parseFullQuiet(preprocessed), preprocessed);
    }

    public static void dropInterpolation(ShaderIndex index, Set<String> zeroed, List<Edit> edits) {
        for (String function : INTERPOLATE_CALLS) {
            for (GLSLParser.Postfix_expressionContext call : index.callsTo(function)) {
                if (call.function_call_parameters() == null || call.function_call_parameters().assignment_expression().isEmpty()) continue;
                final GLSLParser.Assignment_expressionContext input = call.function_call_parameters().assignment_expression(0);
                if (!zeroed.contains(input.getStart().getText())) continue;
                edits.add(new Edit(startIdx(call), startIdx(input) - 1, "("));
                edits.add(new Edit(stopIdx(input) + 1, stopIdx(call), ")"));
            }
        }
    }
}

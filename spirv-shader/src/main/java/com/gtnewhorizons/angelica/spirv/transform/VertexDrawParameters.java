package com.gtnewhorizons.angelica.spirv.transform;

import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.Edit;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;

import java.util.List;

/** Vulkan starts DrawIndex at zero for each submission and reports firstVertex as BaseVertex for arrays. */
public final class VertexDrawParameters {
    private VertexDrawParameters() {}

    public static String uniformName(String original) {
        String prefix = "actinium_drawParameters";
        String name = prefix;
        for (int i = 0; original.contains(name); i++) name = prefix + i;
        return name;
    }

    static void collectEdits(ShaderIndex index, String original, List<Edit> edits) {
        // Relative gl_InstanceID already uses the core spelling. SPIR-V permits only one BaseInstance input.
        for (var token : index.occurrences("gl_BaseInstanceARB")) {
            edits.add(new Edit(token.getStartIndex(), token.getStopIndex(), "gl_BaseInstance"));
        }
        if (index.occurrences("gl_DrawID").isEmpty() && index.occurrences("gl_DrawIDARB").isEmpty()
            && index.occurrences("gl_BaseVertex").isEmpty() && index.occurrences("gl_BaseVertexARB").isEmpty()) return;
        String uniform = uniformName(original);
        int at = index.root().external_declaration().getFirst().getStart().getStartIndex();
        edits.add(new Edit(at, at - 1, "uniform ivec2 " + uniform + ";\n"));
        for (String suffix : List.of("", "ARB")) {
            String id = "gl_DrawID" + suffix;
            String base = "gl_BaseVertex" + suffix;
            for (var token : index.occurrences(id))
                edits.add(new Edit(token.getStartIndex(), token.getStopIndex(), "(" + id + " + " + uniform + ".x)"));
            for (var token : index.occurrences(base))
                edits.add(new Edit(token.getStartIndex(), token.getStopIndex(), "(" + uniform + ".y == 0 ? " + base + " : 0)"));
        }
    }
}

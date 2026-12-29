package com.gtnewhorizons.angelica.sdlgpu.shader.geometry;

import com.gtnewhorizons.angelica.glsm.shader.ConstantInts;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.Edit;
import com.gtnewhorizons.angelica.sdlgpu.shader.geometry.GeometryShaderCompiler.RecordLayout;
import com.gtnewhorizons.angelica.sdlgpu.shader.geometry.TessellationShaderCompiler.Bindings;

import java.util.List;

/** Compute entry points for one control patch per workgroup and one evaluated vertex per lane. */
final class TessellationSources {
    private TessellationSources() {}

    private static String binding(int binding) {
        return "layout(std430,column_major,binding=" + binding + ") ";
    }

    private static String indices(int binding) {
        return binding(binding) + """
            readonly buffer @PatchIndices {
                uint patchVertices;
                uint patchCount;
                uint patchesPerInstance;
                uint firstPatch;
                uint indices[];
            } @patches;
            """;
    }

    private static StringBuilder header(TessellationLink input, int threads) {
        var header = new StringBuilder("\nlayout(local_size_x=").append(threads).append(") in;\n")
            .append("int @PatchVerticesIn, @PrimitiveID;\n");
        input.declareBuiltins(header, false);
        return header;
    }

    private static StringBuilder records(RecordLayout input, int inputBinding, RecordLayout output, int outputBinding) {
        // Record members may reference structs declared by the original shader.
        return new StringBuilder("\n").append(input.declaration("@Input")).append(binding(inputBinding))
            .append("readonly buffer @Inputs { @Input @inputs[]; };\n")
            .append(output.declaration("@Output")).append(binding(outputBinding))
            .append("writeonly buffer @Outputs { @Output @outputs[]; };\n");
    }

    static String control(GeometryInterface stage, TessellationLink input, TessellationLink output, Bindings bindings) {
        var header = header(input, stage.controlVertices)
            .append(indices(bindings.b()))
            .append(binding(bindings.d())).append("writeonly buffer @Levels { float @levels[]; };\n")
            .append("int @InvocationID;\nshared float @TessLevelOuter[4], @TessLevelInner[2];\n");
        output.declareBuiltins(header, true);
        var wrapper = records(input.layout, bindings.a(), output.layout, bindings.c()).append("""

            void main() {
                uint @patchIndex = gl_WorkGroupID.x + gl_NumWorkGroups.x * gl_WorkGroupID.y;
                if (@patchIndex >= @patches.patchCount) return;
                @PatchVerticesIn = int(@patches.patchVertices);
                @PrimitiveID = int((@patches.firstPatch + @patchIndex) % @patches.patchesPerInstance);
                @InvocationID = int(gl_LocalInvocationID.x);
            """);
        input.load(wrapper);
        // The final barrier publishes patch outputs written by any invocation to lane zero.
        wrapper.append("    @Main();\n    barrier();\n");
        output.storeControl(wrapper);
        return lower(stage, header, wrapper);
    }

    static String evaluation(GeometryInterface stage, TessellationLink input, RecordLayout output, Bindings bindings) {
        boolean controlled = input.controlVertices > 0;
        var header = header(input, TessellationShaderCompiler.LOCAL_SIZE)
            .append(controlled ? binding(bindings.b()) + "readonly buffer @Levels { float @levels[]; };\n" : indices(bindings.b()))
            .append(binding(bindings.c())).append("""
                readonly buffer @Domain {
                    uint vertexCount;
                    uint patchVertices;
                    uint patchesPerInstance;
                    uint groupsX;
                    vec4 outer;
                    vec2 inner;
                    uint firstPatch;
                    vec4 vertices[];
                } @domain;
                """)
            .append("vec3 @TessCoord;\nfloat @TessLevelOuter[4], @TessLevelInner[2];\n");
        stage.outputBuiltins.forEach((name, length) -> {
            var type = GeometrySources.builtinType(name, length);
            header.append(type.name()).append(" @").append(name.substring(3))
                .append(GeometryType.suffix(type.dimensions())).append(";\n");
        });
        var wrapper = records(input.layout, bindings.a(), output, bindings.d()).append("""

            void main() {
                uint @group = gl_WorkGroupID.x + @domain.groupsX * gl_WorkGroupID.y;
                uint @id = @group * gl_WorkGroupSize.x + gl_LocalInvocationID.x;
                if (@id >= @domain.vertexCount) return;
                vec4 @vertex = @domain.vertices[@id];
                uint @patchIndex = floatBitsToUint(@vertex.w);
                @PrimitiveID = int((@domain.firstPatch + @patchIndex) % @domain.patchesPerInstance);
                @TessCoord = @vertex.xyz;
            """);
        if (controlled) {
            wrapper.append("    @PatchVerticesIn = ").append(input.controlVertices).append(";\n").append("""
                    for (uint i = 0u; i < 4u; i++) @TessLevelOuter[i] = @levels[6u * @patchIndex + i];
                    for (uint i = 0u; i < 2u; i++) @TessLevelInner[i] = @levels[6u * @patchIndex + 4u + i];
                """);
        } else {
            wrapper.append("""
                    @PatchVerticesIn = int(@domain.patchVertices);
                    for (int i = 0; i < 4; i++) @TessLevelOuter[i] = @domain.outer[i];
                    for (int i = 0; i < 2; i++) @TessLevelInner[i] = @domain.inner[i];
                """);
        }
        input.load(wrapper);
        wrapper.append("    @Main();\n");
        for (var field : output.fields()) {
            String source = field.source();
            if (source.equals("$valid")) source = "1u";
            else if (source.startsWith("gl_")) source = "@" + source.substring(3);
            wrapper.append("    @outputs[@id].").append(field.name()).append(" = ").append(source).append(";\n");
        }
        return lower(stage, header, wrapper);
    }

    private static String lower(GeometryInterface stage, StringBuilder header, StringBuilder wrapper) {
        String prefix = stage.prefix;
        for (String suffix : List.of("in", "out", "Position", "PointSize", "ClipDistance", "CullDistance",
            "Layer", "ViewportIndex", "PrimitiveID", "PatchVerticesIn", "InvocationID",
            "TessLevelOuter", "TessLevelInner", "TessCoord")) {
            rename(stage, "gl_" + suffix, prefix + suffix);
        }
        rename(stage, "gl_MaxPatchVertices", Integer.toString(ConstantInts.MAX_PATCH_VERTICES));
        if (stage.index.occurrences("main").isEmpty()) throw new IllegalArgumentException("Missing tessellation main function");
        rename(stage, "main", prefix + "Main");
        int start = stage.index.root().external_declaration().getFirst().getStart().getStartIndex();
        stage.edits.add(new Edit(start, start - 1, header.toString().replace("@", prefix)));
        String source = GlslVulkanPreprocess.applyEdits(stage.index.source(), stage.edits);
        return source.replaceFirst("(?m)^[ \\t]*#\\s*version[^\\r\\n]*", "#version 460 core")
            + wrapper.append("}\n").toString().replace("@", prefix);
    }

    private static void rename(GeometryInterface stage, String name, String replacement) {
        for (var token : stage.index.occurrences(name))
            stage.edits.add(new Edit(token.getStartIndex(), token.getStopIndex(), replacement));
    }
}

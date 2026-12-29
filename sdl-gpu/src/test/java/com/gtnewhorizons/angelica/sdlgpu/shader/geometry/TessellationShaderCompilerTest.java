package com.gtnewhorizons.angelica.sdlgpu.shader.geometry;

import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.sdlgpu.shader.geometry.GeometryShaderCompiler.Topology;
import com.gtnewhorizons.angelica.sdlgpu.shader.geometry.TessellationDomain.Primitive;
import com.gtnewhorizons.angelica.sdlgpu.shader.geometry.TessellationDomain.Spacing;
import com.gtnewhorizons.angelica.sdlgpu.shader.geometry.TessellationShaderCompiler.Plan;
import com.gtnewhorizons.angelica.spirv.reflect.SpirvReflector;
import org.junit.jupiter.api.Test;
import org.lwjgl.util.shaderc.Shaderc;
import org.lwjgl.util.spvc.Spv;
import org.lwjgl.util.spvc.Spvc;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class TessellationShaderCompilerTest {
    private static final TessellationShaderCompiler.Bindings BINDINGS = new TessellationShaderCompiler.Bindings(2, 3, 4, 5);
    private static final GeometryShaderCompiler.Bindings RASTER = new GeometryShaderCompiler.Bindings(0, 6, 0, 7, 0, 8, 0, 0);
    private static final String VERTEX = """
        #version 460
        layout(location=0) in vec3 position;
        layout(location=3) out vec3 normal;
        out DATA { vec4 color; flat int blockID; } vertex;
        void main() {
            gl_Position = vec4(position, 1);
            vertex.color = vec4(position, 1);
            vertex.blockID = gl_VertexID;
            normal = position;
        }
        """;
    private static final String FRAGMENT = """
        #version 460
        layout(location=0) out vec4 color;
        void main() { color = vec4(gl_PrimitiveID); }
        """;

    @Test
    void controlSharesPatchOutputsAndKeepsBlockMembersAndLocationsDistinct() {
        String control = """
            #version 460
            const int side = 2;
            layout(vertices=side*side) out;
            layout(location=3) in vec3 inputNormal[gl_MaxPatchVertices];
            in DATA { vec4 color; flat int blockID; } prev[];
            out DATA { vec4 color; flat int blockID; } nextStage[];
            layout(location=1) out vec3 localNormal[];
            layout(location=1) patch out vec3 faceNormal;
            patch out Frame { mat3 basis; vec2 weights[2]; } frame;
            layout(std430,binding=11) readonly buffer Scale { float scale[]; };
            void main() {
                int i = gl_InvocationID;
                gl_out[gl_InvocationID].gl_Position = gl_in[i % gl_PatchVerticesIn].gl_Position;
                nextStage[gl_InvocationID].color = prev[i].color * scale[gl_PrimitiveID];
                nextStage[gl_InvocationID].blockID = prev[i].blockID;
                localNormal[gl_InvocationID] = inputNormal[i];
                barrier();
                if (i == 2) {
                    faceNormal = normalize(localNormal[0] + localNormal[1]);
                    frame.basis = mat3(1);
                    frame.weights[0] = vec2(0.5);
                    frame.weights[1] = vec2(0.25);
                    gl_TessLevelOuter = float[4](2,3,4,5);
                    gl_TessLevelInner = float[2](3,4);
                }
            }
            """;
        String evaluation = """
            #version 460
            layout(quads) in;
            layout(fractional_even_spacing, cw) in;
            layout(location=1) in vec3 normal[];
            layout(location=1) patch in vec3 surface;
            patch in Frame { mat3 basis; vec2 weights[2]; } f;
            in DATA { vec4 color; flat int blockID; } prev[];
            out DATA { vec4 color; flat int blockID; } result;
            layout(binding=9) uniform sampler2D heightmap;
            layout(std430,binding=13) buffer Count { uint vertexCount; };
            void main() {
                int i = gl_PrimitiveID % gl_PatchVerticesIn;
                vec3 offset = f.basis * normal[i] * f.weights[0].x + surface * f.weights[1].x;
                gl_Position = gl_in[i].gl_Position + vec4(offset, 0);
                result.color = prev[i].color * textureLod(heightmap, gl_TessCoord.xy, 0);
                result.blockID = prev[i].blockID;
                atomicAdd(vertexCount, uint(gl_TessLevelOuter[2] + gl_TessLevelInner[1]));
            }
            """;
        var plan = compile(VERTEX, control, evaluation, null);
        assertEquals(new TessellationDomain(Primitive.QUADS, Spacing.FRACTIONAL_EVEN, true, false), plan.domain());
        assertEquals(4, plan.controlVertices());
        assertEquals(List.of(4), dimensions(plan, "localNormal[$]"));
        assertEquals(List.of(), dimensions(plan, "faceNormal"));
        assertEquals(List.of(2), dimensions(plan, "frame.weights"));
        assertNull(plan.raster().computeSource());
        assertNotNull(plan.raster().primitiveIdVarying());
        var tcs = inspect(plan.controlSource(), plan.controlVertices());
        assertEquals(Set.of(2, 3, 4, 5, 11), tcs.keySet());
        assertEquals(plan.inputRecord().stride(), tcs.get(BINDINGS.a()));
        assertEquals(plan.controlRecord().stride(), tcs.get(BINDINGS.c()));
        var tes = inspect(plan.evaluationSource(), TessellationShaderCompiler.LOCAL_SIZE, 9);
        assertEquals(Set.of(2, 3, 4, 5, 13), tes.keySet());
        assertEquals(plan.controlRecord().stride(), tes.get(BINDINGS.a()));
        assertEquals(plan.raster().outputRecord().stride(), tes.get(BINDINGS.d()));
    }

    @Test
    void evaluationWithoutControlReadsOriginalPatchAndFeedsGeometryWithPatchId() {
        var plan = compile(VERTEX, null, """
            #version 460
            layout(isolines, fractional_odd_spacing) in;
            in DATA { vec4 color; flat int blockID; } prev[];
            layout(location=4) out vec4 tint;
            void main() {
                int i = gl_PatchVerticesIn - 1;
                tint = prev[i].color * gl_TessLevelOuter[0];
                gl_Position = mix(gl_in[0].gl_Position, gl_in[i].gl_Position, gl_TessCoord.x);
            }
            """, """
            #version 460
            layout(lines) in;
            layout(points,max_vertices=1) out;
            layout(location=4) in vec4 color[];
            void main() {
                gl_Position = gl_in[1].gl_Position + color[0];
                gl_PrimitiveID = gl_PrimitiveIDIn;
                EmitVertex();
            }
            """);
        assertNull(plan.controlSource());
        assertNull(plan.controlRecord());
        assertEquals(0, plan.controlVertices());
        assertEquals(Topology.LINES, plan.raster().inputTopology());
        assertEquals(Topology.POINTS, plan.raster().outputTopology());
        assertEquals(List.of("gl_Position", "vertex.color"),
            plan.inputRecord().fields().stream().map(GeometryShaderCompiler.Field::source).toList());
        assertEquals(List.of("gl_Position", "tint", "gl_PrimitiveID"),
            plan.raster().inputRecord().fields().stream().map(GeometryShaderCompiler.Field::source).toList());
        var tes = inspect(plan.evaluationSource(), TessellationShaderCompiler.LOCAL_SIZE);
        assertEquals(plan.inputRecord().stride(), tes.get(BINDINGS.a()));
        assertEquals(plan.raster().inputRecord().stride(), tes.get(BINDINGS.d()));
    }

    @Test
    void pointModeCarriesClipAndCullArraysThroughBothTessellationStages() {
        String block = "gl_PerVertex { vec4 gl_Position; float gl_PointSize; float gl_ClipDistance[2]; float gl_CullDistance[1]; }";
        var plan = compile("""
            #version 460
            out %s;
            void main() {
                gl_Position = vec4(0,0,0,1);
                gl_PointSize = 1;
                gl_ClipDistance = float[2](1,-1);
                gl_CullDistance[0] = 1;
            }
            """.formatted(block), """
            #version 460
            layout(vertices=3) out;
            in %s gl_in[];
            out %s gl_out[];
            void main() {
                int i = gl_InvocationID;
                gl_out[gl_InvocationID].gl_Position = gl_in[i].gl_Position;
                gl_out[gl_InvocationID].gl_PointSize = gl_in[i].gl_PointSize;
                gl_out[gl_InvocationID].gl_ClipDistance = gl_in[i].gl_ClipDistance;
                gl_out[gl_InvocationID].gl_CullDistance[0] = gl_in[i].gl_CullDistance[0];
                gl_TessLevelOuter[i] = 1;
                if (i == 0) gl_TessLevelInner[0] = 1;
            }
            """.formatted(block, block), """
            #version 460
            layout(triangles, point_mode) in;
            in %s gl_in[];
            out %s;
            invariant gl_Position;
            void main() {
                gl_Position = gl_in[0].gl_Position + vec4(gl_TessCoord,0);
                gl_PointSize = gl_in[0].gl_PointSize;
                gl_ClipDistance = gl_in[0].gl_ClipDistance;
                gl_CullDistance[0] = gl_in[1].gl_CullDistance[0];
            }
            """.formatted(block, block), null);
        assertEquals(Topology.POINTS, plan.raster().outputTopology());
        assertEquals(List.of(3, 2), dimensions(plan, "gl_ClipDistance"));
        assertEquals(List.of(3, 1), dimensions(plan, "gl_CullDistance"));
        assertEquals(plan.controlRecord().stride(), inspect(plan.controlSource(), 3).get(BINDINGS.c()));
        assertEquals(plan.raster().outputRecord().stride(),
            inspect(plan.evaluationSource(), TessellationShaderCompiler.LOCAL_SIZE).get(BINDINGS.d()));
    }

    @Test
    void standaloneEvaluationUsesDefaultLevelsAndKeepsTheFragmentPatchId() {
        var plan = compile(VERTEX, null, """
            #version 460
            layout(triangles) in;
            layout(location=3) in vec3 normals[];
            layout(location=0) out vec4 value;
            void main() {
                vec3 position = gl_in[0].gl_Position.xyz * gl_TessCoord.x
                    + gl_in[1].gl_Position.xyz * gl_TessCoord.y + gl_in[2].gl_Position.xyz * gl_TessCoord.z;
                gl_Position = vec4(position, 1);
                value = vec4(normals[0], gl_TessLevelInner[0] + gl_TessLevelOuter[0]);
            }
            """, null);
        assertEquals(new TessellationDomain(Primitive.TRIANGLES, Spacing.EQUAL, false, false), plan.domain());
        assertEquals(List.of("$valid", "gl_Position", "gl_PrimitiveID", "value"),
            plan.raster().outputRecord().fields().stream().map(GeometryShaderCompiler.Field::source).toList());
        assertNotNull(plan.raster().primitiveIdVarying());
        var tes = inspect(plan.evaluationSource(), TessellationShaderCompiler.LOCAL_SIZE);
        assertEquals(plan.inputRecord().stride(), tes.get(BINDINGS.a()));
        assertEquals(plan.raster().outputRecord().stride(), tes.get(BINDINGS.d()));
    }

    @Test
    void controlAndEvaluationKeepMatrixArraysAcrossAllThreeComputeBoundaries() {
        String vertex = """
            #version 460
            layout(location=4) out mat2 basis[2];
            void main(){ basis = mat2[2](mat2(1),mat2(2)); gl_Position = vec4(1); }
            """;
        var plan = compile(vertex, """
            #version 460
            layout(vertices=3) out;
            layout(location=4) in mat2 axes[][2];
            layout(location=4) out mat2 rotated[][2];
            void main() {
                rotated[gl_InvocationID] = axes[gl_InvocationID];
                gl_out[gl_InvocationID].gl_Position = gl_in[gl_InvocationID].gl_Position;
                gl_TessLevelOuter[gl_InvocationID] = 1;
                if (gl_InvocationID == 0) gl_TessLevelInner[0] = 1;
            }
            """, """
            #version 460
            layout(triangles, fractional_odd_spacing) in;
            layout(location=4) in mat2 axes[][2];
            out DATA { mat2 projected[2]; } result;
            void main() {
                result.projected = axes[0];
                gl_Position = gl_in[0].gl_Position + vec4(gl_TessCoord,0);
            }
            """, """
            #version 460
            layout(triangles) in;
            layout(triangle_strip, max_vertices=3) out;
            in DATA { mat2 projected[2]; } frames[];
            void main() {
                for (int i=0; i<3; i++) {
                    gl_Position = gl_in[i].gl_Position + vec4(frames[i].projected[1][0],0,0);
                    gl_PrimitiveID = gl_PrimitiveIDIn;
                    EmitVertex();
                }
            }
            """);
        assertEquals(List.of(3, 2), dimensions(plan, "rotated[$]"));
        var tcs = inspect(plan.controlSource(), 3);
        var tes = inspect(plan.evaluationSource(), TessellationShaderCompiler.LOCAL_SIZE);
        assertEquals(tcs.get(BINDINGS.c()), tes.get(BINDINGS.a()));
        assertEquals(plan.raster().inputRecord().stride(), tes.get(BINDINGS.d()));
    }

    @Test
    void rejectsIncompatibleTopologyAndPatchNamespaces() {
        String eval = "#version 460\nlayout(triangles) in; void main(){gl_Position=gl_in[0].gl_Position;}";
        assertThrows(IllegalArgumentException.class, () -> compile(VERTEX, null, eval, """
            #version 460
            layout(lines) in;
            layout(points,max_vertices=1) out;
            void main(){gl_Position=gl_in[0].gl_Position; EmitVertex();}
            """));
        assertThrows(IllegalArgumentException.class, () -> compile(VERTEX, """
            #version 460
            layout(vertices=3) out;
            layout(location=0) out vec4 colors[];
            void main(){colors[gl_InvocationID]=vec4(1);}
            """, """
            #version 460
            layout(triangles) in;
            layout(location=0) patch in vec4 color;
            void main(){gl_Position=color;}
            """, null));
    }

    private static Plan compile(String vertex, String control, String evaluation, String geometry) {
        var plan = TessellationShaderCompiler.compile(vertex, control, evaluation, geometry, FRAGMENT, BINDINGS, RASTER);
        String replay = GeometryVertexCompiler.compile(vertex, plan.inputRecord(), Map.of("position", 0),
            new GeometryVertexCompiler.Bindings(0, 0, 0, 1, 0, 2));
        GeometryShaderCompilerTest.compile(replay, Shaderc.shaderc_compute_shader);
        if (geometry != null) GeometryShaderCompilerTest.compile(plan.raster().computeSource(), Shaderc.shaderc_compute_shader);
        GeometryShaderCompilerTest.compile(plan.raster().vertexSource(), Shaderc.shaderc_vertex_shader);
        return plan;
    }

    private static List<Integer> dimensions(Plan plan, String source) {
        return plan.controlRecord().fields().stream().filter(field -> field.source().equals(source))
            .findFirst().orElseThrow().dimensions();
    }

    private static Map<Integer, Integer> inspect(String source, int threads, Integer... samplers) {
        var result = SpirvCompiler.compile(source, Shaderc.shaderc_compute_shader, "tessellation",
            SpirvCompiler.Options.vulkanForced460Core(), false);
        assertNotNull(result.spirv(), () -> result.error() + "\n" + source);
        try {
            return SpirvReflector.withSpvc(result.spirv(), Map.of(), (compiler, resources, stack) -> {
                assertEquals(threads, Spvc.spvc_compiler_get_execution_mode_argument_by_index(
                    compiler, Spv.SpvExecutionModeLocalSize, 0));
                var sampled = new HashSet<Integer>();
                SpirvReflector.forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_SAMPLED_IMAGE, stack, (i, sampler) ->
                    sampled.add(Spvc.spvc_compiler_get_decoration(compiler, sampler.id(), Spv.SpvDecorationBinding)));
                assertEquals(Set.of(samplers), sampled);
                var strides = new HashMap<Integer, Integer>();
                SpirvReflector.forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_STORAGE_BUFFER, stack, (i, buffer) -> {
                    int binding = Spvc.spvc_compiler_get_decoration(compiler, buffer.id(), Spv.SpvDecorationBinding);
                    long type = Spvc.spvc_compiler_get_type_handle(compiler, buffer.base_type_id());
                    int last = Spvc.spvc_type_get_num_member_types(type) - 1;
                    long member = Spvc.spvc_compiler_get_type_handle(compiler, Spvc.spvc_type_get_member_type(type, last));
                    var stride = stack.ints(0);
                    if (Spvc.spvc_type_get_num_array_dimensions(member) != 0)
                        assertEquals(Spvc.SPVC_SUCCESS, Spvc.spvc_compiler_type_struct_member_array_stride(compiler, type, last, stride));
                    assertNull(strides.put(binding, stride.get(0)));
                });
                return strides;
            });
        } finally {
            memFree(result.spirv());
        }
    }
}

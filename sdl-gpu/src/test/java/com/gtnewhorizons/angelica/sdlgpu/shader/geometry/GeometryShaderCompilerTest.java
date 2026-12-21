package com.gtnewhorizons.angelica.sdlgpu.shader.geometry;

import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import org.junit.jupiter.api.Test;
import org.lwjgl.util.shaderc.Shaderc;

import java.util.List;

import static com.gtnewhorizons.angelica.sdlgpu.shader.geometry.GeometryShaderCompiler.*;
import static org.junit.jupiter.api.Assertions.*;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;

class GeometryShaderCompilerTest {
    static final Bindings BINDINGS = new Bindings(0, 0, 0, 1, 1, 0, 0, 0);

    static void compileStages(Plan plan) {
        compile(plan.computeSource(), Shaderc.shaderc_compute_shader);
        compile(plan.vertexSource(), Shaderc.shaderc_vertex_shader);
    }

    static void compile(String source, int stage) {
        var result = SpirvCompiler.compile(source, stage, "geometry-lowering", SpirvCompiler.Options.vulkanForced460Core(), false);
        assertNotNull(result.spirv(), () -> result.error() + "\n" + source);
        memFree(result.spirv());
    }

    @Test
    void linksMatricesAndArraysByLocationAndBlocksByMemberName() {
        String vs = """
            #version 450
            layout(location=2) out mat3x2 basis[2];
            out DATA { vec3 normal; flat int id; } previousStage;
            void main() { gl_Position = vec4(0,0,0,1); }
            """;
        String gs = """
            #version 450
            #define CORNERS 3
            const int groups = 2;
            layout(triangles, invocations=groups) in;
            layout(triangle_strip, max_vertices=CORNERS*2) out;
            layout(location=2) in mat3x2 frame[][2];
            in DATA { vec3 normal; flat int id; } corner[];
            out DATA { flat ivec2 material; mat2 basis; } current;
            layout(location=7) out vec4 slot;
            layout(binding=3, r32i) uniform iimage2D counts;
            void emit(int i) {
                current.material = ivec2(corner[0].id, gl_PrimitiveIDIn);
                current.basis = mat2(frame[i][1][0], frame[i][0][1]);
                gl_Position = gl_in[i].gl_Position;
                slot = vec4(corner[i].normal,1);
                EmitVertex();
            }
            void main() {
                imageAtomicAdd(counts, ivec2(gl_PrimitiveIDIn, gl_InvocationID), 1);
                for (int i=0;i<CORNERS;++i) emit(i);
                EndPrimitive();
            }
            """;
        var plan = GeometryShaderCompiler.compile(vs, gs, """
            #version 450
            in DATA { flat ivec2 material; mat2 basis; } fragmentData;
            layout(location=7) in vec4 tint;
            out vec4 color;
            void main() { color = tint * fragmentData.basis[0].x + vec4(fragmentData.material, 0, 1); }
            """, BINDINGS);
        assertEquals(Topology.TRIANGLES, plan.inputTopology());
        assertEquals(Topology.TRIANGLES, plan.outputTopology());
        assertEquals(2, plan.invocations());
        assertEquals(12, plan.slotsPerPrimitive());
        var fields = plan.inputRecord().fields();
        assertEquals("basis", fields.get(1).source());
        assertEquals("previousStage.normal", fields.get(2).source());
        assertEquals("previousStage.id", fields.get(3).source());
        assertEquals(64, fields.get(2).offset());
        assertEquals(76, fields.get(3).offset());
        assertEquals(80, plan.inputRecord().stride());
        compileStages(plan);
    }

    @Test
    void builtinsKeepDistanceExtentsPointSizeAndPrimitiveId() {
        var plan = GeometryShaderCompiler.compile("""
            #version 460
            out gl_PerVertex { vec4 gl_Position; float gl_PointSize; float gl_ClipDistance[2]; };
            void main() { gl_Position=vec4(0,0,0,1); }
            """, """
            #version 460
            layout(lines_adjacency) in;
            layout(points, max_vertices=1) out;
            in gl_PerVertex { vec4 gl_Position; float gl_PointSize; float gl_ClipDistance[2]; } gl_in[];
            out gl_PerVertex { vec4 gl_Position; float gl_PointSize; float gl_ClipDistance[2]; };
            invariant gl_Position;
            void main(){
                int i = gl_PrimitiveIDIn & 1;
                gl_Position = gl_in[3].gl_Position;
                gl_ClipDistance[i] = gl_in[i].gl_ClipDistance[1-i];
                gl_PointSize = gl_in[i].gl_PointSize;
                gl_PrimitiveID = gl_PrimitiveIDIn * 2;
                EmitVertex();
            }
            """, BINDINGS);
        assertEquals(4, plan.inputTopology().vertices());
        assertNotNull(plan.primitiveIdVarying());
        compileStages(plan);
    }

    @Test
    void standaloneInvariantDeclarationIsRemovedFromVertexComputeStage() {
        var plan = GeometryShaderCompiler.compile("""
            #version 460
            invariant gl_Position;
            void main() { gl_Position = vec4(0, 0, 0, 1); }
            """, """
            #version 460
            layout(points) in;
            layout(points, max_vertices=1) out;
            void main() { gl_Position = gl_in[0].gl_Position; EmitVertex(); }
            """, BINDINGS);
        assertFalse(plan.computeSource().contains("invariant"));
        compileStages(plan);
    }

    @Test
    void unusedSlotsCanBeZeroWhileStorageSideEffectsRemainExecutable() {
        var plan = GeometryShaderCompiler.compile("#version 450\nvoid main(){}", """
            #version 450
            layout(triangles_adjacency) in;
            layout(line_strip,max_vertices=1) out;
            layout(std430,binding=4) buffer Results { uint count; };
            void main(){ atomicAdd(count, 1u); gl_Position=gl_in[5].gl_Position; EmitVertex(); }
            """, BINDINGS);
        assertEquals(0, plan.slotsPerPrimitive());
        assertEquals(6, plan.inputTopology().vertices());
        compileStages(plan);
    }

    @Test
    void unusedInputsShadowedNamesAndUnusedBlockMembersRequireNoVsRecord() {
        var plan = GeometryShaderCompiler.compile("""
            #version 460
            out DATA { vec3 activeValue; float spare; } producer;
            void main() { gl_Position = vec4(0,0,0,1); }
            """, """
            #version 460
            layout(lines) in;
            layout(line_strip,max_vertices=2) out;
            in DATA { vec3 activeValue; float spare; } source[];
            in float unused[], shadowed[];
            in gl_PerVertex { vec4 gl_Position; float gl_ClipDistance[]; } gl_in[];
            float readLocal(float shadowed) { return shadowed; }
            void main() {
                for (int i=0; i<unused.length(); ++i) {
                    gl_Position = gl_in[i].gl_Position + vec4(source[i].activeValue,readLocal(0));
                    EmitVertex();
                }
            }
            """, BINDINGS);
        assertEquals(List.of("gl_Position", "producer.activeValue"),
            plan.inputRecord().fields().stream().map(Field::source).toList());
        compileStages(plan);
    }

    @Test
    void rejectsAnIncompatibleLinkedVarying() {
        assertThrows(IllegalArgumentException.class, () -> GeometryShaderCompiler.compile(
            "#version 450\nlayout(location=3) out vec4 color; void main(){}",
            "#version 450\nlayout(points) in; layout(points,max_vertices=1) out; layout(location=3) in mat2 data[];"
                + "void main(){ gl_Position=vec4(data[0][0],0,1); EmitVertex(); }", BINDINGS));
    }
}

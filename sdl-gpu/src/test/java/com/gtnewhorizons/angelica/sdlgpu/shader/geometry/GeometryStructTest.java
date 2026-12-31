package com.gtnewhorizons.angelica.sdlgpu.shader.geometry;

import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.sdlgpu.shader.geometry.GeometryShaderCompiler.RecordLayout;
import com.gtnewhorizons.angelica.spirv.reflect.SpirvReflector;
import org.junit.jupiter.api.Test;
import org.lwjgl.util.shaderc.Shaderc;
import org.lwjgl.util.spvc.Spv;
import org.lwjgl.util.spvc.Spvc;

import java.util.Map;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class GeometryStructTest {
    private static final String TYPES = """
        #version 460 core
        struct Leaf { dvec3 axis; double depth; };
        struct Payload { vec3 tint; float bias; Leaf frames[2]; mat2x3 basis; float[2] weights; };
        """;

    @Test
    void explicitLocationsAndRecordLayoutMatchBothSpirvStages() {
        String vertex = TYPES + """
            layout(location=2) out Data { Payload value[2]; float tail; } result;
            void main() {
                result.value[0].frames[1].depth = 2;
                result.tail = 3;
                gl_Position = vec4(1);
            }
            """;
        var plan = GeometryShaderCompiler.compile(vertex, TYPES + """
            layout(points) in;
            layout(points, max_vertices=1) out;
            layout(location=2) in Payload source[][2];
            layout(location=26) in float factor[];
            void main() {
                gl_Position = gl_in[0].gl_Position * float(source[0][0].frames[1].depth) * factor[0];
                EmitVertex();
            }
            """, GeometryShaderCompilerTest.BINDINGS);
        var replay = GeometryVertexCompiler.compile(vertex, plan.inputRecord(), Map.of(),
            new GeometryVertexCompiler.Bindings(0, 0, 0, 1, 0, 2));
        checkRecord(replay, 2, plan.inputRecord());
        checkRecord(plan.computeSource(), GeometryShaderCompilerTest.BINDINGS.inputBinding(), plan.inputRecord());
    }

    @Test
    void userBufferDefaultsDoNotChangeRecordMatrixPacking() {
        String vertex = """
            #version 460 core
            layout(row_major) buffer;
            struct Transform { mat2x3 projection; };
            out Transform transform;
            out float scale;
            void main() {
                transform.projection = mat2x3(2);
                scale = 3;
                gl_Position = vec4(1);
            }
            """;
        var plan = GeometryShaderCompiler.compile(vertex, """
            #version 460 core
            layout(points) in;
            layout(points, max_vertices=1) out;
            struct Transform { mat2x3 projection; };
            in Transform transform[];
            in float scale[];
            void main() {
                gl_Position = vec4(transform[0].projection[1] * scale[0], 1);
                EmitVertex();
            }
            """, GeometryShaderCompilerTest.BINDINGS);
        var replay = GeometryVertexCompiler.compile(vertex, plan.inputRecord(), Map.of(),
            new GeometryVertexCompiler.Bindings(0, 0, 0, 1, 0, 2));
        checkRecord(replay, 2, plan.inputRecord());
    }

    @Test
    void equalSizedStructsWithDifferentNestedMembersFailToLink() {
        assertThrows(IllegalArgumentException.class, () -> GeometryShaderCompiler.compile("""
            #version 460 core
            struct Leaf { float scale; };
            struct Payload { Leaf values[2]; };
            out Payload data;
            void main() { data.values[0].scale = 1; }
            """, """
            #version 460 core
            layout(points) in;
            layout(points, max_vertices=1) out;
            struct Leaf { float bias; };
            struct Payload { Leaf values[2]; };
            in Payload data[];
            void main() { gl_Position = vec4(data[0].values[0].bias); EmitVertex(); }
            """, GeometryShaderCompilerTest.BINDINGS));
    }

    private static void checkRecord(String source, int binding, RecordLayout layout) {
        var result = SpirvCompiler.compile(source, Shaderc.shaderc_compute_shader, "geometry struct",
            SpirvCompiler.Options.vulkanForced460Core(), false);
        assertNotNull(result.spirv(), () -> result.error() + "\n" + source);
        try {
            int stride = SpirvReflector.withSpvc(result.spirv(), -1, (compiler, resources, stack) -> {
                var bytes = stack.ints(0);
                SpirvReflector.forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_STORAGE_BUFFER, stack, (index, buffer) -> {
                    if (Spvc.spvc_compiler_get_decoration(compiler, buffer.id(), Spv.SpvDecorationDescriptorSet) != 0
                        || binding != Spvc.spvc_compiler_get_decoration(compiler, buffer.id(), Spv.SpvDecorationBinding)) return;
                    long block = Spvc.spvc_compiler_get_type_handle(compiler, buffer.base_type_id());
                    assertEquals(Spvc.SPVC_SUCCESS, Spvc.spvc_compiler_type_struct_member_array_stride(compiler, block, 0, bytes));
                    long record = Spvc.spvc_compiler_get_type_handle(compiler, Spvc.spvc_type_get_member_type(block, 0));
                    var offset = stack.ints(0);
                    assertEquals(layout.fields().size(), Spvc.spvc_type_get_num_member_types(record));
                    for (int i = 0; i < layout.fields().size(); i++) {
                        assertEquals(Spvc.SPVC_SUCCESS, Spvc.spvc_compiler_type_struct_member_offset(compiler, record, i, offset));
                        var field = layout.fields().get(i);
                        assertEquals(field.offset(), offset.get(0), field.source());
                    }
                });
                return bytes.get(0);
            });
            assertEquals(layout.stride(), stride);
        } finally {
            memFree(result.spirv());
        }
    }
}

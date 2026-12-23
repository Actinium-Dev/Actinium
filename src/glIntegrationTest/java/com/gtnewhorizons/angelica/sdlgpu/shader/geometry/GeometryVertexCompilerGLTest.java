package com.gtnewhorizons.angelica.sdlgpu.shader.geometry;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.sdlgpu.shader.geometry.GeometryShaderCompiler.RecordLayout;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.util.shaderc.Shaderc;

import java.nio.ByteBuffer;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class GeometryVertexCompilerGLTest extends GLStateManagerIntegrationFixture {
    private static final String VERTEX = """
        #version 460 core
        #define VERTEX_ID gl_VertexID
        layout(location=2) in vec3 color;
        layout(location=4) in uint material;
        in ivec2 offsetValue;
        layout(location=8) in float depth;
        layout(location=10) in mat2 basis[2];
        layout(location=3) in vec4 unused;
        layout(location=1) out VertexData { flat uvec4 ids; vec2 axes[2]; } value;
        out gl_PerVertex { vec4 gl_Position; float gl_PointSize; float gl_ClipDistance[2]; };
        layout(std430,binding=4) buffer Observed { uvec4 observations[]; };
        void writeValues() {
            gl_Position = vec4(color.xy, depth, color.z + 1);
            gl_PointSize = 3.0;
            gl_ClipDistance[0] = depth + 2.0;
            gl_ClipDistance[1] = -depth;
            value.ids = uvec4(material, VERTEX_ID, gl_InstanceID, offsetValue.x);
            value.axes[0] = basis[0][0];
            value.axes[1] = basis[1][1] + vec2(gl_BaseInstance, gl_BaseVertex);
            int at = (gl_InstanceID * 16 + VERTEX_ID) * 5;
            observations[at] = floatBitsToUint(gl_Position);
            observations[at + 1] = value.ids;
            observations[at + 2] = floatBitsToUint(vec4(value.axes[0], value.axes[1]));
            observations[at + 3] = floatBitsToUint(vec4(gl_PointSize, gl_ClipDistance[0], gl_ClipDistance[1], 0));
            atomicAdd(observations[at + 4].x, 1u);
        }
        void main() {
            writeValues();
            if (gl_InstanceID != 0) return;
            gl_Position.x += 1.0;
            observations[VERTEX_ID * 5].x = floatBitsToUint(gl_Position.x);
        }
        """;
    private static final String GEOMETRY = """
        #version 460 core
        layout(points) in;
        layout(points, max_vertices=1) out;
        layout(location=1) in VertexData { flat uvec4 ids; vec2 axes[2]; } value[];
        in gl_PerVertex { vec4 gl_Position; float gl_PointSize; float gl_ClipDistance[2]; } gl_in[];
        void main() {
            gl_Position = gl_in[0].gl_Position + vec4(value[0].axes[0], value[0].ids.xy);
            EmitVertex();
        }
        """;
    private static final GeometryShaderCompiler.Bindings GS_BINDINGS = new GeometryShaderCompiler.Bindings(0, 0, 0, 1, 0, 2, 0, 3);
    private static final GeometryVertexCompiler.Bindings VS_BINDINGS = new GeometryVertexCompiler.Bindings(0, 0, 0, 1, 0, 2);
    private static final int INSTANCES = 45;
    private static final int MATERIAL_DIVISOR = 16;
    private static final int OBSERVED_BYTES = INSTANCES * 16 * 5 * 16;
    private static final int MATERIAL_OFFSET = 96;
    private static final int DEPTH_OFFSET = 160;

    @ParameterizedTest
    @ValueSource(strings = {"arrays", "indexed", "restart"})
    void computeRecordsMatchNativeGraphicsAcrossInstances(String draw) {
        boolean indexed = !draw.equals("arrays");
        boolean restart = draw.equals("restart");
        var plan = GeometryShaderCompiler.compile(VERTEX, GEOMETRY, GS_BINDINGS);
        int graphics = link(GL20.GL_VERTEX_SHADER, VERTEX);
        int offsetLocation = GL20.glGetAttribLocation(graphics, "offsetValue");
        var locations = Map.of("color", 2, "material", 4, "offsetValue", offsetLocation, "depth", 8, "basis", 10);
        String generated = GeometryVertexCompiler.compile(VERTEX, plan.inputRecord(), locations, VS_BINDINGS);
        compileSpirv(generated);
        int compute = link(GL43.GL_COMPUTE_SHADER, generated);
        int vao = GL30.glGenVertexArrays();
        int[] buffers = new int[5];
        GL15.glGenBuffers(buffers);
        try {
            GL30.glBindVertexArray(vao);
            ByteBuffer packed = BufferUtils.createByteBuffer(256);
            for (int i = 0; i < 8; i++) {
                packed.put(1 + 9*i, (byte)(17+i)).put(2 + 9*i, (byte)(-117+i)).put(3 + 9*i, (byte)(43+i));
                packed.putInt(MATERIAL_OFFSET + i*7, 0xff000011 + i);
                packed.putDouble(DEPTH_OFFSET + i*9, -1.7 + i * 0.19);
            }
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, buffers[1]);
            GL15.glBufferData(GL15.GL_ARRAY_BUFFER, packed, GL15.GL_STATIC_DRAW);
            GL20.glEnableVertexAttribArray(2);
            GL20.glVertexAttribPointer(2, 3, GL11.GL_UNSIGNED_BYTE, true, 9, 1L);
            GL20.glEnableVertexAttribArray(4);
            GL30.glVertexAttribIPointer(4, 1, GL11.GL_UNSIGNED_INT, 7, (long) MATERIAL_OFFSET);
            GL33.glVertexAttribDivisor(4, MATERIAL_DIVISOR);
            GL20.glEnableVertexAttribArray(8);
            GL20.glVertexAttribPointer(8, 1, GL11.GL_DOUBLE, false, 9, (long) DEPTH_OFFSET);
            GL30.glVertexAttribI2i(offsetLocation, 0x71234567, 11);
            for (int i = 10; i < 14; i++) GL20.glVertexAttrib2f(i, -0.5f * i, 0.25f * i);

            var indexBytes = BufferUtils.createByteBuffer(10);
            indexBytes.asShortBuffer().put(new short[]{6, 3, restart ? (short) -1 : 6, 6, 5});
            int first = 2;
            int baseVertex = indexed && !restart ? -1 : 0;
            int baseInstance = restart ? 0 : 2;
            int[] ids = indexed ? GeometryPrimitives.indexed(GL11.GL_POINTS, indexBytes.duplicate().order(indexBytes.order()),
                GL11.GL_UNSIGNED_SHORT, 5, baseVertex, restart, 65535).vertexIds() : null;
            int count = indexed ? ids.length : 3;
            GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, buffers[3]);
            GL15.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, indexBytes, GL15.GL_STATIC_DRAW);
            allocate(4, buffers[4], OBSERVED_BYTES);
            GL20.glUseProgram(graphics);
            GL11.glEnable(GL30.GL_RASTERIZER_DISCARD);
            if (indexed) {
                if (restart) {
                    GL11.glEnable(GL31.GL_PRIMITIVE_RESTART);
                    GL31.glPrimitiveRestartIndex(65535);
                }
                GL42.glDrawElementsInstancedBaseVertexBaseInstance(GL11.GL_POINTS, 5, GL11.GL_UNSIGNED_SHORT, 0L,
                    INSTANCES, baseVertex, baseInstance);
            } else {
                GL42.glDrawArraysInstancedBaseInstance(GL11.GL_POINTS, first, count, INSTANCES, baseInstance);
            }
            ByteBuffer nativeVS = read(buffers[4], OBSERVED_BYTES);
            allocate(4, buffers[4], OBSERVED_BYTES);
            int groupsX = 2;
            int groupsY = Math.ceilDiv(count * INSTANCES, groupsX * GeometryVertexCompiler.LOCAL_SIZE);
            var meta = new GeometryVertexCompiler.Metadata(BufferUtils.createByteBuffer(
                GeometryVertexCompiler.Metadata.byteSize(ids == null ? 0 : count)), count, INSTANCES, first, baseVertex,
                baseInstance, 0, groupsX, ids);
            meta.array(2, GL11.GL_UNSIGNED_BYTE, 3, true, false, 1, 9, 0);
            meta.array(4, GL11.GL_UNSIGNED_INT, 1, false, true, MATERIAL_OFFSET, 7, MATERIAL_DIVISOR);
            meta.array(8, GL11.GL_DOUBLE, 1, false, false, DEPTH_OFFSET, 9, 0);
            meta.constant(offsetLocation, 0x71234567, 11, 0, 1);
            for (int i = 10; i < 14; i++)
                meta.constant(i, Float.floatToRawIntBits(-0.5f * i), Float.floatToRawIntBits(0.25f * i), 0, Float.floatToRawIntBits(1));
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 0, buffers[0]);
            GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, meta.bytes(), GL15.GL_STATIC_DRAW);
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 1, buffers[1]);
            int recordBytes = count * INSTANCES * plan.inputRecord().stride();
            allocate(2, buffers[2], recordBytes);
            GL20.glUseProgram(compute);
            GL43.glDispatchCompute(groupsX, groupsY, 1);
            ByteBuffer records = read(buffers[2], recordBytes);
            ByteBuffer counts = read(buffers[4], OBSERVED_BYTES);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            for (int instance = 0; instance < INSTANCES; instance++) {
                for (int slot = 0; slot < count; slot++) {
                    int id = indexed ? ids[slot] : first + slot;
                    int reference = (instance * 16 + id) * 80;
                    assertTrue(nativeVS.getInt(reference + 64) > 0);
                    assertEquals(1, counts.getInt(reference + 64));
                    int record = (instance * count + slot) * plan.inputRecord().stride();
                    compare(plan.inputRecord(), "gl_Position", records, record, nativeVS, reference, 4);
                    compare(plan.inputRecord(), "value.ids", records, record, nativeVS, reference + 16, 4);
                    compare(plan.inputRecord(), "value.axes", records, record, nativeVS, reference + 32, 4);
                    compare(plan.inputRecord(), "gl_PointSize", records, record, nativeVS, reference + 48, 1);
                    compare(plan.inputRecord(), "gl_ClipDistance", records, record, nativeVS, reference + 52, 2);
                }
            }
        } finally {
            GL20.glUseProgram(0);
            GL11.glDisable(GL30.GL_RASTERIZER_DISCARD);
            GL11.glDisable(GL31.GL_PRIMITIVE_RESTART);
            GL15.glDeleteBuffers(buffers);
            GL30.glDeleteVertexArrays(vao);
            GL20.glDeleteProgram(graphics);
            GL20.glDeleteProgram(compute);
        }
    }

    @Test
    void preservesArbDrawParametersAndDoubleMatrixInputsInVulkan() {
        String source = """
            #version 460 core
            #extension GL_ARB_shader_draw_parameters : require
            layout(location=1) in dmat2x3 m;
            in double offsetValue;
            void main() {
                gl_Position = vec4(m[1] * offsetValue, gl_BaseInstanceARB + gl_BaseVertexARB + gl_DrawIDARB);
            }
            """;
        String gs = "#version 460 core\nlayout(points) in; layout(points,max_vertices=1) out;"
            + "void main(){gl_Position=gl_in[0].gl_Position; EmitVertex();}";
        var layout = GeometryShaderCompiler.compile(source, gs, GS_BINDINGS).inputRecord();
        compileSpirv(GeometryVertexCompiler.compile(source, layout, Map.of("m", 1, "offsetValue", 5), VS_BINDINGS));
    }

    private static void compare(RecordLayout layout, String field, ByteBuffer actual, int base, ByteBuffer expected, int offset, int words) {
        int member = layout.fields().stream().filter(f -> f.source().equals(field)).findFirst().orElseThrow().offset();
        for (int i = 0; i < words; i++) {
            assertEquals(expected.getInt(offset + i * 4), actual.getInt(base + member + i * 4), field + "[" + i + "]");
        }
    }

    private static void compileSpirv(String generated) {
        var result = SpirvCompiler.compile(generated, Shaderc.shaderc_compute_shader, "geometry vertex", SpirvCompiler.Options.vulkanForced460Core(), false);
        assertNotNull(result.spirv(), result::error);
        MemoryUtilities.memFree(result.spirv());
    }

    private static void allocate(int binding, int buffer, int size) {
        GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, binding, buffer);
        GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, BufferUtils.createByteBuffer(size), GL15.GL_DYNAMIC_DRAW);
    }

    private static ByteBuffer read(int buffer, int size) {
        GL42.glMemoryBarrier(GL42.GL_BUFFER_UPDATE_BARRIER_BIT);
        GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, buffer);
        ByteBuffer result = BufferUtils.createByteBuffer(size);
        GL15.glGetBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0, result);
        return result;
    }

    private static int link(int stage, String source) {
        int shader = GL20.glCreateShader(stage);
        try {
            GL20.glShaderSource(shader, source);
            GL20.glCompileShader(shader);
            assertEquals(GL11.GL_TRUE, GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS), () -> GL20.glGetShaderInfoLog(shader));
            int program = GL20.glCreateProgram();
            GL20.glAttachShader(program, shader);
            GL20.glLinkProgram(program);
            assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(program, GL20.GL_LINK_STATUS), () -> GL20.glGetProgramInfoLog(program));
            return program;
        } finally {
            GL20.glDeleteShader(shader);
        }
    }
}

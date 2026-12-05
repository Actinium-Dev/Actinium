package com.gtnewhorizons.angelica.sdlgpu.shader.geometry;

import com.gtnewhorizon.gtnhlib.client.renderer.ClientRenderThread;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackendCandidates;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMConfig;
import com.gtnewhorizons.angelica.sdlgpu.SDLGPUGate;
import com.gtnewhorizons.angelica.sdlgpu.SDLGPURenderBackend;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDLInit;
import top.outlands.foundation.boot.MainThreadExecutor;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

import static com.gtnewhorizons.angelica.sdlgpu.shader.geometry.GeometryShaderCompiler.*;
import static org.junit.jupiter.api.Assertions.*;

@Tag("sdl-gpu-device")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class NativeGeometryExpansionTest {
    private static final int TARGET = GL43.GL_SHADER_STORAGE_BUFFER;
    private final List<Integer> buffers = new ArrayList<>();
    private SDLGPURenderBackend backend;

    @BeforeAll
    void device() {
        MainThreadExecutor.init();
        assertTrue(SDLInit.SDL_InitSubSystem(SDLInit.SDL_INIT_VIDEO), SDLError::SDL_GetError);
        assertTrue(SDLGPUGate.device().createDevice(), SDLError::SDL_GetError);
        ClientRenderThread.bind(Thread.currentThread());
        GLSMConfig.sdlGpuPresenterThread = false;
        backend = new SDLGPURenderBackend() {
            @Override public boolean isAvailable() { return true; }
        };
        RenderBackendCandidates.register(() -> backend);
        assertSame(backend, BackendManager.RENDER_BACKEND);
        backend.onPostWindowCreate(0);
        backend.init();
        backend.onFrameBegin();
    }

    @AfterAll
    void close() {
        if (backend != null) {
            for (int buffer : buffers) backend.deleteBuffers(buffer);
            backend.onFrameEnd();
            backend.shutdown();
        }
        ClientRenderThread.bind(null);
        SDLInit.SDL_QuitSubSystem(SDLInit.SDL_INIT_VIDEO);
    }

    private int storage(int binding, ByteBuffer bytes) {
        int buffer = backend.genBuffers();
        buffers.add(buffer);
        backend.bindBuffer(TARGET, buffer);
        backend.bufferData(TARGET, bytes, GL15.GL_DYNAMIC_DRAW);
        backend.bindBufferBase(TARGET, binding, buffer);
        return buffer;
    }

    private ByteBuffer read(int buffer, int size) {
        var result = BufferUtils.createByteBuffer(size);
        backend.bindBuffer(TARGET, buffer);
        backend.getBufferSubData(TARGET, 0, result);
        return result.rewind();
    }

    private void uniform(int program, String name, int value) {
        int location = backend.getUniformLocation(program, name);
        assertTrue(location >= 0, name);
        backend.uniform1i(location, value);
    }

    private static int offset(RecordLayout record, String name) {
        return record.fields().stream().filter(f -> f.source().equals(name)).findFirst().orElseThrow().offset();
    }

    private int program(Plan plan) {
        int shader = backend.createShader(GL43.GL_COMPUTE_SHADER);
        int program = backend.createProgram();
        try {
            backend.shaderSource(shader, plan.computeSource());
            backend.compileShader(shader);
            assertEquals(1, backend.getShaderi(shader, GL20.GL_COMPILE_STATUS), () -> backend.getShaderInfoLog(shader, 4096));
            backend.attachShader(program, shader);
            backend.linkProgram(program);
            assertEquals(1, backend.getProgrami(program, GL20.GL_LINK_STATUS), () -> backend.getProgramInfoLog(program, 4096));
            backend.useProgram(program);
            return program;
        } finally {
            backend.deleteShader(shader);
        }
    }

    @Test
    void primitiveIdContinuesPastTheWorkgroupLimit() {
        int limit = 65535;
        int count = limit + 2;
        Plan plan = GeometryShaderCompiler.compile("#version 460\nvoid main(){}", """
            #version 460
            layout(points) in;
            layout(points,max_vertices=1) out;
            flat out int inputID;
            void main() { gl_Position = gl_in[0].gl_Position; inputID = gl_PrimitiveIDIn; EmitVertex(); }
            """, new Bindings(0, 0, 0, 1, 1, 2, 0, 0));
        int program = program(plan);
        try {
            storage(0, BufferUtils.createByteBuffer(plan.inputRecord().stride()));
            storage(1, BufferUtils.createByteBuffer(count * Integer.BYTES));
            int size = count * plan.outputRecord().stride();
            int output = storage(2, BufferUtils.createByteBuffer(size));
            uniform(program, plan.primitiveCountUniform(), count);
            uniform(program, plan.instanceBaseUniform(), 0);
            uniform(program, plan.primitiveBaseUniform(), 0);
            backend.dispatchCompute(limit, 1, 1);
            uniform(program, plan.primitiveBaseUniform(), limit);
            backend.dispatchCompute(count - limit, 1, 1);
            backend.memoryBarrier(GL42.GL_ALL_BARRIER_BITS);
            var data = read(output, size);
            int field = offset(plan.outputRecord(), "inputID");
            int valid = offset(plan.outputRecord(), "$valid");
            for (int i = 0; i < count; i++) {
                int address = i * plan.outputRecord().stride();
                assertEquals(1, data.getInt(address + valid));
                assertEquals(i, data.getInt(address + field));
            }
        } finally {
            backend.useProgram(0);
            backend.deleteProgram(program);
        }
    }

    @Test
    void sharedCornersSeparateStripsChunkOriginsAndSideEffects() {
        Plan plan = GeometryShaderCompiler.compile("#version 460\nout int id; void main(){}", """
            #version 460
            layout(triangles, invocations=2) in;
            layout(triangle_strip,max_vertices=8) out;
            flat in int id[];
            out float material;
            flat out float ordinal;
            layout(std430,binding=3) buffer Counters { uint calls[]; };
            layout(r32i,binding=0) writeonly uniform iimage2D marks;
            void emit(int corner,int n,int base) {
                ordinal = float(n);
                gl_Position = gl_in[corner].gl_Position;
                material = base + n;
                EmitVertex();
            }
            void main(){
                int x = (id[0]/4)*2+gl_PrimitiveIDIn;
                int base = 100*id[0] + 10*gl_InvocationID;
                atomicAdd(calls[x*2+gl_InvocationID], 1u);
                imageStore(marks, ivec2(x,gl_InvocationID), ivec4(base+1));
                for (int n=0;n<4;n++) emit(n%3,n,base);
                EndPrimitive();
                if (gl_PrimitiveIDIn==1) return;
                for (int n=0;n<3;n++) emit(n,n+4,base);
            }
            """, """
            #version 460
            flat in float material;
            in float ordinal;
            out vec4 color;
            void main() { color = vec4(material, ordinal, 0, 1); }
            """, new Bindings(0, 0, 0, 1, 1, 2, 0, 0));
        int program = program(plan);
        int image = backend.genTextures();
        try {
            var inputs = BufferUtils.createByteBuffer(8 * plan.inputRecord().stride());
            for (int i=0; i<8; i++) {
                int base = i * plan.inputRecord().stride();
                inputs.putFloat(base + offset(plan.inputRecord(), "gl_Position"), i);
                inputs.putInt(base + offset(plan.inputRecord(), "id"), i);
            }
            storage(0, inputs);
            int[] corners = {0,1,2, 2,1,3, 4,5,6, 6,5,7};
            var indices = BufferUtils.createByteBuffer(4 * corners.length);
            indices.asIntBuffer().put(corners);
            storage(1, indices);
            int outputSize = 8 * plan.slotsPerPrimitive() * plan.outputRecord().stride();
            var initial = BufferUtils.createByteBuffer(outputSize);
            for (int i=0; i<outputSize; i+=4) initial.putInt(i, -1);
            int output = storage(2, initial);
            int counters = storage(3, BufferUtils.createByteBuffer(32));
            backend.bindTexture(GL11.GL_TEXTURE_2D, image);
            backend.texStorage2D(GL11.GL_TEXTURE_2D, 1, GL30.GL_R32I, 4, 2);
            backend.bindImageTexture(0, image, 0, false, 0, GL15.GL_WRITE_ONLY, GL30.GL_R32I);
            uniform(program, plan.primitiveCountUniform(), 2);
            for (int first=0; first<=1; first++) {
                uniform(program, plan.firstProvokingUniform(), first);
                for (int instance=1; instance>=0; instance--) {
                    uniform(program, plan.instanceBaseUniform(), instance);
                    for (int primitive=1; primitive>=0; primitive--) {
                        uniform(program, plan.primitiveBaseUniform(), primitive);
                        backend.dispatchCompute(1,1,2);
                    }
                }
                backend.memoryBarrier(GL42.GL_ALL_BARRIER_BITS);
                var records = read(output, outputSize);
                var counts = read(counters, 32).asIntBuffer();
                var marks = BufferUtils.createIntBuffer(8);
                backend.getTexImage(GL11.GL_TEXTURE_2D, 0, GL30.GL_RED_INTEGER, GL11.GL_INT, marks);
                int[] ordinal = {0,1,2, 2,1,3, 4,5,6};
                for (int group=0; group<8; group++) {
                    int primitive = group/2;
                    int base = 100*corners[3*primitive] + 10*(group%2);
                    assertEquals(first+1, counts.get(group), "atomic count for " + group);
                    assertEquals(base+1, marks.get(primitive+(group%2)*4), "image value for " + group);
                    for (int slot=0; slot<plan.slotsPerPrimitive(); slot++) {
                        int pos = (group*plan.slotsPerPrimitive()+slot)*plan.outputRecord().stride();
                        boolean live = slot < (primitive%2==0 ? 9 : 6);
                        assertEquals(live ? 1 : 0, records.getInt(pos + offset(plan.outputRecord(), "$valid")));
                        if (!live) continue;
                        int provoking = switch (slot/3) {
                            case 0 -> first==1 ? 0 : 2;
                            case 1 -> first==1 ? 1 : 3;
                            default -> first==1 ? 4 : 6;
                        };
                        assertEquals(base+provoking, records.getFloat(pos + offset(plan.outputRecord(), "material")));
                        assertEquals(ordinal[slot], records.getFloat(pos + offset(plan.outputRecord(), "ordinal")));
                        int corner = slot>=6 ? slot-6 : ordinal[slot]%3;
                        assertEquals(corners[3*primitive+corner], records.getFloat(pos + offset(plan.outputRecord(), "gl_Position")));
                    }
                }
            }
        } finally {
            backend.useProgram(0);
            backend.deleteTextures(image);
            backend.deleteProgram(program);
        }
    }
}

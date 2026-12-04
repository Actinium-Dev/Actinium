package com.gtnewhorizons.angelica.sdlgpu.shader.geometry;

import com.gtnewhorizon.gtnhlib.client.renderer.ClientRenderThread;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackendCandidates;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMConfig;
import com.gtnewhorizons.angelica.sdlgpu.SDLGPUGate;
import com.gtnewhorizons.angelica.sdlgpu.SDLGPURenderBackend;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL41;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDLInit;
import top.outlands.foundation.boot.MainThreadExecutor;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.*;

@Tag("sdl-gpu-device")
class GeometryVertexInputsSDLTest {
    @Test
    void dispatchedGeometryReadsOriginalVaoStreamsAndCurrentValues() {
        MainThreadExecutor.init();
        assertTrue(SDLInit.SDL_InitSubSystem(SDLInit.SDL_INIT_VIDEO), SDLError::SDL_GetError);
        assertTrue(SDLGPUGate.device().createDevice(), SDLError::SDL_GetError);
        ClientRenderThread.bind(Thread.currentThread());
        GLSMConfig.sdlGpuPresenterThread = false;
        var gpu = new SDLGPURenderBackend() {
            @Override public boolean isAvailable() { return true; }
        };
        RenderBackendCandidates.register(() -> gpu);
        assertSame(gpu, BackendManager.RENDER_BACKEND);
        gpu.onPostWindowCreate(0);
        gpu.init();
        gpu.onFrameBegin();
        int program = gpu.createProgram();
        int vertices = gpu.genBuffers();
        int instances = gpu.genBuffers();
        int elements = gpu.genBuffers();
        int indirect = gpu.genBuffers();
        int result = gpu.genBuffers();
        try {
            attach(gpu, program, GL20.GL_VERTEX_SHADER, """
                layout(location=1) in float depth;
                layout(location=4) in uint material;
                layout(location=5) in vec2 adjustment;
                layout(location=6) in float weight;
                flat out uvec4 value;
                void main() {
                    gl_Position = vec4(adjustment.x + gl_BaseInstance, adjustment.y + gl_BaseVertex, depth, weight);
                    value = uvec4(gl_VertexID, gl_InstanceID, material, gl_DrawID);
                }
                """);
            attach(gpu, program, GL32.GL_GEOMETRY_SHADER, """
                layout(points) in;
                layout(points, max_vertices=1) out;
                flat in uvec4 value[];
                layout(std430,binding=0) buffer Report { uvec4 rows[]; };
                void main() {
                    uint row = (value[0].y * 3u + uint(gl_PrimitiveIDIn)) * 2u;
                    rows[row] = value[0];
                    rows[row+1u] = floatBitsToUint(gl_in[0].gl_Position);
                    gl_Position = gl_in[0].gl_Position;
                    EmitVertex();
                }
                """);
            attach(gpu, program, GL20.GL_FRAGMENT_SHADER, "out vec4 c; void main() { c=vec4(1); }");
            gpu.linkProgram(program);
            assertEquals(1, gpu.getProgrami(program, GL20.GL_LINK_STATUS), () -> gpu.getProgramInfoLog(program, 8192));
            gpu.useProgram(program);
            int first = 3, count = 3, instanceCount = 23;
            var depths = BufferUtils.createByteBuffer(8 * 11);
            for (int i = 0; i < 8; i++) {
                depths.putFloat(i * 11 + 3, -3.25f + i);
                depths.putInt(i * 11 + 7, i * 65536 + 32768);
            }
            gpu.bindBuffer(GL15.GL_ARRAY_BUFFER, vertices);
            gpu.bufferData(GL15.GL_ARRAY_BUFFER, depths, GL15.GL_STATIC_DRAW);
            gpu.vertexAttribPointer(1, 1, GL11.GL_FLOAT, false, 11, 3L);
            gpu.enableVertexAttribArray(1);
            gpu.vertexAttribPointer(6, 1, GL41.GL_FIXED, false, 11, 7L);
            gpu.enableVertexAttribArray(6);
            var materials = BufferUtils.createByteBuffer(instanceCount * 7);
            for (int i = 0; i < instanceCount; i++) materials.putInt(i * 7 + 1, 0xfb000011 + i);
            gpu.bindBuffer(GL15.GL_ARRAY_BUFFER, instances);
            gpu.bufferData(GL15.GL_ARRAY_BUFFER, materials, GL15.GL_STATIC_DRAW);
            gpu.vertexAttribIPointer(4, 1, GL11.GL_UNSIGNED_INT, 7, 1L);
            gpu.vertexAttribDivisor(4, 2);
            gpu.enableVertexAttribArray(4);
            gpu.vertexAttrib2f(5, 2.75f, -5.5f);
            int size = count * instanceCount * 32;
            var values = BufferUtils.createByteBuffer(size);
            gpu.bindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, result);
            gpu.bufferData(GL43.GL_SHADER_STORAGE_BUFFER, values, GL15.GL_DYNAMIC_DRAW);
            gpu.bindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 0, result);
            gpu.enable(GL30.GL_RASTERIZER_DISCARD);
            gpu.drawArraysInstanced(GL11.GL_POINTS, first, count, instanceCount);
            check(gpu, values, new int[]{3, 4, 5}, instanceCount, 0, 0, 0, 2);

            var indices = BufferUtils.createByteBuffer(12);
            indices.asShortBuffer().put(new short[]{0, 6, 4, -1, 6});
            gpu.bindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, elements);
            gpu.bufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, indices, GL15.GL_STATIC_DRAW);
            gpu.enable(GL43.GL_PRIMITIVE_RESTART_FIXED_INDEX);
            var commands = BufferUtils.createByteBuffer(40);
            // The empty first command keeps the real draw's gl_DrawID nonzero.
            commands.asIntBuffer().position(5).put(new int[]{4, instanceCount, 1, -1, 2});
            gpu.bindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, indirect);
            gpu.bufferData(GL40.GL_DRAW_INDIRECT_BUFFER, commands, GL15.GL_STATIC_DRAW);
            int largeDivisor = 0x10002;
            gpu.vertexAttribDivisor(4, largeDivisor);
            gpu.vertexAttribBinding(4, 1);
            gpu.vertexAttribDivisor(4, largeDivisor);
            gpu.multiDrawElementsIndirect(GL11.GL_POINTS, GL11.GL_UNSIGNED_SHORT, 0, 2, 0);
            check(gpu, values, new int[]{5, 3, 5}, instanceCount, -1, 2, 1, largeDivisor);
        } finally {
            gpu.useProgram(0);
            gpu.deleteProgram(program);
            gpu.deleteBuffers(vertices);
            gpu.deleteBuffers(instances);
            gpu.deleteBuffers(elements);
            gpu.deleteBuffers(indirect);
            gpu.deleteBuffers(result);
            gpu.onFrameEnd();
            gpu.shutdown();
            ClientRenderThread.bind(null);
            SDLInit.SDL_QuitSubSystem(SDLInit.SDL_INIT_VIDEO);
        }
    }

    private static void check(SDLGPURenderBackend gpu, ByteBuffer values, int[] ids, int instances,
                              int baseVertex, int baseInstance, int drawId, int divisor) {
        gpu.memoryBarrier(GL42.GL_ALL_BARRIER_BITS);
        gpu.getBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0, values.clear());
        for (int i = 0; i < instances; i++) {
            for (int v = 0; v < ids.length; v++) {
                int row = (i * ids.length + v) * 32;
                assertEquals(ids[v], values.getInt(row), "vertex ID");
                assertEquals(i, values.getInt(row + 4), "instance ID");
                assertEquals(0xfb000011 + baseInstance + i / divisor, values.getInt(row + 8), "instance material");
                assertEquals(drawId, values.getInt(row + 12), "draw ID");
                assertEquals(2.75f + baseInstance, values.getFloat(row + 16));
                assertEquals(-5.5f + baseVertex, values.getFloat(row + 20));
                assertEquals(-3.25f + ids[v], values.getFloat(row + 24));
                assertEquals(0.5f + ids[v], values.getFloat(row + 28));
            }
        }
    }

    private static void attach(SDLGPURenderBackend gpu, int program, int stage, String source) {
        int shader = gpu.createShader(stage);
        try {
            gpu.shaderSource(shader, "#version 460 core\n" + source);
            gpu.compileShader(shader);
            assertEquals(1, gpu.getShaderi(shader, GL20.GL_COMPILE_STATUS), () -> gpu.getShaderInfoLog(shader, 8192));
            gpu.attachShader(program, shader);
        } finally {
            gpu.deleteShader(shader);
        }
    }
}

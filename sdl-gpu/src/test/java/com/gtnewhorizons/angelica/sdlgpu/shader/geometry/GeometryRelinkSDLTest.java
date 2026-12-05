package com.gtnewhorizons.angelica.sdlgpu.shader.geometry;

import com.gtnewhorizon.gtnhlib.client.renderer.ClientRenderThread;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackendCandidates;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMConfig;
import com.gtnewhorizons.angelica.sdlgpu.SDLGPUGate;
import com.gtnewhorizons.angelica.sdlgpu.SDLGPURenderBackend;
import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDLInit;
import top.outlands.foundation.boot.MainThreadExecutor;

import static org.junit.jupiter.api.Assertions.*;

@Tag("sdl-gpu-device")
class GeometryRelinkSDLTest {
    private static final String GEOMETRY = """
        #version 460 core
        layout(points) in;
        layout(points, max_vertices=1) out;
        layout(std430,binding=0) buffer Result { int count; };
        uniform int increment;
        void main(){ atomicAdd(count, increment * %d); gl_Position=gl_in[0].gl_Position; EmitVertex(); }
        """;

    @Test
    void releasesEachGenerationWhenItsLastContextUnbinds() {
        assertTrue(SDLInit.SDL_InitSubSystem(SDLInit.SDL_INIT_VIDEO), SDLError::SDL_GetError);
        var device = new Device();
        try {
            assertTrue(device.createDevice(), SDLError::SDL_GetError);
            var shaders = new ShaderManager(device);
            var first = new ContextState();
            var second = new ContextState();
            try {
                int id = shaders.createProgram();
                String[] sources = {"#version 460 core\nvoid main(){gl_Position=vec4(0,0,0,1);}",
                    GEOMETRY.formatted(1), "#version 460 core\nout vec4 c;void main(){c=vec4(1);}"};
                int[] stages = {GL20.GL_VERTEX_SHADER, GL32.GL_GEOMETRY_SHADER, GL20.GL_FRAGMENT_SHADER};
                int[] attached = new int[stages.length];
                for (int i = 0; i < stages.length; i++) {
                    int shader = attached[i] = shaders.createShader(stages[i]);
                    shaders.shaderSource(shader, sources[i]);
                    shaders.compileShader(shader);
                    assertTrue(shaders.isCompiled(shader), () -> shaders.getShaderInfoLog(shader));
                    shaders.attachShader(id, shader);
                    shaders.deleteShader(shader);
                }
                shaders.linkProgram(id);
                assertTrue(shaders.changeCurrentProgram(first, id));
                assertTrue(shaders.changeCurrentProgram(second, id));
                var old = first.boundProgramObj.geometry;
                shaders.deleteProgram(id);
                shaders.linkProgram(id);
                assertTrue(shaders.changeCurrentProgram(first, id));
                var replacement = first.boundProgramObj.geometry;
                assertNotSame(old, replacement);
                assertSame(old, second.boundProgramObj.geometry);

                shaders.changeCurrentProgram(second, 0);
                assertChildren(shaders, old, false);
                assertChildren(shaders, replacement, true);
                assertTrue(shaders.isProgram(id));
                for (int shader : attached) assertTrue(shaders.isShader(shader));
                shaders.changeCurrentProgram(first, 0);
                assertChildren(shaders, replacement, false);
                assertFalse(shaders.isProgram(id));
                for (int shader : attached) assertFalse(shaders.isShader(shader));
            } finally {
                shaders.changeCurrentProgram(first, 0);
                shaders.changeCurrentProgram(second, 0);
                shaders.shutdown();
            }
        } finally {
            device.destroyDevice();
            SDLInit.SDL_QuitSubSystem(SDLInit.SDL_INIT_VIDEO);
        }
    }

    private static void assertChildren(ShaderManager shaders, GeometryProgram executable, boolean present) {
        assertEquals(present, shaders.isProgram(executable.vertexComputeProgram()));
        assertEquals(present, shaders.isProgram(executable.computeProgram()));
        assertEquals(present, shaders.isProgram(executable.rasterProgram()));
    }

    @Test
    void failedRelinksKeepTheInstalledExecutableUntilReplacementOrUnbind() {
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
        int buffer = gpu.genBuffers();
        try {
            int vs = attach(gpu, program, GL20.GL_VERTEX_SHADER, "#version 460 core\nvoid main(){gl_Position=vec4(0,0,0,1);}");
            int gs = attach(gpu, program, GL32.GL_GEOMETRY_SHADER, GEOMETRY.formatted(1));
            attach(gpu, program, GL20.GL_FRAGMENT_SHADER, "#version 460 core\nout vec4 c;void main(){c=vec4(1);}");
            gpu.linkProgram(program);
            assertEquals(GL11.GL_TRUE, gpu.getProgrami(program, GL20.GL_LINK_STATUS), () -> gpu.getProgramInfoLog(program, 2048));
            gpu.useProgram(program);
            int location = gpu.getUniformLocation(program, "increment");
            assertTrue(location >= 0);
            gpu.uniform1i(location, 2);
            gpu.bindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, buffer);
            gpu.bufferData(GL43.GL_SHADER_STORAGE_BUFFER, BufferUtils.createByteBuffer(16), GL15.GL_DYNAMIC_DRAW);
            gpu.bindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 0, buffer);
            gpu.enable(GL30.GL_RASTERIZER_DISCARD);
            assertEquals(2, drawAndRead(gpu));

            gpu.shaderSource(gs, "#version 460 core\nlayout(points) in; syntax_error");
            gpu.compileShader(gs);
            assertEquals(GL11.GL_FALSE, gpu.getShaderi(gs, GL20.GL_COMPILE_STATUS));
            assertFailedRelink(gpu, program);
            assertEquals(4, drawAndRead(gpu));

            // The stage compilers accept both declarations; linking must reject their different uniform types.
            String mismatch = GEOMETRY.formatted(1).replace("uniform int increment;", "uniform vec2 increment;")
                .replace("increment * 1", "int(increment.x)");
            compile(gpu, vs, """
                #version 460 core
                uniform int increment;
                void main(){gl_Position=vec4(increment,0,0,1);}
                """);
            compile(gpu, gs, mismatch);
            assertFailedRelink(gpu, program);
            gpu.uniform1i(location, 3);
            assertEquals(7, drawAndRead(gpu));

            compile(gpu, gs, GEOMETRY.formatted(2));
            gpu.linkProgram(program);
            assertEquals(GL11.GL_TRUE, gpu.getProgrami(program, GL20.GL_LINK_STATUS), () -> gpu.getProgramInfoLog(program, 2048));
            assertEquals(7, drawAndRead(gpu));
            gpu.uniform1i(gpu.getUniformLocation(program, "increment"), 4);
            assertEquals(15, drawAndRead(gpu));

            gpu.detachShader(program, vs);
            assertFailedRelink(gpu, program);
            assertEquals(23, drawAndRead(gpu));
            gpu.useProgram(0);
            gpu.useProgram(program);
            assertEquals(0, gpu.getInteger(GL20.GL_CURRENT_PROGRAM));
            assertEquals(GL11.GL_INVALID_OPERATION, gpu.getError());
            assertEquals(GL11.GL_NO_ERROR, gpu.getError());
        } finally {
            gpu.useProgram(0);
            gpu.deleteProgram(program);
            gpu.deleteBuffers(buffer);
            gpu.onFrameEnd();
            gpu.shutdown();
            ClientRenderThread.bind(null);
            SDLInit.SDL_QuitSubSystem(SDLInit.SDL_INIT_VIDEO);
        }
    }

    private static void assertFailedRelink(SDLGPURenderBackend gpu, int program) {
        gpu.linkProgram(program);
        assertEquals(GL11.GL_FALSE, gpu.getProgrami(program, GL20.GL_LINK_STATUS));
        assertFalse(gpu.getProgramInfoLog(program, 2048).isBlank());
        assertEquals(program, gpu.getInteger(GL20.GL_CURRENT_PROGRAM));
    }

    private static int drawAndRead(SDLGPURenderBackend gpu) {
        gpu.drawArrays(GL11.GL_POINTS, 0, 1);
        gpu.memoryBarrier(GL42.GL_ALL_BARRIER_BITS);
        var value = BufferUtils.createByteBuffer(Integer.BYTES);
        gpu.getBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0, value);
        return value.getInt(0);
    }

    private static int attach(SDLGPURenderBackend gpu, int program, int type, String source) {
        int shader = gpu.createShader(type);
        try {
            compile(gpu, shader, source);
            gpu.attachShader(program, shader);
            return shader;
        } finally {
            gpu.deleteShader(shader);
        }
    }

    private static void compile(SDLGPURenderBackend gpu, int shader, String source) {
        gpu.shaderSource(shader, source);
        gpu.compileShader(shader);
        assertEquals(GL11.GL_TRUE, gpu.getShaderi(shader, GL20.GL_COMPILE_STATUS), () -> gpu.getShaderInfoLog(shader, 2048));
    }
}

package com.gtnewhorizons.angelica.sdlgpu;

import com.gtnewhorizon.gtnhlib.client.renderer.ClientRenderThread;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackendCandidates;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMConfig;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.TestInstance;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL43;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDLInit;
import top.outlands.foundation.boot.MainThreadExecutor;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("sdl-gpu-device")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
abstract class MipSamplingFixture {
    SDLGPURenderBackend backend;
    private final List<Integer> textures = new ArrayList<>();
    private final List<Integer> programs = new ArrayList<>();
    private int fbo, vao, vbo;

    @BeforeAll
    void startDevice() {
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
    }

    @AfterAll
    void stopDevice() {
        try {
            if (backend != null) backend.shutdown();
        } finally {
            ClientRenderThread.bind(null);
            SDLInit.SDL_QuitSubSystem(SDLInit.SDL_INIT_VIDEO);
        }
    }

    @BeforeEach
    void beginFrame() {
        backend.onFrameBegin();
        fbo = backend.genFramebuffers();
        backend.bindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
        vao = backend.genVertexArrays();
        backend.bindVertexArray(vao);
        vbo = backend.genBuffers();
        backend.bindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
        backend.bufferData(GL15.GL_ARRAY_BUFFER, new float[]{-1,-1, 3,-1, -1,3}, GL15.GL_STATIC_DRAW);
        backend.enableVertexAttribArray(0);
        backend.vertexAttribPointer(0, 2, GL11.GL_FLOAT, false, 8, 0);
        backend.viewport(0, 0, 2, 1);
    }

    @AfterEach
    void endFrame() {
        backend.useProgram(0);
        backend.bindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        backend.onFrameEnd();
        backend.deleteFramebuffers(fbo);
        backend.deleteBuffers(vbo);
        backend.deleteVertexArrays(vao);
        textures.forEach(backend::deleteTextures);
        textures.clear();
        programs.forEach(backend::deleteProgram);
        programs.clear();
    }

    private int texture(int target) {
        int id = backend.genTextures();
        textures.add(id);
        backend.bindTexture(target, id);
        backend.texParameteri(target, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST_MIPMAP_NEAREST);
        backend.texParameteri(target, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        return id;
    }

    private void attach(int program, int stage, String source) {
        int shader = backend.createShader(stage);
        backend.shaderSource(shader, source);
        backend.compileShader(shader);
        assertEquals(GL11.GL_TRUE, backend.getShaderi(shader, GL20.GL_COMPILE_STATUS), () -> backend.getShaderInfoLog(shader, 4096));
        backend.attachShader(program, shader);
        backend.deleteShader(shader);
    }

    private void use(int program) {
        programs.add(program);
        backend.linkProgram(program);
        assertEquals(GL11.GL_TRUE, backend.getProgrami(program, GL20.GL_LINK_STATUS), () -> backend.getProgramInfoLog(program, 4096));
        backend.useProgram(program);
    }

    static final int TARGET = GL11.GL_TEXTURE_2D;
    enum Stage { VERTEX, FRAGMENT, COMPUTE }

    int sampledProgram(Stage stage, String declaration, String expression) {
        String sample = declaration + "\nvec4 readSamples() { return " + expression + "; }\n";
        int program = backend.createProgram();
        if (stage == Stage.COMPUTE) {
            attach(program, GL43.GL_COMPUTE_SHADER, "#version 430 core\nlayout(local_size_x=1) in;\n"
                + "layout(std430,binding=0) buffer Result { vec4 result; };\n" + sample + "void main() { result=readSamples(); }");
        } else {
            attach(program, GL20.GL_VERTEX_SHADER, "#version 430 core\nlayout(location=0) in vec2 position;\n"
                + (stage == Stage.VERTEX ? "flat out vec4 payload;\n" + sample : "")
                + "void main(){gl_Position=vec4(position,0,1);" + (stage == Stage.VERTEX ? "payload=readSamples();" : "") + "}");
            attach(program, GL20.GL_FRAGMENT_SHADER, "#version 430 core\nlayout(location=0) out vec4 color;\n"
                + (stage == Stage.VERTEX ? "flat in vec4 payload; void main(){color=payload;}"
                    : sample + "void main(){color=readSamples();}"));
        }
        use(program);
        return program;
    }

    void assertSample(Stage stage, float... expected) {
        ByteBuffer bytes = BufferUtils.createByteBuffer(16);
        if (stage == Stage.COMPUTE) {
            int buffer = backend.genBuffers();
            try {
                backend.bindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, buffer);
                backend.bufferData(GL43.GL_SHADER_STORAGE_BUFFER, 16L, GL15.GL_DYNAMIC_DRAW);
                backend.bindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 0, buffer);
                backend.dispatchCompute(1, 1, 1);
                backend.getBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0, bytes);
            } finally {
                backend.deleteBuffers(buffer);
            }
        } else {
            backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
            backend.readPixels(0, 0, 1, 1, GL11.GL_RGBA, GL11.GL_FLOAT, bytes);
        }
        for (int i = 0; i < expected.length; i++) assertEquals(expected[i], bytes.getFloat(i * 4), 1e-6f, stage + " channel " + i);
    }

    int images(int format) {
        backend.activeTexture(GL13.GL_TEXTURE0);
        int id = texture(TARGET);
        backend.texStorage2D(TARGET, 4, format, 8, 8);
        float[] values = {.875f, .125f, .625f, .375f};
        int[] stencil = {225, 133, 109, 31};
        boolean depth = format != GL30.GL_R32F;
        int attachment = depth ? GL30.GL_DEPTH_STENCIL_ATTACHMENT : GL30.GL_COLOR_ATTACHMENT0;
        backend.drawBuffers(depth ? GL11.GL_NONE : GL30.GL_COLOR_ATTACHMENT0);
        for (int level = 0; level < values.length; level++) {
            backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, attachment, TARGET, id, level);
            if (depth) {
                backend.clearDepth(values[level]);
                backend.clearStencil(stencil[level]);
                backend.clear(GL11.GL_DEPTH_BUFFER_BIT | GL11.GL_STENCIL_BUFFER_BIT);
            } else {
                int width = 8 >> level;
                var valuesAtLevel = BufferUtils.createByteBuffer(width * width * Float.BYTES);
                for (int i = 0; i < width * width; i++) valuesAtLevel.putFloat(values[level]);
                backend.textureSubImage2D(id, level, 0, 0, width, width, GL11.GL_RED, GL11.GL_FLOAT, valuesAtLevel.flip());
            }
        }
        backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, attachment, TARGET, 0, 0);
        backend.drawBuffers(GL30.GL_COLOR_ATTACHMENT0);
        int target = texture(TARGET);
        backend.texStorage2D(TARGET, 1, GL30.GL_RGBA32F, 2, 1);
        backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, TARGET, target, 0);
        backend.bindTexture(TARGET, id);
        return id;
    }

    void assertMipRange(Stage stage, String samplerType, float base, float last, float physicalZero) {
        int sampler = backend.genSamplers();
        try {
            backend.samplerParameteri(sampler, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST_MIPMAP_NEAREST);
            backend.samplerParameteri(sampler, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            backend.bindSampler(0, sampler);
            backend.texParameteri(TARGET, GL12.GL_TEXTURE_BASE_LEVEL, 1);
            backend.texParameteri(TARGET, GL12.GL_TEXTURE_MAX_LEVEL, 2);
            int program = sampledProgram(stage, "uniform " + samplerType + " src;",
                "vec4(textureLod(src,vec2(.5),0).r,textureLod(src,vec2(.5),6).r,texelFetch(src,ivec2(0),1).r,textureSize(src,0).x)");
            backend.uniform1i(backend.getUniformLocation(program, "src"), 0);
            assertSample(stage, base, last, last, 4);
            backend.texParameterf(TARGET, GL12.GL_TEXTURE_BASE_LEVEL, 0);
            backend.texParameterf(TARGET, GL12.GL_TEXTURE_MAX_LEVEL, 1);
            assertSample(stage, physicalZero, base, base, 8);
        } finally {
            backend.bindSampler(0, 0);
            backend.deleteSamplers(sampler);
        }
    }
}

package com.gtnewhorizons.angelica.sdlgpu;

import com.gtnewhorizon.gtnhlib.client.renderer.ClientRenderThread;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackendCandidates;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMConfig;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL43;
import org.lwjgl.sdl.SDLHints;
import org.lwjgl.sdl.SDLInit;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

@Tag("sdl-gpu-device")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class NativeDepthMipmapTest {
    private static final int TARGET = GL11.GL_TEXTURE_2D;
    private final SDLGPURenderBackend backend = new SDLGPURenderBackend() {
        @Override public boolean isAvailable() { return true; }
    };

    @BeforeAll
    void openDevice() {
        SDLHints.SDL_SetHintWithPriority(SDLHints.SDL_HINT_ASSERT, "abort", SDLHints.SDL_HINT_OVERRIDE);
        SdlTestDevice.create();
        ClientRenderThread.bind(Thread.currentThread());
        GLSMConfig.sdlGpuPresenterThread = false;
        RenderBackendCandidates.register(() -> backend);
        assertSame(backend, BackendManager.RENDER_BACKEND);
        backend.onPostWindowCreate(0);
        backend.init();
    }

    @AfterAll
    void closeDevice() {
        backend.shutdown();
        ClientRenderThread.bind(null);
        SDLInit.SDL_QuitSubSystem(SDLInit.SDL_INIT_VIDEO);
    }

    @ParameterizedTest
    @ValueSource(ints = {GL14.GL_DEPTH_COMPONENT16, GL14.GL_DEPTH_COMPONENT24, GL30.GL_DEPTH_COMPONENT32F})
    void clearsDepthFromFloatAndUnsignedShortWithoutConsumingThePixel(int internalFormat) {
        backend.onFrameBegin();
        int texture = backend.createTextures(TARGET);
        try {
            backend.textureStorage2D(texture, 1, internalFormat, 3, 1);
            var data = BufferUtils.createByteBuffer(12).putFloat(4, 1f / 3f).putShort(8, (short) 0xc000);
            var value = data.asReadOnlyBuffer().position(4).limit(8);
            GLSMTextures.glClearTexImage(texture, 0, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, value);
            assertEquals(4, value.position());
            assertEquals(8, value.limit());
            assertEquals(ByteOrder.BIG_ENDIAN, value.order());
            assertDepth(texture, 1f / 3f, 1f / 3f, 1f / 3f);

            value.limit(10).position(8);
            backend.clearTexSubImage(texture, 0, 1, 0, 0, 1, 1, 1, GL11.GL_DEPTH_COMPONENT, GL11.GL_UNSIGNED_SHORT, value);
            assertEquals(8, value.position());
            assertEquals(10, value.limit());
            assertDepth(texture, 1f / 3f, 49152f / 65535f, 1f / 3f);
            backend.clearTexImage(texture, 0, GL11.GL_DEPTH_COMPONENT, GL11.GL_UNSIGNED_SHORT, value);
            backend.clearTexSubImage(texture, 0, 1, 0, 0, 1, 1, 1, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, null);
            assertDepth(texture, 49152f / 65535f, 0, 49152f / 65535f);
            backend.clearTexImage(texture, 0, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, data.clear().putFloat(0, 1f));
            assertDepth(texture, 1, 1, 1);
            backend.clearTexImage(texture, 0, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, null);
            assertDepth(texture, 0, 0, 0);
        } finally {
            backend.deleteTextures(texture);
            backend.onFrameEnd();
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {GL14.GL_DEPTH_COMPONENT24, GL30.GL_DEPTH_COMPONENT32F, GL30.GL_DEPTH24_STENCIL8, GL30.GL_DEPTH32F_STENCIL8})
    @Order(2)
    void restoresDrawnDepthAfterMipGenerationAndClear(int format) {
        backend.onFrameBegin();
        int source = backend.createTextures(TARGET);
        int saved = backend.createTextures(TARGET);
        int framebuffer = backend.genFramebuffers();
        int vao = backend.genVertexArrays();
        int program = backend.createProgram();
        try {
            backend.textureStorage2D(source, 2, format, 2, 2);
            backend.textureStorage2D(saved, 1, format, 2, 2);
            backend.bindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
            backend.drawBuffers(GL11.GL_NONE);
            int attachment = format == GL30.GL_DEPTH24_STENCIL8 || format == GL30.GL_DEPTH32F_STENCIL8
                ? GL30.GL_DEPTH_STENCIL_ATTACHMENT : GL30.GL_DEPTH_ATTACHMENT;
            backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, attachment, TARGET, source, 0);
            backend.viewport(0, 0, 2, 2);
            backend.clearDepth(1);
            backend.clear(GL11.GL_DEPTH_BUFFER_BIT);
            backend.bindVertexArray(vao);
            attachShader(program, GL20.GL_VERTEX_SHADER, """
                #version 430 core
                void main() {
                    vec2 p = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
                    gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
                }
                """);
            attachShader(program, GL20.GL_FRAGMENT_SHADER, """
                #version 430 core
                void main() { gl_FragDepth = gl_FragCoord.x < 1.0 ? 0.7 : 0.35; }
                """);
            backend.linkProgram(program);
            assertEquals(1, backend.getProgrami(program, GL20.GL_LINK_STATUS), () -> backend.getProgramInfoLog(program, 4096));
            backend.useProgram(program);
            backend.enable(GL11.GL_DEPTH_TEST);
            backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
            backend.disable(GL11.GL_DEPTH_TEST);
            backend.copyImageSubData(source, TARGET, 0, 0, 0, 0, saved, TARGET, 0, 0, 0, 0, 2, 2, 1);
            backend.generateTextureMipmap(source);
            backend.clear(GL11.GL_DEPTH_BUFFER_BIT);
            assertDepth(source, 1, 1, 1, 1);
            backend.copyImageSubData(saved, TARGET, 0, 0, 0, 0, source, TARGET, 0, 0, 0, 0, 2, 2, 1);
            assertDepth(source, .7f, .35f, .7f, .35f);
            var mip = BufferUtils.createByteBuffer(Float.BYTES);
            backend.getTextureImage(source, 1, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, mip);
            assertEquals(.525f, mip.getFloat(0), 1e-6f);
        } finally {
            backend.disable(GL11.GL_DEPTH_TEST);
            backend.useProgram(0);
            backend.deleteProgram(program);
            backend.deleteVertexArrays(vao);
            backend.deleteFramebuffers(framebuffer);
            backend.deleteTextures(saved);
            backend.deleteTextures(source);
            backend.onFrameEnd();
        }
    }

    private void attachShader(int program, int stage, String source) {
        int shader = backend.createShader(stage);
        try {
            backend.shaderSource(shader, source);
            backend.compileShader(shader);
            assertEquals(1, backend.getShaderi(shader, GL20.GL_COMPILE_STATUS), () -> backend.getShaderInfoLog(shader, 4096));
            backend.attachShader(program, shader);
        } finally {
            backend.deleteShader(shader);
        }
    }

    private void assertDepth(int texture, float... expected) {
        var result = BufferUtils.createByteBuffer(expected.length * Float.BYTES);
        backend.getTextureImage(texture, 0, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, result);
        assertEquals(GL11.GL_NO_ERROR, backend.getError());
        for (int i = 0; i < expected.length; i++) assertEquals(expected[i], result.getFloat(i * Float.BYTES), 1e-7f, "pixel " + i);
    }

    @Test
    void clearsDepthAfterAnUploadBeforeTheFirstFrame() {
        int texture = backend.createTextures(TARGET);
        try {
            backend.textureStorage2D(texture, 1, GL30.GL_DEPTH_COMPONENT32F, 3, 1);
            var pixels = BufferUtils.createByteBuffer(12).putFloat(.125f).putFloat(.125f).putFloat(.125f).flip();
            backend.textureSubImage2D(texture, 0, 0, 0, 3, 1, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, pixels);
            backend.clearTexImage(texture, 0, GL11.GL_DEPTH_COMPONENT, GL11.GL_UNSIGNED_SHORT, pixels.putShort(0, (short) 0xffff));
            backend.clearTexSubImage(texture, 0, 1, 0, 0, 1, 1, 1, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, pixels.putFloat(0, .375f));
            backend.onFrameBegin();
            assertDepth(texture, 1, .375f, 1);
        } finally {
            backend.deleteTextures(texture);
            backend.onFrameEnd();
        }
    }

    @Test
    void clearsOnlyTheSelectedDepthArrayLayersAndClampsToTheDepthRange() {
        backend.onFrameBegin();
        int texture = backend.createTextures(GL30.GL_TEXTURE_2D_ARRAY);
        try {
            backend.textureStorage3D(texture, 1, GL30.GL_DEPTH_COMPONENT32F, 2, 1, 3);
            var pixel = BufferUtils.createByteBuffer(4);
            backend.clearTexImage(texture, 0, GL11.GL_DEPTH_COMPONENT, GL11.GL_UNSIGNED_INT, pixel.putInt(0, 0xc0000000));
            backend.clearTexSubImage(texture, 0, 0, 0, 1, 2, 1, 1, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, pixel.putFloat(0, 2f));
            backend.clearTexSubImage(texture, 0, 0, 0, 1, 1, 1, 2, GL11.GL_DEPTH_COMPONENT, GL11.GL_SHORT, pixel.putShort(0, (short) -1));
            assertDepth(texture, .75f, .75f, 0, 1, 0, .75f);
            backend.clearTexImage(texture, 0, GL11.GL_DEPTH_COMPONENT, GL30.GL_HALF_FLOAT, pixel.putShort(0, Float.floatToFloat16(.625f)));
            assertDepth(texture, .625f, .625f, .625f, .625f, .625f, .625f);
        } finally {
            backend.deleteTextures(texture);
            backend.onFrameEnd();
        }
    }

    @Test
    void validatesDepthPixelsBeforeChangingThePendingFramebufferClear() {
        backend.onFrameBegin();
        int texture = backend.createTextures(TARGET);
        int framebuffer = backend.genFramebuffers();
        try {
            backend.textureStorage2D(texture, 1, GL30.GL_DEPTH_COMPONENT32F, 3, 1);
            backend.bindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
            backend.drawBuffers(GL11.GL_NONE);
            backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, TARGET, texture, 0);
            backend.clearDepth(.5);
            backend.clear(GL11.GL_DEPTH_BUFFER_BIT);
            var pixel = BufferUtils.createByteBuffer(4).put(0, (byte) 128).position(1);
            backend.clearTexImage(texture, 0, GL30.GL_DEPTH_STENCIL, GL11.GL_FLOAT, pixel);
            backend.clearTexImage(texture, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
            assertEquals(GL11.GL_INVALID_ENUM, backend.getError());
            assertEquals(GL11.GL_NO_ERROR, backend.getError());
            backend.clearTexImage(texture, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
            assertEquals(GL11.GL_INVALID_OPERATION, backend.getError());
            assertThrows(IllegalArgumentException.class,
                () -> backend.clearTexImage(texture, 0, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, pixel));
            backend.clearTexSubImage(texture, 0, 1, 0, 0, 1, 1, 1, GL11.GL_DEPTH_COMPONENT, GL11.GL_UNSIGNED_BYTE,
                pixel.position(0));
            assertDepth(texture, .5f, 128f / 255f, .5f);
        } finally {
            backend.clearDepth(1);
            backend.deleteFramebuffers(framebuffer);
            backend.deleteTextures(texture);
            backend.onFrameEnd();
        }
    }

    @Test
    void stencilOnlyClearsUseIndicesWithoutDepthNormalization() {
        backend.onFrameBegin();
        int texture = backend.createTextures(TARGET);
        try {
            backend.textureStorage2D(texture, 1, GL30.GL_STENCIL_INDEX8, 3, 1);
            var value = BufferUtils.createByteBuffer(4);
            backend.clearTexImage(texture, 0, GL11.GL_STENCIL_INDEX, GL11.GL_FLOAT, value.putFloat(0, 201f));
            backend.clearTexSubImage(texture, 0, 1, 0, 0, 1, 1, 1, GL11.GL_STENCIL_INDEX, GL11.GL_UNSIGNED_SHORT,
                value.putShort(0, (short) 0x12ab));
            var result = BufferUtils.createByteBuffer(4);
            backend.getTextureImage(texture, 0, GL11.GL_STENCIL_INDEX, GL11.GL_UNSIGNED_BYTE, result);
            assertEquals(201, Byte.toUnsignedInt(result.get(0)));
            assertEquals(0xab, Byte.toUnsignedInt(result.get(1)));
            assertEquals(201, Byte.toUnsignedInt(result.get(2)));
            assertEquals(GL11.GL_NO_ERROR, backend.getError());
        } finally {
            backend.deleteTextures(texture);
            backend.onFrameEnd();
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void partialPackedClearIgnoresFramebufferMasksAndRestoresScissor(int levels) {
        backend.onFrameBegin();
        int texture = backend.createTextures(TARGET);
        try {
            backend.textureStorage2D(texture, levels, GL30.GL_DEPTH24_STENCIL8, 3, 1);
            var pixel = BufferUtils.createByteBuffer(4);
            backend.clearTexImage(texture, 0, GL30.GL_DEPTH_STENCIL, GL30.GL_UNSIGNED_INT_24_8, pixel.putInt(0, 0xffffff27));
            backend.enable(GL11.GL_SCISSOR_TEST);
            backend.scissor(2, 0, 1, 1);
            backend.stencilMask(0);
            backend.depthMask(false);
            backend.clearTexSubImage(texture, 0, 1, 0, 0, 1, 1, 1, GL30.GL_DEPTH_STENCIL, GL30.GL_UNSIGNED_INT_24_8,
                pixel.putInt(0, 0x000000d9));
            assertEquals(2, backend.getIntegerIndexed(GL11.GL_SCISSOR_BOX, 0));
            var result = BufferUtils.createByteBuffer(3 * Integer.BYTES);
            backend.getTextureImage(texture, 0, GL30.GL_DEPTH_STENCIL, GL30.GL_UNSIGNED_INT_24_8, result);
            assertEquals(0xffffff27, result.getInt(0));
            assertEquals(0x000000d9, result.getInt(4));
            assertEquals(0xffffff27, result.getInt(8));
        } finally {
            backend.depthMask(true);
            backend.stencilMask(0xff);
            backend.disable(GL11.GL_SCISSOR_TEST);
            backend.deleteTextures(texture);
            backend.onFrameEnd();
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {GL30.GL_DEPTH24_STENCIL8, GL30.GL_DEPTH32F_STENCIL8})
    void clearsBothPackedAspectsAtTheSelectedMip(int internalFormat) {
        backend.onFrameBegin();
        int texture = backend.createTextures(TARGET);
        int framebuffer = backend.genFramebuffers();
        try {
            backend.textureStorage2D(texture, 2, internalFormat, 16, 16);
            backend.bindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
            backend.drawBuffers(GL11.GL_NONE);
            clear(texture, 0, .125f, 0x35);
            var data = BufferUtils.createByteBuffer(16).putInt(4, 0xc00000e5).putFloat(8, .375f).putInt(12, 0xffffff92);
            backend.clearTexImage(texture, 1, GL30.GL_DEPTH_STENCIL, GL30.GL_UNSIGNED_INT_24_8, data.position(4).limit(8));
            assertLevel(texture, 1, 0xc00000 / 16777215f, 0xe5);
            backend.clearTexImage(texture, 1, GL30.GL_DEPTH_STENCIL, GL30.GL_FLOAT_32_UNSIGNED_INT_24_8_REV,
                data.limit(16).position(8));
            assertEquals(8, data.position());
            assertLevel(texture, 1, .375f, 0x92);
            backend.clearTexImage(texture, 1, GL30.GL_DEPTH_STENCIL, GL30.GL_UNSIGNED_INT_24_8, null);
            assertLevel(texture, 1, 0, 0);
            assertLevel(texture, 0, .125f, 0x35);
        } finally {
            backend.deleteFramebuffers(framebuffer);
            backend.deleteTextures(texture);
            backend.onFrameEnd();
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {GL30.GL_DEPTH24_STENCIL8, GL30.GL_DEPTH32F_STENCIL8})
    void regeneratesOnlyRequestedDepthAndStencilLevels(int format) {
        backend.onFrameBegin();
        int texture = backend.genTextures();
        int framebuffer = backend.genFramebuffers();
        try {
            backend.bindTexture(TARGET, texture);
            backend.texStorage2D(TARGET, 5, format, 16, 16);
            backend.bindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
            backend.drawBuffers(GL11.GL_NONE);
            backend.texParameteri(TARGET, GL12.GL_TEXTURE_BASE_LEVEL, 1);
            backend.texParameteri(TARGET, GL12.GL_TEXTURE_MAX_LEVEL, 3);
            clear(texture, 0, .125f, 0x15);
            clear(texture, 4, .875f, 0x75);
            clear(texture, 1, .25f, 0x53);
            assertLevel(texture, 1, .25f, 0x53);
            backend.generateTextureMipmap(texture);
            assertLevel(texture, 2, .25f, 0x53);
            assertLevel(texture, 3, .25f, 0x53);
            clear(texture, 1, .75f, 0xae);
            assertLevel(texture, 2, .25f, 0x53);
            backend.generateMipmap(TARGET);
            assertLevel(texture, 2, .75f, 0xae);
            assertLevel(texture, 3, .75f, 0xae);
            assertLevel(texture, 0, .125f, 0x15);
            assertLevel(texture, 4, .875f, 0x75);
        } finally {
            backend.deleteFramebuffers(framebuffer);
            backend.deleteTextures(texture);
            backend.onFrameEnd();
        }
    }

    @Test
    void uploadedDepthGeneratesFilteredLevelsForOrdinaryAndComparisonSamplers() {
        backend.onFrameBegin();
        int texture = backend.genTextures();
        int compare = backend.genSamplers();
        int program = backend.createProgram();
        int shader = backend.createShader(GL43.GL_COMPUTE_SHADER);
        int result = backend.genBuffers();
        try {
            backend.activeTexture(GL13.GL_TEXTURE0);
            backend.bindTexture(TARGET, texture);
            var values = BufferUtils.createByteBuffer(32 * Float.BYTES);
            for (int i = 0; i < 32; i++) values.putFloat(i % 8 < 2 ? .125f : .875f);
            backend.texImage2D(TARGET, 0, GL30.GL_DEPTH_COMPONENT32F, 8, 4, 0, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, values.flip());
            backend.generateMipmap(TARGET);
            backend.texParameteri(TARGET, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST_MIPMAP_NEAREST);
            backend.texParameteri(TARGET, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            backend.activeTexture(GL13.GL_TEXTURE1);
            backend.bindTexture(TARGET, texture);
            backend.samplerParameteri(compare, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST_MIPMAP_NEAREST);
            backend.samplerParameteri(compare, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            backend.samplerParameteri(compare, GL14.GL_TEXTURE_COMPARE_MODE, GL30.GL_COMPARE_REF_TO_TEXTURE);
            backend.samplerParameteri(compare, GL14.GL_TEXTURE_COMPARE_FUNC, GL11.GL_LESS);
            backend.bindSampler(1, compare);
            backend.shaderSource(shader, """
                #version 430 core
                layout(local_size_x=1) in;
                uniform sampler2D ordinary;
                uniform sampler2DShadow shadow;
                layout(std430, binding=0) buffer Result { vec4 samples; };
                void main() {
                    vec2 p = vec2(.125, .5);
                    samples = vec4(textureLod(ordinary, p, 1).r, textureLod(ordinary, p, 2).r,
                                   textureLod(shadow, vec3(p, .25), 1), textureLod(shadow, vec3(p, .25), 2));
                }
                """);
            backend.compileShader(shader);
            assertEquals(1, backend.getShaderi(shader, GL20.GL_COMPILE_STATUS), () -> backend.getShaderInfoLog(shader, 4096));
            backend.attachShader(program, shader);
            backend.linkProgram(program);
            assertEquals(1, backend.getProgrami(program, GL20.GL_LINK_STATUS), () -> backend.getProgramInfoLog(program, 4096));
            backend.useProgram(program);
            backend.uniform1i(backend.getUniformLocation(program, "ordinary"), 0);
            backend.uniform1i(backend.getUniformLocation(program, "shadow"), 1);
            backend.bindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, result);
            backend.bufferData(GL43.GL_SHADER_STORAGE_BUFFER, 16L, GL15.GL_DYNAMIC_DRAW);
            backend.bindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 0, result);
            assertSamples(.125f, .5f, 0f, 1f);
            backend.texParameteri(TARGET, GL14.GL_GENERATE_MIPMAP, GL11.GL_TRUE);
            values.clear();
            for (int i = 0; i < 32; i++) values.putFloat(.75f);
            backend.texSubImage2D(TARGET, 0, 0, 0, 8, 4, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, values.flip());
            backend.onFrameEnd();
            backend.onFrameBegin();
            assertSamples(.75f, .75f, 1f, 1f);
            backend.texParameteri(TARGET, GL14.GL_GENERATE_MIPMAP, GL11.GL_FALSE);
            values.clear();
            for (int i = 0; i < 32; i++) values.putFloat(0f);
            backend.texSubImage2D(TARGET, 0, 0, 0, 8, 4, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, values.flip());
            backend.onFrameEnd();
            backend.onFrameBegin();
            assertSamples(.75f, .75f, 1f, 1f);
        } finally {
            backend.bindSampler(1, 0);
            backend.activeTexture(GL13.GL_TEXTURE0);
            backend.useProgram(0);
            backend.deleteShader(shader);
            backend.deleteProgram(program);
            backend.deleteBuffers(result);
            backend.deleteSamplers(compare);
            backend.deleteTextures(texture);
            backend.onFrameEnd();
        }
    }

    private void assertSamples(float first, float second, float firstComparison, float secondComparison) {
        backend.dispatchCompute(1, 1, 1);
        ByteBuffer values = BufferUtils.createByteBuffer(16);
        backend.getBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0, values);
        assertArrayEquals(new float[]{first, second, firstComparison, secondComparison},
            new float[]{values.getFloat(0), values.getFloat(4), values.getFloat(8), values.getFloat(12)}, 1e-6f);
    }

    @Test
    void generatedShadowLevelsAverageThePreviousLevelsScissoredDepth() {
        backend.onFrameBegin();
        int texture = backend.genTextures();
        int framebuffer = backend.genFramebuffers();
        try {
            backend.bindTexture(TARGET, texture);
            backend.texStorage2D(TARGET, 3, GL30.GL_DEPTH_COMPONENT32F, 4, 4);
            backend.bindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
            backend.drawBuffers(GL11.GL_NONE);
            backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, TARGET, texture, 0);
            backend.viewport(0, 0, 4, 4);
            backend.clearDepth(1);
            backend.clear(GL11.GL_DEPTH_BUFFER_BIT);
            backend.enable(GL11.GL_SCISSOR_TEST);
            backend.scissor(0, 0, 2, 4);
            backend.clearDepth(0);
            backend.clear(GL11.GL_DEPTH_BUFFER_BIT);
            backend.disable(GL11.GL_SCISSOR_TEST);
            backend.generateMipmap(TARGET);

            var depth = BufferUtils.createByteBuffer(4 * Float.BYTES);
            backend.getTextureImage(texture, 1, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, depth);
            float[] level = new float[4];
            depth.clear().asFloatBuffer().get(level);
            assertArrayEquals(new float[]{0f, 1f, 0f, 1f}, level, 1e-6f);
            backend.getTextureImage(texture, 2, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, depth.clear());
            assertEquals(.5f, depth.getFloat(0), 1e-6f);
        } finally {
            backend.disable(GL11.GL_SCISSOR_TEST);
            backend.clearDepth(1);
            backend.deleteFramebuffers(framebuffer);
            backend.deleteTextures(texture);
            backend.onFrameEnd();
        }
    }

    @Test
    void growsShadowDepthAndRegeneratesAfterNextFrameClear() {
        backend.onFrameBegin();
        int texture = backend.genTextures();
        int framebuffer = backend.genFramebuffers();
        try {
            backend.bindTexture(TARGET, texture);
            backend.texImage2D(TARGET, 0, GL14.GL_DEPTH_COMPONENT24, 2048, 2048, 0, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, (ByteBuffer) null);
            backend.bindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
            backend.drawBuffers(GL11.GL_NONE);
            for (float value : new float[]{.25f, .75f}) {
                backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, TARGET, texture, 0);
                backend.clearDepth(value);
                backend.clear(GL11.GL_DEPTH_BUFFER_BIT);
                backend.generateTextureMipmap(texture);
                for (int level : new int[]{0, 2, 11}) {
                    backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, TARGET, texture, level);
                    var pixel = BufferUtils.createFloatBuffer(1);
                    backend.readPixels(0, 0, 1, 1, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, pixel);
                    assertEquals(value, pixel.get(0), 1e-6f, "shadow depth at level " + level);
                }
                backend.onFrameEnd();
                backend.onFrameBegin();
            }
        } finally {
            backend.deleteFramebuffers(framebuffer);
            backend.deleteTextures(texture);
            backend.onFrameEnd();
        }
    }

    @Test
    void pendingUploadGeneratesBeforeTheFirstDrawFrame() {
        int texture = backend.genTextures();
        try {
            backend.bindTexture(TARGET, texture);
            backend.texParameteri(TARGET, GL14.GL_GENERATE_MIPMAP, GL11.GL_TRUE);
            var values = BufferUtils.createByteBuffer(4 * Float.BYTES);
            values.putFloat(.25f).putFloat(.75f).putFloat(.75f).putFloat(.25f).flip();
            backend.texImage2D(TARGET, 0, GL30.GL_DEPTH_COMPONENT32F, 2, 2, 0, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, values);
            backend.onFrameBegin();
            var result = BufferUtils.createByteBuffer(Float.BYTES);
            backend.getTextureImage(texture, 1, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, result);
            assertEquals(.5f, result.getFloat(0));
        } finally {
            backend.deleteTextures(texture);
            backend.onFrameEnd();
        }
    }

    // Exercise texture uploads before the first depth-only draw on a fresh device.
    @Order(1)
    @Test
    void startsFromTheFirstDefinedMutableImageAtANonzeroBase() {
        backend.onFrameBegin();
        int texture = backend.genTextures();
        try {
            backend.bindTexture(TARGET, texture);
            backend.texParameteri(TARGET, GL12.GL_TEXTURE_BASE_LEVEL, 2);
            backend.texParameteri(TARGET, GL12.GL_TEXTURE_MAX_LEVEL, 3);
            var input = BufferUtils.createByteBuffer(16 * Float.BYTES);
            for (int i = 0; i < 16; i++) input.putFloat(.375f);
            backend.texImage2D(TARGET, 2, GL30.GL_DEPTH_COMPONENT32F, 4, 4, 0, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, input.flip());
            backend.generateTextureMipmap(texture);
            assertEquals(0, backend.getTextureLevelParameteri(texture, 0, GL11.GL_TEXTURE_WIDTH));
            assertEquals(2, backend.getTextureLevelParameteri(texture, 3, GL11.GL_TEXTURE_WIDTH));
            assertEquals(0, backend.getTextureLevelParameteri(texture, 4, GL11.GL_TEXTURE_WIDTH));
            var result = BufferUtils.createByteBuffer(4 * Float.BYTES);
            backend.getTextureImage(texture, 3, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, result);
            for (int i = 0; i < 4; i++) assertEquals(.375f, result.getFloat(i * Float.BYTES));
        } finally {
            backend.deleteTextures(texture);
            backend.onFrameEnd();
        }
    }

    @Test
    void colorGenerationHonorsTheSameRestrictedRange() {
        backend.onFrameBegin();
        int texture = backend.createTextures(TARGET);
        try {
            backend.textureStorage2D(texture, 4, GL11.GL_RGBA8, 8, 8);
            backend.textureParameteri(texture, TARGET, GL12.GL_TEXTURE_BASE_LEVEL, 1);
            backend.textureParameteri(texture, TARGET, GL12.GL_TEXTURE_MAX_LEVEL, 2);
            for (int level = 0; level < 4; level++) {
                int width = 8 >> level;
                var pixels = BufferUtils.createByteBuffer(width * width * 4);
                for (int i = 0; i < pixels.capacity(); i++) pixels.put((byte) (level * 60));
                backend.textureSubImage2D(texture, level, 0, 0, width, width, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels.flip());
            }
            backend.generateTextureMipmap(texture);
            for (int level = 0; level < 4; level++) {
                int width = 8 >> level;
                var pixels = BufferUtils.createByteBuffer(width * width * 4);
                backend.getTextureImage(texture, level, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
                int expected = level == 2 ? 60 : level * 60;
                for (int i = 0; i < pixels.capacity(); i++) assertEquals(expected, Byte.toUnsignedInt(pixels.get(i)));
            }
        } finally {
            backend.deleteTextures(texture);
            backend.onFrameEnd();
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {GL30.GL_TEXTURE_1D_ARRAY, GL30.GL_TEXTURE_2D_ARRAY, GL13.GL_TEXTURE_CUBE_MAP})
    void reducesEachDepthLayerIndependently(int target) {
        backend.onFrameBegin();
        int texture = backend.createTextures(target);
        boolean oneDimensional = target == GL30.GL_TEXTURE_1D_ARRAY;
        int layers = target == GL13.GL_TEXTURE_CUBE_MAP ? 6 : 4;
        int height = oneDimensional ? 1 : 4;
        try {
            if (target == GL30.GL_TEXTURE_2D_ARRAY) backend.textureStorage3D(texture, 3, GL30.GL_DEPTH_COMPONENT32F, 4, height, layers);
            else backend.textureStorage2D(texture, 3, GL30.GL_DEPTH_COMPONENT32F, 4, oneDimensional ? layers : height);
            var pixels = BufferUtils.createByteBuffer(4 * height * layers * Float.BYTES);
            for (int layer = 0; layer < layers; layer++)
                for (int i = 0; i < 4 * height; i++) pixels.putFloat((layer + 1) / 8f);
            backend.textureSubImage3D(texture, 0, 0, 0, 0, 4, height, layers, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, pixels.flip());
            backend.generateTextureMipmap(texture);
            var result = BufferUtils.createByteBuffer(layers * Float.BYTES);
            backend.getTextureImage(texture, 2, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, result);
            for (int i = 0; i < layers; i++) assertEquals((i + 1) / 8f, result.getFloat(i * Float.BYTES));
        } finally {
            backend.deleteTextures(texture);
            backend.onFrameEnd();
        }
    }

    private void attach(int texture, int level) {
        backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_STENCIL_ATTACHMENT, TARGET, texture, level);
    }

    private void clear(int texture, int level, float depth, int stencil) {
        attach(texture, level);
        backend.clearDepth(depth);
        backend.clearStencil(stencil);
        backend.clear(GL11.GL_DEPTH_BUFFER_BIT | GL11.GL_STENCIL_BUFFER_BIT);
    }

    private void assertLevel(int texture, int level, float depth, int stencil) {
        attach(texture, level);
        int size = 16 >> level;
        var packed = BufferUtils.createIntBuffer(size * size);
        backend.readPixels(0, 0, size, size, GL30.GL_DEPTH_STENCIL, GL30.GL_UNSIGNED_INT_24_8, packed);
        for (int i = 0; i < packed.capacity(); i++) {
            assertEquals(depth, (packed.get(i) >>> 8) / 16777215f, 1e-6f, "depth at level " + level);
            assertEquals(stencil, packed.get(i) & 255, "stencil at level " + level);
        }
    }
}

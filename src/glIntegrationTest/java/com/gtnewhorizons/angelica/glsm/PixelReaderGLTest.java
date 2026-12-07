package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.debugger.gl.PixelAccessImpl;
import com.gtnewhorizons.angelica.debugger.gl.PixelReader;
import com.gtnewhorizons.angelica.debugger.gl.PixelReaderImpl;
import com.gtnewhorizons.angelica.debugger.gl.PixelReadSession;
import com.gtnewhorizons.angelica.debugger.gl.RenderPixelDiagnosticsImpl;
import com.gtnewhorizons.angelica.glsm.debug.RenderPixelDiagnostics;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.file.Path;
import java.nio.file.Files;
import java.util.Map;
import java.util.EnumSet;
import com.google.gson.JsonParser;
import com.gtnewhorizons.angelica.debugger.scene.CaptureSession;
import com.gtnewhorizons.angelica.debugger.scene.CaptureOptions;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureFilter;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureEvidence;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureScope;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderSubject;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;

import static org.junit.jupiter.api.Assertions.*;

class PixelReaderGLTest extends GLStateManagerIntegrationFixture {
    @TempDir Path directory;
    @BeforeAll
    static void initializeGlsm() { installDefaultGlsmConfig(); }

    @Test
    void realColorAndDepthReadsPreserveDriverAndGlsmState() throws Exception {
        int color = texture(GL11.GL_RGBA8, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE);
        int depth = texture(GL14.GL_DEPTH_COMPONENT24, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT);
        int readFramebuffer = GLStateManager.glGenFramebuffers();
        int drawFramebuffer = GLStateManager.glGenFramebuffers();
        int packBuffer = GLStateManager.glGenBuffers();
        try {
            GLStateManager.glBindFramebuffer(GL30.GL_FRAMEBUFFER, readFramebuffer);
            GLStateManager.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, color, 0);
            GLStateManager.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, depth, 0);
            GLStateManager.glDrawBuffers(GL30.GL_COLOR_ATTACHMENT0);
            GLStateManager.glReadBuffer(GL30.GL_COLOR_ATTACHMENT0);
            assertEquals(GL30.GL_FRAMEBUFFER_COMPLETE, GLStateManager.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER));
            GLStateManager.glClearColor(.25f, .5f, .75f, 1);
            GLStateManager.glClearDepth(.375);
            GLStateManager.glDepthMask(true);
            GLStateManager.glClear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
            GLStateManager.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, drawFramebuffer);
            GLStateManager.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, color, 0);
            GLStateManager.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0 + 1, GL11.GL_TEXTURE_2D, color, 0);
            GLStateManager.glDrawBuffers(BufferUtils.createIntBuffer(2).put(new int[]{GL30.GL_COLOR_ATTACHMENT0, GL30.GL_COLOR_ATTACHMENT0 + 1}).flip());
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + 3);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, color);
            GLStateManager.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, packBuffer);
            GLStateManager.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 8);
            GLStateManager.glPixelStorei(GL11.GL_PACK_ROW_LENGTH, 19);
            GLStateManager.glPixelStorei(GL11.GL_PACK_SKIP_ROWS, 3);
            GLStateManager.glPixelStorei(GL11.GL_PACK_SKIP_PIXELS, 7);
            GLStateManager.glPixelStorei(GL11.GL_PACK_SWAP_BYTES, 1);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            PixelReader reader = new PixelReaderImpl(new PixelAccessImpl(),
                (level, message, failure, args) -> fail(message + " " + level, failure));
            int probeFramebuffer;
            try (PixelReadSession sample = reader.open()) {
                assertArrayEquals(new double[]{.25f, .5f, .75f, 1}, sample.color(sample.texture(color), 1, 1), .005f);
                probeFramebuffer = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
                assertTrue(GL30.glIsFramebuffer(probeFramebuffer));
                assertEquals(.375f, sample.depth(sample.texture(depth), 2, 2), .00001f);
                assertArrayEquals(new double[]{.25f, .5f, .75f, 1}, sample.color(sample.texture(color), 3, 3), .005f);
                assertEquals(.375f, sample.currentDepth(2, 2), .00001f);
                assertArrayEquals(new double[]{.25f, .5f, .75f, 1}, sample.currentColor(1, 1), .005f);
            }
            assertFalse(GL30.glIsFramebuffer(probeFramebuffer));
            try (CaptureSession session = CaptureSession.create(directory)) {
                session.configure(new CaptureOptions(true, CaptureFilter.parse(RenderSubject.Kind.ANY, ""),
                    EnumSet.of(CaptureEvidence.PIXELS)));
                session.request(CaptureSession.Mode.NEXT_FRAME);
                session.beginFrame(1, Map::of);
                RenderPixelDiagnostics diagnostics = new RenderPixelDiagnosticsImpl(session, new PixelAccessImpl(), reader);
                GLStateManager.glViewport(0, 0, 4, 4);
                try (CaptureScope ignored = session.open(new RenderSubject(RenderSubject.Kind.PASS, Map.of("name", "output")),
                        "output", session.graphicsContext(new Object()), false)) {
                    diagnostics.captureFramebuffer("output", 2);
                    diagnostics.captureTextures("textures", Map.of("color", color, "depth", depth));
                    diagnostics.exportTexture("atlas", color, 1, session.context().graphicsContextId());
                }
                session.endFrame(true);
                var records = Files.readAllLines(session.status().file()).stream()
                    .map(line -> JsonParser.parseString(line).getAsJsonObject()).toList();
                var frame = records.stream().filter(record -> record.get("type").getAsString().equals("framebuffer_pixels"))
                    .findFirst().orElseThrow().getAsJsonObject("data");
                assertEquals(drawFramebuffer, frame.get("framebuffer").getAsInt());
                assertEquals(2, frame.getAsJsonArray("color").size());
                var rgba = frame.getAsJsonArray("color").get(0).getAsJsonObject().getAsJsonArray("samples")
                    .get(0).getAsJsonObject().getAsJsonArray("value");
                assertEquals(.25, rgba.get(0).getAsDouble(), .005);
                assertEquals(.5, rgba.get(1).getAsDouble(), .005);
                assertTrue(frame.getAsJsonArray("depth").isEmpty());
                assertTrue(records.stream().anyMatch(record -> record.get("type").getAsString().equals("texture_image")));
            }
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            assertEquals(readFramebuffer, GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING));
            assertEquals(drawFramebuffer, GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
            assertEquals(readFramebuffer, GLStateManager.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING));
            assertEquals(drawFramebuffer, GLStateManager.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
            assertEquals(GL30.GL_COLOR_ATTACHMENT0, GL11.glGetInteger(GL20.GL_DRAW_BUFFER0));
            assertEquals(GL30.GL_COLOR_ATTACHMENT0 + 1, GL11.glGetInteger(GL20.GL_DRAW_BUFFER1));
            assertEquals(GL30.GL_COLOR_ATTACHMENT0, GL11.glGetInteger(GL11.GL_READ_BUFFER));
            assertEquals(GL13.GL_TEXTURE0 + 3, GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE));
            assertEquals(color, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
            assertEquals(packBuffer, GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING));
            assertEquals(packBuffer, GLStateManager.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING));
            assertEquals(8, GL11.glGetInteger(GL11.GL_PACK_ALIGNMENT));
            assertEquals(19, GL11.glGetInteger(GL11.GL_PACK_ROW_LENGTH));
            assertEquals(3, GL11.glGetInteger(GL11.GL_PACK_SKIP_ROWS));
            assertEquals(7, GL11.glGetInteger(GL11.GL_PACK_SKIP_PIXELS));
            assertEquals(1, GL11.glGetInteger(GL11.GL_PACK_SWAP_BYTES));
        } finally {
            GLStateManager.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
            GLStateManager.glDeleteBuffers(packBuffer);
            GLStateManager.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 4);
            GLStateManager.glPixelStorei(GL11.GL_PACK_ROW_LENGTH, 0);
            GLStateManager.glPixelStorei(GL11.GL_PACK_SKIP_ROWS, 0);
            GLStateManager.glPixelStorei(GL11.GL_PACK_SKIP_PIXELS, 0);
            GLStateManager.glPixelStorei(GL11.GL_PACK_SWAP_BYTES, 0);
            GLStateManager.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            GLStateManager.glDeleteFramebuffers(readFramebuffer);
            GLStateManager.glDeleteFramebuffers(drawFramebuffer);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glDeleteTextures(color);
            GLSMTextures.glDeleteTextures(depth);
        }
    }

    private static int texture(int internalFormat, int format, int type) {
        int texture = GLSMTextures.glGenTextures();
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, internalFormat, 4, 4, 0, format, type, (ByteBuffer) null);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        return texture;
    }

    @Test
    void integerTextureReadbackAndSamplerArraysKeepTheirUnitsAndValues() {
        int texture = GL11.glGenTextures();
        int vertex = GL20.glCreateShader(GL20.GL_VERTEX_SHADER);
        int fragment = GL20.glCreateShader(GL20.GL_FRAGMENT_SHADER);
        int program = GL20.glCreateProgram();
        int active = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        int previousTexture = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int previousProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        try {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture);
            IntBuffer values = BufferUtils.createIntBuffer(4).put(new int[]{-1, Integer.MIN_VALUE, Integer.MAX_VALUE, 1}).flip();
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_RGBA32UI, 1, 1, 0, GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_INT, values);
            PixelReader reader = new PixelReaderImpl(new PixelAccessImpl(),
                (level, message, failure, args) -> fail(message, failure));
            try (PixelReadSession pixels = reader.open()) {
                assertArrayEquals(new double[]{4294967295L, 2147483648L, Integer.MAX_VALUE, 1}, pixels.color(pixels.texture(texture), 0, 0));
            }
            GL20.glShaderSource(vertex, "#version 330 core\nvoid main() { gl_Position = vec4(0.0); }");
            GL20.glShaderSource(fragment, "#version 330 core\nuniform usampler2D images[2]; out vec4 color; void main() { color = vec4(texelFetch(images[0], ivec2(0), 0) + texelFetch(images[1], ivec2(0), 0)); }");
            GL20.glCompileShader(vertex);
            GL20.glCompileShader(fragment);
            assertEquals(GL11.GL_TRUE, GL20.glGetShaderi(fragment, GL20.GL_COMPILE_STATUS), GL20.glGetShaderInfoLog(fragment));
            GL20.glAttachShader(program, vertex);
            GL20.glAttachShader(program, fragment);
            GL20.glLinkProgram(program);
            assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(program, GL20.GL_LINK_STATUS), GL20.glGetProgramInfoLog(program));
            GL20.glUseProgram(program);
            GL20.glUniform1i(GL20.glGetUniformLocation(program, "images[0]"), active - GL13.GL_TEXTURE0);
            GL20.glUniform1i(GL20.glGetUniformLocation(program, "images[1]"), active - GL13.GL_TEXTURE0);
            var samplers = new PixelAccessImpl().samplers(program);
            assertEquals(2, samplers.size());
            assertEquals("images[0]", samplers.get(0).name());
            assertEquals("images[1]", samplers.get(1).name());
            assertTrue(samplers.stream().allMatch(sampler -> sampler.texture() == texture && sampler.type() == GL30.GL_UNSIGNED_INT_SAMPLER_2D));
            assertEquals(active, GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE));
            assertEquals(texture, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GL20.glUseProgram(previousProgram);
            GL20.glDeleteProgram(program);
            GL20.glDeleteShader(vertex);
            GL20.glDeleteShader(fragment);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, previousTexture);
            GL11.glDeleteTextures(texture);
        }
    }
}

package com.dhj.actinium.debug.scene;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.gtnewhorizons.angelica.debugger.scene.CaptureOptions;
import com.gtnewhorizons.angelica.debugger.scene.CaptureSession;
import com.gtnewhorizons.angelica.debugger.scene.CaptureStatus;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureEvidence;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureFilter;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureResources;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureScope;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderCaptures;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderSubject;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL41;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;

import static org.junit.jupiter.api.Assertions.*;

class ResourceCaptureGLTest extends GLStateManagerIntegrationFixture {
    @TempDir Path directory;

    @Test void tracksBackendAllocationsAndSuccessfulExecutableReplacements() throws Exception {
        installDefaultGlsmConfig();
        Object identity = new Object();
        GLStateManager.bindDisplayContext(identity, context);
        GLStateManager.markSplashComplete("ResourceCaptureGLTest");
        List<Integer> buffers = new ArrayList<>();
        List<Integer> programs = new ArrayList<>();
        try (CaptureSession session = CaptureSession.create(directory)) {
            RenderCaptures.install(session);
            session.configure(new CaptureOptions(true, CaptureFilter.parse(RenderSubject.Kind.ANY, ""),
                EnumSet.of(CaptureEvidence.RESOURCES, CaptureEvidence.STACKS)));
            session.request(CaptureSession.Mode.NEXT_FRAME);
            session.beginFrame(10, Map::of);
            long contextId = session.graphicsContext(GLStateManager.getBoundContextToken());
            List<Long> mutableSizes = new ArrayList<>();
            int bound = buffer(buffers);
            int mutable = buffer(buffers);
            int immutable = buffer(buffers);
            int helperStorage = buffer(buffers);
            int createdByHelper;
            int program = GLSMPrograms.glCreateProgram();
            int binaryProgram = GLSMPrograms.glCreateProgram();
            programs.add(program);
            programs.add(binaryProgram);
            try (CaptureScope ignored = session.open(new RenderSubject(RenderSubject.Kind.PASS, Map.of("name", "reload")),
                "resource_reload", contextId, false)) {
                GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, bound);
                GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, mutable);
                ByteBuffer bytes = BufferUtils.createByteBuffer(64);
                bytes.position(8);
                GLSMBuffers.glBufferData(GL15.GL_ARRAY_BUFFER, bytes, GL15.GL_DYNAMIC_DRAW);
                mutableSizes.add((long) bytes.remaining());
                assertEquals(bound, GLStateManager.ctx().boundVBO);
                assertEquals(mutable, GL15.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING));
                IntBuffer integers = BufferUtils.createIntBuffer(13);
                integers.position(3);
                GLSMBuffers.glBufferData(GL15.GL_ARRAY_BUFFER, integers, GL15.GL_STATIC_DRAW);
                mutableSizes.add((long) integers.remaining() * Integer.BYTES);
                long[] longs = {11, 17, 29};
                GLSMBuffers.glBufferData(GL15.GL_ARRAY_BUFFER, longs, GL15.GL_STATIC_DRAW);
                mutableSizes.add((long) longs.length * Long.BYTES);
                GLSMBuffers.glBufferData(GL15.GL_ARRAY_BUFFER, 2L * bytes.capacity(), GL15.GL_DYNAMIC_DRAW);
                mutableSizes.add(2L * bytes.capacity());
                GLSMBuffers.glBindBuffer(GL31.GL_UNIFORM_BUFFER, mutable);
                GLSMBuffers.glBufferData(GL31.GL_UNIFORM_BUFFER, bytes, GL15.GL_DYNAMIC_DRAW);
                mutableSizes.add((long) bytes.remaining());
                GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, bound);
                GLSMBuffers.glNamedBufferData(mutable, bytes, GL15.GL_STATIC_DRAW);
                mutableSizes.add((long) bytes.remaining());
                assertEquals(bound, GL15.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING));
                GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, mutable);
                FloatBuffer floats = BufferUtils.createFloatBuffer(9);
                floats.position(1);
                RenderSystem.bufferData(GL15.GL_ARRAY_BUFFER, floats, GL15.GL_STATIC_DRAW);
                mutableSizes.add((long) floats.remaining() * Float.BYTES);
                ByteBuffer update = BufferUtils.createByteBuffer(Integer.BYTES).putInt(0x1234);
                update.flip();
                GLSMBuffers.glBufferSubData(GL15.GL_ARRAY_BUFFER, 0, update);
                ByteBuffer observed = BufferUtils.createByteBuffer(update.remaining());
                GL15.glGetBufferSubData(GL15.GL_ARRAY_BUFFER, 0, observed);
                assertEquals(update.getInt(0), observed.getInt(0));
                GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, immutable);
                GLSMBuffers.glBufferStorage(GL43.GL_SHADER_STORAGE_BUFFER, floats, GL44.GL_DYNAMIC_STORAGE_BIT);
                GLSMBuffers.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, helperStorage);
                RenderSystem.bufferStorage(GL31.GL_COPY_WRITE_BUFFER, bytes.remaining(), GL44.GL_DYNAMIC_STORAGE_BIT);
                createdByHelper = RenderSystem.bufferStorage(GL15.GL_ARRAY_BUFFER, floats, GL15.GL_STATIC_DRAW);
                buffers.add(createdByHelper);
                verifyRelinking(program, binaryProgram);
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            }
            session.endFrame(true);
            assertEquals(CaptureStatus.State.COMPLETE, session.status().state());
            List<JsonObject> records = Files.readAllLines(session.status().file()).stream()
                .map(line -> JsonParser.parseString(line).getAsJsonObject()).toList();
            List<JsonObject> mutableStorage = storage(records, "buffer", mutable);
            assertEquals(mutableSizes, mutableStorage.stream()
                .map(record -> record.getAsJsonObject("data").get("bytes").getAsLong()).toList());
            assertTrue(storage(records, "buffer", bound).isEmpty());
            assertSameResourceAcrossGenerations(mutableStorage);
            assertEquals(1, storage(records, "buffer", immutable).size());
            assertEquals(1, storage(records, "buffer", helperStorage).size());
            assertEquals(1, storage(records, "buffer", createdByHelper).size());
            assertEquals(2, storage(records, "program", program).size());
            assertSameResourceAcrossGenerations(storage(records, "program", program));
            assertEquals("program_binary", storage(records, "program", binaryProgram).getFirst()
                .getAsJsonObject("data").get("api").getAsString());
            List<JsonObject> links = records.stream().filter(record -> record.get("type").getAsString().equals("program_link")).toList();
            assertEquals(List.of(true, true, true, false), links.stream()
                .map(record -> record.getAsJsonObject("data").get("successful").getAsBoolean()).toList());
            assertTrue(links.stream().allMatch(record -> record.get("stackSite").getAsString().equals("change")));
            CaptureResources.bufferData(-1, 1, GL15.GL_STATIC_DRAW);
            assertEquals(CaptureStatus.State.COMPLETE, session.status().state());
            assertTrue(session.request(CaptureSession.Mode.NEXT_FRAME));
            session.beginFrame(11, Map::of);
            CaptureResources.bufferData(-1, 1, GL15.GL_STATIC_DRAW);
            assertEquals(CaptureStatus.State.FAILED, session.status().state());
            session.endFrame(true);
        } finally {
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            GLSMBuffers.glBindBuffer(GL31.GL_UNIFORM_BUFFER, 0);
            GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, 0);
            buffers.forEach(GLSMBuffers::glDeleteBuffers);
            programs.forEach(GLSMPrograms::glDeleteProgram);
            GLStateManager.retireDisplayContext(identity);
        }
    }

    private static int buffer(List<Integer> buffers) {
        int buffer = GLSMBuffers.glGenBuffers();
        buffers.add(buffer);
        return buffer;
    }

    private static List<JsonObject> storage(List<JsonObject> records, String type, int name) {
        return records.stream().filter(record -> record.get("type").getAsString().equals("resource"))
            .filter(record -> record.get("resourceType").getAsString().equals(type)
                && record.get("nativeName").getAsInt() == name && record.get("action").getAsString().equals("storage")).toList();
    }

    private static void assertSameResourceAcrossGenerations(List<JsonObject> records) {
        long id = records.getFirst().get("resourceId").getAsLong();
        long generation = 0;
        for (JsonObject record : records) {
            assertEquals(id, record.get("resourceId").getAsLong());
            assertTrue(record.get("storageGeneration").getAsLong() > generation);
            generation = record.get("storageGeneration").getAsLong();
        }
    }

    private static void verifyRelinking(int program, int binaryProgram) {
        int vertex = compile(GL20.GL_VERTEX_SHADER, "#version 330 core\nvoid main() { gl_Position = vec4(0.0); }");
        int fragment = compile(GL20.GL_FRAGMENT_SHADER, "#version 330 core\nout vec4 color; void main() { color = vec4(1.0); }");
        try {
            GLSMPrograms.glAttachShader(program, vertex);
            GLSMPrograms.glAttachShader(program, fragment);
            GL41.glProgramParameteri(program, GL41.GL_PROGRAM_BINARY_RETRIEVABLE_HINT, GL11.GL_TRUE);
            GLSMPrograms.glLinkProgram(program);
            assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(program, GL20.GL_LINK_STATUS));
            GLSMPrograms.glLinkProgram(program);
            assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(program, GL20.GL_LINK_STATUS));
            ByteBuffer binary = BufferUtils.createByteBuffer(GL20.glGetProgrami(program, GL41.GL_PROGRAM_BINARY_LENGTH));
            IntBuffer length = BufferUtils.createIntBuffer(1);
            IntBuffer format = BufferUtils.createIntBuffer(1);
            GLSMPrograms.glGetProgramBinary(program, length, format, binary);
            binary.limit(length.get(0));
            GLSMPrograms.glProgramBinary(binaryProgram, format.get(0), binary);
            assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(binaryProgram, GL20.GL_LINK_STATUS));
            GLSMPrograms.glShaderSource(fragment, "invalid shader");
            GLSMPrograms.glCompileShader(fragment);
            assertEquals(GL11.GL_FALSE, GL20.glGetShaderi(fragment, GL20.GL_COMPILE_STATUS));
            GLSMPrograms.glLinkProgram(program);
            assertEquals(GL11.GL_FALSE, GL20.glGetProgrami(program, GL20.GL_LINK_STATUS));
        } finally {
            GLSMPrograms.glDeleteShader(vertex);
            GLSMPrograms.glDeleteShader(fragment);
        }
    }

    private static int compile(int type, String source) {
        int shader = GLSMPrograms.glCreateShader(type);
        GLSMPrograms.glShaderSource(shader, source);
        GLSMPrograms.glCompileShader(shader);
        assertEquals(GL11.GL_TRUE, GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS), () -> GL20.glGetShaderInfoLog(shader));
        return shader;
    }
}

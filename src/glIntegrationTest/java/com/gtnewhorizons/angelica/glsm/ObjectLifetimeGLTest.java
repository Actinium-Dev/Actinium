package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackendCandidates;
import com.gtnewhorizons.angelica.glsm.dsa.DSAARB;
import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import com.gtnewhorizons.angelica.lwjgl3.Lwjgl3GLRenderBackend;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.ContextCapabilities;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GLCapabilitiesOverride;
import org.mockito.MockMakers;

import java.util.Set;
import java.util.concurrent.FutureTask;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.withSettings;

class ObjectLifetimeGLTest extends GLStateManagerIntegrationFixture.WithDisplay {
    private static RenderBackend backend;

    @BeforeAll
    static void installBackend() {
        // Reserve real names and control when GLSM sees them. Drivers need not recycle the last deleted name.
        backend = mock(RenderBackend.class, withSettings().mockMaker(MockMakers.SUBCLASS)
            .defaultAnswer(delegatesTo(new Lwjgl3GLRenderBackend())));
        doReturn(Integer.MAX_VALUE).when(backend).getPriority();
        RenderBackendCandidates.register(() -> backend);
        assertSame(backend, BackendManager.RENDER_BACKEND);
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.markSplashComplete("ObjectLifetimeGLTest");
    }

    @AfterEach
    void clearReservedNames() {
        reset(backend);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void reissuedFramebufferDropsAttachmentsAndBothBindings(boolean dsa) {
        if (dsa) assumeTrue(GL.getCapabilities().OpenGL45);
        int id = GL30.glGenFramebuffers();
        int texture = GLSMTextures.glGenTextures();
        try {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, id);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
            GLSMFramebuffer.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, texture, 0);
            GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, 0, 0);
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            var state = GLStateManager.ctx();
            assertTrue(state.framebufferTextures.containsKey(id));
            assertTrue(state.framebufferStates.containsKey(id));
            if (dsa) {
                doReturn(id).when(backend).createFramebuffers();
                assertEquals(id, new DSAARB().createFramebuffer());
            } else {
                doReturn(id).when(backend).genFramebuffers();
                assertEquals(id, GLSMFramebuffer.glGenFramebuffers());
            }
            assertFalse(state.framebufferTextures.containsKey(id));
            assertFalse(state.framebufferStates.containsKey(id));
            assertEquals(0, GLSMFramebuffer.getDrawFramebuffer());
            assertEquals(0, GLSMFramebuffer.getReadFramebuffer());
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, id);
            assertEquals(id, GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
            assertEquals(id, GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING));
            assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError());
        } finally {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            GLSMFramebuffer.glDeleteFramebuffers(id);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            GLSMTextures.glDeleteTextures(texture);
        }
    }

    @Test
    void reissuedVertexArrayDropsThePreviousElementBuffer() {
        int id = GL30.glGenVertexArrays();
        int elementBuffer = GLSMBuffers.glGenBuffers();
        try {
            GLSMVertexInput.glBindVertexArray(id);
            GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, elementBuffer);
            GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 0);
            GL30.glBindVertexArray(0);
            assertEquals(elementBuffer, GLSMQueries.glGetInteger(GL15.GL_ELEMENT_ARRAY_BUFFER_BINDING));
            doReturn(id).when(backend).genVertexArrays();
            assertEquals(id, GLSMVertexInput.glGenVertexArrays());
            assertFalse(GLStateManager.ctx().vaos.vaoMap.containsKey(id));
            GLSMVertexInput.glBindVertexArray(id);
            assertEquals(id, GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING));
            assertEquals(0, GLSMQueries.glGetInteger(GL15.GL_ELEMENT_ARRAY_BUFFER_BINDING));
            assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError());
        } finally {
            GLSMVertexInput.glBindVertexArray(0);
            GLSMVertexInput.glDeleteVertexArrays(id);
            GLSMBuffers.glDeleteBuffers(elementBuffer);
        }
    }

    @Test
    void reissuedProgramBindsAfterTheDriverRefusedItsOldName() {
        int id = GL20.glCreateProgram();
        try {
            GLSMPrograms.glUseProgram(id);
            assertEquals(GL11.GL_INVALID_OPERATION, GL11.glGetError());
            assertEquals(id, GLStateManager.ctx().activeProgram);
            doReturn(id).when(backend).createProgram();
            assertEquals(id, GLSMPrograms.glCreateProgram());
            assertEquals(0, GLSMQueries.glGetInteger(GL20.GL_CURRENT_PROGRAM));
            attach(id, GL20.GL_VERTEX_SHADER, "#version 330 core\nvoid main() { gl_Position = vec4(0.0); }");
            attach(id, GL20.GL_FRAGMENT_SHADER, "#version 330 core\nout vec4 color; void main() { color = vec4(1.0); }");
            GLSMPrograms.glLinkProgram(id);
            assertEquals(GL11.GL_TRUE, GLSMPrograms.glGetProgrami(id, GL20.GL_LINK_STATUS), () -> GLSMPrograms.glGetProgramInfoLog(id));
            GLSMPrograms.glUseProgram(id);
            assertEquals(id, GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM));
            assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError());
        } finally {
            GLSMPrograms.glUseProgram(0);
            GLSMPrograms.glDeleteProgram(id);
        }
    }

    private static void attach(int program, int type, String source) {
        int shader = GLSMPrograms.glCreateShader(type);
        try {
            GLSMPrograms.glShaderSource(shader, source);
            GLSMPrograms.glCompileShader(shader);
            assertEquals(GL11.GL_TRUE, GLSMPrograms.glGetShaderi(shader, GL20.GL_COMPILE_STATUS));
            GLSMPrograms.glAttachShader(program, shader);
        } finally {
            GLSMPrograms.glDeleteShader(shader);
        }
    }

    @Test
    void reissuedSamplerIsForgottenOnEveryTextureUnit() {
        assumeTrue(GL.getCapabilities().OpenGL33);
        // The SDL fixture owns the context, so the legacy Display cannot discover its sampler support.
        ContextCapabilities previous = GLStateManager.capabilities;
        boolean ffpEnabled = ShaderManager.getInstance().isEnabled();
        Set<String> advertised = GLCapabilitiesOverride.get();
        try {
            GLCapabilitiesOverride.set(Set.of("OpenGL33"));
            GLStateManager.capabilities = new ContextCapabilities();
        } finally {
            GLCapabilitiesOverride.set(advertised);
        }
        RenderSystem.initRenderer();
        int id = GL33.glGenSamplers();
        try {
            for (int unit = 0; unit < 2; unit++) {
                GLSMTextures.glBindSampler(unit, id);
                GL33.glBindSampler(unit, 0);
            }
            doReturn(id).when(backend).genSamplers();
            assertEquals(id, GLSMTextures.glGenSamplers());
            for (int unit = 0; unit < 2; unit++) {
                RenderSystem.bindSamplerToUnit(unit, id);
                assertEquals(id, GL30.glGetIntegeri(GL33.GL_SAMPLER_BINDING, unit));
            }
            assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError());
        } finally {
            GLSMTextures.glDeleteSamplers(id);
            if (!ffpEnabled) ShaderManager.disable();
            GLStateManager.capabilities = previous;
        }
    }

    @Test
    void creationRequiresAContextOnTheCallingThread() throws Exception {
        // A missed guard must fail the assertion without calling a native function on this thread.
        doReturn(0).when(backend).genFramebuffers();
        doReturn(0).when(backend).createProgram();
        doReturn(0).when(backend).genVertexArrays();
        doReturn(0).when(backend).genSamplers();
        withoutContext(() -> {
            assertThrows(IllegalStateException.class, GLSMFramebuffer::glGenFramebuffers);
            assertThrows(IllegalStateException.class, GLSMPrograms::glCreateProgram);
            assertThrows(IllegalStateException.class, GLSMVertexInput::glGenVertexArrays);
            assertThrows(IllegalStateException.class, GLSMTextures::glGenSamplers);
        });
    }

    @Test
    void rejectedWorkerBindsLeaveTheMainThreadsGenericAndIndexedBindingsAlone() throws Exception {
        int bound = GLSMBuffers.glGenBuffers();
        int other = GLSMBuffers.glGenBuffers();
        try {
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, bound);
            GLSMBuffers.glBindBuffer(GL31.GL_UNIFORM_BUFFER, bound);
            GLSMBuffers.glBufferData(GL31.GL_UNIFORM_BUFFER, 64L, GL15.GL_STATIC_DRAW);
            GLSMBuffers.glBindBufferRange(GL31.GL_UNIFORM_BUFFER, 1, bound, 0, 16);
            // A native call without a current context can abort the VM on LWJGL 3.
            doThrow(IllegalStateException.class).when(backend).bindBuffer(GL15.GL_ARRAY_BUFFER, other);
            doThrow(IllegalStateException.class).when(backend).bindBufferBase(GL31.GL_UNIFORM_BUFFER, 1, other);
            doThrow(IllegalStateException.class).when(backend).bindBufferRange(GL31.GL_UNIFORM_BUFFER, 1, other, 0, 32);
            withoutContext(() -> {
                assertThrows(IllegalStateException.class, () -> GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, other));
                assertThrows(IllegalStateException.class, () -> GLSMBuffers.glBindBufferBase(GL31.GL_UNIFORM_BUFFER, 1, other));
                assertThrows(IllegalStateException.class, () -> GLSMBuffers.glBindBufferRange(GL31.GL_UNIFORM_BUFFER, 1, other, 0, 32));
            });
            assertEquals(bound, GLSMBuffers.getBoundVBO());
            assertEquals(bound, GLSMQueries.glGetInteger(GL31.GL_UNIFORM_BUFFER_BINDING));
            assertEquals(bound, GLSMBuffers.getIndexedBufferBinding(GL31.GL_UNIFORM_BUFFER, 1));
            assertEquals(16, GLSMQueries.glGetInteger64i(GL31.GL_UNIFORM_BUFFER_SIZE, 1));
        } finally {
            GLSMBuffers.glDeleteBuffers(bound);
            GLSMBuffers.glDeleteBuffers(other);
        }
    }

    @Test
    void workerDebugGroupsDoNotChangeMainThreadDepth() throws Exception {
        int depth = GLSMQueries.glGetInteger(GL43.GL_DEBUG_GROUP_STACK_DEPTH);
        withoutContext(() -> GLSMDraws.glPushDebugGroup(GL43.GL_DEBUG_SOURCE_APPLICATION, 0, "worker"));
        assertEquals(depth, GLSMQueries.glGetInteger(GL43.GL_DEBUG_GROUP_STACK_DEPTH));
        GLSMDraws.glPushDebugGroup(GL43.GL_DEBUG_SOURCE_APPLICATION, 0, "main");
        try {
            withoutContext(GLSMDraws::glPopDebugGroup);
            assertEquals(depth + 1, GLSMQueries.glGetInteger(GL43.GL_DEBUG_GROUP_STACK_DEPTH));
        } finally {
            GLSMDraws.glPopDebugGroup();
        }
    }

    private static void withoutContext(Runnable action) throws Exception {
        FutureTask<Void> task = new FutureTask<>(() -> {
            assertFalse(backend.hasContextOnThread());
            action.run();
            return null;
        });
        new Thread(task, "glsm-no-context").start();
        task.get();
    }
}

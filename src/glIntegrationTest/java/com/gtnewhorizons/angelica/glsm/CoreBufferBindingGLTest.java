package com.gtnewhorizons.angelica.glsm;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL43;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class CoreBufferBindingGLTest extends GLStateManagerIntegrationFixture {
    private static boolean previousProfile;

    @BeforeAll
    static void createGlContext() {
        createGlContext(true);
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("CoreBufferBindingGLTest");
        previousProfile = RenderSystem.isCoreProfile();
        RenderSystem.setContextProfile(GL11.glGetInteger(GL32.GL_CONTEXT_PROFILE_MASK));
        assertTrue(RenderSystem.isCoreProfile());
    }

    @AfterAll
    static void restoreProfile() {
        RenderSystem.setContextProfile(previousProfile ? GL32.GL_CONTEXT_CORE_PROFILE_BIT : 0);
    }

    @ParameterizedTest
    @ValueSource(ints = {GL31.GL_UNIFORM_BUFFER, GL43.GL_SHADER_STORAGE_BUFFER})
    void rejectedNamesKeepBothBindingsAndTheDriverError(int target) {
        boolean storage = target == GL43.GL_SHADER_STORAGE_BUFFER;
        assumeTrue(!storage || GL.getCapabilities().GL_ARB_shader_storage_buffer_object);
        int binding = storage ? GL43.GL_SHADER_STORAGE_BUFFER_BINDING : GL31.GL_UNIFORM_BUFFER_BINDING;
        int live = GLSMBuffers.glGenBuffers();
        int removed = GLSMBuffers.glGenBuffers();
        try {
            GLSMBuffers.glBindBufferRange(target, 1, removed, 0, 16);
            assertEquals(removed, GLSMBuffers.getIndexedBufferBinding(target, 1));
            GLSMBuffers.glBindBufferBase(target, 1, live);
            GLSMBuffers.glBufferData(target, 32L, GL15.GL_DYNAMIC_DRAW);
            GLSMBuffers.glDeleteBuffers(BufferUtils.createIntBuffer(1).put(0, removed));
            assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError());
            GLSMBuffers.glBindBufferBase(target, 1, removed);
            checkRejection(target, binding, live);
            GLSMBuffers.glBindBufferRange(target, 1, removed, 0, 16);
            checkRejection(target, binding, live);
            GLSMBuffers.glBindBuffer(target, removed);
            checkRejection(target, binding, live);
        } finally {
            GLSMBuffers.glDeleteBuffers(live);
        }
    }

    private static void checkRejection(int target, int binding, int live) {
        assertEquals(GL11.GL_INVALID_OPERATION, GLSMQueries.glGetError());
        assertEquals(live, GL11.glGetInteger(binding));
        assertEquals(live, GL30.glGetIntegeri(binding, 1));
        assertEquals(live, GLSMBuffers.getIndexedBufferBinding(target, 1));
        var state = GLStateManager.ctx();
        assertEquals(live, target == GL31.GL_UNIFORM_BUFFER ? state.boundOtherBuffers.get(target) : state.boundStorageBuffer);
        assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError());
    }
}

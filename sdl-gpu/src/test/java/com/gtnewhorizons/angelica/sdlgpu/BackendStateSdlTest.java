package com.gtnewhorizons.angelica.sdlgpu;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.suite.BackendOrderingSuite;
import com.gtnewhorizons.angelica.glsm.suite.BackendStateSuite;
import com.gtnewhorizons.angelica.glsm.suite.LogicOpSuite;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL43;

import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;
import java.util.ArrayList;
import java.util.HashSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BackendStateSdlTest extends SdlDeviceFixture implements BackendStateSuite, BackendOrderingSuite, LogicOpSuite {
    @BeforeEach
    void beginFrame() {
        backend.onFrameBegin();
    }

    @AfterEach
    void endFrame() {
        backend.onFrameEnd();
    }

    @Test
    void offscreenExtensionQueriesAgreeWithHostCapabilities() {
        var indexed = new ArrayList<String>();
        int count = backend.getInteger(GL30.GL_NUM_EXTENSIONS);
        for (int i = 0; i < count; i++) indexed.add(backend.getStringi(GL11.GL_EXTENSIONS, i));
        assertFalse(indexed.isEmpty());
        assertEquals(count, new HashSet<>(indexed).size());
        assertEquals(String.join(" ", indexed), backend.getString(GL11.GL_EXTENSIONS));
        assertEquals(indexed, SDLGPURenderBackend.advertisedCapabilities().stream()
            .filter(name -> name.startsWith("GL_")).toList());
    }

    @Test
    void internalStorageSlotsRemainAvailableBeyondTheShaderPackLimit() {
        int slot = backend.getInteger(GL43.GL_MAX_SHADER_STORAGE_BUFFER_BINDINGS);
        assertTrue(slot < backend.getShaderStorageBindingLimit());
        int buffer = GLStateManager.glGenBuffers();
        try {
            GLStateManager.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, slot, buffer);
            assertEquals(buffer, GLStateManager.glGetIntegeri(GL43.GL_SHADER_STORAGE_BUFFER_BINDING, slot));
            assertEquals(buffer, backend.getIntegerIndexed(GL43.GL_SHADER_STORAGE_BUFFER_BINDING, slot));
            assertEquals(GL11.GL_NO_ERROR, GLStateManager.glGetError());
        } finally {
            GLStateManager.glDeleteBuffers(buffer);
        }
        assertEquals(0, GLStateManager.glGetIntegeri(GL43.GL_SHADER_STORAGE_BUFFER_BINDING, slot));
        assertEquals(0, backend.getIntegerIndexed(GL43.GL_SHADER_STORAGE_BUFFER_BINDING, slot));
    }

    @Test
    void nullTypedTransfersPreserveTheUniformStore() {
        int buffer = backend.genBuffers();
        int target = GL31.GL_UNIFORM_BUFFER;
        int usage = GL15.GL_DYNAMIC_DRAW;
        try {
            backend.bindBuffer(target, buffer);
            IntBuffer original = BufferUtils.createIntBuffer(2).put(0, 123).put(1, -456);
            backend.bufferData(target, original, usage);
            backend.bufferData(target, (ShortBuffer) null, usage);
            backend.bufferData(target, (IntBuffer) null, usage);
            backend.bufferData(target, (FloatBuffer) null, usage);
            backend.bufferData(target, (DoubleBuffer) null, usage);
            backend.bufferSubData(target, 0, (ShortBuffer) null);
            backend.bufferSubData(target, 0, (IntBuffer) null);
            backend.bufferSubData(target, 0, (FloatBuffer) null);
            backend.bufferSubData(target, 0, (DoubleBuffer) null);
            backend.namedBufferData(buffer, (FloatBuffer) null, usage);
            IntBuffer actual = BufferUtils.createIntBuffer(2);
            backend.getBufferSubData(target, 0, actual);
            assertEquals(original, actual);
        } finally {
            backend.deleteBuffers(buffer);
        }
    }

    @Test
    void nullTypedPixelsStillSpecifyProxyDimensions() {
        int proxy = GL11.GL_PROXY_TEXTURE_2D;
        int rgba = GL11.GL_RGBA;
        int bytes = GL11.GL_UNSIGNED_BYTE;
        backend.texImage2D(proxy, 0, rgba, 4, 4, 0, rgba, bytes, (IntBuffer) null);
        assertEquals(4, backend.getTexLevelParameteri(proxy, 0, GL11.GL_TEXTURE_WIDTH));
        backend.texImage2D(proxy, 0, rgba, 8, 8, 0, rgba, bytes, (FloatBuffer) null);
        assertEquals(8, backend.getTexLevelParameteri(proxy, 0, GL11.GL_TEXTURE_WIDTH));
        backend.texImage2D(proxy, 0, rgba, 16, 16, 0, rgba, bytes, (DoubleBuffer) null);
        assertEquals(16, backend.getTexLevelParameteri(proxy, 0, GL11.GL_TEXTURE_WIDTH));
        backend.texImage3D(GL12.GL_PROXY_TEXTURE_3D, 0, rgba, 8, 8, 4, 0, rgba, bytes, (IntBuffer) null);
        assertEquals(4, backend.getTexLevelParameteri(GL12.GL_PROXY_TEXTURE_3D, 0, GL12.GL_TEXTURE_DEPTH));
    }
}

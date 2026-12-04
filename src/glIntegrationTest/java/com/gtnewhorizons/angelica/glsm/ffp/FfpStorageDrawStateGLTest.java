package com.gtnewhorizons.angelica.glsm.ffp;

import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.streaming.GpuModelDrawState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;

import java.nio.ByteBuffer;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;
import static org.junit.jupiter.api.Assertions.assertEquals;

class FfpStorageDrawStateGLTest extends GLStateManagerIntegrationFixture {
    @BeforeEach
    void initializeState() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("FfpStorageDrawStateGLTest");
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.recreateDefaultVertexArray();
    }

    @Test
    void changingStorageRangeUpdatesTheBoundProgramWithoutAFrameAdvance() {
        final String vertex = """
            #version 330 core
            uniform int actinium_CubePartBase;
            out vec4 storageRange;
            void main() {
                vec2 p = gl_VertexID == 0 ? vec2(-1.0, -1.0)
                    : gl_VertexID == 1 ? vec2(3.0, -1.0) : vec2(-1.0, 3.0);
                gl_Position = vec4(p, 0.0, 1.0);
                storageRange = vec4(float(actinium_CubePartBase) / 255.0, 0.0, 0.0, 1.0);
            }
            """;
        final String fragment = """
            #version 330 core
            in vec4 storageRange;
            out vec4 color;
            void main() { color = storageRange; }
            """;
        final Program program = Program.create(VertexKey.fromState(false, false, false, false, 0),
            FragmentKey.fromState(), vertex, fragment);
        final Uniforms uniforms = new Uniforms();
        final int previousProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        final int previousBase = GpuModelDrawState.partBase();
        try {
            RENDER_BACKEND.useProgram(program.getProgramId());
            GL11.glViewport(0, 0, 64, 64);
            GL11.glDisable(GL11.GL_DEPTH_TEST);
            GL11.glDisable(GL11.GL_BLEND);
            GL11.glDisable(GL11.GL_CULL_FACE);
            final ByteBuffer pixel = BufferUtils.createByteBuffer(4);
            for (int base : new int[] {37, 123, 0, 123}) {
                GpuModelDrawState.setPartBase(base);
                uniforms.upload(program);
                GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
                GL11.glReadPixels(32, 32, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
                assertEquals(base, pixel.get(0) & 255, 1);
            }
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GpuModelDrawState.setPartBase(previousBase);
            RENDER_BACKEND.useProgram(previousProgram);
            program.destroy();
            uniforms.destroy();
            GLSMVertexInput.glBindVertexArray(0);
        }
    }
}

package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL20;
import org.lwjgl.util.spvc.Spvc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VertexInputLinkTest {
    private final ShaderManager manager = new ShaderManager(new Device());
    private final int program = manager.createProgram();
    private final ShaderManager.ProgramObject linked = manager.getProgram(program);

    @AfterEach
    void release() {
        manager.releaseProgramFinal(program);
    }

    @Test
    void reservesOnlyActiveInputsAndHonorsExplicitAndApiLocations() {
        linked.attribLocationBindings.put("pinned", 3);
        linked.attribLocationBindings.put("tint", 0);
        for (int i = 1; i < 16; i++) linked.attribLocationBindings.put("absent" + i, i);
        link("""
            const int n = 1 + 1;
            layout(location = 15) in vec4 pinned;
            layout(location = 2) in mat2 axes[n];
            in ivec2 tint;
            in mat3 transforms[n];
            in vec4 unused[16];
            void main() {
                gl_Position = pinned + vec4(axes[1][1], vec2(tint)) + vec4(transforms[1][0], 1);
            }
            """);
        assertTrue(linked.linked, linked.infoLog);
        assertEquals(15, linked.resolvedAttribLocations.getInt("pinned"));
        assertEquals(2, linked.resolvedAttribLocations.getInt("axes"));
        assertEquals(0, linked.resolvedAttribLocations.getInt("tint"));
        assertEquals(-1, linked.resolvedAttribLocations.getInt("unused"));
        assertEquals(Spvc.SPVC_BASETYPE_INT32, linked.vertexInputBaseType[0]);
        assertEquals(12, Integer.bitCount(linked.vertexInputMask));
        for (int i = 2; i < 6; i++) assertEquals("axes", linked.vertexInputName[i]);
        int base = linked.resolvedAttribLocations.getInt("transforms");
        assertTrue(base >= 6 && base + 6 <= 15);
        for (int i = base; i < base + 6; i++) assertEquals(3, linked.vertexInputVecSize[i]);
        for (var input : ShaderManager.reflectStage(linked.vertexSpirv, true).vsInputs()) {
            int location = linked.resolvedAttribLocations.getInt(input.name());
            if (input.slots() == 0) assertEquals(-1, location, input.name());
            else assertEquals(location, input.originalLocation(), input.name());
        }
    }

    @Test
    void fillsTwoHolesWithoutSplittingAMatrix() {
        link("""
            layout(location = 4) in vec4 fence;
            layout(location = 7) in mat3 tail[3];
            in float x, y;
            in mat4 basis;
            void main() { gl_Position = basis * (fence + vec4(tail[0][2], x + y)); }
            """);
        assertTrue(linked.linked, linked.infoLog);
        assertEquals(0, linked.resolvedAttribLocations.getInt("basis"));
        assertEquals(16, Integer.bitCount(linked.vertexInputMask));
        int x = linked.resolvedAttribLocations.getInt("x");
        int y = linked.resolvedAttribLocations.getInt("y");
        assertTrue(x == 5 && y == 6 || x == 6 && y == 5);
    }

    @Test
    void rejectsAnActiveInputBeyondTheAvailableSlots() {
        link("""
            layout(location = 0) in mat4 transforms[4];
            in float weight;
            void main() { gl_Position = transforms[3] * vec4(weight); }
            """);
        assertFalse(linked.linked);
        assertTrue(linked.infoLog.contains("transforms"), linked.infoLog);
        assertTrue(linked.infoLog.contains("weight"), linked.infoLog);
        assertTrue(linked.infoLog.contains("17"), linked.infoLog);
    }

    private void link(String vertex) {
        attach(GL20.GL_VERTEX_SHADER, vertex);
        attach(GL20.GL_FRAGMENT_SHADER, "layout(location=0) out vec4 c; void main(){ c=vec4(1); }");
        manager.linkProgram(program);
    }

    private void attach(int type, String body) {
        int shader = manager.createShader(type);
        manager.shaderSource(shader, "#version 460 core\n" + body);
        manager.compileShader(shader);
        assertTrue(manager.isCompiled(shader), () -> manager.getShaderInfoLog(shader));
        manager.attachShader(program, shader);
        manager.deleteShader(shader);
    }
}

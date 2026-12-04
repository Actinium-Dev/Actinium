package com.gtnewhorizons.angelica.sdlgpu.shader;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL20;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShaderObjectNameTest {
    @Test
    void arbObjectNamesIdentifyOnlyTheirOwnType() {
        ShaderManager shaders = new ShaderManager(null);
        int vertex = shaders.createShader(GL20.GL_VERTEX_SHADER);
        int fragment = shaders.createShader(GL20.GL_FRAGMENT_SHADER);
        int program = shaders.createProgram();

        assertTrue(shaders.isProgram(program));
        assertFalse(shaders.isShader(program));
        for (int shader : new int[]{vertex, fragment}) {
            assertTrue(shaders.isShader(shader));
            assertFalse(shaders.isProgram(shader));
        }
    }
}

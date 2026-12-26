package com.gtnewhorizons.angelica.glsm.shader;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL20;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SpirvShaderTranslatorTest {
    @Test
    void cachedDefaultsFollowTheCompiledBranchAndPreserveOpenGlVertexIds() {
        String source = """
            #version 330 core
            #define R 0.8
            #if 1
            uniform float scale = R;
            #else
            uniform float scale = 9.0;
            #endif
            void main() { gl_Position = vec4(float(gl_VertexID + gl_InstanceID) * scale); }
            """;
        var first = SpirvShaderTranslator.toGLES(source, GL20.GL_VERTEX_SHADER, "default.vert");
        var cached = SpirvShaderTranslator.toGLES(source, GL20.GL_VERTEX_SHADER, "cached.vert");
        assertArrayEquals(new int[] {Float.floatToRawIntBits(0.8f)}, first.uniformDefaults().get("scale"));
        assertArrayEquals(first.uniformDefaults().get("scale"), cached.uniformDefaults().get("scale"));
        var nativeEs = SpirvShaderTranslator.toGLES(first.source(), GL20.GL_VERTEX_SHADER, "native.vert");
        assertTrue(nativeEs.uniformDefaults().isEmpty());
    }
}

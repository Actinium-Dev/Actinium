package com.gtnewhorizons.angelica.sdlgpu;

import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL43;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NativeSamplerBindingsTest extends MipSamplingFixture {
    @ParameterizedTest
    @EnumSource(Stage.class)
    void readsAndQueriesInitialUnitsAfterOverridesAndRelink(Stage stage) {
        textures();
        int program = sampledProgram(stage, """
            uniform sampler2D first;
            layout(binding=3) uniform sampler2D src;
            uniform sampler2D second;
            layout(binding=2) uniform sampler2D bitand[1];
            """, """
            vec4(texelFetch(src, ivec2(0), 0).r, texelFetch(bitand[0], ivec2(0), 0).r,
                 texelFetch(first, ivec2(0), 0).r, texelFetch(second, ivec2(0), 0).r)""");
        int source = checkUnit(program, "src", 3);
        int layer = checkUnit(program, "bitand[0]", 2);
        assertEquals(layer, backend.getUniformLocation(program, "bitand"));
        checkUnit(program, "second", 0);
        assertSample(stage, .5f, .375f, .125f, .125f);
        backend.uniform1i(source, 0);
        backend.uniform1iv(layer, BufferUtils.createIntBuffer(1).put(0, 1));
        checkUnit(program, "src", 0);
        checkUnit(program, "bitand", 1);
        assertSample(stage, .125f, .25f, .125f, .125f);
        relink(program);
        checkUnit(program, "src", 3);
        checkUnit(program, "bitand", 2);
        assertSample(stage, .5f, .375f, .125f, .125f);
    }

    @ParameterizedTest
    @EnumSource(Stage.class)
    void movedSamplerKeepsItsDeclaredUnit(Stage stage) {
        textures();
        var declarations = new StringBuilder("layout(binding=3) uniform sampler2D src;\n");
        var sum = new StringBuilder("0.");
        for (int i = 0; i < ContextState.MAX_SAMPLERS; i++) {
            declarations.append("uniform sampler2D filter").append(i).append(";\n");
            sum.append("+textureLod(filter").append(i).append(",vec2(.5),0).r");
        }
        int program = sampledProgram(stage, declarations.toString(),
            "vec4(texelFetch(src, ivec2(0), 0).r, (" + sum + ") / " + ContextState.MAX_SAMPLERS + ".0, 0, 1)");
        int source = checkUnit(program, "src", 3);
        assertSample(stage, .5f, .125f, 0, 1);
        backend.uniform1i(source, 0);
        assertSample(stage, .125f, .125f, 0, 1);
        relink(program);
        checkUnit(program, "src", 3);
        assertSample(stage, .5f, .125f, 0, 1);
    }

    @ParameterizedTest
    @EnumSource(Stage.class)
    void rejectsUnitsOutsideTheReportedTextureRange(Stage stage) {
        int limit = backend.getInteger(GL20.GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS);
        String binding = "layout(binding=" + limit + ") ";
        int program = backend.createProgram();
        try {
            if (stage == Stage.COMPUTE) {
                attach(program, GL43.GL_COMPUTE_SHADER, """
                    #version 460 core
                    layout(local_size_x=1) in;
                    layout(std430, binding=0) buffer Output { vec4 result; };
                    %suniform sampler2D src;
                    void main() { result = texelFetch(src, ivec2(0), 0); }
                    """.formatted(binding));
            } else {
                attach(program, GL20.GL_VERTEX_SHADER, vertex(stage == Stage.VERTEX ? binding : ""));
                attach(program, GL20.GL_FRAGMENT_SHADER, fragment(stage == Stage.FRAGMENT ? binding : ""));
            }
            backend.linkProgram(program);
            assertEquals(GL11.GL_FALSE, backend.getProgrami(program, GL20.GL_LINK_STATUS));
        } finally {
            backend.deleteProgram(program);
        }
    }

    @ParameterizedTest
    @CsvSource({"true,false", "false,true", "true,true"})
    void sharesTheExplicitUnitAcrossPrewarmedStages(boolean vertex, boolean fragment, @TempDir Path directory) {
        textures();
        String binding = "const int base = 1;\nlayout(binding = base + 2) ";
        String vs = vertex(vertex ? binding : "");
        String fs = fragment(fragment ? binding : "");
        ShaderManager.clearPrewarmCache();
        try {
            ShaderDiskCache.configure(directory, "sampler-binding");
            for (int pass = 0; pass < 2; pass++) {
                ShaderManager.clearPrewarmCache();
                ShaderManager.prewarmSpirv(vs, GL20.GL_VERTEX_SHADER);
                ShaderManager.prewarmSpirv(fs, GL20.GL_FRAGMENT_SHADER);
                int program = backend.createProgram();
                attach(program, GL20.GL_VERTEX_SHADER, vs);
                attach(program, GL20.GL_FRAGMENT_SHADER, fs);
                use(program);
                int source = checkUnit(program, "src", 3);
                assertSample(Stage.FRAGMENT, .5f, .5f, 0, 1);
                backend.uniform1i(source, 0);
                assertSample(Stage.FRAGMENT, .125f, .125f, 0, 1);
            }
        } finally {
            ShaderManager.clearPrewarmCache();
            ShaderDiskCache.resetForTesting();
        }
    }

    @Test
    void rebindingOneTexturePreservesOtherSamplersInBothStages() {
        textures();
        backend.activeTexture(GL13.GL_TEXTURE3);
        int replacement = backend.getInteger(GL11.GL_TEXTURE_BINDING_2D);
        backend.texParameteri(TARGET, GL12.GL_TEXTURE_MAX_LEVEL, 0);
        backend.activeTexture(GL13.GL_TEXTURE2);
        backend.texParameteri(TARGET, GL12.GL_TEXTURE_MAX_LEVEL, 0);

        int program = backend.createProgram();
        attach(program, GL20.GL_VERTEX_SHADER, """
            #version 460 core
            layout(location=0) in vec2 position;
            layout(binding=0) uniform sampler2D lightmap;
            layout(binding=2) uniform sampler2D records;
            flat out vec2 values;
            void main() {
                gl_Position = vec4(position, 0, 1);
                values = vec2(texelFetch(lightmap, ivec2(0), 0).r, texelFetch(records, ivec2(0), 0).r);
            }
            """);
        attach(program, GL20.GL_FRAGMENT_SHADER, """
            #version 460 core
            layout(binding=1) uniform sampler2D atlas;
            layout(binding=2) uniform sampler2D records;
            flat in vec2 values;
            out vec4 color;
            void main() {
                color = vec4(values, texelFetch(atlas, ivec2(0), 0).r, texelFetch(records, ivec2(0), 0).r);
            }
            """);
        use(program);
        backend.viewport(0, 0, 1, 1);
        backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
        backend.bindTexture(TARGET, replacement);
        backend.viewport(1, 0, 1, 1);
        backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
        backend.activeTexture(GL13.GL_TEXTURE0);

        float[] expected = {.125f, .375f, .25f, .375f, .125f, .5f, .25f, .5f};
        var pixels = BufferUtils.createByteBuffer(expected.length * Float.BYTES);
        backend.readPixels(0, 0, 2, 1, GL11.GL_RGBA, GL11.GL_FLOAT, pixels);
        float[] actual = new float[expected.length];
        pixels.asFloatBuffer().get(actual);
        assertArrayEquals(expected, actual, 1e-6f);
    }

    @Test
    void ignoresInactiveDeclarationsWhenChoosingTheUnit() {
        textures();
        int program = backend.createProgram();
        attach(program, GL20.GL_VERTEX_SHADER, vertex("layout(binding=3) "));
        attach(program, GL20.GL_FRAGMENT_SHADER, """
            #version 460 core
            layout(binding=2) uniform sampler2D src, activeTex;
            flat in float value;
            out vec4 color;
            void main() { color = vec4(value, texelFetch(activeTex, ivec2(0), 0).r, 0, 1); }
            """);
        use(program);
        checkUnit(program, "src", 3);
        assertSample(Stage.FRAGMENT, .5f, .375f, 0, 1);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 2})
    void rejectsConflictingExplicitUnitsBeforeDraw(int unit) {
        int program = backend.createProgram();
        try {
            attach(program, GL20.GL_VERTEX_SHADER, vertex("layout(binding=3) "));
            attach(program, GL20.GL_FRAGMENT_SHADER, fragment("layout(binding=" + unit + ") "));
            backend.linkProgram(program);
            assertEquals(GL11.GL_FALSE, backend.getProgrami(program, GL20.GL_LINK_STATUS));
        } finally {
            backend.deleteProgram(program);
        }
    }

    private static String vertex(String qualifier) {
        return """
            #version 460 core
            layout(location=0) in vec2 position;
            %suniform sampler2D src;
            flat out float value;
            void main() { gl_Position = vec4(position, 0, 1); value = texelFetch(src, ivec2(0), 0).r; }
            """.formatted(qualifier);
    }

    private static String fragment(String qualifier) {
        return """
            #version 460 core
            %suniform sampler2D src;
            flat in float value;
            out vec4 color;
            void main() { color = vec4(value, texelFetch(src, ivec2(0), 0).r, 0, 1); }
            """.formatted(qualifier);
    }

    private void textures() {
        colorTarget();
        float[] values = {.125f, .25f, .375f, .5f};
        for (int unit = 0; unit < values.length; unit++) {
            backend.activeTexture(GL13.GL_TEXTURE0 + unit);
            texture(TARGET);
            backend.texParameteri(TARGET, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            backend.texImage2D(TARGET, 0, GL30.GL_R32F, 1, 1, 0, GL11.GL_RED, GL11.GL_FLOAT,
                BufferUtils.createByteBuffer(Float.BYTES).putFloat(values[unit]).flip());
        }
        backend.activeTexture(GL13.GL_TEXTURE0);
    }

    private int checkUnit(int program, String name, int expected) {
        int location = backend.getUniformLocation(program, name);
        assertTrue(location >= 0, name);
        var value = BufferUtils.createIntBuffer(1).put(0, -1);
        backend.getUniformiv(program, location, value);
        assertEquals(expected, value.get(0), name);
        return location;
    }

    private void relink(int program) {
        backend.linkProgram(program);
        assertEquals(GL11.GL_TRUE, backend.getProgrami(program, GL20.GL_LINK_STATUS),
            () -> backend.getProgramInfoLog(program, 4096));
    }
}

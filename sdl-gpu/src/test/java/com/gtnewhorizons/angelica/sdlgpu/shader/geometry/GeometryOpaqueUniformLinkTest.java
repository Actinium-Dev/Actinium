package com.gtnewhorizons.angelica.sdlgpu.shader.geometry;

import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL32;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDLInit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("sdl-gpu-device")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class GeometryOpaqueUniformLinkTest {
    private final Device device = new Device();
    private ShaderManager shaders;

    @BeforeAll
    void start() {
        assertTrue(SDLInit.SDL_InitSubSystem(SDLInit.SDL_INIT_VIDEO), SDLError::SDL_GetError);
        assertTrue(device.createDevice(), SDLError::SDL_GetError);
        shaders = new ShaderManager(device);
    }

    @AfterAll
    void close() {
        if (shaders != null) shaders.shutdown();
        device.destroyDevice();
        SDLInit.SDL_QuitSubSystem(SDLInit.SDL_INIT_VIDEO);
    }

    @ParameterizedTest
    @CsvSource({
        "sampler2D, sampler2D, sampler2D, true",
        "sampler2D, samplerCube, sampler2D, false",
        "samplerCube, samplerCube, sampler2D, false",
        "image2D, image2D, image2D, true",
        "image2D, uimage2D, image2D, false"
    })
    void comparesActiveDeclarationsAcrossStages(String vertex, String geometry, String fragment, boolean linked) {
        int program = shaders.createProgram();
        try {
            attach(program, GL20.GL_VERTEX_SHADER, vertex, "void main(){ gl_Position = sampleValue(); }");
            attach(program, GL32.GL_GEOMETRY_SHADER, geometry, """
                layout(points) in;
                layout(points, max_vertices=1) out;
                void main(){ gl_Position = gl_in[0].gl_Position + sampleValue(); EmitVertex(); }
                """);
            attach(program, GL20.GL_FRAGMENT_SHADER, fragment, "out vec4 color; void main(){ color = sampleValue(); }");
            shaders.linkProgram(program);
            assertEquals(linked, shaders.isLinked(program), () -> shaders.getProgramInfoLog(program));
            if (!linked) assertTrue(shaders.getProgramInfoLog(program).contains("tex"), () -> shaders.getProgramInfoLog(program));
        } finally {
            shaders.releaseProgramFinal(program);
        }
    }

    @Test
    void inactiveGeometryResourceLeavesTheVertexBindingIntact() {
        int program = shaders.createProgram();
        try {
            attach(program, GL20.GL_VERTEX_SHADER, """
                #version 460 core
                layout(binding = 3) uniform sampler2D tex;
                void main() { gl_Position = textureLod(tex, vec2(0), 0); }
                """);
            attach(program, GL32.GL_GEOMETRY_SHADER, """
                #version 460 core
                layout(points) in;
                layout(points, max_vertices=1) out;
                layout(binding = 2) uniform samplerCube tex;
                void main() { gl_Position = gl_in[0].gl_Position; EmitVertex(); }
                """);
            attach(program, GL20.GL_FRAGMENT_SHADER, """
                #version 460 core
                out vec4 color;
                void main() { color = vec4(1); }
                """);
            shaders.linkProgram(program);
            assertTrue(shaders.isLinked(program), () -> shaders.getProgramInfoLog(program));
            assertEquals(3, shaders.getProgram(program).samplerTextureUnits.getInt("tex"));
        } finally {
            shaders.releaseProgramFinal(program);
        }
    }

    private void attach(int program, int stage, String type, String body) {
        String qualifier = switch (type) {
            case "image2D" -> "layout(r32f) readonly ";
            case "uimage2D" -> "layout(r32ui) readonly ";
            default -> "";
        };
        String value = switch (type) {
            case "sampler2D" -> "textureLod(tex, vec2(0), 0)";
            case "samplerCube" -> "textureLod(tex, vec3(1), 0)";
            default -> "vec4(imageLoad(tex, ivec2(0)))";
        };
        String source = "#version 460 core\n#define RESOURCE " + type + "\n" + qualifier
            + "uniform RESOURCE tex;\nvec4 sampleValue(){ return " + value + "; }\n" + body;
        attach(program, stage, source);
    }

    private void attach(int program, int stage, String source) {
        int shader = shaders.createShader(stage);
        try {
            shaders.shaderSource(shader, source);
            shaders.compileShader(shader);
            assertTrue(shaders.isCompiled(shader), () -> shaders.getShaderInfoLog(shader));
            shaders.attachShader(program, shader);
        } finally {
            shaders.deleteShader(shader);
        }
    }
}

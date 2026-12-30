package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import org.junit.jupiter.api.Tag;
import com.gtnewhorizons.angelica.spirv.reflect.StageVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL20;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDLInit;

import java.util.HashMap;

import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_SHADERSTAGE_FRAGMENT;

@Tag("sdl-gpu-device")
class FragmentVaryingLinkTest {
    @ParameterizedTest
    @ValueSource(strings = {"varyings", "block", "allActive"})
    void linkedFragmentUsesTheProducerLocations(String shape) {
        var device = new Device();
        assertTrue(SDLInit.SDL_InitSubSystem(SDLInit.SDL_INIT_VIDEO), SDLError::SDL_GetError);
        try {
            assertTrue(device.createDevice(), SDLError::SDL_GetError);
            var shaders = new ShaderManager(device);
            try {
                int program = shaders.createProgram();
                boolean block = shape.equals("block");
                boolean allActive = shape.equals("allActive");
                String outputs = block ? "out Payload { vec4 tint; vec2 uv; } payload;" : "out vec4 tint; out vec2 uv;";
                String inputs = block ? "in Payload { vec4 tint; vec2 uv; } payload;" : "in vec2 uv; in vec4 tint;";
                String prefix = block ? "payload." : "";
                attach(shaders, program, GL20.GL_VERTEX_SHADER, "flat out int tag; " + outputs
                    + "void main(){tag=1; " + prefix + "tint=vec4(1); " + prefix + "uv=vec2(0.25); gl_Position=vec4(0,0,0,1);}");
                String extra = allActive ? "flat in int tag;" : "in vec4 unusedColor; in float unusedFog;";
                attach(shaders, program, GL20.GL_FRAGMENT_SHADER, extra + inputs + "out vec4 result;"
                    + "vec4 shade(){return " + prefix + "tint * " + prefix + "uv.x;}"
                    + "void main(){result=shade()" + (allActive ? "*tag" : "") + ";}");
                shaders.linkProgram(program);
                var linked = shaders.getProgram(program);
                assertTrue(linked.linked, linked.infoLog);
                var vs = ShaderManager.reflectStage(linked.vertexSpirv, true);
                var fs = ShaderManager.reflectStage(linked.fragmentSpirv, false);
                var outputsByName = new HashMap<String, Integer>();
                for (var value : vs.outputs()) outputsByName.put(value.name(), value.location());
                final var activeInputs = fs.inputs().stream().filter(StageVariable::active).toList();
                assertEquals(block ? 1 : allActive ? 3 : 2, activeInputs.size());
                for (var value : activeInputs) assertEquals(outputsByName.get(value.name()), value.location(), value.name());
                var counts = fs.counts();
                linked.sdlFragmentShader = shaders.createSDLShader(linked.fragmentSpirv, SDL_GPU_SHADERSTAGE_FRAGMENT,
                    counts.numSamplers(), counts.numUBOs(), counts.numStorageBuffers(), counts.numStorageTextures());
                assertNotEquals(0L, linked.sdlFragmentShader, SDLError::SDL_GetError);
            } finally {
                shaders.shutdown();
            }
        } finally {
            device.destroyDevice();
            SDLInit.SDL_QuitSubSystem(SDLInit.SDL_INIT_VIDEO);
        }
    }

    private static void attach(ShaderManager shaders, int program, int stage, String body) {
        int id = shaders.createShader(stage);
        try {
            shaders.shaderSource(id, "#version 460 core\n" + body);
            shaders.compileShader(id);
            assertTrue(shaders.isCompiled(id), () -> shaders.getShaderInfoLog(id));
            shaders.attachShader(program, id);
        } finally {
            shaders.deleteShader(id);
        }
    }
}

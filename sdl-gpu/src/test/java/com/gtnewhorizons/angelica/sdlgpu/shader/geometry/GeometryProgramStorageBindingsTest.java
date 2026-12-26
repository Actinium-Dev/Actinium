package com.gtnewhorizons.angelica.sdlgpu.shader.geometry;

import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL32;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDLInit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("sdl-gpu-device")
class GeometryProgramStorageBindingsTest {
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void relinkingWithGeometryReservesOriginalVertexStorageBindings(boolean prewarm) {
        int writeSlot = ContextState.MAX_INDEXED_BUFFERS - 1;
        int readSlot = writeSlot - 1;
        int atomicSlot = writeSlot - 2;
        String vertex = """
            #version 460 core
            layout(std430, binding=%d) readonly buffer Source { int inputValue[]; };
            layout(std430, binding=%d) writeonly buffer Target { int outputValue[]; };
            layout(std430, binding=%d) buffer Totals { int sum; };
            void main() {
                int v = inputValue[gl_VertexID];
                outputValue[gl_VertexID] = v;
                atomicAdd(sum, v);
                gl_Position = vec4(v, 0, 0, 1);
            }
            """.formatted(readSlot, writeSlot, atomicSlot);
        var device = new Device();
        assertTrue(SDLInit.SDL_InitSubSystem(SDLInit.SDL_INIT_VIDEO), SDLError::SDL_GetError);
        try {
            assertTrue(device.createDevice(), SDLError::SDL_GetError);
            var shaders = new ShaderManager(device);
            try {
                int id = shaders.createProgram();
                int vs = attach(shaders, id, GL20.GL_VERTEX_SHADER, vertex, prewarm);
                int fs = attach(shaders, id, GL20.GL_FRAGMENT_SHADER, """
                    #version 460 core
                    layout(location=0) out vec4 color;
                    void main() { color = vec4(1); }
                    """, prewarm);
                shaders.linkProgram(id);
                var program = shaders.getProgram(id);
                assertTrue(program.linked, program.infoLog);
                assertEquals(1, program.vertexReflection.numReadonlyStorageBuffers());
                assertEquals(2, program.vertexReflection.numReadwriteStorageBuffers());
                var userSlots = new IntOpenHashSet(new int[]{readSlot, writeSlot, atomicSlot});
                assertEquals(userSlots, new IntOpenHashSet(program.vertexGraphicsBindingMap.roSsboGlSlots()));

                int gs = attach(shaders, id, GL32.GL_GEOMETRY_SHADER, """
                    #version 460 core
                    layout(points) in;
                    layout(points, max_vertices=1) out;
                    void main() { gl_Position = gl_in[0].gl_Position; EmitVertex(); }
                    """, prewarm);
                replaceSource(shaders, vs, "#version 460 core\nvoid main(){ gl_Position=vec4(1); }", prewarm);
                replaceSource(shaders, gs, """
                    #version 460 core
                    layout(triangles) in;
                    layout(points, max_vertices=1) out;
                    void main() { gl_Position = gl_in[0].gl_Position; EmitVertex(); }
                    """, prewarm);
                replaceSource(shaders, fs, """
                    #version 460 core
                    uniform vec4 replacement;
                    layout(location=0) out vec4 color;
                    void main() { color = replacement; }
                    """, prewarm);
                shaders.linkProgram(id);
                program = shaders.getProgram(id);
                assertTrue(program.linked, program.infoLog);
                var geometry = program.geometry;
                assertEquals(GeometryShaderCompiler.Topology.POINTS, geometry.plan().inputTopology());
                assertEquals(-1, shaders.getUniformLocation(id, "replacement"));
                assertEquals(0, shaders.getAttachedShaderCount(geometry.vertexComputeProgram()));
                assertEquals(0, shaders.getAttachedShaderCount(geometry.computeProgram()));
                assertEquals(0, shaders.getAttachedShaderCount(geometry.rasterProgram()));
                var bindings = geometry.vertexBindings();
                var internalSlots = new IntOpenHashSet(new int[]{bindings.metadataBinding(), bindings.vertexBinding(), bindings.outputBinding()});
                assertTrue(userSlots.stream().mapToInt(Integer::intValue).noneMatch(internalSlots::contains));
                var computeMap = shaders.getProgram(geometry.vertexComputeProgram()).computeBindingMap;
                assertEquals(new IntOpenHashSet(new int[]{readSlot, bindings.metadataBinding(), bindings.vertexBinding()}),
                    new IntOpenHashSet(computeMap.roSsboGlSlots()));
                assertEquals(new IntOpenHashSet(new int[]{writeSlot, atomicSlot, bindings.outputBinding()}),
                    new IntOpenHashSet(computeMap.rwSsboGlSlots()));

                shaders.detachShader(id, gs);
                assertFalse(shaders.isShader(gs));
                shaders.linkProgram(id);
                program = shaders.getProgram(id);
                assertTrue(program.linked, program.infoLog);
                assertNull(program.geometry);
                assertNull(shaders.getProgram(geometry.vertexComputeProgram()));
                assertNull(shaders.getProgram(geometry.computeProgram()));
                assertNull(shaders.getProgram(geometry.rasterProgram()));
            } finally {
                shaders.shutdown();
                ShaderManager.clearPrewarmCache();
            }
        } finally {
            device.destroyDevice();
            SDLInit.SDL_QuitSubSystem(SDLInit.SDL_INIT_VIDEO);
        }
    }

    private static void replaceSource(ShaderManager shaders, int shader, String source, boolean prewarm) {
        if (prewarm) ShaderManager.prewarmSpirv(source, shaders.getShaderType(shader));
        shaders.shaderSource(shader, source);
    }

    private static int attach(ShaderManager shaders, int program, int type, String source, boolean prewarm) {
        int shader = shaders.createShader(type);
        replaceSource(shaders, shader, source, prewarm);
        shaders.compileShader(shader);
        assertTrue(shaders.isCompiled(shader), () -> shaders.getShaderInfoLog(shader));
        shaders.attachShader(program, shader);
        shaders.deleteShader(shader);
        return shader;
    }
}

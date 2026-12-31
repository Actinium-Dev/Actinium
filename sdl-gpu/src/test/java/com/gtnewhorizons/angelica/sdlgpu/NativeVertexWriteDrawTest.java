package com.gtnewhorizons.angelica.sdlgpu;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.backend.VertexWriteReplaySetup;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.system.MemoryStack;

import java.util.function.IntSupplier;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

class NativeVertexWriteDrawTest extends MipSamplingFixture {
    @ParameterizedTest
    @ValueSource(ints = {GL31.GL_UNIFORM_BUFFER, GL43.GL_SHADER_STORAGE_BUFFER})
    void replayUsesTheUniformBlockBindingOfEachOriginalDraw(int store) {
        colorTarget();
        int image = texture(TARGET);
        var pixels = BufferUtils.createByteBuffer(8 * Float.BYTES);
        backend.texImage2D(TARGET, 0, GL30.GL_RGBA32F, 2, 1, 0, GL11.GL_RGBA, GL11.GL_FLOAT, pixels);
        int twin = backend.createProgram();
        attach(twin, GL43.GL_COMPUTE_SHADER, """
            #version 430 core
            layout(local_size_x=64) in;
            layout(binding=0, rgba32f) writeonly uniform image2D result;
            layout(std140,binding=3) uniform Paint { vec4 tint; };
            uniform ivec4 _vg_draw;
            uniform int _vg_invocationBase;
            uniform int column;
            void main() {
                if (int(gl_GlobalInvocationID.x) + _vg_invocationBase != 0 || _vg_draw.y == 0) return;
                imageStore(result, ivec2(column,0), tint);
            }
            """);
        use(twin);
        int graphics = sampledProgram(Stage.VERTEX,
            "layout(std140,binding=3) uniform Paint { vec4 tint; }; uniform int column;",
            "tint + vec4(column * 0.0)");
        backend.setVertexWriteReplay(graphics, new VertexWriteReplaySetup(twin, new String[0], new int[0],
            new IntSupplier[]{() -> image}, 1, new String[0], new int[0], new IntSupplier[0], new IntSupplier[0], 16, 4, 20));
        int first = backend.genBuffers();
        int second = backend.genBuffers();
        try {
            int target = GL31.GL_UNIFORM_BUFFER;
            backend.bindBuffer(store, first);
            backend.bufferData(store, new float[]{1, 2, 3, 4}, GL15.GL_STATIC_DRAW);
            backend.bindBuffer(store, second);
            backend.bufferData(store, new float[]{5, 6, 7, 8}, GL15.GL_STATIC_DRAW);
            backend.bindBufferBase(target, 3, first);
            backend.bindBufferBase(target, 4, second);
            int index = backend.getUniformBlockIndex(graphics, "Paint");
            int column = backend.getUniformLocation(graphics, "column");
            for (int i = 0; i < 2; i++) {
                backend.uniformBlockBinding(graphics, index, 4 - i);
                backend.uniform1i(column, i);
                backend.viewport(i, 0, 1, 1);
                backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
            }
            backend.uniformBlockBinding(graphics, index, 4);
            backend.bindBufferBase(target, 3, 0);
            backend.bindBufferBase(target, 4, 0);
            backend.memoryBarrier(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT);
            backend.getTextureImage(image, 0, GL11.GL_RGBA, GL11.GL_FLOAT, pixels.clear());
            var replay = new float[8];
            pixels.rewind().asFloatBuffer().get(replay);
            var read = BufferUtils.createFloatBuffer(8);
            backend.readPixels(0, 0, 2, 1, GL11.GL_RGBA, GL11.GL_FLOAT, read);
            var main = new float[8];
            read.rewind().get(main);
            assertArrayEquals(new float[]{5, 6, 7, 8, 1, 2, 3, 4}, main);
            assertArrayEquals(main, replay);
        } finally {
            backend.setVertexWriteReplay(graphics, null);
            backend.deleteBuffers(first);
            backend.deleteBuffers(second);
        }
    }

    enum Draw {
        ARRAYS, ELEMENTS, ARRAYS_INDIRECT, ELEMENTS_INDIRECT, GENERATED_ELEMENTS, DIRECT_INSTANCE
    }

    @ParameterizedTest
    @EnumSource(Draw.class)
    void replayReadsTheOriginalCommandInstanceAndIndexRange(Draw draw) {
        colorTarget();
        int image = texture(TARGET);
        var bytes = BufferUtils.createByteBuffer(9 * 4 * Float.BYTES);
        backend.texImage2D(TARGET, 0, GL30.GL_RGBA32F, 9, 1, 0, GL11.GL_RGBA, GL11.GL_FLOAT, bytes);
        int replay = backend.createProgram();
        attach(replay, GL43.GL_COMPUTE_SHADER, """
            #version 430 core
            layout(local_size_x=64) in;
            layout(binding=0, rgba32f) writeonly uniform image2D result;
            layout(std430, binding=16) readonly buffer Materials { uint materials[]; };
            layout(std430, binding=20) readonly buffer Indices { uint indices[]; };
            uniform uvec4 _vg_attr[1];
            uniform ivec4 _vg_draw;
            uniform ivec2 _vg_parameters;
            uniform ivec3 _vg_index;
            uniform int _vg_invocationBase;
            void main() {
                int instance = int(gl_GlobalInvocationID.x) + _vg_invocationBase;
                if (instance >= _vg_draw.z) return;
                int first = _vg_index.x == 0 ? _vg_draw.x : int(indices[_vg_index.y / 4]) + _vg_draw.w;
                uint material = materials[_vg_attr[0].y / 4u + uint(instance) / 2u];
                imageStore(result, ivec2(_vg_parameters.y * 3 + instance, 0),
                    vec4(_vg_parameters.x, _vg_draw.w, first, material));
            }
            """);
        use(replay);
        int graphics = sampledProgram(Stage.FRAGMENT, "", "vec4(1.0)");
        backend.setVertexWriteReplay(graphics, new VertexWriteReplaySetup(replay, new String[]{"material"}, new int[]{1},
            new IntSupplier[]{() -> image}, 1, new String[0], new int[0], new IntSupplier[0], new IntSupplier[0], 16, 4, 20));
        int vertices = backend.genBuffers();
        int indices = backend.genBuffers();
        int commands = backend.genBuffers();
        try (var stack = MemoryStack.stackPush()) {
            backend.bufferData(GL15.GL_ARRAY_BUFFER, new float[]{-1,-1, 3,-1, -1,3, -1,-1, 3,-1, -1,3}, GL15.GL_STATIC_DRAW);
            backend.bindBuffer(GL15.GL_ARRAY_BUFFER, vertices);
            backend.bufferData(GL15.GL_ARRAY_BUFFER, new int[]{99, 11, 22, 33, 44, 55}, GL15.GL_STATIC_DRAW);
            backend.enableVertexAttribArray(1);
            backend.vertexAttribIPointer(1, 1, GL11.GL_UNSIGNED_INT, Integer.BYTES, Integer.BYTES);
            backend.vertexAttribDivisor(1, 2);
            backend.bindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, indices);
            backend.bufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, new int[]{2, 0, 1, 2}, GL15.GL_STATIC_DRAW);
            backend.bindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, commands);
            switch (draw) {
                case ARRAYS -> backend.multiDrawArrays(GL11.GL_TRIANGLES, stack.ints(0, 0, 3), stack.ints(3, 0, 3));
                case ELEMENTS -> backend.multiDrawElementsBaseVertex(GL11.GL_TRIANGLES,
                    MemoryUtilities.memAddress(stack.ints(3, 0, 3)), GL11.GL_UNSIGNED_INT, stack.pointers(4L, 0L, 4L).address(),
                    3, MemoryUtilities.memAddress(stack.ints(0, 0, 3)));
                case ARRAYS_INDIRECT -> {
                    backend.bufferData(GL40.GL_DRAW_INDIRECT_BUFFER, new int[]{
                        0, 3, 1, 0, 1, 0, 3, 0, 0, 0, 0, 3, 3, 3, 2}, GL15.GL_STATIC_DRAW);
                    backend.multiDrawArraysIndirect(GL11.GL_TRIANGLES, Integer.BYTES, 3, 5 * Integer.BYTES);
                }
                case ELEMENTS_INDIRECT -> {
                    backend.bufferData(GL40.GL_DRAW_INDIRECT_BUFFER, new int[]{
                        0, 3, 1, 1, 0, 1, 0, 0, 1, 1, 0, 0, 0, 3, 3, 1, 3, 2}, GL15.GL_STATIC_DRAW);
                    backend.multiDrawElementsIndirect(GL11.GL_TRIANGLES, GL11.GL_UNSIGNED_INT, Integer.BYTES, 3, 6 * Integer.BYTES);
                }
                case GENERATED_ELEMENTS -> {
                    int generator = backend.createProgram();
                    attach(generator, GL43.GL_COMPUTE_SHADER, """
                        #version 430 core
                        layout(local_size_x=1) in;
                        layout(std430, binding=0) buffer Draws { int commands[]; };
                        void main() {
                            int values[15] = int[](3,1,1,0,1, 0,1,1,0,0, 3,3,1,3,2);
                            for (int i=0; i<15; i++) commands[i] = values[i];
                        }
                        """);
                    use(generator);
                    backend.bindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 0, commands);
                    backend.bufferData(GL43.GL_SHADER_STORAGE_BUFFER, 15L * Integer.BYTES, GL15.GL_DYNAMIC_DRAW);
                    backend.dispatchCompute(1, 1, 1);
                    backend.memoryBarrier(GL42.GL_COMMAND_BARRIER_BIT);
                    backend.bindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 0, 0);
                    backend.useProgram(graphics);
                    backend.multiDrawElementsIndirect(GL11.GL_TRIANGLES, GL11.GL_UNSIGNED_INT, 0, 3, 0);
                }
                case DIRECT_INSTANCE -> backend.drawElementsInstancedBaseVertexBaseInstance(
                    GL11.GL_TRIANGLES, 3, GL11.GL_UNSIGNED_INT, Integer.BYTES, 3, 3, 2);
            }
            backend.memoryBarrier(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT);
            backend.getTextureImage(image, 0, GL11.GL_RGBA, GL11.GL_FLOAT, bytes.clear());
            var result = bytes.rewind().asFloatBuffer();
            float[] actual = new float[4];
            for (int i = 0; i < 9; i++) {
                result.get(actual);
                assertArrayEquals(expectedPixel(draw, i), actual, "pixel " + i);
            }
        } finally {
            backend.setVertexWriteReplay(graphics, null);
            backend.deleteBuffers(commands);
            backend.deleteBuffers(indices);
            backend.deleteBuffers(vertices);
        }
    }

    private static float[] expectedPixel(Draw draw, int pixel) {
        if (draw == Draw.ARRAYS || draw == Draw.ELEMENTS) {
            if (pixel == 0) return new float[]{0, 0, 0, 11};
            if (pixel == 6) return new float[]{0, draw == Draw.ARRAYS ? 0 : 3, 3, 11};
        } else {
            if (pixel == 0 && draw != Draw.DIRECT_INSTANCE) return new float[]{1, 0, 0, 22};
            int instance = draw == Draw.DIRECT_INSTANCE ? pixel : pixel - 6;
            if (instance >= 0 && instance < 3)
                return new float[]{2, draw == Draw.ARRAYS_INDIRECT ? 0 : 3, 3, instance == 2 ? 44 : 33};
        }
        return new float[4];
    }
}

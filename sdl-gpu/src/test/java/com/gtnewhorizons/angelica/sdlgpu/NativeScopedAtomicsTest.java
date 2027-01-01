package com.gtnewhorizons.angelica.sdlgpu;

import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class NativeScopedAtomicsTest extends MipSamplingFixture {
    @Test
    void sharedStoresPublishScalarAndIndexedWordsWithinEachWorkgroup() {
        run("""
            shared uint flags;
            shared int slots[2];
            void main() {
                uint lane = gl_LocalInvocationIndex;
                if (lane == 0u) {
                    atomicStore(flags, bitfieldInsert(gl_WorkGroupID.x << 8, 1u, 31, 1),
                        gl_ScopeWorkgroup, gl_StorageSemanticsShared, gl_SemanticsRelease);
                }
                atomicStore(slots[lane], bitfieldInsert(int(lane), 7, 4, 3),
                    gl_ScopeWorkgroup, gl_StorageSemanticsShared, gl_SemanticsRelease);
                barrier();
                uint mask = atomicLoad(flags, gl_ScopeWorkgroup, gl_StorageSemanticsShared, gl_SemanticsAcquire);
                int other = atomicLoad(slots[1u - lane], gl_ScopeWorkgroup, gl_StorageSemanticsShared, gl_SemanticsAcquire);
                imageStore(result, ivec2(gl_GlobalInvocationID.x, 0), uvec4(mask | uint(other)));
            }
            """, 0x80000071, 0x80000070, 0x80000171, 0x80000170);
    }

    @Test
    void imageAtomicLoadsObserveTheWordStoredAtEachTexel() {
        run("""
            void main() {
                uint x = gl_GlobalInvocationID.x;
                ivec2 at = ivec2(x, 0);
                imageAtomicStore(result, at, bitfieldInsert(x, 1u, 31, 1),
                    gl_ScopeDevice, gl_StorageSemanticsImage, gl_SemanticsRelease);
                uint stored = imageAtomicLoad(result, at, gl_ScopeDevice, gl_StorageSemanticsImage, gl_SemanticsAcquire);
                imageStore(result, at + ivec2(4, 0), uvec4(stored ^ 0x80000000u));
            }
            """, 0x80000000, 0x80000001, 0x80000002, 0x80000003, 0, 1, 2, 3);
    }

    private void run(String source, int... expected) {
        int program = backend.createProgram();
        attach(program, GL43.GL_COMPUTE_SHADER, """
            #version 460 core
            #extension GL_KHR_memory_scope_semantics : require
            layout(local_size_x=2) in;
            layout(binding=0, r32ui) coherent uniform uimage2D result;
            """ + source);
        use(program);
        int output = texture(TARGET);
        backend.texStorage2D(TARGET, 1, GL30.GL_R32UI, expected.length, 1);
        backend.bindImageTexture(0, output, 0, false, 0, GL15.GL_READ_WRITE, GL30.GL_R32UI);
        try {
            backend.dispatchCompute(2, 1, 1);
            backend.memoryBarrier(GL42.GL_TEXTURE_UPDATE_BARRIER_BIT);
            var bytes = BufferUtils.createIntBuffer(expected.length);
            backend.getTexImage(TARGET, 0, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT, bytes);
            int[] actual = new int[expected.length];
            bytes.rewind().get(actual);
            assertArrayEquals(expected, actual);
            assertEquals(GL11.GL_NO_ERROR, backend.getError());
        } finally {
            backend.bindImageTexture(0, 0, 0, false, 0, GL15.GL_READ_WRITE, GL30.GL_R32UI);
        }
    }
}

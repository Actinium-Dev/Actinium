package com.gtnewhorizons.angelica.sdlgpu;

import com.gtnewhorizons.angelica.glsm.CompatShaderTransformer;
import com.gtnewhorizons.angelica.glsm.CompatUniformManager;
import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMLighting;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL43;

import java.nio.IntBuffer;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NativeShaderLifecycleTest extends MipSamplingFixture {
    @Test
    void rejectedGlsmProgramBindKeepsExecutableAndFirstError() {
        GLStateManager.markSplashComplete("NativeShaderLifecycleTest");
        colorTarget();
        final int program = sampledProgram(Stage.FRAGMENT, "", "vec4(0,1,0,1)");
        final int unlinked = GLSMPrograms.glCreateProgram();
        try {
            GLSMPrograms.glUseProgram(program);
            GLSMPrograms.glUseProgram(unlinked);
            GLSMAttribStack.glPopAttrib();
            assertEquals(GL11.GL_INVALID_OPERATION, GLSMQueries.glGetError());
            assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError());
            assertEquals(program, GLSMPrograms.getActiveProgram());
            assertSample(Stage.FRAGMENT, 0, 1, 0, 1);
        } finally {
            GLSMPrograms.glUseProgram(0);
            GLSMPrograms.glDeleteProgram(unlinked);
        }
    }

    @ParameterizedTest
    @EnumSource(Stage.class)
    void detachedAndDeletedShadersLeaveTheExecutableUsable(Stage stage) {
        images(GL30.GL_R32F);
        int program = sampledProgram(stage, "", "vec4(0,1,0,1)");
        int[] names = new int[stage == Stage.COMPUTE ? 1 : 2];
        int[] count = new int[1];
        backend.getAttachedShaders(program, count, names);
        assertEquals(names.length, count[0]);
        for (int shader : names) {
            assertEquals(GL11.GL_TRUE, backend.getShaderi(shader, GL20.GL_DELETE_STATUS));
            backend.detachShader(program, shader);
            assertFalse(backend.isShader(shader));
        }
        assertEquals(0, backend.getProgrami(program, GL20.GL_ATTACHED_SHADERS));
        assertSample(stage, 0, 1, 0, 1);
    }

    @Test
    void deleteOfCurrentProgramWaitsForUnbindAndKeepsItsAttachments() {
        images(GL30.GL_R32F);
        int program = sampledProgram(Stage.FRAGMENT, "uniform vec4 tint;", "tint");
        int[] names = new int[2];
        backend.getAttachedShaders(program, null, names);
        assertEquals(GL11.GL_FALSE, backend.getProgrami(program, GL20.GL_DELETE_STATUS));
        backend.deleteProgram(program);
        assertEquals(GL11.GL_TRUE, backend.getProgrami(program, GL20.GL_DELETE_STATUS));
        for (int shader : names) assertTrue(backend.isShader(shader));
        backend.uniform4f(backend.getUniformLocation(program, "tint"), 0, 1, 0, 1);
        assertSample(Stage.FRAGMENT, 0, 1, 0, 1);
        backend.useProgram(0);
        assertFalse(backend.isProgram(program));
        for (int shader : names) assertFalse(backend.isShader(shader));
    }

    @Test
    void rebindingTheSameNameInstallsTheSharedRelinkAndItsCompatUniforms() {
        images(GL30.GL_R32F);
        int program = sampledProgram(Stage.FRAGMENT, "", "vec4(0,1,0,1)");
        int[] names = new int[2];
        backend.getAttachedShaders(program, null, names);
        int previousMode = GLSMMatrices.getMatrixMode().getMode();
        GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
        GLSMMatrices.glPushMatrix();
        try {
            GLSMMatrices.glLoadIdentity();
            GLSMMatrices.glTranslatef(1, 0, 0);
            GLSMPrograms.glUseProgram(program);
            backend.shaderSource(names[1], """
                #version 430 core
                uniform mat4 actinium_ModelViewMatrix;
                layout(location=0) out vec4 color;
                void main() { color = actinium_ModelViewMatrix[3]; }
                """);
            backend.compileShader(names[1]);
            CompletableFuture.runAsync(() -> {
                Object drawable = new Object();
                try {
                    GLStateManager.bindDrawableContext(drawable, backend.getContextHandle());
                    GLSMPrograms.glLinkProgram(program);
                    assertEquals(GL11.GL_TRUE, GLSMPrograms.glGetProgrami(program, GL20.GL_LINK_STATUS),
                        () -> GLSMPrograms.glGetProgramInfoLog(program));
                } finally {
                    GLStateManager.retireDrawableContext(drawable);
                    backend.onRenderThreadReleased(Thread.currentThread());
                }
            }).join();

            assertSample(Stage.FRAGMENT, 0, 1, 0, 1);
            GLSMPrograms.glUseProgram(program);
            assertSample(Stage.FRAGMENT, 1, 0, 0, 1);
        } finally {
            GLSMPrograms.glUseProgram(0);
            GLSMPrograms.glDeleteProgram(program);
            GLSMMatrices.glPopMatrix();
            GLSMMatrices.glMatrixMode(previousMode);
        }
    }

    @Test
    void compatMatricesFollowTheInstalledExecutableUntilUnbind() {
        images(GL30.GL_R32F);
        int program = sampledProgram(Stage.FRAGMENT, "uniform mat4 actinium_ModelViewMatrix;", "actinium_ModelViewMatrix[3]");
        int duplicate = GLSMPrograms.glCreateShader(GL20.GL_FRAGMENT_SHADER);
        int previousMode = GLSMMatrices.getMatrixMode().getMode();
        GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
        GLSMMatrices.glPushMatrix();
        try {
            GLSMMatrices.glLoadIdentity();
            GLSMPrograms.glLinkProgram(program);
            GLSMPrograms.glUseProgram(program);
            assertSample(Stage.FRAGMENT, 0, 0, 0, 1);

            GLSMPrograms.glAttachShader(program, duplicate);
            GLSMPrograms.glLinkProgram(program);
            assertEquals(GL11.GL_FALSE, GLSMPrograms.glGetProgrami(program, GL20.GL_LINK_STATUS));
            GLSMMatrices.glTranslatef(1, 0, 0);
            CompatUniformManager.refreshCurrentProgramMatrices();
            assertSample(Stage.FRAGMENT, 1, 0, 0, 1);

            GLSMPrograms.glDetachShader(program, duplicate);
            GLSMPrograms.glLinkProgram(program);
            assertEquals(GL11.GL_TRUE, GLSMPrograms.glGetProgrami(program, GL20.GL_LINK_STATUS));
            CompatUniformManager.onUseProgram(program);
            assertSample(Stage.FRAGMENT, 1, 0, 0, 1);

            GLSMPrograms.glDeleteProgram(program);
            GLSMMatrices.glTranslatef(0, 1, 0);
            CompatUniformManager.onUseProgram(program);
            assertSample(Stage.FRAGMENT, 1, 1, 0, 1);
            GLSMPrograms.glUseProgram(0);
            assertFalse(GLSMPrograms.glIsProgram(program));

            int next = sampledProgram(Stage.FRAGMENT, "uniform mat4 other;", "other[3]");
            backend.uniformMatrix4(backend.getUniformLocation(next, "other"), false, BufferUtils.createFloatBuffer(16));
            CompatUniformManager.refreshCurrentProgramMatrices();
            assertSample(Stage.FRAGMENT, 0, 0, 0, 0);
        } finally {
            GLSMPrograms.glUseProgram(0);
            if (GLSMPrograms.glIsProgram(program)) GLSMPrograms.glDeleteProgram(program);
            GLSMPrograms.glDeleteShader(duplicate);
            GLSMMatrices.glPopMatrix();
            GLSMMatrices.glMatrixMode(previousMode);
        }
    }

    @Test
    void voxelizationAfterFailedRelinkWritesUniformsToTheBoundComputeShader() {
        int program = sampledProgram(Stage.COMPUTE, """
            uniform int _vg_rangeBase;
            uniform int _vg_rangeCount;
            uniform int _vg_vertexTotal;
            uniform int _vg_invocationBase;
            uniform vec3 u_RegionOffset;
            """, "vec4(_vg_rangeBase, _vg_rangeCount, _vg_vertexTotal, u_RegionOffset.x + _vg_invocationBase)");
        int duplicate = backend.createShader(GL43.GL_COMPUTE_SHADER);
        int buffer = backend.genBuffers();
        try {
            backend.uniform1i(backend.getUniformLocation(program, "_vg_invocationBase"), 1);
            backend.attachShader(program, duplicate);
            backend.linkProgram(program);
            assertEquals(GL11.GL_FALSE, backend.getProgrami(program, GL20.GL_LINK_STATUS));
            assertEquals(-1, backend.getUniformLocation(program, "_vg_rangeBase"));
            backend.bindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, buffer);
            backend.bufferData(GL43.GL_SHADER_STORAGE_BUFFER, 16L, GL15.GL_DYNAMIC_DRAW);
            backend.bindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 0, buffer);
            long pass = backend.beginVoxelizationBatch(0);
            assertNotEquals(0L, pass);
            try {
                backend.voxelizeRegion(pass, false, 7, 0, 0, 3, 2, 12);
            } finally {
                backend.endVoxelizationBatch(pass);
            }
            var result = BufferUtils.createByteBuffer(16);
            backend.getBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0, result);
            assertEquals(3f, result.getFloat(0));
            assertEquals(2f, result.getFloat(4));
            assertEquals(12f, result.getFloat(8));
            assertEquals(7f, result.getFloat(12));
        } finally {
            backend.deleteBuffers(buffer);
            backend.deleteShader(duplicate);
        }
    }

    @Test
    void failedRelinkKeepsTheBoundExecutableAndRecoveryRebuildsUniformQueries() {
        images(GL30.GL_R32F);
        int program = sampledProgram(Stage.FRAGMENT, "uniform sampler2D src;", "texelFetch(src, ivec2(0), 0)");
        assertEquals(1, backend.getProgrami(program, GL20.GL_ACTIVE_UNIFORMS));
        int[] names = new int[2];
        backend.getAttachedShaders(program, null, names);
        int replacement = backend.createShader(GL20.GL_FRAGMENT_SHADER);
        try {
            backend.shaderSource(replacement, """
                #version 430 core
                uniform vec4 tint;
                uniform bool enabled;
                layout(location=0) out vec4 color;
                void main() { color = enabled ? tint : vec4(0); }
                """);
            backend.compileShader(replacement);
            backend.attachShader(program, replacement);
            backend.linkProgram(program);
            assertEquals(GL11.GL_FALSE, backend.getProgrami(program, GL20.GL_LINK_STATUS));
            assertEquals(0, backend.getProgrami(program, GL20.GL_ACTIVE_UNIFORMS));
            assertSample(Stage.FRAGMENT, .875f, 0, 0, 1);
            backend.detachShader(program, names[1]);
            assertFalse(backend.isShader(names[1]));
            backend.linkProgram(program);
            assertEquals(GL11.GL_TRUE, backend.getProgrami(program, GL20.GL_LINK_STATUS), () -> backend.getProgramInfoLog(program, 4096));
            assertEquals(2, backend.getProgrami(program, GL20.GL_ACTIVE_UNIFORMS));
            IntBuffer sizeType = IntBuffer.allocate(2);
            assertEquals("enabled", backend.getActiveUniform(program, 0, 64, sizeType));
            assertEquals(GL20.GL_BOOL, sizeType.get(1));
            backend.uniform1i(backend.getUniformLocation(program, "enabled"), 1);
            backend.uniform4f(backend.getUniformLocation(program, "tint"), 0, 0, 1, 1);
            assertSample(Stage.FRAGMENT, 0, 0, 1, 1);
        } finally {
            backend.deleteShader(replacement);
        }
    }

    @Test
    void legacyLightArrayUsesTheCurrentDiffuseColor() {
        GLStateManager.markSplashComplete("NativeShaderLifecycleTest");
        colorTarget();
        final int program = GLSMPrograms.glCreateProgram();
        final var previous = BufferUtils.createFloatBuffer(4);
        GLSMLighting.glGetLight(GL11.GL_LIGHT1, GL11.GL_DIFFUSE, previous);
        try {
            attach(program, GL20.GL_VERTEX_SHADER, """
                #version 330 core
                layout(location=0) in vec2 position;
                void main() { gl_Position = vec4(position, 0, 1); }
                """);
            attach(program, GL20.GL_FRAGMENT_SHADER, CompatShaderTransformer.transform(
                "#version 120\nvoid main() { gl_FragColor = gl_LightSource[1].diffuse; }\n", true));
            GLSMPrograms.glLinkProgram(program);
            assertEquals(GL11.GL_TRUE, GLSMPrograms.glGetProgrami(program, GL20.GL_LINK_STATUS),
                () -> GLSMPrograms.glGetProgramInfoLog(program));
            GLSMLighting.glLight(GL11.GL_LIGHT1, GL11.GL_DIFFUSE, BufferUtils.createFloatBuffer(4).put(new float[]{0, .5f, 1, 1}).flip());
            GLSMPrograms.glUseProgram(program);
            assertSample(Stage.FRAGMENT, 0, .5f, 1, 1);
        } finally {
            GLSMPrograms.glUseProgram(0);
            GLSMPrograms.glDeleteProgram(program);
            GLSMLighting.glLight(GL11.GL_LIGHT1, GL11.GL_DIFFUSE, previous.rewind());
        }
    }

    @Test
    void earlyReturnStillMapsDepthBeforeTheDepthTest() {
        colorTarget();
        final int depth = texture(TARGET);
        backend.texStorage2D(TARGET, 1, GL30.GL_DEPTH24_STENCIL8, 2, 1);
        backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_STENCIL_ATTACHMENT, TARGET, depth, 0);
        final int program = backend.createProgram();
        attach(program, GL20.GL_VERTEX_SHADER, """
            #version 330 core
            layout(location=0) in vec2 position;
            void main() {
                gl_Position = vec4(position, 0.0, 1.0);
                if (gl_VertexID < 3) return;
                gl_Position = vec4(0.0);
            }
            """);
        attach(program, GL20.GL_FRAGMENT_SHADER, """
            #version 330 core
            out vec4 color;
            void main() { color = vec4(0, 1, 0, 1); }
            """);
        use(program);
        backend.clearColor(0, 0, 0, 0);
        backend.clearDepth(0.25);
        backend.clear(GL11.GL_DEPTH_BUFFER_BIT | GL11.GL_COLOR_BUFFER_BIT);
        backend.enable(GL11.GL_DEPTH_TEST);
        backend.depthFunc(GL11.GL_GREATER);
        try {
            assertSample(Stage.FRAGMENT, 0, 1, 0, 1);
        } finally {
            backend.depthFunc(GL11.GL_LESS);
            backend.disable(GL11.GL_DEPTH_TEST);
            backend.clearDepth(1.0);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void missingInputsReadZeroAlongsideWrittenVaryings(boolean logicOp) {
        final int target = texture(TARGET);
        backend.texStorage2D(TARGET, 1, GL11.GL_RGBA8, 2, 1);
        backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, TARGET, target, 0);
        backend.drawBuffers(GL30.GL_COLOR_ATTACHMENT0);
        backend.clearColor(0, 0, 0, 0);
        backend.clear(GL11.GL_COLOR_BUFFER_BIT);
        final int program = backend.createProgram();
        attach(program, GL20.GL_VERTEX_SHADER, """
            #version 330 core
            layout(location=0) in vec2 position;
            out vec4 kept;
            void main() { kept = vec4(0, 1, 0, 1); gl_Position = vec4(position, 0, 1); }
            """);
        attach(program, GL20.GL_FRAGMENT_SHADER, """
            #version 400 core
            struct S { vec2 a[2]; ivec2 b; };
            flat in S missing;
            in vec4 lost, kept;
            out vec4 color;
            void main() { color = kept + interpolateAtCentroid(lost) + vec4(missing.a[1], vec2(missing.b)); }
            """);
        use(program);
        if (logicOp) {
            backend.enable(GL11.GL_COLOR_LOGIC_OP);
            backend.logicOp(GL11.GL_OR);
        }
        try {
            assertSample(Stage.FRAGMENT, 0, 1, 0, 1);
        } finally {
            backend.logicOp(GL11.GL_COPY);
            backend.disable(GL11.GL_COLOR_LOGIC_OP);
        }
    }

    @ParameterizedTest
    @EnumSource(Stage.class)
    void dynamicallyIndexedStructsKeepTheGapBeforeAVec2(Stage stage) {
        colorTarget();
        int program = sampledProgram(stage, """
            struct Tap { float gain; vec2 offset; };
            uniform Tap taps[2];
            uniform int selected;
            vec4 readTap(Tap tap) { return vec4(tap.gain, tap.offset, 1.0); }
            """, "readTap(taps[selected])");
        backend.uniform1f(backend.getUniformLocation(program, "taps[0].gain"), 0.25f);
        backend.uniform2f(backend.getUniformLocation(program, "taps[0].offset"), 0.5f, 0.75f);
        backend.uniform1f(backend.getUniformLocation(program, "taps[1].gain"), 1.0f);
        backend.uniform2f(backend.getUniformLocation(program, "taps[1].offset"), 0.125f, 0.375f);
        int selected = backend.getUniformLocation(program, "selected");
        backend.uniform1i(selected, 1);
        assertSample(stage, 1, 0.125f, 0.375f, 1);
        backend.uniform1i(selected, 0);
        assertSample(stage, 0.25f, 0.5f, 0.75f, 1);
    }

    @ParameterizedTest
    @EnumSource(Stage.class)
    void nestedBlockKeepsStd140OffsetsAfterMatricesStructsAndArrays(Stage stage) {
        colorTarget();
        int program = sampledProgram(stage, """
            struct Basis { mat2x3 axes; float blend; };
            struct Entry { Basis basis; float gain; float weights[2]; float bias; };
            layout(std140, row_major) uniform Settings { Entry entry; };
            """, "vec4(entry.basis.axes[1][2], entry.basis.blend, entry.gain, entry.weights[1] + entry.bias)");
        int buffer = backend.genBuffers();
        try {
            backend.bindBuffer(GL31.GL_UNIFORM_BUFFER, buffer);
            backend.bufferData(GL31.GL_UNIFORM_BUFFER, new float[]{
                1, 2, 0, 0,
                3, 4, 0, 0,
                5, 6, 0, 0,
                7, 0, 0, 0,
                8, 0, 0, 0,
                9, 0, 0, 0,
                10, 0, 0, 0,
                11, 0, 0, 0
            }, GL15.GL_STATIC_DRAW);
            backend.bindBufferBase(GL31.GL_UNIFORM_BUFFER, 2, buffer);
            backend.uniformBlockBinding(program, backend.getUniformBlockIndex(program, "Settings"), 2);
            assertSample(stage, 6, 7, 8, 21);
        } finally {
            backend.bindBufferBase(GL31.GL_UNIFORM_BUFFER, 2, 0);
            backend.deleteBuffers(buffer);
        }
    }

    @Test
    void nestedStructUniformsPreserveTypesAndIndependentArrayOffsets() {
        colorTarget();
        final int program = sampledProgram(Stage.FRAGMENT, """
            struct Inner { bool on; bvec3 mask; vec4 tints[2]; };
            struct Entry { float scale; Inner inner; };
            uniform Entry entries[2];
            """, "entries[1].inner.on && entries[1].inner.mask.y ? entries[1].inner.tints[1] * entries[1].scale : vec4(1)");
        final int enabled = backend.getUniformLocation(program, "entries[1].inner.on");
        backend.uniform1i(enabled, 5);
        final IntBuffer value = IntBuffer.allocate(1);
        backend.getUniformiv(program, enabled, value);
        assertEquals(1, value.get(0));
        backend.uniform1f(backend.getUniformLocation(program, "entries[1].scale"), 0.5f);
        backend.uniform3i(backend.getUniformLocation(program, "entries[1].inner.mask"), 0, 1, 0);
        backend.uniform4f(backend.getUniformLocation(program, "entries[1].inner.tints[1]"), 0, 1, 0, 1);
        backend.uniform4f(backend.getUniformLocation(program, "entries[0].inner.tints[1]"), 1, 0, 0, 1);
        assertSample(Stage.FRAGMENT, 0, .5f, 0, .5f);

        final Map<String, Integer> types = new HashMap<>();
        final IntBuffer sizeType = IntBuffer.allocate(2);
        for (int i = 0; i < backend.getProgrami(program, GL20.GL_ACTIVE_UNIFORMS); i++) {
            final String name = backend.getActiveUniform(program, i, 64, sizeType);
            types.put(name, sizeType.get(1));
            if (name.endsWith(".tints[0]")) assertEquals(2, sizeType.get(0));
        }
        assertEquals(GL20.GL_BOOL, types.get("entries[1].inner.on"));
        assertEquals(GL20.GL_BOOL_VEC3, types.get("entries[1].inner.mask"));
        assertEquals(GL20.GL_FLOAT_VEC4, types.get("entries[1].inner.tints[0]"), types::toString);
    }

    @Test
    void logicOpVariantUsesTheCompiledSourceAfterAPrewarmedReplacementAndDetach() {
        int target = backend.genTextures();
        try {
            backend.bindTexture(TARGET, target);
            backend.texStorage2D(TARGET, 1, GL11.GL_RGBA8, 2, 1);
            backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, TARGET, target, 0);
            backend.drawBuffers(GL30.GL_COLOR_ATTACHMENT0);
            backend.clearColor(0, 0, 0, 0);
            backend.clear(GL11.GL_COLOR_BUFFER_BIT);
            int program = sampledProgram(Stage.FRAGMENT, "", "vec4(0,1,0,1)");
            int[] names = new int[2];
            backend.getAttachedShaders(program, null, names);
            String red = """
                #version 430 core
                layout(location=0) out vec4 color;
                void main() { color = vec4(1,0,0,1); }
                """;
            ShaderManager.prewarmSpirv(red, GL20.GL_FRAGMENT_SHADER);
            backend.shaderSource(names[1], red);
            backend.linkProgram(program);
            assertEquals(GL11.GL_TRUE, backend.getProgrami(program, GL20.GL_LINK_STATUS), () -> backend.getProgramInfoLog(program, 4096));
            backend.detachShader(program, names[1]);
            backend.enable(GL11.GL_COLOR_LOGIC_OP);
            backend.logicOp(GL11.GL_OR);
            backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
            var pixel = BufferUtils.createByteBuffer(4);
            backend.readPixels(0, 0, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
            assertEquals(0, pixel.get(0));
            assertEquals(255, Byte.toUnsignedInt(pixel.get(1)));
        } finally {
            backend.logicOp(GL11.GL_COPY);
            backend.disable(GL11.GL_COLOR_LOGIC_OP);
            backend.deleteTextures(target);
            ShaderManager.clearPrewarmCache();
        }
    }
}

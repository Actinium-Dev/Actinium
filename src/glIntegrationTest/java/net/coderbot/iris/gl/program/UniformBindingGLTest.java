package net.coderbot.iris.gl.program;

import com.gtnewhorizons.angelica.glsm.CompatShaderTransformer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import it.unimi.dsi.fastutil.ints.IntSets;
import net.coderbot.iris.gl.uniform.UniformUpdateFrequency;
import net.coderbot.iris.uniforms.custom.CustomUniforms;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector3i;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL41;
import org.lwjgl.opengl.GL43;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static net.coderbot.iris.gl.uniform.UniformUpdateFrequency.PER_FRAME;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class UniformBindingGLTest extends GLStateManagerIntegrationFixture {
    private static final String VERTEX = """
        #version 330 core
        void main() { gl_Position = vec4(1.0); }
        """;

    @ParameterizedTest
    @ValueSource(strings = {"weights", "sample"})
    void heapNameSlicesRespectTheTerminatorAndLimit(String uniform) {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        try (var builder = ProgramBuilder.begin("heap", VERTEX, null, """
            #version 330 core
            out vec4 color;
            uniform float %1$s[2];
            uniform sampler2D gtexture;
            void main() { color = texture(gtexture, vec2(%1$s[0], %1$s[1])); }
            """.formatted(uniform), IntSets.EMPTY_SET)) {
            int id = builder.getProgramId();
            for (String name : new String[]{uniform + "[1]", "texture", uniform + "[2]", "missing"}) {
                int location = GLSMPrograms.glGetUniformLocation(id, name);
                if (name.equals("texture") || name.equals(uniform + "[1]")) assertTrue(location >= 0);
                else assertEquals(-1, location);
                var bytes = ("abc" + name + "\0trailing").getBytes(StandardCharsets.UTF_8);
                var slice = ByteBuffer.wrap(bytes).position(2).slice().position(1).asReadOnlyBuffer();
                int limit = slice.limit();
                assertEquals(location, GLSMPrograms.glGetUniformLocation(id, slice));
                assertEquals(1, slice.position());
                assertEquals(limit, slice.limit());
                slice.limit(1 + name.length());
                assertEquals(location, GLSMPrograms.glGetUniformLocation(id, slice));
                assertEquals(1, slice.position());
                assertEquals(1 + name.length(), slice.limit());
            }
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        }
    }

    @Test
    void legacyNamesBindRenamedUniformsAndSamplersAfterShaderUpload() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        try (var builder = ProgramBuilder.begin("legacy", VERTEX, null, """
            #version 330 core
            out vec4 color;
            uniform float sample[2];
            uniform sampler2D new;
            uniform float sampleWeight;
            void main() { color = texture(new, vec2(0.0)) * vec4(sample[0], sample[1], sampleWeight, 1.0); }
            """, IntSets.singleton(3))) {
            int id = builder.getProgramId();
            var rejected = new AtomicInteger();
            builder.uniform1i(PER_FRAME, "sample[1]", rejected::incrementAndGet);
            builder.uniform1f(PER_FRAME, "sample", () -> 0.25f);
            builder.uniform1f(PER_FRAME, "sample[1]", () -> 0.75f);
            builder.uniform1f(PER_FRAME, "sampleWeight", () -> 0.5f);
            builder.addExternalSampler(3, "new");
            var program = builder.build();
            try {
                program.use();
                assertAll(
                    () -> assertEquals(0, rejected.get()),
                    () -> assertEquals(0.25f, GL20.glGetUniformf(id, RenderSystem.getUniformLocation(id, "sample[0]"))),
                    () -> assertEquals(0.75f, GL20.glGetUniformf(id, RenderSystem.getUniformLocation(id, "sample[1]"))),
                    () -> assertEquals(0.5f, GL20.glGetUniformf(id, GL20.glGetUniformLocation(id, "sampleWeight"))),
                    () -> assertEquals(3, GL20.glGetUniformi(id, RenderSystem.getUniformLocation(id, "new"))),
                    () -> assertEquals(GL11.GL_NO_ERROR, GL11.glGetError()));
            } finally {
                Program.unbind();
                program.discard();
            }
        }
    }

    @Test
    void renamedSubarrayBindsItsFirstElementByBaseName() {
        assumeTrue(GL.getCapabilities().OpenGL43);
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        try (var builder = ProgramBuilder.begin("subarray", VERTEX, null, """
            #version 430 core
            out vec4 color;
            uniform float sample[2][2];
            void main() { color = vec4(sample[0][0], sample[0][1], sample[1][0], sample[1][1]); }
            """, IntSets.EMPTY_SET)) {
            int id = builder.getProgramId();
            builder.uniform1f(PER_FRAME, "sample[1]", () -> 0.25f);
            builder.uniform1f(PER_FRAME, "sample[1][1]", () -> 0.75f);
            var program = builder.build();
            try {
                program.use();
                assertEquals(0.25f, GL20.glGetUniformf(id, RenderSystem.getUniformLocation(id, "sample[1][0]")));
                assertEquals(0.75f, GL20.glGetUniformf(id, RenderSystem.getUniformLocation(id, "sample[1][1]")));
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            } finally {
                Program.unbind();
                program.discard();
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"sample", "sampler", "new"})
    void aPrefixAloneDoesNotIntroduceAnAlias(String word) {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        String declared = "actinium_renamed_" + word;
        String source = """
            #version 330 core
            out vec4 color;
            uniform int %1$s[2];
            void main() { color = vec4(%1$s[0] + %1$s[1]); }
            """.formatted(declared);
        try (var builder = ProgramBuilder.begin("explicit", VERTEX, null, source, IntSets.EMPTY_SET)) {
            int id = builder.getProgramId();
            assertTrue(GL20.glGetUniformLocation(id, declared + "[1]") >= 0);
            assertEquals(-1, GLSMPrograms.glGetUniformLocation(id, word));
            assertEquals(-1, RenderSystem.getUniformLocation(id, word + "[1]"));
            assertFalse(builder.hasSampler(word + "[0]"));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "// actinium_renamed_sample",
        "/* actinium_renamed_sample */",
        "#if 0\nuniform float actinium_renamed_sample;\n#endif",
        "struct External { float actinium_renamed_sample; };",
        "const float actinium_renamed_sample_suffix = 2.0;"
    })
    void unrelatedNamesCannotHideAnotherStagesUniform(String declaration) {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        try (var builder = ProgramBuilder.begin("unrelated", """
            #version 330 core
            void main() {
                float actinium_renamed_sample = 1.0;
                gl_Position = vec4(actinium_renamed_sample);
            }
            """, null, """
            #version 330 core
            %s
            out vec4 color;
            uniform float sample[2];
            void main() { color = vec4(sample[1]); }
            """.formatted(declaration), IntSets.EMPTY_SET)) {
            int id = builder.getProgramId();
            assertTrue(RenderSystem.getUniformLocation(id, "sample[1]") >= 0);
            assertEquals(-1, RenderSystem.getUniformLocation(id, "actinium_renamed_sample[1]"));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        }
    }

    @Test
    void escapedNamesRoundTripThroughLinkedSamplersAndStructuredUniforms() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        try (var builder = ProgramBuilder.begin("roundTrip", """
            #version 330 core
            uniform float sample;
            void main() { gl_Position = vec4(sample); }
            """, null, """
            #version 330 core
            out vec4 color;
            uniform int actinium_glsl_keyword_sample;
            uniform sampler2D sampler;
            uniform sampler2D actinium_glsl_keyword_sampler;
            uniform sampler2D actinium_glsl_keyword_user_sampler;
            struct InputValues { float sample; int actinium_glsl_keyword_sample; };
            uniform InputValues inputs;
            void main() {
                vec2 uv = vec2(inputs.sample, inputs.actinium_glsl_keyword_sample);
                color = texture(sampler, uv) + texture(actinium_glsl_keyword_sampler, uv)
                    + texture(actinium_glsl_keyword_user_sampler, uv) * float(actinium_glsl_keyword_sample);
            }
            """, IntSets.EMPTY_SET)) {
            int id = builder.getProgramId();
            assertEquals(Set.of("sampler", "actinium_glsl_keyword_sampler", "actinium_glsl_keyword_user_sampler"),
                Set.copyOf(builder.getLinkedUniforms().sampler2DNames()));
            builder.uniform1f(PER_FRAME, "sample", () -> 0.75f);
            builder.uniform1i(PER_FRAME, "actinium_glsl_keyword_sample", () -> 7);
            builder.uniform1f(PER_FRAME, "inputs.sample", () -> 0.25f);
            builder.uniform1i(PER_FRAME, "inputs.actinium_glsl_keyword_sample", () -> 4);
            var program = builder.build();
            try {
                program.use();
                assertEquals(0.75f, GL20.glGetUniformf(id, RenderSystem.getUniformLocation(id, "sample")));
                assertEquals(7, GL20.glGetUniformi(id, RenderSystem.getUniformLocation(id, "actinium_glsl_keyword_sample")));
                assertEquals(0.25f, GL20.glGetUniformf(id, RenderSystem.getUniformLocation(id, "inputs.sample")));
                assertEquals(4, GL20.glGetUniformi(id, RenderSystem.getUniformLocation(id, "inputs.actinium_glsl_keyword_sample")));
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            } finally {
                Program.unbind();
                program.discard();
            }
        }
    }

    @Test
    void mat4ProviderLeavesRectangularMatrixInitializersIntact() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        try (var builder = ProgramBuilder.begin("rectangular", VERTEX, null, """
            #version 330 core
            uniform mat4x3 gbufferProjection = mat4x3(3);
            uniform mat4 gbufferModelView = mat4(2);
            out vec4 color;
            void main() { color = vec4(gbufferProjection[0], gbufferModelView[0][0]); }
            """, IntSets.EMPTY_SET)) {
            int id = builder.getProgramId();
            var rejected = new AtomicInteger();
            builder.uniformMatrix(PER_FRAME, "gbufferProjection", () -> {
                rejected.incrementAndGet();
                return new Matrix4f().scale(9);
            });
            builder.uniformMatrix(PER_FRAME, "gbufferModelView", () -> new Matrix4f().scale(5));
            var program = builder.build();
            try {
                program.use();
                assertEquals(0, rejected.get());
                var values = new float[16];
                GL20.glGetUniformfv(id, RenderSystem.getUniformLocation(id, "gbufferProjection"), values);
                assertEquals(3f, values[0]);
                GL20.glGetUniformfv(id, RenderSystem.getUniformLocation(id, "gbufferModelView"), values);
                assertEquals(5f, values[0]);
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            } finally {
                Program.unbind();
                program.discard();
            }
        }
    }

    @Test
    void samplerUnitsAcceptIntegerProvidersWhileOnlyOrdinary2dSamplersUseTheWorldTexture() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        try (var builder = ProgramBuilder.begin("opaque", VERTEX, null, """
            #version 330 core
            struct Material { sampler2D tint; samplerCube sky; };
            uniform Material paint;
            uniform isampler2D indices;
            uniform sampler2DArray layers;
            uniform sampler2DShadow shadow;
            out vec4 color;
            void main() {
                color = texture(paint.tint, vec2(0)) + texture(paint.sky, vec3(1))
                    + vec4(texelFetch(indices, ivec2(0), 0)) + texture(layers, vec3(0)) + texture(shadow, vec3(0));
            }
            """, IntSets.EMPTY_SET)) {
            int id = builder.getProgramId();
            String[] names = {"paint.tint", "paint.sky", "indices", "layers", "shadow"};
            assertEquals(Set.of("paint.tint"), Set.copyOf(builder.getLinkedUniforms().sampler2DNames()));
            for (int i = 0; i < names.length; i++) {
                int unit = i + 1;
                builder.uniform1i(PER_FRAME, names[i], () -> unit);
            }
            var program = builder.build();
            try {
                program.use();
                for (int i = 0; i < names.length; i++) {
                    int location = RenderSystem.getUniformLocation(id, names[i]);
                    assertEquals(i + 1, GL20.glGetUniformi(id, location), names[i]);
                }
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            } finally {
                Program.unbind();
                program.discard();
            }
        }
    }

    @Test
    void activeUniformOverloadsReturnDeclaredNamesAtTheRequestedOffset() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        try (var builder = ProgramBuilder.begin("query", VERTEX, null, """
            #version 330 core
            uniform float sample[2];
            out vec4 color;
            void main() { color = vec4(sample[0] + sample[1]); }
            """, IntSets.EMPTY_SET)) {
            int id = builder.getProgramId();
            String declared = "sample[0]";
            int capacity = declared.length() + 1;
            var buffer = BufferUtils.createByteBuffer(capacity + 1).position(1);
            var length = BufferUtils.createIntBuffer(2).position(1);
            var size = BufferUtils.createIntBuffer(2).position(1);
            var type = BufferUtils.createIntBuffer(2).position(1);
            GLSMPrograms.glGetActiveUniform(id, 0, length, size, type, buffer);
            assertEquals(declared.length(), length.get(1));
            assertEquals(2, size.get(1));
            assertEquals(GL11.GL_FLOAT, type.get(1));
            assertEquals(1, buffer.position());
            assertEquals(0, buffer.get(capacity));
            assertEquals(RenderSystem.getUniformLocation(id, declared), GLSMPrograms.glGetUniformLocation(id, buffer));
            assertEquals(declared, GLSMPrograms.glGetActiveUniform(id, 0, capacity));
            int[] metadata = new int[1];
            buffer.limit(6);
            GLSMPrograms.glGetActiveUniform(id, 0, metadata, new int[1], new int[1], buffer);
            assertEquals(4, metadata[0]);
            assertEquals(0, buffer.get(5));
            assertEquals("samp", StandardCharsets.UTF_8.decode(buffer.slice(1, 4)).toString());
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        }
    }

    @Test
    void prewarmedInterpolationKeepsLegacySampleMacroReferences(@TempDir Path root) {
        assumeTrue(GL.getCapabilities().OpenGL41);
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.markSplashComplete("UniformBindingGLTest");
        String vertex = """
            #version 410 core
            sample out vec4 tint;
            void main() { gl_Position = vec4(1.0); tint = vec4(0.5); }
            """;
        String fragment = """
            #version 410 compatibility
            #define CURRENT sample
            uniform float sample;
            sample in vec4 tint;
            void main() { gl_FragColor = tint * CURRENT; }
            """;
        ShaderManager.enable();
        ShaderDiskCache.configure(root, "interpolation");
        try {
            assertTrue(CompatShaderTransformer.prewarm(fragment, true));
            CompatShaderTransformer.clearCache();
            try (var builder = ProgramBuilder.begin("prewarmed", vertex, null, fragment, IntSets.EMPTY_SET)) {
                int id = builder.getProgramId();
                assertTrue(RenderSystem.getUniformLocation(id, "sample") >= 0);
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            }
        } finally {
            ShaderManager.disable();
            CompatShaderTransformer.clearCache();
            ShaderDiskCache.resetForTesting();
        }
    }

    @Test
    void compatCacheKeepsExplicitAndGeneratedSamplerNamesDistinct(@TempDir Path root) {
        assumeTrue(GL.getCapabilities().OpenGL41);
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.markSplashComplete("UniformBindingGLTest");
        String source = """
            #version 410 compatibility
            uniform sampler2D sampler;
            uniform sampler2D actinium_renamed_sampler;
            void main() {
                gl_FragColor = texture2D(sampler, vec2(0.0)) + texture2D(actinium_renamed_sampler, vec2(1.0));
            }
            """;
        ShaderManager.enable();
        ShaderDiskCache.configure(root, "reserved");
        try {
            assertTrue(CompatShaderTransformer.prewarm(source, true));
            CompatShaderTransformer.clearCache();
            try (var builder = ProgramBuilder.begin("compat", VERTEX, null, source, IntSets.singleton(3))) {
                int id = builder.getProgramId();
                int renamed = RenderSystem.getUniformLocation(id, "sampler");
                int explicit = GL20.glGetUniformLocation(id, "actinium_renamed_sampler");
                assertTrue(renamed >= 0 && explicit >= 0 && renamed != explicit);
                builder.addExternalSampler(3, "sampler");
                var program = builder.build();
                try {
                    program.use();
                    assertEquals(3, GL20.glGetUniformi(id, renamed));
                    assertEquals(0, GL20.glGetUniformi(id, explicit));
                    assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
                } finally {
                    Program.unbind();
                    program.discard();
                }
            }
        } finally {
            ShaderManager.disable();
            CompatShaderTransformer.clearCache();
            ShaderDiskCache.resetForTesting();
        }
    }

    @Test
    void samplerAliasesFollowCompiledStagesAcrossPrewarmAndRelink() {
        assumeTrue(GL.getCapabilities().OpenGL41);
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.markSplashComplete("UniformBindingGLTest");
        String source = """
            #version 410 compatibility
            uniform sampler2D sampler[2];
            void main() { gl_FragColor = texture2D(sampler[0], vec2(0.0)) + texture2D(sampler[1], vec2(1.0)); }
            """;
        ShaderManager.enable();
        int id = GLSMPrograms.glCreateProgram();
        int shader = GLSMPrograms.glCreateShader(GL20.GL_FRAGMENT_SHADER);
        try {
            assertTrue(CompatShaderTransformer.prewarm(source, true));
            GLSMPrograms.glShaderSource(shader, source);
            GLSMPrograms.glCompileShader(shader);
            GLSMPrograms.glAttachShader(id, shader);
            GLSMPrograms.glLinkProgram(id);
            assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(id, GL20.GL_LINK_STATUS), GL20.glGetProgramInfoLog(id));
            var samplers = ProgramSamplers.builder(id, IntSets.singleton(2));
            assertTrue(samplers.hasSampler("sampler"));
            assertFalse(samplers.hasSampler("sampler[2]"));
            samplers.addExternalSampler(2, "sampler[1]");
            GLSMPrograms.glUseProgram(id);
            samplers.build().update();
            int location = GL20.glGetUniformLocation(id, GLSMPrograms.renamedUniform(id, "sampler[1]"));
            assertEquals(2, GL20.glGetUniformi(id, location));
            byte[] text = "sampler[1]".getBytes(StandardCharsets.UTF_8);
            var name = BufferUtils.createByteBuffer(text.length + 3);
            name.position(1);
            name.put(text).put((byte) 0).put((byte) 'x');
            name.flip();
            name.position(1);
            assertEquals(location, GLSMPrograms.glGetUniformLocation(id, name));
            assertEquals(1, name.position());
            assertEquals(location, GLSMPrograms.glGetUniformLocation(id, "sampler[1]"));
            GLSMPrograms.glShaderSource(shader, """
                #version 410 core
                out vec4 color;
                uniform sampler2D actinium_renamed_sampler[2];
                void main() {
                    color = texture(actinium_renamed_sampler[0], vec2(0.0)) + texture(actinium_renamed_sampler[1], vec2(1.0));
                }
                """);
            GLSMPrograms.glLinkProgram(id);
            assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(id, GL20.GL_LINK_STATUS), GL20.glGetProgramInfoLog(id));
            assertTrue(RenderSystem.getUniformLocation(id, "sampler[1]") >= 0);
            GLSMPrograms.glCompileShader(shader);
            assertTrue(RenderSystem.getUniformLocation(id, "sampler[1]") >= 0);
            GLSMPrograms.glLinkProgram(id);
            assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(id, GL20.GL_LINK_STATUS), GL20.glGetProgramInfoLog(id));
            assertTrue(RenderSystem.getUniformLocation(id, "actinium_renamed_sampler[1]") >= 0);
            assertEquals(-1, GLSMPrograms.glGetUniformLocation(id, name));
            assertEquals(-1, RenderSystem.getUniformLocation(id, "sampler"));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            ShaderManager.disable();
            Program.unbind();
            GLSMPrograms.glDeleteProgram(id);
            GLSMPrograms.glDeleteShader(shader);
        }
    }

    @Test
    void explicitLinkedNamesTakePriorityOverAliases() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        try (var builder = ProgramBuilder.begin("exact", VERTEX, null, """
            #version 330 core
            out vec4 color;
            uniform int sampler[1];
            uniform float actinium_renamed_sampler[2];
            uniform sampler2D gtexture;
            void main() {
                vec2 uv = vec2(actinium_renamed_sampler[0], actinium_renamed_sampler[1]);
                color = texture(gtexture, uv) * float(sampler[0]);
            }
            """, IntSets.EMPTY_SET)) {
            int id = builder.getProgramId();
            assertEquals(-1, GLSMPrograms.glGetUniformLocation(id, "sampler[1]"));
            assertEquals(GL20.glGetUniformLocation(id, "gtexture"), GLSMPrograms.glGetUniformLocation(id, "texture"));
            assertFalse(builder.hasSampler("texture"));
            builder.uniform1i(PER_FRAME, "sampler", () -> 2);
            builder.uniform1f(PER_FRAME, "actinium_renamed_sampler[1]", () -> 0.5f);
            var program = builder.build();
            try {
                program.use();
                assertEquals(2, GL20.glGetUniformi(id, RenderSystem.getUniformLocation(id, "sampler[0]")));
                assertEquals(0.5f, GL20.glGetUniformf(id, GL20.glGetUniformLocation(id, "actinium_renamed_sampler[1]")));
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            } finally {
                Program.unbind();
                program.discard();
            }
        }
    }

    @Test
    void incompatibleDefaultsLeaveShaderInitializersAndProvidersIntact() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        try (var builder = ProgramBuilder.begin("incompatible", VERTEX, null, """
            #version 330 core
            out vec4 color;
            uniform float iris_currentAlphaFunc = 0.25;
            uniform int iris_currentAlphaTest = 3;
            uniform int alphaTestRef = 5;
            uniform float iris_ColorModulator = 0.75;
            void main() { color = vec4(iris_currentAlphaFunc, iris_currentAlphaTest, alphaTestRef, iris_ColorModulator); }
            """, IntSets.EMPTY_SET)) {
            int id = builder.getProgramId();
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            assertEquals(0.25f, GL20.glGetUniformf(id, GL20.glGetUniformLocation(id, "iris_currentAlphaFunc")));
            assertEquals(3, GL20.glGetUniformi(id, GL20.glGetUniformLocation(id, "iris_currentAlphaTest")));
            assertEquals(5, GL20.glGetUniformi(id, GL20.glGetUniformLocation(id, "alphaTestRef")));
            assertEquals(0.75f, GL20.glGetUniformf(id, GL20.glGetUniformLocation(id, "iris_ColorModulator")));
            builder.uniform1i(PER_FRAME, "alphaTestRef", () -> 9);
            var program = builder.build();
            try {
                program.use();
                assertEquals(9, GL20.glGetUniformi(id, GL20.glGetUniformLocation(id, "alphaTestRef")));
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            } finally {
                Program.unbind();
                program.discard();
            }
        }
    }

    @Test
    void retainedProgramsResetDefaultsBeforeFirstFrameUpdates() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        String fragment = """
            #version 330 core
            out vec4 color;
            uniform int iris_currentAlphaFunc;
            uniform float iris_currentAlphaTest;
            uniform float alphaTestRef;
            uniform vec4 iris_ColorModulator;
            void main() { color = iris_ColorModulator * vec4(iris_currentAlphaFunc, iris_currentAlphaTest, alphaTestRef, 1.0); }
            """;
        int retained = 0;
        try {
            for (int pass = 0; pass < 2; pass++) {
                try (var builder = ProgramBuilder.begin("defaults", VERTEX, null, fragment, IntSets.EMPTY_SET)) {
                    int id = builder.getProgramId();
                    if (pass == 1) assertEquals(retained, id);
                    int func = GL20.glGetUniformLocation(id, "iris_currentAlphaFunc");
                    int test = GL20.glGetUniformLocation(id, "iris_currentAlphaTest");
                    int ref = GL20.glGetUniformLocation(id, "alphaTestRef");
                    int modulator = GL20.glGetUniformLocation(id, "iris_ColorModulator");
                    var color = new float[4];
                    assertEquals(7, GL20.glGetUniformi(id, func));
                    assertEquals(-1.0f, GL20.glGetUniformf(id, test));
                    assertEquals(-1.0f, GL20.glGetUniformf(id, ref));
                    GL20.glGetUniformfv(id, modulator, color);
                    assertArrayEquals(new float[]{1, 1, 1, 1}, color);
                    builder.uniform1i(PER_FRAME, "iris_currentAlphaFunc", () -> 3);
                    builder.uniform1f(PER_FRAME, "iris_currentAlphaTest", () -> 0.25f);
                    builder.uniform1f(PER_FRAME, "alphaTestRef", () -> 0.5f);
                    builder.uniform4f(PER_FRAME, "iris_ColorModulator", () -> new Vector4f(1, 0, 1, 0));
                    var program = builder.build();
                    try {
                        program.use();
                        assertEquals(3, GL20.glGetUniformi(id, func));
                        assertEquals(0.25f, GL20.glGetUniformf(id, test));
                        assertEquals(0.5f, GL20.glGetUniformf(id, ref));
                        GL20.glGetUniformfv(id, modulator, color);
                        assertArrayEquals(new float[]{1, 0, 1, 0}, color);
                        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
                    } finally {
                        Program.unbind();
                        program.destroy();
                    }
                    retained = id;
                }
            }
        } finally {
            RetainedPrograms.useConfiguration(null);
        }
    }

    @Test
    void booleanUniformsAcceptIntegerAndFloatInputsWithMatchingWidths() {
        assumeTrue(GL.getCapabilities().OpenGL41);
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        int id = GL41.glCreateShaderProgramv(GL20.GL_FRAGMENT_SHADER, """
            #version 410 core
            out vec4 color;
            uniform bool wet;
            uniform bvec3 palette;
            uniform bvec3 mask;
            void main() { color = vec4(palette, wet) + vec4(mask, 0.0); }
            """);
        try {
            assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(id, GL20.GL_LINK_STATUS), GL20.glGetProgramInfoLog(id));
            var builder = new CustomUniforms.Builder();
            builder.addVariable("float", "wet", "0.25", true);
            var uniforms = builder.build(inputs -> inputs
                .uniform3f(PER_FRAME, "palette", () -> new Vector3f(1, 0, -0.5f))
                .uniform3i(PER_FRAME, "mask", () -> new Vector3i(0, 4, 2)));
            var holder = ProgramUniforms.builder("bool", id);
            uniforms.assignTo(holder);
            holder.buildUniforms();
            uniforms.update();
            GLSMPrograms.glUseProgram(id);
            uniforms.push(holder);
            assertEquals(1, GL20.glGetUniformi(id, GL20.glGetUniformLocation(id, "wet")));
            var values = new int[3];
            GL20.glGetUniformiv(id, GL20.glGetUniformLocation(id, "palette"), values);
            assertArrayEquals(new int[]{1, 0, 1}, values);
            GL20.glGetUniformiv(id, GL20.glGetUniformLocation(id, "mask"), values);
            assertArrayEquals(new int[]{0, 1, 1}, values);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLSMPrograms.glUseProgram(0);
            GL20.glDeleteProgram(id);
        }
    }

    @Test
    void rejectedArrayBindingsLeaveTheirLocationsAvailableToMatchingProviders() {
        assumeTrue(GL.getCapabilities().OpenGL41);
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        int id = GL41.glCreateShaderProgramv(GL20.GL_FRAGMENT_SHADER, """
            #version 410 core
            out vec4 color;
            uniform float weights[2];
            void main() { color = vec4(weights[0], weights[1], 0.0, 1.0); }
            """);
        try {
            assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(id, GL20.GL_LINK_STATUS), GL20.glGetProgramInfoLog(id));
            var rejected = new AtomicInteger();
            var holder = ProgramUniforms.builder("arrays", id);
            holder.uniform1i(UniformUpdateFrequency.ONCE, "weights", rejected::incrementAndGet);
            holder.uniform1i(UniformUpdateFrequency.ONCE, "weights[1]", rejected::incrementAndGet);
            holder.uniform1f(UniformUpdateFrequency.ONCE, "weights[0]", () -> 0.25f);
            holder.uniform1f(UniformUpdateFrequency.ONCE, "weights[1]", () -> 0.75f);
            holder.uniform1f(UniformUpdateFrequency.ONCE, "weights", rejected::incrementAndGet);
            GLSMPrograms.glUseProgram(id);
            holder.buildUniforms().update();
            assertEquals(0, rejected.get());
            assertEquals(0.25f, GL20.glGetUniformf(id, GL20.glGetUniformLocation(id, "weights[0]")));
            assertEquals(0.75f, GL20.glGetUniformf(id, GL20.glGetUniformLocation(id, "weights[1]")));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            ProgramUniforms.clearActiveUniforms();
            GLSMPrograms.glUseProgram(0);
            GL20.glDeleteProgram(id);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"terrain", "world", "compute"})
    void onlyCompatibleProgramsActivateCustomExpressions(String stage) {
        boolean compute = stage.equals("compute");
        assumeTrue(compute ? GL.getCapabilities().OpenGL43 : GL.getCapabilities().OpenGL41);
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        var samples = new AtomicInteger();
        var builder = new CustomUniforms.Builder();
        builder.addVariable("int", "derived", "sampleId + 1", true);
        var uniforms = builder.build(inputs -> inputs
            .uniform1i(PER_FRAME, "sampleId", samples::incrementAndGet)
            .uniform1b(PER_FRAME, "enabled", () -> true)
            .uniform1i(PER_FRAME, "values", () -> 3)
            .uniform1i(PER_FRAME, "values[1]", () -> 5));
        uniforms.optimise();
        uniforms.update();
        String output = compute ? """
            #version 430 core
            layout(local_size_x = 1) in;
            layout(std430, binding = 0) buffer Result { vec4 color; };
            """ : """
            #version 410 core
            out vec4 color;
            """;
        int id = GL41.glCreateShaderProgramv(compute ? GL43.GL_COMPUTE_SHADER : GL20.GL_FRAGMENT_SHADER, output + """
            uniform float derived;
            uniform bool enabled;
            uniform int values[2];
            void main() { color = vec4(derived, enabled, values[0], values[1]); }
            """);
        try {
            assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(id, GL20.GL_LINK_STATUS), GL20.glGetProgramInfoLog(id));
            var holder = ProgramUniforms.builder(stage, id);
            var pass = new Object();
            if (stage.equals("terrain")) {
                uniforms.buildForPass(holder, pass);
            } else {
                uniforms.assignTo(holder);
                holder.buildUniforms();
                uniforms.mapholderToPass(holder, pass);
            }
            GLSMPrograms.glUseProgram(id);
            uniforms.pushForProgram(pass);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError(), "input updates: " + samples.get());
            assertEquals(0, samples.get());
            assertEquals(1, GL20.glGetUniformi(id, GL20.glGetUniformLocation(id, "enabled")));
            assertEquals(3, GL20.glGetUniformi(id, GL20.glGetUniformLocation(id, "values[0]")));
            assertEquals(5, GL20.glGetUniformi(id, GL20.glGetUniformLocation(id, "values[1]")));
        } finally {
            GLSMPrograms.glUseProgram(0);
            GL20.glDeleteProgram(id);
        }

        int valid = GL41.glCreateShaderProgramv(GL20.GL_FRAGMENT_SHADER, """
            #version 410 core
            out vec4 color;
            uniform int derived[1];
            void main() { color = vec4(derived[0]); }
            """);
        try {
            assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(valid, GL20.GL_LINK_STATUS), GL20.glGetProgramInfoLog(valid));
            var holder = ProgramUniforms.builder("late", valid);
            uniforms.assignTo(holder);
            GLSMPrograms.glUseProgram(valid);
            uniforms.push(holder);
            assertEquals(1, samples.get());
            assertEquals(2, GL20.glGetUniformi(valid, GL20.glGetUniformLocation(valid, "derived[0]")));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLSMPrograms.glUseProgram(0);
            GL20.glDeleteProgram(valid);
        }
    }
}

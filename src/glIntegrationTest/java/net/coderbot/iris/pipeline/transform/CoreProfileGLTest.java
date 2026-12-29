package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.CompatUniformManager;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.ffp.InstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.Instancing;
import net.coderbot.iris.gbuffer_overrides.matching.InputAvailability;
import net.coderbot.iris.gl.shader.GlShader;
import net.coderbot.iris.gl.shader.ProgramCreator;
import net.coderbot.iris.gl.shader.ShaderType;
import net.coderbot.iris.uniforms.CapturedRenderingState;
import net.coderbot.iris.uniforms.CapturedStateScope;
import net.coderbot.iris.uniforms.GlintMode;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import java.util.Map;
import java.util.function.IntConsumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CoreProfileGLTest extends GLStateManagerIntegrationFixture {
    private static final String FRAGMENT = """
        #version 330 core
        in vec4 tint;
        out vec4 outColor3, outColor0;
        layout(location=2) out vec4 outColor1;
        void main() { outColor0 = tint; outColor3 = tint.bgra; outColor1 = vec4(1.0); }
        """;
    private static final String TRIANGLE = """
        vec2 corner = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
        gl_Position = vec4(corner * 2.0 - 1.0, 0.0, 1.0);
        """;
    private static int previous;

    @BeforeAll
    static void initialize() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        previous = TransformTestSupport.pinGlslVersion(330);
    }

    @AfterAll
    static void restore() {
        TransformTestSupport.restoreGlslVersion(previous);
    }

    @ParameterizedTest
    @ValueSource(strings = {"150", "330", "330 core"})
    void bindsEntityColorLightAndMatricesWithoutCapturingLocalNames(String version) {
        String vertex = """
            #version %s
            in vec4 vaColor;
            in ivec2 vaUV1, vaUV2;
            uniform mat4 modelViewMatrix, textureMatrix;
            out vec4 tint;
            float localWeight(float vaColor) { return vaColor; }
            void main() {
                %s
                float factor = 0.0;
                { float modelViewMatrix = 0.5; factor = modelViewMatrix; }
                tint = vec4(vaColor.r, float(vaUV2.y) / 256.0 * float(vaUV1.y) / 10.0,
                    modelViewMatrix[3].x + factor * localWeight(0.5) + textureMatrix[3].x, 1.0);
            }
            """.formatted(version, TRIANGLE);
        withProgram(TransformPatcher.patchAttributes(vertex, null, FRAGMENT, TransformTestSupport.TEX_LM), program -> {
            assertEquals(3, GL30.glGetFragDataLocation(program, "outColor3"));
            assertEquals(2, GL30.glGetFragDataLocation(program, "outColor1"));
            GL20.glVertexAttrib4f(1, 0.5f, 1, 1, 1);
            GL20.glVertexAttrib2f(3, 64, 128);
            GL20.glUniform4f(uniform(program, "iris_ColorModulator"), 0.5f, 1, 1, 1);
            setTranslation(program, "iris_ModelViewMatrix", 0.375f);
            setTranslation(program, "iris_TextureMatrix", 0.125f);
            draw(64, 128, 191);
        });
    }

    @Test
    void inverseMatricesFollowIndependentModelViewAndProjectionUpdates() {
        String vertex = """
            #version 330 core
            uniform mat4 modelViewMatrixInverse, projectionMatrixInverse;
            uniform mat4 actinium_ModelViewMatrixInverse, actinium_ProjectionMatrixInverse;
            out vec4 tint;
            void main() {
                %s
                vec4 source = vec4(1.0);
                vec4 world = modelViewMatrixInverse * source;
                vec4 view = projectionMatrixInverse * source;
                vec4 reference = actinium_ModelViewMatrixInverse * actinium_ProjectionMatrixInverse * source;
                tint = vec4(world.x, view.y, reference.x * reference.y, 1.0);
            }
            """.formatted(TRIANGLE);
        withProgram(TransformPatcher.patchAttributes(vertex, null, FRAGMENT, TransformTestSupport.TEX_LM), program -> {
            int mode = GLSMMatrices.getMatrixMode().getMode();
            int active = GLSMPrograms.getActiveProgram();
            GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
            GLSMMatrices.glPushMatrix();
            GLSMMatrices.glLoadIdentity();
            GLSMMatrices.glTranslatef(0, 0.25f, 0);
            GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
            GLSMMatrices.glPushMatrix();
            try {
                GLSMMatrices.glLoadIdentity();
                GLSMMatrices.glTranslatef(0.5f, 0, 0);
                GLSMPrograms.glUseProgram(program);
                draw(128, 191, 96);
                GLSMMatrices.glScalef(2, 1, 1);
                CompatUniformManager.onUseProgram(program);
                draw(64, 191, 48);
                GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
                GLSMMatrices.glScalef(1, 2, 1);
                CompatUniformManager.onUseProgram(program);
                draw(64, 96, 24);
            } finally {
                GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
                GLSMMatrices.glPopMatrix();
                GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
                GLSMMatrices.glPopMatrix();
                GLSMMatrices.glMatrixMode(mode);
                GLSMPrograms.glUseProgram(active);
            }
        });
    }

    @Test
    void terrainHasNoEntityOverlay() {
        var stages = TransformPatcher.patchCeleritasTerrain("""
            #version 330 core
            in ivec2 vaUV1;
            out vec4 tint;
            void main() {
                %s
                tint = vec4(vec2(vaUV1) / 10.0, 0.0, 1.0);
            }
            """.formatted(TRIANGLE), null, FRAGMENT);
        withProgram(stages, program -> draw(0, 255, 0));
    }

    @ParameterizedTest
    @EnumSource(value = Instancing.class, names = {"NONE", "TEMPLATE"})
    void untexturedDrawsUseCenteredCoordinatesAndRetainLightmapInput(Instancing layout) {
        for (boolean textured : new boolean[]{false, true}) {
            for (boolean core : new boolean[]{false, true}) {
                String vertex = """
                    #version 330 %s
                    %s
                    out vec4 tint;
                    void main() {
                        %s
                        tint = vec4(%s, %s / 256.0, 1.0);
                    }
                    """.formatted(core ? "core" : "compatibility", core ? "in vec2 vaUV0; in ivec2 vaUV2;" : "",
                    TRIANGLE, core ? "vaUV0" : "gl_MultiTexCoord0.xy",
                    core ? "float(vaUV2.y)" : "gl_MultiTexCoord1.y");
                var stages = TransformPatcher.patchAttributesInstanced(vertex, null, null, null, FRAGMENT,
                    InputAvailability.of(textured, true), layout);
                withProgram(stages, program -> {
                    int light = attribute(program, layout == Instancing.NONE ? "iris_MultiTexCoord1" : "iris_InstLightmap");
                    GL20.glVertexAttrib2f(light, 64, 192);
                    GL20.glVertexAttrib2f(2, 0.25f, 0.125f);
                    if (textured) draw(64, 32, 191);
                    else draw(128, 128, 191);
                });
            }
        }
    }

    @ParameterizedTest
    @EnumSource(value = Instancing.class, names = {"NONE", "TEMPLATE", "TEMPLATE_ATLAS", "CUBE"})
    void overlayTexelsAndLegacyColorsStayIndependentOfIdsAndGlint(Instancing layout) {
        var stages = TransformPatcher.patchAttributesInstanced("""
            #version 330 core
            in ivec2 vaUV1;
            out vec2 overlay;
            vec2 saved = vec2(vaUV1);
            void main() {
                %s
                overlay = saved;
            }
            """.formatted(TRIANGLE), null, null, null, """
            #version 330 core
            in vec2 overlay;
            uniform vec4 entityColor;
            uniform int entityId, blockEntityId, currentRenderedItemId;
            out vec4 outColor0;
            void main() {
                vec3 albedo = mix(vec3(0, 0, 1), entityColor.rgb, entityColor.a);
                if (entityId != 274 || blockEntityId != -1 || currentRenderedItemId != 512) discard;
                outColor0 = vec4(albedo.r, overlay.x / 15.0, overlay.y / 10.0 * (mc_hasGlint() ? 0.5 : 1.0), 1.0);
            }
            """, TransformTestSupport.TEX_LM, layout);
        withProgram(stages, program -> {
            boolean instanced = layout != Instancing.NONE;
            int material = attribute(program, instanced ? "iris_InstEntity" : "iris_Entity");
            int color = instanced ? attribute(program, "iris_InstOverlay") : uniform(program, "entityColor");
            GL20.glUniform4f(uniform(program, "iris_GlintTransform"), 0, 0, 1, 0);
            var state = CapturedRenderingState.INSTANCE;
            try (var ignored = new CapturedStateScope()) {
                state.setCurrentEntityAndItem(274, 512);
                state.setCurrentBlockEntity(-1);
                state.setInlineGlint(GlintMode.NONE);
                state.setCurrentEntityColor(0, 0, 0, 0);
                bindOverlay(state, material, color, instanced);
                draw(0, 0, 255);
                GL20.glVertexAttrib3f(material, 274 / 65535.0F, 1, 512 / 65535.0F);
                draw(0, 0, 255);
                state.setEntityOverlay(1, 0, 0, 77 / 255.0F, 0x30);
                bindOverlay(state, material, color, instanced);
                draw(77, 0, 77);
                state.setEntityOverlay(1, 0, 0, 77 / 255.0F, 0x3E);
                bindOverlay(state, material, color, instanced);
                draw(77, 238, 77);
                state.setInlineGlint(GlintMode.ARMOR);
                state.setEntityOverlay(1, 1, 1, 90 / 255.0F, 0xA7);
                bindOverlay(state, material, color, instanced);
                draw(90, 119, 128);
                state.setInlineGlint(GlintMode.NONE);
                state.setCurrentEntityColor(0.5F, 0, 1, 0.5F);
                bindOverlay(state, material, color, instanced);
                draw(64, 0, 255);
            } finally {
                GL20.glVertexAttrib4f(material, 0, 0, 0, 1);
                if (instanced) GL20.glVertexAttrib4f(color, 0, 0, 0, 1);
            }
        });
    }

    private static void bindOverlay(CapturedRenderingState state, int material, int color, boolean instanced) {
        long info = state.entityInfo(state.getCurrentRenderedItem());
        GL20.glVertexAttrib4f(material, InstancedAttribs.normalizedId(info, 0), InstancedAttribs.normalizedId(info, 16),
            InstancedAttribs.normalizedId(info, 32), InstancedAttribs.normalizedId(info, 48));
        var rgba = state.getCurrentEntityColor();
        if (instanced) GL20.glVertexAttrib4f(color, rgba.x, rgba.y, rgba.z, rgba.w);
        else GL20.glUniform4f(color, rgba.x, rgba.y, rgba.z, rgba.w);
    }

    @Test
    void templateAtlasRemapsCoordinatesBeforePackInitializersReadInstanceLight() {
        String vertex = """
            #version 330 core
            layout(location=2) in vec2 vaUV0;
            in ivec2 vaUV2;
            out vec4 tint;
            vec2 savedUv = vaUV0;
            float readLight() { return float(vaUV2.y) / 256.0; }
            vec3 saved = vec3(savedUv, readLight());
            void main() {
                %s
                tint = vec4(saved, 1.0);
            }
            """.formatted(TRIANGLE);
        var stages = TransformPatcher.patchAttributesInstanced(vertex, null, null, null, FRAGMENT,
            TransformTestSupport.TEX_LM, Instancing.TEMPLATE_ATLAS);
        withProgram(stages, program -> {
            GL20.glVertexAttrib4f(attribute(program, "iris_TemplateTexCoord"), 0.5f, 0.25f, 0, 1);
            GL20.glVertexAttrib4f(attribute(program, "iris_InstAtlasRect"), 0.125f, 0.375f, 0.25f, 0.5f);
            GL20.glVertexAttrib2f(attribute(program, "iris_InstLightmap"), 64, 192);
            draw(64, 128, 191);
        });
    }

    @Test
    void terrainCombinesSectionAndRegionOffsetsOnceAndDecodesPackedLight() {
        String vertex = """
            #version 330 core
            in vec3 vaPosition, vaNormal;
            in vec2 vaUV0;
            in ivec2 vaUV2;
            uniform vec3 chunkOffset;
            out vec4 tint;
            float regionX() { return vaPosition.x + chunkOffset.x; }
            float savedX = regionX();
            void main() {
                %s
                tint = vec4(savedX * vaUV0.x, float(vaUV2.y) / 64.0, vaNormal.z, 1.0);
            }
            """.formatted(TRIANGLE);
        withProgram(TransformPatcher.patchCeleritasTerrain(vertex, null, FRAGMENT), program -> {
            GL20.glVertexAttrib3f(attribute(program, "a_PosId"), 1, 2, 3);
            GL20.glVertexAttrib2f(attribute(program, "a_TexCoord"), 0.25f, 0.75f);
            GL20.glVertexAttrib3f(attribute(program, "iris_Normal"), 0, 0, 0.75f);
            GL30.glVertexAttribI1ui(attribute(program, "a_LightCoord"), (32 << 24) | (16 << 16) | (32 << 8));
            GL20.glUniform3f(uniform(program, "u_RegionOffset"), -16, 0, 0);
            draw(64, 128, 191);
        });
    }

    @Test
    void projectsUnitQuadCoordinatesAndRecoversThemInTheFragmentShader() {
        var stages = TransformPatcher.patchComposite("""
            #version 330 core
            in vec3 vaPosition;
            in vec2 vaUV0;
            uniform mat4 projectionMatrix, modelViewMatrix, textureMatrix;
            out vec4 projected;
            out vec2 uv;
            void main() {
                projected = projectionMatrix * modelViewMatrix * vec4(vaPosition, 1);
                gl_Position = projected;
                uv = (textureMatrix * vec4(vaUV0, 0, 1)).xy;
            }
            """, null, """
            #version 330
            in vec4 projected;
            in vec2 uv;
            uniform mat4 projectionMatrixInverse;
            out vec4 outColor0;
            void main() { outColor0 = vec4(uv, (projectionMatrixInverse * projected).x, 1); }
            """);
        withProgram(stages, program -> {
            int buffer = GL15.glGenBuffers();
            try {
                GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, buffer);
                GL15.glBufferData(GL15.GL_ARRAY_BUFFER, new float[]{0,0,0, 2,0,0, 0,2,0}, GL15.GL_STATIC_DRAW);
                GL20.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, 0, 0L);
                GL20.glEnableVertexAttribArray(0);
                GL20.glVertexAttrib2f(2, 0.25f, 0.75f);
                draw(64, 191, Math.round(255f * (WINDOW_WIDTH / 2 + 0.5f) / WINDOW_WIDTH));
            } finally {
                GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
                GL15.glDeleteBuffers(buffer);
            }
        });
    }

    @Test
    void compatibilityProfileKeepsPackOwnedInputsAndUniforms() {
        String vertex = """
            #version 330 compatibility
            layout(location=7) in vec3 vaPosition;
            uniform mat4 projectionMatrix;
            out vec4 tint;
            void main() {
                %s
                tint = projectionMatrix * vec4(vaPosition, 1.0);
            }
            """.formatted(TRIANGLE);
        withProgram(TransformPatcher.patchAttributes(vertex, null, FRAGMENT, TransformTestSupport.TEX_LM), program -> {
            assertEquals(7, attribute(program, "vaPosition"));
            GL20.glVertexAttrib3f(7, 0.25f, 0.5f, 0.75f);
            setTranslation(program, "projectionMatrix", 0.25f);
            draw(128, 128, 191);
        });
    }

    @ParameterizedTest
    @EnumSource(value = Instancing.class, names = {"NONE", "TEMPLATE"})
    void compatibilityProfileSharesNamedInputsWithLegacyAttributes(Instancing layout) {
        String vertex = """
            #version 330 compatibility
            in vec4 vaColor;
            in vec3 vaPosition;
            in vec2 vaUV0;
            in ivec2 vaUV2;
            out vec4 tint;
            void main() {
                %s
                tint = vec4(vaColor.r, gl_Color.g, vaPosition.x * vaUV0.y + float(vaUV2.x) / 256.0, 1.0);
            }
            """.formatted(TRIANGLE);
        var stages = TransformPatcher.patchAttributesInstanced(vertex, null, null, null, FRAGMENT,
            TransformTestSupport.TEX_LM, layout);
        withProgram(stages, program -> {
            GL20.glVertexAttrib3f(0, 0.5f, 0, 0);
            GL20.glVertexAttrib4f(1, 0.5f, 0.25f, 1, 1);
            GL20.glVertexAttrib2f(2, 0, 0.25f);
            if (layout == Instancing.NONE) {
                GL20.glVertexAttrib2f(3, 64, 192);
                draw(128, 64, 96);
            } else {
                GL20.glVertexAttrib2f(InstancedAttribs.LOC_LIGHTMAP, 64, 192);
                GL20.glVertexAttrib4f(InstancedAttribs.LOC_COLOR, 0.5f, 0.5f, 1, 1);
                GL20.glUniform4f(uniform(program, "iris_ColorModulator"), 0.5f, 1, 1, 1);
                draw(32, 32, 96);
            }
        });
    }

    private static void setTranslation(int program, String name, float x) {
        GL20.glUniformMatrix4fv(uniform(program, name), false,
            new float[]{1,0,0,0, 0,1,0,0, 0,0,1,0, x,0,0,1});
    }

    private static int uniform(int program, String name) {
        int location = GL20.glGetUniformLocation(program, name);
        assertTrue(location >= 0, name);
        return location;
    }

    private static int attribute(int program, String name) {
        int location = GL20.glGetAttribLocation(program, name);
        assertTrue(location >= 0, name);
        return location;
    }

    private static void withProgram(Map<PatchShaderType, String> stages, IntConsumer test) {
        var vertex = new GlShader(ShaderType.VERTEX, "core.vsh", stages.get(PatchShaderType.VERTEX));
        try {
            var fragment = new GlShader(ShaderType.FRAGMENT, "core.fsh", stages.get(PatchShaderType.FRAGMENT));
            try {
                int program = ProgramCreator.create("core", vertex, fragment);
                int vao = GL30.glGenVertexArrays();
                try {
                    GL30.glBindVertexArray(vao);
                    GL20.glUseProgram(program);
                    assertEquals(0, GL30.glGetFragDataLocation(program, "outColor0"));
                    test.accept(program);
                } finally {
                    GL20.glUseProgram(0);
                    GL30.glBindVertexArray(0);
                    GL30.glDeleteVertexArrays(vao);
                    GLSMPrograms.glDeleteProgram(program);
                }
            } finally {
                fragment.destroy();
            }
        } finally {
            vertex.destroy();
        }
    }

    private static void draw(int red, int green, int blue) {
        GL11.glViewport(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT);
        GL11.glDisable(GL11.GL_DEPTH_TEST);
        GL11.glDisable(GL11.GL_BLEND);
        GL11.glDisable(GL11.GL_CULL_FACE);
        GL11.glClearColor(1, 0, 1, 0);
        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        var pixel = BufferUtils.createByteBuffer(4);
        GL11.glReadPixels(WINDOW_WIDTH / 2, WINDOW_HEIGHT / 2, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        assertEquals(red, Byte.toUnsignedInt(pixel.get(0)), 1);
        assertEquals(green, Byte.toUnsignedInt(pixel.get(1)), 1);
        assertEquals(blue, Byte.toUnsignedInt(pixel.get(2)), 1);
    }
}

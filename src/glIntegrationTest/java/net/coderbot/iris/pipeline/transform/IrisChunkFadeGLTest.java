package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import dhj.embeddedt.embeddium.impl.gl.arena.staging.FallbackStagingBuffer;
import dhj.embeddedt.embeddium.impl.gl.buffer.GlBufferUsage;
import dhj.embeddedt.embeddium.impl.gl.buffer.GlMutableBuffer;
import dhj.embeddedt.embeddium.impl.gl.device.RenderDevice;
import dhj.embeddedt.embeddium.impl.gl.shader.GlProgram;
import dhj.embeddedt.embeddium.impl.render.chunk.LocalSectionIndex;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import dhj.embeddedt.embeddium.impl.render.chunk.region.RenderRegion;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.ChunkFadeUniform;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.TerrainVertexBufferBinding;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.Material;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.parameters.AlphaCutoffParameter;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexEncoder;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexType;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchGenerator;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchMode;
import net.coderbot.iris.celeritas.vertices.ExtendedChunkVertexType;
import net.coderbot.iris.celeritas.vertices.QuadRelativeIrisVertexType;
import net.coderbot.iris.celeritas.vertices.TerrainVertexFormatRequirements;
import net.coderbot.iris.gl.program.ProgramBuilder;
import net.coderbot.iris.gl.state.TessellationState;
import net.coderbot.iris.shaderpack.ProgramSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL43;

import java.util.List;
import java.util.Map;

import static com.mitchej123.lwjgl.LWJGLServiceProvider.LWJGL;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class IrisChunkFadeGLTest extends GLStateManagerIntegrationFixture {
    private static final String VERTEX = """
            #version 120
            attribute float mc_chunkFade;
            varying float fade;
            float savedFade = mc_chunkFade;
            void main() {
                gl_Position = gl_Vertex;
                fade = savedFade;
            }
            """;
    private static final String FRAGMENT = """
            #version 120
            varying float fade;
            void main() {
                gl_FragColor = vec4(clamp(fade, 0.0, 1.0), 0.0, float(fade < 0.0), 1.0);
            }
            """;

    private static final String AGGREGATE_VERTEX = """
            #version 420 compatibility
            attribute float mc_chunkFade;
            varying float fade;
            float weights[2] = {0.25, 0.75};
            float localWeight() {
                float mc_chunkFade = 0.25;
                return mc_chunkFade;
            }
            float sectionFade() { return mc_chunkFade; }
            float savedFade[2] = {sectionFade(), localWeight()};
            float[] vertexWeights = {gl_MultiTexCoord0.x, gl_MultiTexCoord0.y};
            float fromConstructor[] = float[](gl_MultiTexCoord0.x, gl_MultiTexCoord0.y);
            struct { vec2 value; } bias = {{gl_MultiTexCoord0.x, gl_MultiTexCoord0.y}};
            float savedScale = vertexWeights[0] + vertexWeights[1] + bias.value.x + bias.value.y
                    + fromConstructor[0] + fromConstructor[1] - 2.0;
            void main() {
                gl_Position = gl_Vertex;
                fade = savedFade[0] * savedScale + (savedFade[1] - weights[0]) + (weights[1] - 0.75);
            }
            """;

    private static ProgramSource tessellated(String name, boolean withGeometry) {
        String vertex = """
            #version 400 compatibility
            attribute float mc_chunkFade;
            void main() {
                gl_Position = gl_Vertex;
                gl_FrontColor = vec4(mc_chunkFade, 0.0, 0.0, 1.0);
            }
            """;
        String control = """
            #version 400 compatibility
            layout(vertices = 3) out;
            void main() {
                gl_out[gl_InvocationID].gl_Position = gl_in[gl_InvocationID].gl_Position;
                if (gl_InvocationID == 0) {
                    gl_TessLevelInner[0] = 2.0;
                    gl_TessLevelOuter[0] = 2.0;
                    gl_TessLevelOuter[1] = 2.0;
                    gl_TessLevelOuter[2] = 2.0;
                }
            }
            """;
        String evaluation = """
            #version 400 compatibility
            layout(triangles, equal_spacing, ccw) in;
            void main() {
                gl_Position = gl_in[0].gl_Position * gl_TessCoord.x
                    + gl_in[1].gl_Position * gl_TessCoord.y + gl_in[2].gl_Position * gl_TessCoord.z;
            }
            """;
        String geometry = """
            #version 400 compatibility
            layout(triangles) in;
            layout(triangle_strip, max_vertices = 3) out;
            void main() {
                for (int i = 0; i < 3; i++) {
                    gl_Position = gl_in[i].gl_Position;
                    EmitVertex();
                }
                EndPrimitive();
            }
            """;
        String fragment = """
            #version 400 compatibility
            void main() { gl_FragColor = gl_Color; }
            """;
        return new ProgramSource(name, vertex, withGeometry ? geometry : null, control, evaluation, fragment, null, null, null);
    }

    @ParameterizedTest
    @CsvSource({"ATTRIBUTES,false,5,", "ATTRIBUTES,true,255,", "PULLED,false,255,", "PULLED,true,5,",
            "PULLED_STORAGE,false,5,", "PULLED_STORAGE,true,255,",
            "ATTRIBUTES,false,5,gbuffers_terrain_solid", "ATTRIBUTES,true,255,shadow_solid",
            "PULLED,false,255,shadow_cutout", "PULLED,true,5,gbuffers_terrain_cutout",
            "PULLED_STORAGE,false,5,gbuffers_water", "PULLED_STORAGE,true,255,shadow_water"})
    void readsSectionFadeAcrossDrawAndVertexFetchModes(VertexFetchMode mode, boolean indirect, int section, String tessellatedPass) {
        assumeTrue(GL.getCapabilities().OpenGL42);
        if (mode.isPulled()) assumeTrue(VertexFetchMode.isPullingSupported());
        if (indirect || mode == VertexFetchMode.PULLED_STORAGE) assumeTrue(GL.getCapabilities().OpenGL43);
        int previousGlslVersion = TransformTestSupport.pinGlslVersion(indirect ? 430 : 420);
        var device = RenderDevice.INSTANCE;
        device.makeActive();
        try (var commands = device.createCommandList()) {
            String vertex = AGGREGATE_VERTEX;
            if (indirect) {
                vertex = vertex.replace("#version 420", "#version 430")
                        .replace("float[] vertexWeights = {gl_MultiTexCoord0.x, gl_MultiTexCoord0.y};",
                                "float[1] vertexWeights[] = {{gl_MultiTexCoord0.x}, {gl_MultiTexCoord0.y}};")
                        .replace("vertexWeights[0] + vertexWeights[1]", "vertexWeights[0][0] + vertexWeights[1][0]");
            } else {
                vertex = vertex.replace("attribute float mc_chunkFade;", "");
            }
            boolean shadow = tessellatedPass != null && tessellatedPass.startsWith("shadow");
            var source = tessellatedPass == null ? TransformPatcher.patchCeleritasTerrain(vertex, null, FRAGMENT)
                : TransformPatcher.patchCeleritasTerrain(tessellated(tessellatedPass, indirect), !shadow);
            var tessellation = new TessellationState(source.get(PatchShaderType.TESS_EVAL) != null);
            var attributes = TerrainVertexFormatRequirements.analyze(List.of(source.get(PatchShaderType.VERTEX)));
            ChunkVertexType type = mode.isPulled() ? new QuadRelativeIrisVertexType(attributes) : new ExtendedChunkVertexType(attributes);
            var pass = TerrainRenderPass.builder().name("iris_chunk_fade").vertexType(type)
                    .primitiveType(QuadPrimitiveType.TRIANGULATED).build();
            var program = compile(source, type, mode);
            var staging = new FallbackStagingBuffer(commands);
            var resources = new RenderRegion.DeviceResources(commands, staging, pass.bytesPerPrimitive());
            int vao = GL30.glGenVertexArrays();
            int indices = GL15.glGenBuffers();
            int drawCommand = indirect ? GL15.glGenBuffers() : 0;
            try (var binding = mode.isPulled() ? new TerrainVertexBufferBinding(mode, device, 0) : null) {
                var vertices = BufferUtils.createByteBuffer(pass.bytesPerPrimitive());
                var material = new Material(pass, AlphaCutoffParameter.ZERO, false);
                type.createEncoder().writePrimitive(LWJGL.memAddress(vertices), material, quad(), section);
                commands.uploadData((GlMutableBuffer) resources.getVertexBuffer(), vertices, GlBufferUsage.STATIC_DRAW);
                GL30.glBindVertexArray(vao);
                GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, indices);
                GL15.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, new int[] {0, 1, 2, 2, 3, 0}, GL15.GL_STATIC_DRAW);
                if (indirect) {
                    GL15.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, drawCommand);
                    GL15.glBufferData(GL40.GL_DRAW_INDIRECT_BUFFER, new int[] {6, 1, 0, 0, 0}, GL15.GL_STATIC_DRAW);
                }
                program.bind();
                if (binding != null) {
                    binding.bind(resources);
                    if (mode == VertexFetchMode.PULLED) {
                        GL20.glUniform1i(GL20.glGetUniformLocation(program.handle(), VertexFetchGenerator.VERTEX_DATA_SAMPLER), 0);
                    }
                } else {
                    GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, resources.getVertexBuffer().handle());
                    bindAttributes(program.handle(), type);
                }
                GL20.glUniform3f(GL20.glGetUniformLocation(program.handle(), "u_RegionOffset"),
                        -16 * LocalSectionIndex.unpackX(section), -16 * LocalSectionIndex.unpackY(section),
                        -16 * LocalSectionIndex.unpackZ(section));
                long duration = 1000L;
                long loaded = duration * 2;
                long[] loadTimes = new long[RenderRegion.REGION_SIZE];
                loadTimes[section] = loaded;
                loadTimes[section ^ 1] = loaded - duration;
                int previousVertices = GL11.glGetInteger(GL40.GL_PATCH_VERTICES);
                GLSMDraws.glPatchParameteri(GL40.GL_PATCH_VERTICES, 4);
                try {
                    tessellation.setup();
                    int primitive = tessellation.mode(GL11.GL_TRIANGLES);
                    assertEquals(tessellatedPass == null ? 4 : 3, GL11.glGetInteger(GL40.GL_PATCH_VERTICES));
                    drawFade(program, primitive, indirect, loadTimes, loaded, loaded - 1, duration, shadow ? 255 : 0);
                    drawFade(program, primitive, indirect, loadTimes, loaded, loaded + duration / 2, duration, shadow ? 255 : 128);
                    drawFade(program, primitive, indirect, loadTimes, loaded, loaded + duration / 2, 0, 255);
                    drawFade(program, primitive, indirect, loadTimes, loaded, loaded, duration, shadow ? 255 : 0);
                    drawFade(program, primitive, indirect, loadTimes, loaded, loaded + duration * 2, duration, 255);
                    drawFade(program, primitive, indirect, new long[RenderRegion.REGION_SIZE], 0, loaded, duration, 255);
                } finally {
                    tessellation.restore();
                    try {
                        assertEquals(4, GL11.glGetInteger(GL40.GL_PATCH_VERTICES));
                    } finally {
                        GLSMDraws.glPatchParameteri(GL40.GL_PATCH_VERTICES, previousVertices);
                    }
                }
            } finally {
                program.unbind();
                program.delete();
                GL30.glBindVertexArray(0);
                GL30.glDeleteVertexArrays(vao);
                GL15.glDeleteBuffers(drawCommand);
                GL15.glDeleteBuffers(indices);
                resources.delete(commands);
                staging.delete(commands);
            }
        } finally {
            device.makeInactive();
            TransformTestSupport.restoreGlslVersion(previousGlslVersion);
        }
    }

    @Test
    void readsUnavailableFadeInShadowAndOutsideTerrain() {
        int previousGlslVersion = TransformTestSupport.pinGlslVersion(330);
        String vertex = VERTEX.replace("attribute float mc_chunkFade;", "").replace("gl_Vertex;",
                "vec4(gl_VertexID == 1 ? 3.0 : -1.0, gl_VertexID == 2 ? 3.0 : -1.0, 0.0, 1.0);");
        int vao = GL30.glGenVertexArrays();
        try {
            // Transform the same source as both terrain variants to exercise their cache keys.
            TransformPatcher.patchCeleritasTerrain(vertex, null, FRAGMENT);
            GL30.glBindVertexArray(vao);
            checkSentinel(TransformPatcher.patchCeleritasTerrain(vertex, null, FRAGMENT, false), 0, 255);
            checkSentinel(TransformPatcher.patchAttributes(vertex, null, FRAGMENT, TransformTestSupport.TEX_LM), 0, 255);
            String withGlobal = vertex.replace("varying float fade;", "varying float fade; const float mc_chunkFade = 0.25;");
            checkSentinel(TransformPatcher.patchCeleritasTerrain(withGlobal, null, FRAGMENT), 64, 0);
            String withLocalAndGlobal = vertex.replace("float savedFade = mc_chunkFade;", """
                    float localFade() { float mc_chunkFade = 0.75; return mc_chunkFade; }
                    float savedFade = mc_chunkFade + localFade() - 0.75;
                    """);
            checkSentinel(TransformPatcher.patchAttributes(withLocalAndGlobal, null, FRAGMENT, TransformTestSupport.TEX_LM), 0, 255);
            String withLocal = vertex.replace("float savedFade = mc_chunkFade;", "")
                    .replace("fade = savedFade;", "float mc_chunkFade = 0.75; fade = mc_chunkFade;");
            checkSentinel(TransformPatcher.patchCeleritasTerrain(withLocal, null, FRAGMENT), 191, 0);
        } finally {
            GL30.glBindVertexArray(0);
            GL30.glDeleteVertexArrays(vao);
            TransformTestSupport.restoreGlslVersion(previousGlslVersion);
        }
    }

    private static void checkSentinel(Map<PatchShaderType, String> sources, int red, int blue) {
        var program = compile(sources, null, VertexFetchMode.ATTRIBUTES);
        try {
            program.bind();
            prepareDraw();
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
            assertColor(red, blue);
        } finally {
            program.unbind();
            program.delete();
        }
    }

    private static GlProgram<ChunkFadeUniform> compile(Map<PatchShaderType, String> sources, ChunkVertexType type, VertexFetchMode mode) {
        String vertex = ShaderTransformer.useTerrainVertexPulling(sources.get(PatchShaderType.VERTEX),
                type, QuadPrimitiveType.TRIANGULATED, mode);
        int handle = ProgramBuilder.compileGraphics("iris_chunk_fade", null, vertex,
                sources.get(PatchShaderType.GEOMETRY), sources.get(PatchShaderType.TESS_CONTROL),
                sources.get(PatchShaderType.TESS_EVAL), sources.get(PatchShaderType.FRAGMENT),
                LWJGL::glShaderSourceSafe, program -> {});
        return new GlProgram<>(handle, context -> new ChunkFadeUniform(context, "iris_ChunkFade")) {};
    }

    private static void bindAttributes(int program, ChunkVertexType type) {
        for (var attribute : type.getVertexFormat().getAttributes()) {
            int index = GL20.glGetAttribLocation(program, attribute.getName());
            if (index < 0) continue;
            GL20.glEnableVertexAttribArray(index);
            int format = attribute.getFormat().typeId();
            if (attribute.isIntType()) {
                GL30.glVertexAttribIPointer(index, attribute.getCount(), format, attribute.getStride(), attribute.getPointer());
            } else {
                GL20.glVertexAttribPointer(index, attribute.getCount(), format, attribute.isNormalized(),
                        attribute.getStride(), attribute.getPointer());
            }
        }
    }

    private static void drawFade(GlProgram<ChunkFadeUniform> program, int primitive, boolean indirect, long[] loadTimes,
                                 long newest, long timestamp, long duration, int red) {
        program.getInterface().set(timestamp, loadTimes, newest, duration);
        prepareDraw();
        if (indirect) {
            GL43.glMultiDrawElementsIndirect(primitive, GL11.GL_UNSIGNED_INT, 0L, 1, 0);
        } else {
            GL32.glDrawElementsBaseVertex(primitive, 6, GL11.GL_UNSIGNED_INT, 0L, 0);
        }
        assertColor(red, 0);
    }

    private static void prepareDraw() {
        GL11.glViewport(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT);
        GL11.glDisable(GL11.GL_BLEND);
        GL11.glDisable(GL11.GL_CULL_FACE);
        GL11.glDisable(GL11.GL_DEPTH_TEST);
        GL11.glClearColor(0, 1, 0, 1);
        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
    }

    private static void assertColor(int red, int blue) {
        var pixel = BufferUtils.createByteBuffer(4);
        GL11.glReadPixels(WINDOW_WIDTH / 2, WINDOW_HEIGHT / 2, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        assertEquals(red, Byte.toUnsignedInt(pixel.get(0)), 1);
        assertEquals(0, Byte.toUnsignedInt(pixel.get(1)));
        assertEquals(blue, Byte.toUnsignedInt(pixel.get(2)), 1);
    }

    private static ChunkVertexEncoder.Vertex[] quad() {
        var vertices = ChunkVertexEncoder.Vertex.uninitializedQuad();
        vertices[0].x = vertices[3].x = -0.75f;
        vertices[1].x = vertices[2].x = 0.75f;
        vertices[0].y = vertices[1].y = -0.75f;
        vertices[2].y = vertices[3].y = 0.75f;
        for (var vertex : vertices) {
            vertex.u = 0.25f;
            vertex.v = 0.75f;
        }
        return vertices;
    }
}

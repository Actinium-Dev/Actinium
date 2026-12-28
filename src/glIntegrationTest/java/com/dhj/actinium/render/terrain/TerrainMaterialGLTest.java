package com.dhj.actinium.render.terrain;

import com.dhj.actinium.render.terrain.compile.VintageTranslucentMaterials;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.states.PixelStoreState;
import dhj.embeddedt.embeddium.impl.gl.shader.GlProgram;
import dhj.embeddedt.embeddium.impl.gl.shader.GlShader;
import dhj.embeddedt.embeddium.impl.gl.shader.ShaderConstants;
import dhj.embeddedt.embeddium.impl.gl.shader.ShaderParser;
import dhj.embeddedt.embeddium.impl.gl.shader.ShaderType;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.Material;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.parameters.AlphaCutoffParameter;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkMeshFormats;
import dhj.embeddedt.embeddium.impl.render.shader.ShaderLoader;
import net.minecraft.util.BlockRenderLayer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import java.util.Map;
import java.util.function.IntUnaryOperator;

import static org.junit.jupiter.api.Assertions.*;

class TerrainMaterialGLTest extends GLStateManagerIntegrationFixture {
    private int main, bloom, mainColor, bloomColor, depth, atlas, vao;

    @BeforeAll
    static void initializeGlsm() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
    }

    @BeforeEach
    void createTargets() {
        vao = GL30.glGenVertexArrays();
        GL30.glBindVertexArray(vao);
        atlas = GLStateManager.glGenTextures();
        GLStateManager.glBindTexture(GL11.GL_TEXTURE_2D, atlas);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST_MIPMAP_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, 2);
        depth = attachment(GL14.GL_DEPTH_COMPONENT24);
        mainColor = attachment(GL11.GL_RGBA8);
        bloomColor = attachment(GL11.GL_RGBA8);
        main = GL30.glGenFramebuffers();
        bloom = GL30.glGenFramebuffers();
        attach(bloom, bloomColor);
        attach(main, mainColor);
        GL11.glViewport(0, 0, 2, 1);
        GLSMDepthStencilAlpha.glDepthMask(true);
        GL11.glClear(GL11.GL_DEPTH_BUFFER_BIT);
    }

    private static int attachment(int format) {
        int id = GL30.glGenRenderbuffers();
        GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER, id);
        GL30.glRenderbufferStorage(GL30.GL_RENDERBUFFER, format, 2, 1);
        return id;
    }

    private void attach(int target, int color) {
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, target);
        GL30.glFramebufferRenderbuffer(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL30.GL_RENDERBUFFER, color);
        GL30.glFramebufferRenderbuffer(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL30.GL_RENDERBUFFER, depth);
        assertEquals(GL30.GL_FRAMEBUFFER_COMPLETE, GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER));
        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
    }

    @AfterEach
    void releaseTargets() {
        GLSMDepthStencilAlpha.glDepthMask(true);
        GL11.glDisable(GL11.GL_DEPTH_TEST);
        GL11.glDisable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_ONE, GL11.GL_ZERO);
        GL11.glViewport(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT);
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER, 0);
        GL30.glDeleteFramebuffers(main);
        GL30.glDeleteFramebuffers(bloom);
        GL30.glDeleteRenderbuffers(mainColor);
        GL30.glDeleteRenderbuffers(bloomColor);
        GL30.glDeleteRenderbuffers(depth);
        GL30.glBindVertexArray(0);
        GL30.glDeleteVertexArrays(vao);
        GLStateManager.glDeleteTextures(atlas);
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void solidBlocksAdvanceOneLevelWhileLavaAndWaterKeepTheirOriginalMipSelection() {
        upload(0, x -> 0xff0000ff);
        upload(1, x -> 0x00ff00ff);
        upload(2, x -> 0x0000ffff);
        var layout = VintageRenderPassConfigurationBuilder.build(ChunkMeshFormats.COMPACT, true, null, true);
        var solid = layout.defaultSolidMaterial();
        var lava = VintageTranslucentMaterials.select(layout, BlockRenderLayer.SOLID, solid, null, true, false);
        var water = VintageTranslucentMaterials.select(layout, BlockRenderLayer.TRANSLUCENT,
                layout.defaultTranslucentMaterial(), null, true, false);
        GL11.glDisable(GL11.GL_DEPTH_TEST);
        draw(solid, 8, 1, 0, 1);
        assertColor(0, 0, 1, 0);
        draw(solid, 8, 2, 0, 1);
        assertColor(0, 0, 0, 1);
        for (var fluid : new Material[] { lava, water }) {
            draw(fluid, 8, 1, 0, 1);
            assertColor(0, 1, 0, 0);
            draw(fluid, 8, 2, 0, 1);
            assertColor(0, 0, 1, 0);
        }
    }

    @Test
    void complementaryBloomMaskUsesTheSameTexelsAsTheCutoutShellAtMinification() {
        // The first ray hits a red light and the second its green shell. The coarse mip has neither.
        upload(0, x -> x == 7 ? 0xff0000ff : x == 25 ? 0x00ff00ff : 0);
        upload(1, x -> 0);
        upload(2, x -> 0);
        var pass = VintageRenderPassConfigurationBuilder.customPass(TerrainRenderPass.builder()
                .vertexType(ChunkMeshFormats.COMPACT).primitiveType(QuadPrimitiveType.TRIANGULATED)
                .extraDefines(Map.of("ACTINIUM_BLOOM_LEVELS", "2")), "BLOOM");
        GL11.glDisable(GL11.GL_DEPTH_TEST);
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        var layout = VintageRenderPassConfigurationBuilder.build(ChunkMeshFormats.COMPACT, true, null, true);
        draw(layout.getMaterialForRenderType(BlockRenderLayer.CUTOUT), 23.5f, 2, 0, 1);
        draw(new Material(pass, AlphaCutoffParameter.HALF, true), 7.5f, 2, 0, 1);
        assertColor(0, 0, 0, 0);
        draw(new Material(pass, AlphaCutoffParameter.HALF, false), 7.5f, 2, 0, 1);
        assertColor(0, 1, 0, 0);
        assertColor(1, 0, 1, 0);
    }

    @Test
    void bloomTestsSharedDepthWithoutOccludingGlassBehindPartialCoverage() {
        // A red lamp at x=7, a blue occluder at x=16 and a green glass surface at x=24.
        upload(0, x -> x == 7 ? 0xff0000ff : x == 16 ? 0x0000ffff : x == 24 ? 0x00ff00ff : 0);
        GL30.glGenerateMipmap(GL11.GL_TEXTURE_2D);
        var layout = VintageRenderPassConfigurationBuilder.build(ChunkMeshFormats.COMPACT, true, null, true);
        var pass = VintageRenderPassConfigurationBuilder.customPass(TerrainRenderPass.builder()
                .vertexType(ChunkMeshFormats.COMPACT).primitiveType(QuadPrimitiveType.TRIANGULATED)
                .extraDefines(Map.of("ACTINIUM_BLOOM_LEVELS", "2")), "BLOOM");
        GL11.glEnable(GL11.GL_DEPTH_TEST);
        GL11.glViewport(1, 0, 1, 1);
        draw(layout.defaultSolidMaterial(), 16.5f, 0, -0.5f, 1);
        GL11.glViewport(0, 0, 2, 1);
        assertDepth(0, 1);
        assertDepth(1, 0.25f);

        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, bloom);
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GLSMDepthStencilAlpha.glDepthMask(false);
        pass.startDrawing();
        try {
            pass.setupDrawingState();
            draw(Material.coverageBloom(pass), 6.75f, 1, 0, 1);
            assertColor(0, 0.25f, 0, 0);
            assertColor(1, 0, 0, 0);
            assertDepth(0, 1);
            assertDepth(1, 0.25f);
            assertFalse(GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK));
        } finally {
            pass.endDrawing();
        }
        assertFalse(GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK));
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, main);
        draw(layout.defaultTranslucentMaterial(), 24.5f, 0, 0.5f, 0.5f);
        assertColor(0, 0, 0.5f, 0);
        assertColor(1, 0, 0, 1);
    }

    private static void upload(int level, IntUnaryOperator color) {
        int width = 32 >> level, height = 16 >> level;
        var pixels = BufferUtils.createIntBuffer(width * height);
        for (int i = 0; i < width * height; i++) pixels.put(color.applyAsInt(i % width));
        GLStateManager.forcePixelUnpackState(PixelStoreState.DEFAULT);
        try {
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, level, GL11.GL_RGBA8, width, height, 0,
                    GL11.GL_RGBA, GL12.GL_UNSIGNED_INT_8_8_8_8, pixels.flip());
        } finally {
            GLStateManager.restorePixelUnpackState(PixelStoreState.DEFAULT);
        }
    }

    private static void draw(Material material, float origin, float footprint, float z, float alpha) {
        var defines = ShaderConstants.builder().add("USE_VANILLA_COLOR_FORMAT");
        if (material.pass.supportsFragmentDiscard()) defines.add("USE_FRAGMENT_DISCARD");
        defines.addAll(material.pass.extraDefines());
        var constants = defines.build();
        var vertex = new GlShader(ShaderType.VERTEX, "material_probe.vsh", ShaderParser.parseShader("""
                #version 330 core
                #import <actinium:include/chunk_material.glsl>
                uniform uint material;
                uniform vec4 probe;
                out vec2 v_TexCoord;
                out float v_MaterialAlphaCutoff;
                out float v_MaterialUseMip;
                out vec4 v_Color;
                void main() {
                    vec2 corner = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
                    gl_Position = vec4(corner * 2.0 - 1.0, probe.z, 1.0);
                    v_TexCoord = vec2((probe.x + (corner.x * 2.0 - 0.5) * probe.y) / 32.0, 0.5);
                    v_MaterialAlphaCutoff = _material_alpha_cutoff(material);
                    v_MaterialUseMip = _material_mip_mode(material);
                    v_Color = vec4(1.0, 1.0, 1.0, probe.w);
                }
                """, ShaderLoader::getShaderSource, constants));
        try {
            var fragment = ShaderLoader.loadShader(ShaderType.FRAGMENT, "actinium:blocks/block_layer_opaque.fsh", constants);
            try {
                var program = GlProgram.builder("terrain_material").attachShader(vertex).attachShader(fragment)
                        .link(context -> null);
                try {
                    program.bind();
                    GL20.glUniform1i(GL20.glGetUniformLocation(program.handle(), "u_BlockTex"), 0);
                    GL30.glUniform1ui(GL20.glGetUniformLocation(program.handle(), "material"), material.bits());
                    GL20.glUniform4f(GL20.glGetUniformLocation(program.handle(), "probe"), origin, footprint, z, alpha);
                    GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
                } finally {
                    program.unbind();
                    program.delete();
                }
            } finally {
                fragment.delete();
            }
        } finally {
            vertex.delete();
        }
    }

    private static void assertDepth(int x, float expected) {
        var value = BufferUtils.createFloatBuffer(1);
        GL11.glReadPixels(x, 0, 1, 1, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, value);
        assertEquals(expected, value.get(0), 0.00001f, "Depth at " + x);
    }

    private static void assertColor(int x, float r, float g, float b) {
        var value = BufferUtils.createFloatBuffer(3);
        GL11.glReadPixels(x, 0, 1, 1, GL11.GL_RGB, GL11.GL_FLOAT, value);
        assertEquals(r, value.get(0), 0.01f, "Red at " + x);
        assertEquals(g, value.get(1), 0.01f, "Green at " + x);
        assertEquals(b, value.get(2), 0.01f, "Blue at " + x);
    }
}

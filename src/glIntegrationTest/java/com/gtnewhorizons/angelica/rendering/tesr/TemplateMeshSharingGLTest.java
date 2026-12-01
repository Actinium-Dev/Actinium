package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMFog;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMLighting;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import com.gtnewhorizons.angelica.glsm.ffp.Instancing;
import com.gtnewhorizons.angelica.glsm.ffp.VertexKey;
import com.gtnewhorizons.angelica.glsm.ffp.VertexShaderGenerator;
import com.gtnewhorizons.angelica.rendering.tesr.RetainedTesrGroups.InstanceColumns;
import com.gtnewhorizons.angelica.rendering.tesr.RetainedTesrGroups.TexRun;
import net.coderbot.iris.gl.framebuffer.GlFramebuffer;
import org.joml.Matrix4f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;

import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.COLOR_INDEX;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.LIGHT_INDEX;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.TEX_X_INDEX;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.TEX_Y_INDEX;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.VERTEX_SIZE;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class TemplateMeshSharingGLTest extends GLStateManagerIntegrationFixture {
    private final InstanceRing ring = new InstanceRing();
    private final InstancedTemplateRenderer renderer = new InstancedTemplateRenderer(ring);
    private GlFramebuffer target;
    private int texture;

    @BeforeEach
    void setUp() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("TemplateMeshSharingGLTest");
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.recreateDefaultVertexArray();
        ShaderManager.enable();
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
        GLSMTextures.disableTexture();
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        GLSMTextures.disableTexture();
        GLSMLighting.disableLighting();
        GLSMFog.disableFog();
        GLSMDepthStencilAlpha.disableDepthTest();
        GLSMDepthStencilAlpha.disableAlphaTest();
        GLSMRasterizer.disableCull();
        GLSMRasterizer.disableScissorTest();
        GLSMBlend.enableBlend();
        GLSMBlend.defaultBlendFunc();
        GLSMBlend.glColorMask(true, true, true, true);
        GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
        GLSMMatrices.glLoadIdentity();
        GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
        GLSMMatrices.glLoadIdentity();
        GLSMRasterizer.glViewport(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT);

        texture = GLSMTextures.glGenTextures();
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, WINDOW_WIDTH, WINDOW_HEIGHT, 0,
            GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        target = new GlFramebuffer();
        target.addColorAttachment(0, texture);
        target.drawBuffers(new int[] {0});
        target.readBuffer(0);
        target.bind();
        assertEquals(GL30.GL_FRAMEBUFFER_COMPLETE, GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER));
        clearTarget();
    }

    @AfterEach
    void tearDown() {
        renderer.clear();
        ring.delete();
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        if (target != null) target.destroy();
        GLSMTextures.glDeleteTextures(texture);
        ShaderManager.disable();
    }

    @Test
    void sharedDrawAndReplayPreserveTheExistingOwnerBucketOrder() {
        final TemplateBuffer first = template();
        final TemplateBuffer separate = template();
        separate.data[LIGHT_INDEX] = 1;
        final InstanceColumns control = instances(first, separate);
        final TexRun controlRun = run();
        try {
            final int background = centerColor();
            assertEquals(2, renderer.drawTemplates(control, controlRun, 0, true));
            final int expected = centerColor();
            assertNotEquals(background, expected);
            renderer.clear();
            clearTarget();

            final InstanceColumns shared = instances(template(), template());
            final TexRun sharedRun = run();
            try {
                assertEquals(1, renderer.drawTemplates(shared, sharedRun, 1, true));
                assertEquals(1, renderer.meshCount());
                assertEquals(expected, centerColor());
                clearTarget();
                assertEquals(1, renderer.replayTemplates(sharedRun));
                assertEquals(expected, centerColor());
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            } finally {
                shared.packed.delete();
            }
        } finally {
            control.packed.delete();
        }
    }

    @Test
    void differentAtlasSkinsShareTheOriginalMeshAndReplayWithTheCorrectInstanceStride() {
        final TemplateBuffer first = uvTemplate();
        final TemplateBuffer alias = uvTemplate();
        final int[] original = first.data.clone();
        final InstanceColumns columns = new InstanceColumns();
        columns.addPackedTemplate(first, new Matrix4f().translate(-.5F, 0, 0), 0, -1, 0, 0,
            new EntityTextureAtlas.Slot(null, 511, 511, 512, 512));
        columns.addPackedTemplate(alias, new Matrix4f().translate(.5F, 0, 0), 0, -1, 0, 0,
            new EntityTextureAtlas.Slot(null, 1023, 1535, 512, 256));
        final TexRun run = new TexRun();
        run.end = run.parts = run.instances = 2;
        final int atlas = uvProgram(Instancing.TEMPLATE_ATLAS);
        final int plain = uvProgram(Instancing.TEMPLATE);
        try {
            useUvProgram(atlas);
            assertEquals(1, renderer.drawTemplates(columns, run, 0, true));
            assertEquals(1, renderer.meshCount());
            assertEquals(Instancing.TEMPLATE_ATLAS, run.uploadKind);
            final int left = pixel(WINDOW_WIDTH / 4, WINDOW_HEIGHT / 2);
            final int right = pixel(WINDOW_WIDTH * 3 / 4, WINDOW_HEIGHT / 2);
            assertUv(left, .375F, .375F);
            assertUv(right, .625F, .8125F);
            assertArrayEquals(original, first.data);
            assertArrayEquals(original, alias.data);

            clearTarget();
            assertEquals(1, renderer.replayTemplates(run));
            assertEquals(left, pixel(WINDOW_WIDTH / 4, WINDOW_HEIGHT / 2));
            assertEquals(right, pixel(WINDOW_WIDTH * 3 / 4, WINDOW_HEIGHT / 2));

            useUvProgram(plain);
            clearTarget();
            assertEquals(1, renderer.redrawTemplates(run, -1));
            assertUv(pixel(WINDOW_WIDTH / 4, WINDOW_HEIGHT / 2), .5F + 1F / WINDOW_WIDTH, .5F + 1F / WINDOW_HEIGHT);
            assertUv(pixel(WINDOW_WIDTH * 3 / 4, WINDOW_HEIGHT / 2), .5F + 1F / WINDOW_WIDTH, .5F + 1F / WINDOW_HEIGHT);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLSMPrograms.glUseProgram(0);
            GL20.glDeleteProgram(atlas);
            GL20.glDeleteProgram(plain);
            columns.packed.delete();
        }
    }

    @Test
    void orderedRunsKeepTransparentInstanceOrderAcrossSharedMeshOwners() {
        final TemplateBuffer first = template();
        final TemplateBuffer separate = template();
        separate.data[LIGHT_INDEX] = 1;
        final InstanceColumns control = instances(first, separate);
        final TexRun controlRun = run();
        controlRun.ordered = true;
        try {
            assertEquals(3, renderer.drawTemplates(control, controlRun, 0));
            final int expected = centerColor();
            renderer.clear();
            clearTarget();
            final InstanceColumns shared = instances(template(), template());
            final TexRun sharedRun = run();
            sharedRun.ordered = true;
            try {
                assertEquals(1, renderer.drawTemplates(shared, sharedRun, 1, true));
                assertEquals(expected, centerColor());
                clearTarget();
                assertEquals(1, renderer.replayTemplates(sharedRun));
                assertEquals(expected, centerColor());
            } finally {
                shared.packed.delete();
            }
        } finally {
            control.packed.delete();
        }
    }

    @Test
    void retiringOneTemplateKeepsItsAliasDrawable() {
        final TemplateBuffer first = template();
        final TemplateBuffer alias = template();
        final InstanceColumns initial = instances(first, alias);
        try {
            renderer.drawTemplates(initial, run(), 0);
            renderer.retire(first);
            renderer.releaseRetired();
            assertEquals(1, renderer.meshCount());
            final InstanceColumns remaining = instances(alias, alias);
            try {
                clearTarget();
                final int background = centerColor();
                renderer.drawTemplates(remaining, run(), 1);
                assertEquals(1, renderer.meshCount());
                assertNotEquals(background, centerColor());
                renderer.retire(alias);
                renderer.releaseRetired();
                assertEquals(0, renderer.meshCount());
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            } finally {
                remaining.packed.delete();
            }
        } finally {
            initial.packed.delete();
        }
    }

    private static int uvProgram(Instancing kind) {
        GLSMPrograms.setFfpInstancing(kind);
        final VertexKey key = VertexKey.fromState(true, true, true, false, 1);
        GLSMPrograms.setFfpInstancing(Instancing.NONE);
        final int vertex = GL20.glCreateShader(GL20.GL_VERTEX_SHADER);
        final int fragment = GL20.glCreateShader(GL20.GL_FRAGMENT_SHADER);
        final int program = GL20.glCreateProgram();
        try {
            GL20.glShaderSource(vertex, VertexShaderGenerator.generate(key));
            GL20.glShaderSource(fragment, "#version 330 core\nin vec4 v_TexCoord0; out vec4 color; void main() { color=vec4(v_TexCoord0.xy,0,1); }");
            GL20.glCompileShader(vertex);
            GL20.glCompileShader(fragment);
            assertEquals(GL11.GL_TRUE, GL20.glGetShaderi(vertex, GL20.GL_COMPILE_STATUS), GL20.glGetShaderInfoLog(vertex));
            assertEquals(GL11.GL_TRUE, GL20.glGetShaderi(fragment, GL20.GL_COMPILE_STATUS), GL20.glGetShaderInfoLog(fragment));
            GL20.glAttachShader(program, vertex);
            GL20.glAttachShader(program, fragment);
            GL20.glLinkProgram(program);
            assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(program, GL20.GL_LINK_STATUS), GL20.glGetProgramInfoLog(program));
            return program;
        } catch (RuntimeException | Error failure) {
            GL20.glDeleteProgram(program);
            throw failure;
        } finally {
            GL20.glDeleteShader(vertex);
            GL20.glDeleteShader(fragment);
        }
    }

    private static void useUvProgram(int program) {
        GLSMPrograms.glUseProgram(program);
        GLSMPrograms.glUniformMatrix4(GLSMPrograms.glGetUniformLocation(program, "u_ProjectionMatrix"), false,
            new Matrix4f().get(new float[16]));
    }

    private static TemplateBuffer uvTemplate() {
        final TemplateBuffer geometry = template();
        for (int vertex = 0; vertex < geometry.vertexCount; vertex++) {
            final int at = vertex * VERTEX_SIZE;
            geometry.data[at + TEX_X_INDEX] = Float.floatToRawIntBits(Float.intBitsToFloat(geometry.data[at]) + .5F);
            geometry.data[at + TEX_Y_INDEX] = Float.floatToRawIntBits(Float.intBitsToFloat(geometry.data[at + 1]) + .5F);
        }
        return new TemplateBuffer(geometry.data, geometry.vertexCount, geometry.drawMode);
    }

    private static void assertUv(int pixel, float u, float v) {
        assertEquals(Math.round(u * 255), pixel & 255, 2);
        assertEquals(Math.round(v * 255), pixel >>> 8 & 255, 2);
    }

    private static int pixel(int x, int y) {
        final ByteBuffer result = BufferUtils.createByteBuffer(4);
        GLSMFramebuffer.glReadPixels(x, y, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, result);
        return result.getInt(0);
    }

    private static InstanceColumns instances(TemplateBuffer first, TemplateBuffer second) {
        final InstanceColumns result = new InstanceColumns();
        result.addPackedTemplate(first, new Matrix4f(), 0, 0x800000FF, 0, 0);
        result.addPackedTemplate(second, new Matrix4f(), 0, 0x80FF0000, 0, 0);
        result.addPackedTemplate(first, new Matrix4f(), 0, 0x800000FF, 0, 0);
        return result;
    }

    private static TexRun run() {
        final TexRun result = new TexRun();
        result.end = result.parts = result.instances = 3;
        return result;
    }

    private static TemplateBuffer template() {
        final int[] xs = {-1, 1, 1, -1, 1, -1};
        final int[] ys = {-1, -1, 1, -1, 1, 1};
        final int[] data = new int[xs.length * VERTEX_SIZE];
        for (int vertex = 0; vertex < xs.length; vertex++) {
            final int offset = vertex * VERTEX_SIZE;
            data[offset] = Float.floatToRawIntBits(xs[vertex] * 0.5F);
            data[offset + 1] = Float.floatToRawIntBits(ys[vertex] * 0.5F);
            data[offset + COLOR_INDEX] = -1;
        }
        return new TemplateBuffer(data, xs.length, GL11.GL_TRIANGLES);
    }

    private static void clearTarget() {
        GLSMBlend.glClearColor(0, 0, 0, 1);
        GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
    }

    private static int centerColor() {
        final ByteBuffer result = BufferUtils.createByteBuffer(Integer.BYTES);
        GLSMFramebuffer.glReadPixels(WINDOW_WIDTH / 2, WINDOW_HEIGHT / 2, 1, 1,
            GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, result);
        return result.getInt(0);
    }
}

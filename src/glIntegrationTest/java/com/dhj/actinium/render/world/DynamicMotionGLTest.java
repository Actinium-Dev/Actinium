package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.upscaling.ProjectionJitter;
import com.dhj.actinium.api.render.world.CameraMatrices;
import com.dhj.actinium.api.render.world.Coverage;
import com.dhj.actinium.api.render.world.MotionVectorFrame;
import com.dhj.actinium.api.render.world.RenderSize;
import com.dhj.actinium.mixinterface.features.iris.ModelBoxAccess;
import com.dhj.actinium.render.RenderWorldRecursionGuard;
import com.gtnewhorizons.angelica.api.tesr.TesrMaterial;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.rendering.items.DroppedItemInstancer;
import com.gtnewhorizons.angelica.rendering.tesr.TemplateBuffer;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelBox;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.model.PositionTextureVertex;
import net.minecraft.client.model.TexturedQuad;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms;
import net.minecraft.client.renderer.block.model.ItemOverrideList;
import net.minecraft.client.renderer.block.model.SimpleBakedModel;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import org.joml.Matrix4f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;

import java.nio.FloatBuffer;
import java.util.EnumMap;
import java.util.List;

import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.VERTEX_SIZE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DynamicMotionGLTest extends GLStateManagerIntegrationFixture {
    private static final RenderSize SIZE = new RenderSize(8, 8);
    private static final CameraMatrices.Position ORIGIN = new CameraMatrices.Position(0, 0, 0);
    private static final float CAMERA_X = -0.5f;
    private static final float CAMERA_Y = 1.5f;
    private MotionVectorFrame base;
    private int depth;
    private final DynamicMotion motion = new DynamicMotion();

    @BeforeAll
    static void configureGlsm() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("DynamicMotionGLTest");
    }

    @BeforeEach
    void prepareInputs() {
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.recreateDefaultVertexArray();
        GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
        GLSMMatrices.glLoadIdentity();
        GLSMDepthStencilAlpha.enableDepthTest();
        GLSMDepthStencilAlpha.glDepthMask(true);
        GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_LEQUAL);
        GLSMDepthStencilAlpha.glDepthRange(0, 1);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        int pixels = SIZE.width() * SIZE.height();
        FloatBuffer scene = BufferUtils.createFloatBuffer(pixels);
        FloatBuffer camera = BufferUtils.createFloatBuffer(pixels * 2);
        for (int i = 0; i < pixels; i++) {
            scene.put(0.5f);
            camera.put(CAMERA_X).put(CAMERA_Y);
        }
        scene.put(4 * SIZE.width() + 4, 0.25f);
        scene.put(4 * SIZE.width() + 5, 1.0f);
        scene.put(5 * SIZE.width() + 4, 0.75f);
        depth = texture(GL30.GL_DEPTH_COMPONENT32F, GL11.GL_DEPTH_COMPONENT, scene.flip());
        base = new MotionVectorFrame(texture(GL30.GL_RG16F, GL30.GL_RG, camera.flip()), SIZE, Coverage.CAMERA);
        RenderWorldRecursionGuard.enter();
    }

    @AfterEach
    void releaseInputs() {
        RenderWorldRecursionGuard.exit();
        motion.close();
        GLSMDepthStencilAlpha.glDepthRange(0, 1);
        GLSMDepthStencilAlpha.disableDepthTest();
        GLSMTextures.glDeleteTextures(base.texture());
        GLSMTextures.glDeleteTextures(depth);
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void movingFastTesrWritesItsOwnVisibleVerticesAndExcludesBothSourcesOfJitter() {
        var tile = new Object();
        var camera = new CameraMatrices(camera(0.25f), camera(-0.25f));
        motion.begin(true);
        submit(tile, -0.25f, 0.5f);
        motion.finishCapture();
        motion.commit();
        motion.begin(false);
        submit(tile, 0, 0);
        motion.finishCapture();
        int vao = GLSMVertexInput.glGenVertexArrays();
        int buffer = GLSMBuffers.glGenBuffers();
        try (var saved = new WorldFramebufferState()) {
            GLSMVertexInput.glBindVertexArray(vao);
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, buffer);
            GLSMRasterizer.enableScissorTest();
            GLSMRasterizer.glScissor(0, 0, 1, 1);
            GLSMDepthStencilAlpha.enableDepthTest();
            GLSMBlend.enableBlend();
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE2);
            var result = motion.overlay(base, depth, camera, new ProjectionJitter(0.75f, 0));
            assertEquals(Coverage.CAMERA_AND_DYNAMIC_OBJECTS, result.coverage());
            assertEquals(vao, GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING));
            assertEquals(buffer, GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING));
            assertTrue(GL11.glIsEnabled(GL11.GL_SCISSOR_TEST));
            assertTrue(GL11.glIsEnabled(GL11.GL_DEPTH_TEST));
            assertTrue(GL11.glIsEnabled(GL11.GL_BLEND));
            assertEquals(GL13.GL_TEXTURE2, GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE));
        } finally {
            GLSMVertexInput.glDeleteVertexArrays(vao);
            GLSMBuffers.glDeleteBuffers(buffer);
        }
        motion.commit();

        FloatBuffer values = read();
        assertVector(values, 3, 3, -1, 2);
        assertVector(values, 6, 3, -1, 2);
        assertVector(values, 2, 3, CAMERA_X, CAMERA_Y);
        assertVector(values, 4, 4, CAMERA_X, CAMERA_Y);
        assertVector(values, 5, 4, CAMERA_X, CAMERA_Y);
        assertVector(values, 4, 5, CAMERA_X, CAMERA_Y);
        assertVector(values, 1, 1, CAMERA_X, CAMERA_Y);
    }

    @Test
    void mainAndOffHandRetainSeparatePosesAcrossReorderedDraws() {
        var part = new ModelRenderer(new ModelBase() {});
        part.cubeList.add(new Face(part));
        motion.begin(true);
        hand(EnumHand.MAIN_HAND, part, -0.5f, 0, -0.25f);
        hand(EnumHand.OFF_HAND, part, 1, -0.25f, -0.25f);
        motion.finishCapture();
        motion.commit();
        motion.begin(false);
        hand(EnumHand.OFF_HAND, part, 1, 0, 0.25f);
        hand(EnumHand.MAIN_HAND, part, -1, 0, 0.25f);
        motion.finishCapture();
        motion.overlay(base, depth, new CameraMatrices(camera(0), camera(0)), ProjectionJitter.ZERO);
        motion.commit();

        FloatBuffer values = read();
        assertVector(values, 1, 3, 1, 0);
        assertVector(values, 5, 3, 0, -1);
        assertVector(values, 3, 3, CAMERA_X, CAMERA_Y);
    }

    @Test
    void repeatedTesrTemplatesSurviveAnInterleavedItemDraw() {
        Object tile = new Object();
        Object dropped = new Object();
        var mesh = new TemplateBuffer(square(VERTEX_SIZE, -0.25f, 0.25f, 0), 4, GL11.GL_QUADS);
        var item = item();
        try {
            motion.begin(true);
            tileAndItem(tile, dropped, mesh, item, 0.25f, 0.25f);
            motion.finishCapture();
            motion.commit();
            motion.begin(false);
            tileAndItem(tile, dropped, mesh, item, 0.5f, 0.5f);
            motion.finishCapture();
            motion.overlay(base, depth, new CameraMatrices(camera(0), camera(0)), ProjectionJitter.ZERO);
            motion.commit();

            FloatBuffer values = read();
            assertVector(values, 1, 1, 1, 0);
            assertVector(values, 5, 1, -1, 0);
            assertVector(values, 2, 6, 0, -1);
            assertVector(values, 0, 6, CAMERA_X, CAMERA_Y);
        } finally {
            DroppedItemInstancer.clear();
        }
    }

    private static void tileAndItem(Object tile, Object dropped, TemplateBuffer mesh, IBakedModel item,
                                    float offset, float itemY) {
        int outer = DynamicMotion.beginObject(tile);
        GLSMMatrices.glPushMatrix();
        try {
            GLSMMatrices.glTranslatef(-offset, -0.5f, 0);
            DynamicMotion.template(mesh, TesrMaterial.CURRENT_STATE);
            int inner = DynamicMotion.beginObject(dropped);
            GLSMMatrices.glPushMatrix();
            try {
                GLSMMatrices.glLoadIdentity();
                GLSMMatrices.glTranslatef(0, itemY, 0);
                DynamicMotion.item(item);
            } finally {
                GLSMMatrices.glPopMatrix();
                DynamicMotion.endObject(inner);
            }
            GLSMMatrices.glTranslatef(2 * offset, 0, 0);
            DynamicMotion.template(mesh, TesrMaterial.CURRENT_STATE);
        } finally {
            GLSMMatrices.glPopMatrix();
            DynamicMotion.endObject(outer);
        }
    }

    private static IBakedModel item() {
        int[] data = square(DefaultVertexFormats.ITEM.getIntegerSize(), 0, 1, 0.5f);
        BakedQuad quad = new BakedQuad(data, -1, EnumFacing.NORTH, null, true, DefaultVertexFormats.ITEM);
        var faces = new EnumMap<EnumFacing, List<BakedQuad>>(EnumFacing.class);
        for (EnumFacing side : EnumFacing.values()) faces.put(side, List.of());
        return new SimpleBakedModel(List.of(quad), faces, false, true, null,
            ItemCameraTransforms.DEFAULT, ItemOverrideList.NONE);
    }

    private static int[] square(int stride, float start, float end, float depth) {
        int[] data = new int[stride * 4];
        for (int vertex = 0; vertex < 4; vertex++) {
            int offset = vertex * stride;
            data[offset] = Float.floatToRawIntBits(vertex == 1 || vertex == 2 ? end : start);
            data[offset + 1] = Float.floatToRawIntBits(vertex >= 2 ? end : start);
            data[offset + 2] = Float.floatToRawIntBits(depth);
        }
        return data;
    }

    @Test
    void nestedViewsAndOutlinesDoNotAdvanceAnObjectsMotionHistory() {
        var entity = new Object();
        var camera = new CameraMatrices(camera(0), camera(0));
        motion.begin(true);
        submit(entity, -0.75f, 0);
        motion.finishCapture();
        motion.commit();
        motion.begin(false);
        RenderWorldRecursionGuard.enter();
        try {
            submit(entity, -0.5f, -0.25f);
        } finally {
            RenderWorldRecursionGuard.exit();
        }
        submit(null, -0.75f, -0.25f);
        motion.finishCapture();
        assertSame(base, motion.overlay(base, depth, camera, ProjectionJitter.ZERO));
        motion.commit();
        motion.begin(false);
        submit(entity, 0, 0);
        motion.finishCapture();
        assertSame(base, motion.overlay(base, depth, camera, ProjectionJitter.ZERO));
        motion.commit();

        motion.begin(true);
        submit(entity, 0.5f, 0);
        motion.finishCapture();
        assertSame(base, motion.overlay(base, depth, camera, ProjectionJitter.ZERO));
        motion.reset();
        assertFalse(DynamicMotion.tracking());
        assertVector(read(), 3, 3, CAMERA_X, CAMERA_Y);
    }

    @Test
    void rotatingLimbUsesThePreviousPoseOfTheSameEntityAndPart() {
        Object mob = new Object();
        var arm = new ModelRenderer(new ModelBase() {});
        arm.cubeList.add(new Face(arm));
        var pose = new Matrix4f().rotateZ((float) (Math.PI * 0.5));
        for (int i = 0; i < 2; i++) {
            motion.begin(i == 0);
            int scope = DynamicMotion.beginObject(mob);
            try {
                DynamicMotion.model(arm, 0.5f, pose);
                pose.identity();
            } finally {
                DynamicMotion.endObject(scope);
            }
            motion.finishCapture();
            motion.overlay(base, depth, new CameraMatrices(camera(0), camera(0)), ProjectionJitter.ZERO);
            motion.commit();
        }
        FloatBuffer values = read();
        assertVector(values, 3, 3, 1, 0);
        assertVector(values, 4, 3, 0, 1);
        assertVector(values, 4, 4, CAMERA_X, CAMERA_Y);
    }

    @Test
    void retainsCustomItemVerticesWhenNoStableModelWasSampled() {
        Object owner = new Object();
        for (int i = 0; i < 2; i++) {
            motion.begin(i == 0);
            int scope = DynamicMotion.beginObject(owner);
            GLSMMatrices.glPushMatrix();
            try {
                var stream = new BufferBuilder(128);
                stream.begin(GL11.GL_QUADS, DefaultVertexFormats.ITEM);
                stream.addVertexData(square(DefaultVertexFormats.ITEM.getIntegerSize(), -0.5f, 0.5f, 0));
                GLSMMatrices.glTranslatef(i == 0 ? 0.25f : 0, 0, 0);
                DynamicMotion.vertices(stream, 0);
                stream.finishDrawing();
                stream.reset();
            } finally {
                GLSMMatrices.glPopMatrix();
                DynamicMotion.endObject(scope);
            }
            motion.finishCapture();
            motion.overlay(base, depth, new CameraMatrices(camera(0), camera(0)), ProjectionJitter.ZERO);
            motion.commit();
        }
        assertVector(read(), 3, 3, 1, 0);
    }

    @Test
    void readOnlyOverlaysDoNotReplaceMotionAndEachDrawUsesItsOwnDepthRange() {
        Object entity = new Object();
        Object overlay = new Object();
        Object foreground = new Object();
        for (int i = 0; i < 2; i++) {
            motion.begin(i == 0);
            GLSMDepthStencilAlpha.glDepthRange(0, 1);
            submit(entity, i == 0 ? 0.25f : 0, 0);
            GLSMDepthStencilAlpha.glDepthMask(false);
            submit(overlay, i == 0 ? -0.25f : 0, 0);
            GLSMDepthStencilAlpha.glDepthMask(true);
            GLSMDepthStencilAlpha.glDepthRange(0, 0.5);
            submit(foreground, 0, i == 0 ? 0.25f : 0);
            motion.finishCapture();
            GLSMDepthStencilAlpha.glDepthRange(0.5, 1);
            motion.overlay(base, depth, new CameraMatrices(camera(0), camera(0)), ProjectionJitter.ZERO);
            motion.commit();
        }
        var limits = BufferUtils.createFloatBuffer(2);
        GL11.glGetFloatv(GL11.GL_DEPTH_RANGE, limits);
        assertEquals(0.5f, limits.get(0));
        assertEquals(1f, limits.get(1));
        FloatBuffer values = read();
        assertVector(values, 3, 3, 1, 0);
        assertVector(values, 4, 4, 0, 1);
        assertVector(values, 4, 5, CAMERA_X, CAMERA_Y);
    }

    @Test
    void presentationWaitDoesNotCollectGuiDrawsOrCommitAbortedFrames() {
        Object entity = new Object();
        motion.begin(true);
        int scope = DynamicMotion.beginObject(entity);
        assertThrows(IllegalStateException.class, motion::finishCapture);
        DynamicMotion.endObject(scope);
        motion.finishCapture();
        submit(entity, -0.25f, 0.5f);
        assertThrows(IllegalStateException.class, () -> motion.begin(false));
        motion.commit();
        motion.begin(false);
        submit(entity, 0, 0);
        motion.finishCapture();
        var camera = new CameraMatrices(camera(0), camera(0));
        assertSame(base, motion.overlay(base, depth, camera, ProjectionJitter.ZERO));
        motion.reset();
        motion.begin(false);
        submit(entity, 0.25f, 0);
        motion.finishCapture();
        assertSame(base, motion.overlay(base, depth, camera, ProjectionJitter.ZERO));
        motion.commit();
    }

    private static void submit(Object owner, float x, float y) {
        int scope = DynamicMotion.beginObject(owner);
        try {
            BufferBuilder stream = new BufferBuilder(128);
            stream.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION);
            quad(stream, 0, 0, 1);
            int first = stream.getVertexCount();
            quad(stream, x, y, 0.5f);
            DynamicMotion.vertices(stream, first);
            stream.finishDrawing();
            stream.reset();
        } finally {
            DynamicMotion.endObject(scope);
        }
    }

    private static void quad(BufferBuilder stream, float x, float y, float half) {
        stream.pos(x - half, y - half, 0).endVertex();
        stream.pos(x + half, y - half, 0).endVertex();
        stream.pos(x + half, y + half, 0).endVertex();
        stream.pos(x - half, y + half, 0).endVertex();
    }

    private static void hand(EnumHand hand, ModelRenderer part, float x, float y, float jitter) {
        var projection = TemporalProjection.create(new Matrix4f().scaling(0.5f, 1, 1), new ProjectionJitter(jitter, 0), SIZE);
        int scope = DynamicMotion.beginHand(hand, projection);
        try {
            DynamicMotion.model(part, 0.5f, new Matrix4f().translation(x, y, 0));
        } finally {
            DynamicMotion.endObject(scope);
        }
    }

    private static CameraMatrices.Frame camera(float jitter) {
        var projection = TemporalProjection.create(new Matrix4f(), new ProjectionJitter(jitter, 0), SIZE);
        return new CameraMatrices.Frame(projection.stable().get(new float[16]), projection.actual().get(new float[16]),
            new Matrix4f().get(new float[16]), ORIGIN, ORIGIN, 0.1f, 100);
    }

    private static int texture(int internalFormat, int format, FloatBuffer pixels) {
        int texture = GLSMTextures.glGenTextures();
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, internalFormat, SIZE.width(), SIZE.height(),
            0, format, GL11.GL_FLOAT, pixels);
        return texture;
    }

    private FloatBuffer read() {
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, base.texture());
        var bytes = BufferUtils.createByteBuffer(SIZE.width() * SIZE.height() * 2 * Float.BYTES);
        GLSMTextures.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL30.GL_RG, GL11.GL_FLOAT, bytes);
        return bytes.asFloatBuffer();
    }

    private static void assertVector(FloatBuffer values, int x, int y, float dx, float dy) {
        int start = (y * SIZE.width() + x) * 2;
        assertEquals(dx, values.get(start), 0.001f);
        assertEquals(dy, values.get(start + 1), 0.001f);
    }

    private static final class Face extends ModelBox implements ModelBoxAccess {
        Face(ModelRenderer part) {
            super(part, 0, 0, -1, -1, 0, 2, 2, 0, 0);
        }

        @Override
        public TexturedQuad[] actinium$getQuadList() {
            return new TexturedQuad[]{new TexturedQuad(new PositionTextureVertex[]{
                new PositionTextureVertex(-1, -1, 0, 0, 0), new PositionTextureVertex(1, -1, 0, 1, 0),
                new PositionTextureVertex(1, 1, 0, 1, 1), new PositionTextureVertex(-1, 1, 0, 0, 1)
            })};
        }
    }
}

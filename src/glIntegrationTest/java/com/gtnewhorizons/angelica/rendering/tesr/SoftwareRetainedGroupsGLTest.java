package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizons.angelica.glsm.streaming.ExtendedVertexFormats;
import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.dhj.actinium.runtime.ActiniumRuntime;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormat;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormatElement;
import com.gtnewhorizons.angelica.api.tesr.TesrMaterial;
import com.gtnewhorizons.angelica.api.tesr.TesrShader;
import com.gtnewhorizons.angelica.api.tesr.TesrShaders;
import com.gtnewhorizons.angelica.compat.mojang.RenderLayer;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.hooks.ImmediateExtendedAttribHandler;
import com.gtnewhorizons.angelica.glsm.streaming.SoftwareVertexTransforms;
import com.gtnewhorizons.angelica.shadercompat.ShaderGlint;
import net.coderbot.batchedentityrendering.impl.AngelicaBufferSource;
import net.coderbot.iris.layer.PassOverride;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class SoftwareRetainedGroupsGLTest extends GLStateManagerIntegrationFixture {
    private static boolean routeFormats;
    private final TesrBatchRenderer renderer = TesrBatchRenderer.INSTANCE;
    private final AngelicaBufferSource source = new AngelicaBufferSource();
    private final RetainedTesrGroups groups = new RetainedTesrGroups(source);
    private boolean previousBatching;
    private boolean previousGpu;
    private SoftwareVertexTransforms transforms;

    @BeforeAll
    static void installFormatRouting() {
        routeVertexFormats(false);
        VertexFormat.registerSetupBufferStateOverride((format, offset) -> {
            if (!routeFormats) return false;
            long pointer = offset;
            for (VertexFormatElement element : format.getElements()) {
                final VertexFormatElement.Usage usage = element.getUsage();
                final int location = usage.getAttributeLocation(element.getIndex());
                GLSMVertexInput.glEnableVertexAttribArray(location);
                GLSMVertexInput.glVertexAttribPointer(location, element.getCount(), element.getType().getGlType(),
                    usage.isNormalized(), format.getVertexSize(), pointer);
                pointer += element.getByteSize();
            }
            GLStateManager.getVaoManager().setVertexFlags(format.getVertexFlags());
            return true;
        });
        VertexFormat.registerClearBufferStateOverride(format -> {
            if (!routeFormats) return false;
            for (VertexFormatElement element : format.getElements()) {
                GLSMVertexInput.glDisableVertexAttribArray(element.getUsage().getAttributeLocation(element.getIndex()));
            }
            GLStateManager.getVaoManager().setVertexFlags(0);
            return true;
        });
    }

    @BeforeEach
    void initializeState() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("SoftwareRetainedGroupsGLTest");
        GLStateManager.bindDisplayContext(new Object(), context);
        routeFormats = true;
        previousBatching = ActiniumRuntime.options().performance.enableEntityBatching;
        previousGpu = ActiniumRuntime.options().performance.enableGpuCubeData;
        ActiniumRuntime.options().performance.enableEntityBatching = true;
        ActiniumRuntime.options().performance.enableGpuCubeData = true;
        ShaderManager.enable();
        ShaderManager.getInstance().activate();
        GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
        GLSMMatrices.glLoadIdentity();
        GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
        GLSMMatrices.glLoadIdentity();
        transforms = renderer.softwareTransforms(ExtendedVertexFormats.BATCH);
        assumeTrue(transforms != null);
    }

    @AfterEach
    void releaseState() {
        groups.clear();
        source.freeBuffers();
        renderer.clearRetained();
        routeFormats = false;
        if (ShaderManager.getInstance().isActive()) ShaderManager.getInstance().deactivate();
        ShaderManager.disable();
        ActiniumRuntime.options().performance.enableEntityBatching = previousBatching;
        ActiniumRuntime.options().performance.enableGpuCubeData = previousGpu;
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void gpuRebakeProducesTheCpuLayoutAndItsRetainedMeshSurvivesTransientOutputReuse() {
        final TesrMaterial material = TesrMaterial.builder().unlit().build();
        final RenderLayer layer = RenderLayer.tesr(null, material, PassOverride.NONE,
            0, 0, ShaderGlint.NO_TINT, DrawState.DISABLED, false, false);
        final int vertexCount = 8192;
        final TemplateBuffer template = new TemplateBuffer(vertices(vertexCount), vertexCount, GL11.GL_QUADS);
        final Matrix4f pose = new Matrix4f().translation(0.125F, -0.25F, 0.5F)
            .rotateXYZ(0.1F, -0.2F, 0.3F).scale(0.8F, 1.2F, 0.7F);
        final Matrix4f texture = new Matrix4f().translation(0.125F, 0.25F, 0).scale(0.75F, 0.5F, 1);
        groups.beginPass(new Matrix4f(), 0, 0, 0);
        groups.queue(1L, template, layer, material, pose, 0x00D00090, 0xC187A3F1, 0, 0L, 7, texture);
        final RetainedTesrGroups.Group group = groups.groupsByLayer().get(layer).getFirst();
        final ByteBuffer expected = BufferUtils.createByteBuffer(vertexCount * 36);
        VertexTransform.writeInstance(expected, 0, ExtendedVertexFormats.BATCH, template,
            new Matrix4f().set(group.templateColumns.matrices, 0), new Vector3f(), 0xC187A3F1, 0x00D00090, texture);
        source.endBatch(groups);
        assertEquals(1, groups.rebakes);
        assertNull(group.scratch, "GPU rebaking leaves the CPU output buffer unallocated");
        compare(expected, read(group.mesh, vertexCount));

        transforms.endFrame();
        transforms.begin(4, 1);
        final int[] replacement = vertices();
        replacement[0] = Float.floatToRawIntBits(10000F);
        transforms.addDynamic(replacement, 0, 4, new Matrix4f(), -1, 0, null, false);
        transforms.prepare();
        compare(expected, read(group.mesh, vertexCount));

        groups.beginPass(new Matrix4f(), 0, 0, 0);
        groups.queue(1L, template, layer, material, pose, 0x00D00090, 0xC187A3F1, 0, 0L, 7, texture);
        source.endBatch(groups);
        assertEquals(1, groups.rebakes, "an unchanged retained snapshot reuses its copied GPU mesh");
        compare(expected, read(group.mesh, vertexCount));
        assertNotEquals(0, template.softwareSource(transforms));
        renderer.retireSoftwareTemplate(template);
        renderer.endFrame();
        assertEquals(0, template.softwareSource(transforms), "retired geometry uses borrowed input on any later use");
    }

    @Test
    void immediateLayerHookRechecksExtendedAttributesBeforeChoosingGpuPreparation() {
        renderer.clearRetained();
        final ImmediateExtendedAttribHandler previousHandler = GLSMHooks.immediateExtendedHandler;
        final LateExtendedHandler handler = new LateExtendedHandler();
        final int[] hooks = new int[2];
        GLSMHooks.immediateExtendedHandler = handler;
        try {
            assertFalse(handler.wantsExtended());
            assertNotNull(renderer.softwareTransforms(ExtendedVertexFormats.BATCH),
                "the same input is GPU eligible before the material layer starts");
            final TesrShader shader = TesrShaders.register("actiniumtest:late_immediate_extended", () -> {
                hooks[0]++;
                handler.active = true;
            }, () -> {
                hooks[1]++;
                handler.active = false;
            });
            final TesrMaterial material = TesrMaterial.builder().unlit().color(1, 0, 0, 1).shader(shader).build();
            GLSMRasterizer.glViewport(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT);
            GLSMRasterizer.disableCull();
            GLSMRasterizer.disableScissorTest();
            GLSMEnable.glDisable(GL11.GL_FOG);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
            GLSMTextures.disableTexture();
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.disableTexture();
            GLSMBlend.glColorMask(true, true, true, true);
            GLSMBlend.glClearColor(0, 0, 0, 1);
            GLSMDepthStencilAlpha.glDepthMask(true);
            GLSMDepthStencilAlpha.glClearDepth(1);
            GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
            final Matrix4f modelView = new Matrix4f().translation(0.125F, -0.125F, 0).scale(0.75F);
            GLSMMatrices.setModelViewMatrix(modelView);
            final Matrix4f projection = new Matrix4f(GLSMMatrices.getProjectionMatrix());
            final long verticesBefore = renderer.statGpuSoftwareVertices();
            final long batchesBefore = renderer.statGpuSoftwareBatches();

            renderer.queue(immediateQuad(8192), null, material);

            assertEquals(1, hooks[0]);
            assertEquals(1, hooks[1]);
            assertFalse(handler.active);
            assertEquals(verticesBefore, renderer.statGpuSoftwareVertices(),
                "the layer's newly requested attributes exclude GPU output before compute is submitted");
            assertEquals(batchesBefore, renderer.statGpuSoftwareBatches());
            assertEquals(modelView, GLSMMatrices.getModelViewMatrix());
            assertEquals(projection, GLSMMatrices.getProjectionMatrix());
            final ByteBuffer center = BufferUtils.createByteBuffer(4);
            GLSMFramebuffer.glReadPixels(36, 28, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, center);
            assertEquals(255, center.get(0) & 255, 1);
            assertEquals(0, center.get(1) & 255, 1);
            assertEquals(0, center.get(2) & 255, 1);
        } finally {
            GLSMHooks.immediateExtendedHandler = previousHandler;
        }
    }

    private static TemplateBuffer immediateQuad(int vertexCount) {
        final int[] data = new int[vertexCount * 8];
        for (int vertex = 0; vertex < vertexCount; vertex++) {
            final int corner = vertex & 3;
            final int base = vertex * 8;
            data[base] = Float.floatToRawIntBits(corner == 0 || corner == 3 ? -0.5F : 0.5F);
            data[base + 1] = Float.floatToRawIntBits(corner < 2 ? -0.5F : 0.5F);
            data[base + 3] = Float.floatToRawIntBits(corner == 0 || corner == 3 ? 0 : 1);
            data[base + 4] = Float.floatToRawIntBits(corner < 2 ? 0 : 1);
            data[base + 5] = -1;
            data[base + 6] = 0x007F0000;
        }
        return new TemplateBuffer(data, vertexCount, GL11.GL_QUADS);
    }

    private static final class LateExtendedHandler implements ImmediateExtendedAttribHandler {
        private boolean active;

        @Override
        public boolean wantsExtended() { return active; }

        @Override
        public boolean wantsTangent() { return false; }

        @Override
        public boolean wantsEntityIds() { return false; }

        @Override
        public boolean wantsFaceNormals() { return false; }

        @Override
        public boolean wantsExtendedCapture() { return false; }

        @Override
        public void writeFaceNormals(int[] rawBuffer, int vertexCount) {
            throw new AssertionError("the captured quad already provides its normal");
        }

        @Override
        public void build(int[] rawBuffer, int vertexCount, int vertsPerPrim, int normalIntIndex,
                          long dstAddr, int dstStride, boolean reusable) {
            throw new AssertionError("the immediate mesh uses the ordinary packed CPU vertex source");
        }

        @Override
        public void buildPacked(long srcBase, int stride, int posOffset, int texOffset, int normalOffset,
                                int vertexCount, int vertsPerPrim, long dstAddr, int dstStride, boolean reusable) {
            for (int vertex = 0; vertex < vertexCount; vertex++) {
                final long target = dstAddr + (long) vertex * dstStride;
                MemoryUtilities.memPutFloat(target, 0.5F);
                MemoryUtilities.memPutFloat(target + 4, 0.5F);
                MemoryUtilities.memPutInt(target + 8, 0);
            }
        }
    }

    private static ByteBuffer read(MeshBuffer mesh, int vertices) {
        final ByteBuffer data = BufferUtils.createByteBuffer(vertices * 36);
        mesh.bind();
        try {
            GLSMBuffers.glGetBufferSubData(GL15.GL_ARRAY_BUFFER, 0, data);
        } finally {
            mesh.unbind();
        }
        return data;
    }

    private static void compare(ByteBuffer expected, ByteBuffer actual) {
        for (int vertex = 0; vertex < expected.capacity() / 36; vertex++) {
            final int base = vertex * 36;
            for (int offset : new int[] {0, 4, 8, 16, 20, 24, 28}) {
                assertEquals(expected.getFloat(base + offset), actual.getFloat(base + offset), 0.00001F);
            }
            assertEquals(expected.getInt(base + 12), actual.getInt(base + 12));
            final int normal = expected.getInt(base + 32), transformed = actual.getInt(base + 32);
            for (int shift : new int[] {0, 8, 16}) {
                assertEquals((byte) (normal >> shift), (byte) (transformed >> shift), 1);
            }
        }
    }

    private static int[] vertices() {
        return vertices(4);
    }

    private static int[] vertices(int vertexCount) {
        final int[] data = new int[vertexCount * 8];
        for (int vertex = 0; vertex < vertexCount; vertex++) {
            final int base = vertex * 8;
            final int sample = vertex & 3;
            data[base] = Float.floatToRawIntBits(sample * 0.125F);
            data[base + 1] = Float.floatToRawIntBits(sample * -0.25F);
            data[base + 2] = Float.floatToRawIntBits(sample * 0.5F);
            data[base + 3] = Float.floatToRawIntBits(sample * 0.25F);
            data[base + 4] = Float.floatToRawIntBits(sample * 0.125F);
            data[base + 5] = 0xD9A87342;
            data[base + 6] = 0x005A2351;
            data[base + 7] = 0x00D00090;
        }
        return data;
    }
}

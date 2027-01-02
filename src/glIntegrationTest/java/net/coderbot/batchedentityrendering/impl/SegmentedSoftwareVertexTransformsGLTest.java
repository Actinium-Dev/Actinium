package net.coderbot.batchedentityrendering.impl;

import com.gtnewhorizons.angelica.glsm.streaming.ExtendedVertexFormats;
import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.dhj.actinium.runtime.ActiniumRuntime;
import com.gtnewhorizon.gtnhlib.client.renderer.cel.model.quad.ModelQuad;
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
import com.gtnewhorizons.angelica.rendering.tesr.DrawState;
import com.gtnewhorizons.angelica.rendering.tesr.TemplateBuffer;
import com.gtnewhorizons.angelica.rendering.tesr.TesrBatchRenderer;
import com.gtnewhorizons.angelica.rendering.tesr.VertexTransform;
import com.gtnewhorizons.angelica.shadercompat.ShaderGlint;
import net.coderbot.iris.layer.PassOverride;
import net.coderbot.iris.uniforms.CapturedRenderingState;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL31;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class SegmentedSoftwareVertexTransformsGLTest extends GLStateManagerIntegrationFixture {
    private static boolean routeFormats;
    private final TesrBatchRenderer renderer = TesrBatchRenderer.INSTANCE;
    private final SegmentedBufferBuilder builder = new SegmentedBufferBuilder();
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
        GLStateManager.markSplashComplete("SegmentedSoftwareVertexTransformsGLTest");
        GLStateManager.bindDisplayContext(new Object(), context);
        previousBatching = ActiniumRuntime.options().performance.enableEntityBatching;
        previousGpu = ActiniumRuntime.options().performance.enableGpuCubeData;
        ActiniumRuntime.options().performance.enableEntityBatching = true;
        ActiniumRuntime.options().performance.enableGpuCubeData = true;
        CapturedRenderingState.INSTANCE.pushEntityState();
        transforms = renderer.softwareTransforms(ExtendedVertexFormats.BATCH);
        assumeTrue(transforms != null);
    }

    @AfterEach
    void releaseState() {
        builder.freeAll();
        renderer.clearRetained();
        CapturedRenderingState.INSTANCE.popEntityState();
        ActiniumRuntime.options().performance.enableEntityBatching = previousBatching;
        ActiniumRuntime.options().performance.enableGpuCubeData = previousGpu;
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void smallMixedSourcesSnapshotInputsAndUseTheNativeOutput() {
        final RenderLayer layer = layer();
        final TemplateBuffer template = new TemplateBuffer(vertices(4), 4, GL11.GL_QUADS);
        final int[] borrowed = vertices(4);
        final Matrix4f pose = new Matrix4f().translation(1.25F, -2.5F, 3.75F)
            .rotateXYZ(0.17F, -0.29F, 0.41F).scale(0.8F, 1.3F, 1.1F);
        final Matrix4f texture = new Matrix4f().translation(0.125F, 0.25F, 0).scale(0.5F, 0.75F, 1);
        final ByteBuffer expected = BufferUtils.createByteBuffer(8 * 36);
        VertexTransform.writeInstance(expected, 0, ExtendedVertexFormats.BATCH, template, pose,
            new Vector3f(), 0xA47F91B3, 0x00D00090, texture);
        VertexTransform.writePackedVertices(expected, 4 * 36, ExtendedVertexFormats.BATCH,
            borrowed, 4, pose, new Vector3f());

        final CapturedRenderingState state = CapturedRenderingState.INSTANCE;
        state.setCurrentBlockEntity(31);
        state.setCurrentEntityAndItem(1, 43);
        builder.begin(layer, 17, true);
        builder.addTemplateInstance(template, pose, new Vector3f(), 0xA47F91B3, 0x00D00090, texture);
        state.setCurrentBlockEntity(32);
        builder.begin(layer, 18, true);
        builder.addPackedVertices(borrowed, 4, pose, new Vector3f());
        borrowed[0] = Float.floatToRawIntBits(10000F);
        pose.translation(-100, 0, 0);
        texture.translation(100, 0, 0);

        final var segments = builder.getSegments();
        assertEquals(2, segments.size());
        assertEquals(17, segments.get(0).getEntityId());
        assertEquals(31, segments.get(0).getRenderedBlockEntityId());
        assertEquals(18, segments.get(1).getEntityId());
        assertEquals(32, segments.get(1).getRenderedBlockEntityId());
        assertEquals(43, segments.get(1).getItemId());
        final SegmentedBufferBuilder.LayerBuffer owner = segments.get(0).getOwner();
        assertNull(owner.buffer, "GPU collection keeps untransformed inputs without allocating CPU output");
        final long batchesBefore = renderer.statGpuSoftwareBatches();
        owner.uploadForDraw();
        assertNotNull(owner.buffer);
        compare(expected, owner.buffer);
        owner.uploadForDraw();
        assertEquals(batchesBefore, renderer.statGpuSoftwareBatches(), "small mixed sources remain on the native writer");
    }

    @Test
    void largeStaticCommandsReuseGpuRangesAndResolveSourcesAgainAfterProviderReplacement() {
        final int vertexCount = 8192;
        final TemplateBuffer template = new TemplateBuffer(vertices(vertexCount), vertexCount, GL11.GL_QUADS);
        final Matrix4f pose = new Matrix4f().translation(1.25F, -2.5F, 3.75F)
            .rotateXYZ(0.17F, -0.29F, 0.41F).scale(0.8F, 1.3F, 1.1F);
        final Matrix4f texture = new Matrix4f().translation(0.125F, 0.25F, 0).scale(0.5F, 0.75F, 1);
        final ByteBuffer expected = BufferUtils.createByteBuffer(vertexCount * 36);
        VertexTransform.writeInstance(expected, 0, ExtendedVertexFormats.BATCH, template, pose,
            new Vector3f(), 0xA47F91B3, 0x00D00090, texture);
        builder.begin(layer(), 17, true);
        builder.addTemplateInstance(template, pose, new Vector3f(), 0xA47F91B3, 0x00D00090, texture);
        pose.zero();
        texture.zero();
        final var owner = builder.getSegments().getFirst().getOwner();
        owner.uploadForDraw();
        assertNull(owner.buffer);
        compare(expected, read(vertexCount));
        final long firstOffset = transforms.outputOffset();
        owner.uploadForDraw();
        assertEquals(firstOffset, transforms.outputOffset());

        final int previousEpoch = transforms.epoch();
        transforms.endFrame();
        transforms.begin(4, 1);
        transforms.addDynamic(vertices(4), 0, 4, new Matrix4f(), -1, 0, null, false);
        transforms.prepare();
        assertTrue(previousEpoch != transforms.epoch());
        owner.uploadForDraw();
        compare(expected, read(vertexCount));
        renderer.clearRetained();
        transforms = renderer.softwareTransforms(ExtendedVertexFormats.BATCH);
        assertNotNull(transforms);
        transforms.register(new Object(), vertices(4), 4);
        owner.uploadForDraw();
        compare(expected, read(vertexCount));
        assertNull(owner.buffer);
    }

    @Test
    void largeMixedCommandsTransformStaticAndBorrowedSourcesWithoutCpuOutput() {
        final int verticesPerCommand = 4096;
        final TemplateBuffer template = new TemplateBuffer(vertices(verticesPerCommand), verticesPerCommand, GL11.GL_QUADS);
        final int[] borrowed = vertices(verticesPerCommand);
        final Matrix4f pose = new Matrix4f().translation(.5F, -.25F, .75F).rotateY(.3F).scale(.8F, 1.2F, .6F);
        final Matrix4f texture = new Matrix4f().translate(.125F, .25F, 0).scale(.5F, .75F, 1);
        final ByteBuffer expected = BufferUtils.createByteBuffer(verticesPerCommand * 2 * 36);
        VertexTransform.writeInstance(expected, 0, ExtendedVertexFormats.BATCH, template, pose,
            new Vector3f(), 0xA47F91B3, 0x00D00090, texture);
        VertexTransform.writePackedVertices(expected, verticesPerCommand * 36, ExtendedVertexFormats.BATCH,
            borrowed, verticesPerCommand, pose, new Vector3f());
        builder.begin(layer(), 17, true);
        builder.addTemplateInstance(template, pose, new Vector3f(), 0xA47F91B3, 0x00D00090, texture);
        builder.addPackedVertices(borrowed, verticesPerCommand, pose, new Vector3f());
        borrowed[0] = Float.floatToRawIntBits(10000F);
        pose.zero();
        texture.zero();
        final var owner = builder.getSegments().getFirst().getOwner();
        final long batches = renderer.statGpuSoftwareBatches();
        owner.uploadForDraw();
        assertEquals(batches + 1, renderer.statGpuSoftwareBatches());
        assertNull(owner.buffer);
        compare(expected, read(verticesPerCommand * 2));
    }

    @Test
    void previousSmallWorkloadsWriteDirectlyAndGrowingWorkloadsReturnToCompute() {
        final RenderLayer layer = layer();
        final TemplateBuffer small = new TemplateBuffer(vertices(4), 4, GL11.GL_QUADS);
        final TemplateBuffer large = new TemplateBuffer(vertices(8192), 8192, GL11.GL_QUADS);
        final Matrix4f pose = new Matrix4f().translation(.5F, -.25F, .75F);
        final Vector3f scratch = new Vector3f();
        final long batches = renderer.statGpuSoftwareBatches();
        builder.begin(layer, 1);
        builder.addTemplateInstance(small, pose, scratch, -1, 0, null);
        final var owner = builder.getSegments().getFirst().getOwner();
        assertNull(owner.buffer, "the first workload records commands until its final size is known");
        owner.uploadForDraw();
        builder.reset();

        builder.begin(layer, 1);
        builder.addTemplateInstance(small, pose, scratch, -1, 0, null);
        assertEquals(4 * 36, owner.buffer.position(), "a stable small workload writes directly without command materialization");
        builder.getSegments();
        owner.uploadForDraw();
        builder.reset();

        builder.begin(layer, 1);
        builder.addTemplateInstance(large, pose, scratch, -1, 0, null);
        assertEquals(8192 * 36, owner.buffer.position(), "a growing workload records its new counts during direct CPU writing");
        builder.getSegments();
        owner.uploadForDraw();
        assertEquals(batches, renderer.statGpuSoftwareBatches());
        builder.reset();

        builder.begin(layer, 1);
        builder.addTemplateInstance(large, pose, scratch, -1, 0, null);
        assertEquals(0, owner.buffer.position(), "the next large workload defers transforms again");
        builder.getSegments();
        owner.uploadForDraw();
        assertEquals(batches + 1, renderer.statGpuSoftwareBatches());
        final ByteBuffer expected = BufferUtils.createByteBuffer(8192 * 36);
        VertexTransform.writeInstance(expected, 0, ExtendedVertexFormats.BATCH, large, pose, scratch, -1, 0, null);
        compare(expected, read(8192));
    }

    @Test
    void directQuadsMaterializePendingCommandsOnceAndKeepTheirOriginalPackedAttributes() {
        final TemplateBuffer template = new TemplateBuffer(vertices(4), 4, GL11.GL_QUADS);
        final Matrix4f pose = new Matrix4f().translation(1, 2, 3);
        final ModelQuad quad = new ModelQuad();
        System.arraycopy(vertices(4), 0, quad.getDataArray(), 0, 32);
        final ByteBuffer expected = BufferUtils.createByteBuffer(8 * 36);
        VertexTransform.writeInstance(expected, 0, ExtendedVertexFormats.BATCH, template, pose,
            new Vector3f(), -1, 0x00F000A0, null);
        expected.position(4 * 36);
        ExtendedVertexFormats.BATCH.writeQuad(quad, expected);

        builder.begin(layer(), 3);
        builder.addTemplateInstance(template, pose, new Vector3f(), -1, 0x00F000A0, null);
        builder.addQuad(quad);
        final var owner = builder.getSegments().getFirst().getOwner();
        assertNotNull(owner.buffer);
        for (int i = 0; i < expected.capacity(); i++) assertEquals(expected.get(i), owner.buffer.get(i));
    }

    @Test
    void directQuadMaterializationReadsRetainedFinalPoseUvColorAndLight() {
        final TemplateBuffer template = new TemplateBuffer(vertices(4), 4, GL11.GL_QUADS);
        final Matrix4f pose = new Matrix4f().translate(1, 2, 3).rotateXYZ(.2F, -.3F, .4F).scale(.7F, 1.3F, -.8F);
        final Matrix4f texture = new Matrix4f().translate(.125F, .25F, 0).scale(.5F, .75F, 1);
        final ModelQuad quad = new ModelQuad();
        System.arraycopy(vertices(4), 0, quad.getDataArray(), 0, 32);
        final ByteBuffer expected = BufferUtils.createByteBuffer(8 * 36);
        VertexTransform.writeInstance(expected, 0, ExtendedVertexFormats.BATCH, template, pose,
            new Vector3f(), 0xA47F91B3, 0x00D00090, texture);
        expected.position(4 * 36);
        ExtendedVertexFormats.BATCH.writeQuad(quad, expected);
        builder.begin(layer(), 3);
        builder.addTemplateInstance(template, pose, new Vector3f(), 0xA47F91B3, 0x00D00090, texture);
        pose.zero();
        texture.zero();
        builder.addQuad(quad);
        final var owner = builder.getSegments().getFirst().getOwner();
        assertNotNull(owner.buffer);
        for (int index = 0; index < expected.capacity(); index++) assertEquals(expected.get(index), owner.buffer.get(index));
    }

    @Test
    void layerHooksAndOwnerRebindsRecheckDeferredGpuInputsBeforeDrawing() {
        final ImmediateExtendedAttribHandler previousHandler = GLSMHooks.immediateExtendedHandler;
        final boolean previousEnabled = ShaderManager.isEnabled();
        final boolean previousActive = ShaderManager.getInstance().isActive();
        final LateExtendedHandler handler = new LateExtendedHandler();
        GLSMHooks.immediateExtendedHandler = handler;
        routeFormats = true;
        ShaderManager.enable();
        ShaderManager.getInstance().activate();
        GLStateManager.recreateDefaultVertexArray();
        try {
            GLSMRasterizer.glViewport(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT);
            GLSMRasterizer.disableCull();
            GLSMRasterizer.disableScissorTest();
            GLSMEnable.glDisable(GL11.GL_LIGHTING);
            GLSMEnable.glDisable(GL11.GL_FOG);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
            GLSMTextures.disableTexture();
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.disableTexture();
            GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
            GLSMMatrices.glLoadIdentity();
            GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
            final Matrix4f incoming = new Matrix4f().translation(0.7F, 0.4F, 0);
            GLSMMatrices.setModelViewMatrix(incoming);
            CapturedRenderingState.INSTANCE.setCurrentEntityColor(0, 0, 0, 0);

            for (int requiredEntity : new int[] {-1, 2}) {
                final AngelicaBufferSource source = new AngelicaBufferSource();
                final int[] hooks = new int[2];
                handler.requiredEntity = requiredEntity;
                final TesrShader shader = TesrShaders.register("actiniumtest:late_segmented_extended_" + requiredEntity,
                    () -> { hooks[0]++; handler.active = true; },
                    () -> { hooks[1]++; handler.active = false; });
                final RenderLayer layer = RenderLayer.tesr(null, TesrMaterial.builder().unlit().shader(shader).build(),
                    PassOverride.NONE, 0, 0, ShaderGlint.NO_TINT, DrawState.DISABLED, false, false);
                try {
                    source.setIdKind(AngelicaBufferSource.GroupIdKind.ENTITY);
                    final TemplateBuffer template = pixelQuad(4096);
                    source.getBuffer(layer, 1).addTemplateInstance(template, new Matrix4f().translation(-0.4F, 0, -0.2F).scale(0.5F),
                        new Vector3f(), 0xFF0000FF, 0, null);
                    source.getBuffer(layer, 2).addTemplateInstance(template, new Matrix4f().translation(0.4F, 0, -0.2F).scale(0.5F),
                        new Vector3f(), 0xFF00FF00, 0, null);
                    source.prepare();
                    final var owner = source.segmentsFor(layer).getFirst().getOwner();
                    assertNull(owner.buffer, "both owners initially collect deferred GPU commands");
                    final long batches = renderer.statGpuSoftwareBatches();
                    final long vertices = renderer.statGpuSoftwareVertices();
                    GLSMBlend.glColorMask(true, true, true, true);
                    GLSMBlend.glClearColor(0, 0, 0, 1);
                    GLSMDepthStencilAlpha.glDepthMask(true);
                    GLSMDepthStencilAlpha.glClearDepth(1);
                    GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);

                    source.endBatch(null);

                    assertEquals(1, hooks[0]);
                    assertEquals(1, hooks[1]);
                    assertNotNull(owner.buffer, "the current layer or owner requires CPU-accessible output");
                    assertEquals(requiredEntity < 0 ? 0 : 1, renderer.statGpuSoftwareBatches() - batches,
                        "a layer-wide requirement rejects compute; an owner-only requirement permits exactly the first preparation");
                    assertEquals(requiredEntity < 0 ? 0 : 8192, renderer.statGpuSoftwareVertices() - vertices);
                    assertEquals(incoming, GLSMMatrices.getModelViewMatrix());
                    assertPixel(19, 255, 0, 0);
                    assertPixel(44, 0, 255, 0);
                } finally {
                    source.freeBuffers();
                }
            }
        } finally {
            routeFormats = false;
            GLSMHooks.immediateExtendedHandler = previousHandler;
            if (!previousActive && ShaderManager.getInstance().isActive()) ShaderManager.getInstance().deactivate();
            if (!previousEnabled) ShaderManager.disable();
        }
    }

    private static void assertPixel(int x, int red, int green, int blue) {
        final ByteBuffer color = BufferUtils.createByteBuffer(4);
        GLSMFramebuffer.glReadPixels(x, WINDOW_HEIGHT / 2, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, color);
        assertEquals(red, color.get(0) & 255, 1);
        assertEquals(green, color.get(1) & 255, 1);
        assertEquals(blue, color.get(2) & 255, 1);
    }

    private static TemplateBuffer pixelQuad(int vertexCount) {
        final int[] data = new int[vertexCount * 8];
        for (int vertex = 0; vertex < vertexCount; vertex++) {
            final int corner = vertex & 3;
            final int base = vertex * 8;
            data[base] = Float.floatToRawIntBits(corner == 0 || corner == 3 ? -0.4F : 0.4F);
            data[base + 1] = Float.floatToRawIntBits(corner < 2 ? -0.4F : 0.4F);
            data[base + 3] = Float.floatToRawIntBits(corner == 0 || corner == 3 ? 0 : 1);
            data[base + 4] = Float.floatToRawIntBits(corner < 2 ? 0 : 1);
            data[base + 5] = -1;
            data[base + 6] = 0x007F0000;
        }
        return new TemplateBuffer(data, vertexCount, GL11.GL_QUADS);
    }

    private static final class LateExtendedHandler implements ImmediateExtendedAttribHandler {
        private boolean active;
        private int requiredEntity;

        @Override
        public boolean wantsExtended() {
            return active && (requiredEntity < 0
                || CapturedRenderingState.INSTANCE.getCurrentRenderedEntity() == requiredEntity);
        }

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
            throw new AssertionError("the captured quad provides its normal");
        }

        @Override
        public void build(int[] rawBuffer, int vertexCount, int vertsPerPrim, int normalIntIndex,
                          long dstAddr, int dstStride, boolean reusable) {
            throw new AssertionError("the layer uses a packed vertex source");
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

    private static RenderLayer layer() {
        return RenderLayer.tesr(null, TesrMaterial.CURRENT_STATE, PassOverride.NONE,
            0, 0, ShaderGlint.NO_TINT, DrawState.DISABLED, false, true);
    }

    private ByteBuffer read(int vertices) {
        final ByteBuffer output = BufferUtils.createByteBuffer(vertices * 36);
        final int previous = GLSMBuffers.getBoundCopyReadBuffer();
        GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, transforms.bufferId());
        GLSMBuffers.glGetBufferSubData(GL31.GL_COPY_READ_BUFFER, transforms.outputOffset(), output);
        GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, previous);
        return output;
    }

    private static void compare(ByteBuffer expected, ByteBuffer actual) {
        for (int vertex = 0; vertex < expected.capacity() / 36; vertex++) {
            final int base = vertex * 36;
            for (int offset : new int[] {0, 4, 8, 16, 20, 24, 28}) {
                assertEquals(expected.getFloat(base + offset), actual.getFloat(base + offset), 0.00001F,
                    "vertex " + vertex + " attribute " + offset);
            }
            assertEquals(expected.getInt(base + 12), actual.getInt(base + 12));
            final int normal = expected.getInt(base + 32), transformed = actual.getInt(base + 32);
            for (int shift : new int[] {0, 8, 16}) {
                assertEquals((byte) (normal >> shift), (byte) (transformed >> shift), 1);
            }
        }
    }

    private static int[] vertices(int count) {
        final int[] data = new int[count * 8];
        for (int vertex = 0; vertex < count; vertex++) {
            final int base = vertex * 8;
            final int sample = vertex % 31;
            data[base] = Float.floatToRawIntBits(sample * 0.125F);
            data[base + 1] = Float.floatToRawIntBits(sample * -0.25F);
            data[base + 2] = Float.floatToRawIntBits(sample * 0.5F);
            data[base + 3] = Float.floatToRawIntBits(sample * 0.25F);
            data[base + 4] = Float.floatToRawIntBits(sample * 0.125F);
            data[base + 5] = 0xD9A87342;
            data[base + 6] = 0x005A2351;
            data[base + 7] = 0x00D00090 + vertex;
        }
        return data;
    }
}

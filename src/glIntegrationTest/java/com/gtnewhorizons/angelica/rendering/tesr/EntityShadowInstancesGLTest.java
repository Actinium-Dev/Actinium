package com.gtnewhorizons.angelica.rendering.tesr;

import com.dhj.actinium.runtime.ActiniumRuntime;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFlags;
import com.gtnewhorizons.angelica.api.tesr.TesrMaterial;
import com.gtnewhorizons.angelica.compat.mojang.RenderLayer;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMLighting;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.ffp.InstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.Instancing;
import com.gtnewhorizons.angelica.glsm.ffp.ProjectedShadowInstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import com.gtnewhorizons.angelica.glsm.ffp.ShadowInstancedAttribs;
import com.gtnewhorizons.angelica.glsm.streaming.InstanceUploadBuffer;
import com.gtnewhorizons.angelica.glsm.streaming.PersistentStreamingBuffer;
import com.gtnewhorizons.angelica.shadercompat.ShaderGlint;
import it.unimi.dsi.fastutil.ints.IntSets;
import net.coderbot.batchedentityrendering.impl.AngelicaBufferSource;
import net.coderbot.iris.gbuffer_overrides.matching.InputAvailability;
import net.coderbot.iris.gl.program.Program;
import net.coderbot.iris.gl.program.ProgramBuilder;
import net.coderbot.iris.layer.PassOverride;
import net.coderbot.iris.pipeline.transform.PatchShaderType;
import net.coderbot.iris.pipeline.transform.TransformPatcher;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.util.ResourceLocation;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;

import java.nio.ByteBuffer;

import static net.coderbot.iris.gl.uniform.UniformUpdateFrequency.ONCE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class EntityShadowInstancesGLTest extends GLStateManagerIntegrationFixture {
    private static final int SIZE = 64;
    private static final int ORACLE_STRIDE = 28;
    private final InstanceRing ring = new InstanceRing();
    private final EntityShadowInstancesRenderer renderer = new EntityShadowInstancesRenderer(ring);
    private int texture;
    private int oracleVao;
    private int oracleVbo;
    private boolean shadowBatchStarted;
    private boolean previousBatching;

    @BeforeEach
    void initializeState() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("EntityShadowInstancesGLTest");
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.recreateDefaultVertexArray();
        ShaderManager.enable();
        ShaderManager.getInstance().activate();
        GLSMRasterizer.glViewport(0, 0, SIZE, SIZE);
        GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
        GLSMMatrices.glLoadIdentity();
        GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
        GLSMMatrices.glLoadIdentity();
        GLSMEnable.glDisable(GL11.GL_LIGHTING);
        GLSMEnable.glDisable(GL11.GL_FOG);
        GLSMEnable.glDisable(GL11.GL_CULL_FACE);
        GLSMDepthStencilAlpha.disableAlphaTest();
        GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_LEQUAL);
        GLSMDepthStencilAlpha.glDepthMask(false);
        GLSMEnable.glEnable(GL11.GL_DEPTH_TEST);
        GLSMEnable.glEnable(GL11.GL_BLEND);
        GLSMBlend.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GLSMCurrentAttribs.glColor4f(1, 1, 1, 1);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
        GLSMEnable.glDisable(GL11.GL_TEXTURE_2D);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        texture = GLSMTextures.glGenTextures();
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        final ByteBuffer pixels = BufferUtils.createByteBuffer(8 * 8 * 4);
        for (int v = 0; v < 8; v++) {
            for (int u = 0; u < 8; u++) {
                pixels.put((byte) (32 + u * 28)).put((byte) (32 + v * 28)).put((byte) 192).put((byte) 255);
            }
        }
        pixels.flip();
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 8, 8, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        GLSMEnable.glEnable(GL11.GL_TEXTURE_2D);
        oracleVao = GLSMVertexInput.glGenVertexArrays();
        oracleVbo = GLSMBuffers.glGenBuffers();
    }

    @AfterEach
    void releaseState() {
        if (shadowBatchStarted) {
            ModelPartBatcher.INSTANCE.clear();
            TesrBatchRenderer.INSTANCE.clearRetained();
            ActiniumRuntime.options().performance.enableEntityBatching = previousBatching;
        }
        renderer.delete();
        ring.delete();
        GLSMVertexInput.glBindVertexArray(0);
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        GLSMVertexInput.glDeleteVertexArrays(oracleVao);
        GLSMBuffers.glDeleteBuffers(oracleVbo);
        GLSMTextures.glDeleteTextures(texture);
        GLSMPrograms.setFfpInstancing(Instancing.NONE);
        GLSMLighting.glLightModeli(GL12.GL_LIGHT_MODEL_COLOR_CONTROL, GL12.GL_SINGLE_COLOR);
        GLSMEnable.glDisable(GL11.GL_LIGHTING);
        GLSMEnable.glDisable(GL11.GL_BLEND);
        GLSMEnable.glDisable(GL11.GL_DEPTH_TEST);
        GLSMDepthStencilAlpha.glDepthMask(true);
        if (ShaderManager.getInstance().isActive()) ShaderManager.getInstance().deactivate();
        ShaderManager.disable();
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void explicitShadowRecordingKeepsTheCallerTextureAndDrawState() {
        beginShadowBatch();
        GLSMBlend.disableBlend();
        GLSMDepthStencilAlpha.glDepthMask(true);
        final TestTextures textures = new TestTextures();
        try {
            final ShadowInstanceWriter first = ModelPartBatcher.INSTANCE.beginEntityShadow(textures);
            assertNotNull(first);
            assertEquals(1, textures.loads);
            assertEquals(texture, GLSMTextures.getBoundTextureForServerState(0));
            assertEquals(texture, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
            assertFalse(GLSMBlend.isEffectiveBlendEnabled());
            assertTrue(GLSMDepthStencilAlpha.isEffectiveDepthMaskEnabled());
            assertSame(first, ModelPartBatcher.INSTANCE.beginEntityShadow(textures));
            assertEquals(1, textures.loads);

            textures.deleteTexture(VanillaEntityEffects.SHADOW_TEXTURE);
            assertNotNull(ModelPartBatcher.INSTANCE.beginEntityShadow(textures));
            assertEquals(2, textures.loads, "a replaced shadow texture is resolved through the texture manager");
            assertEquals(texture, GLSMTextures.getBoundTextureForServerState(0));
            assertEquals(texture, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
        } finally {
            textures.deleteTexture(VanillaEntityEffects.SHADOW_TEXTURE);
        }
    }

    @Test
    void unsupportedShadowStateLeavesTextureLoadingAndImmediateRenderingToTheCaller() {
        beginShadowBatch();
        GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_GREATER);
        final TestTextures textures = new TestTextures();
        assertNull(ModelPartBatcher.INSTANCE.beginEntityShadow(textures));
        assertEquals(0, textures.loads);
        assertEquals(texture, GLSMTextures.getBoundTextureForServerState(0));
    }

    @Test
    void explicitShadowMaterialsMatchTheImmediateStateForEachSupportedAlphaMode() {
        for (float cutoff : new float[] {-1, 0.1F, 0.5F}) {
            if (cutoff < 0) {
                GLSMDepthStencilAlpha.disableAlphaTest();
            } else {
                GLSMDepthStencilAlpha.enableAlphaTest();
                GLSMDepthStencilAlpha.glAlphaFunc(GL11.GL_GREATER, cutoff);
            }
            GLSMBlend.disableBlend();
            GLSMDepthStencilAlpha.glDepthMask(true);
            final var explicit = VanillaEntityEffects.shadowMaterial();
            assertNotNull(explicit);
            GLSMBlend.enableBlend();
            GLSMBlend.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
            GLSMDepthStencilAlpha.glDepthMask(false);
            assertSame(VanillaEntityEffects.material(false), explicit);
        }
        GLSMBlend.glColorMask(true, false, true, true);
        assertNull(VanillaEntityEffects.shadowMaterial());
        GLSMBlend.glColorMask(true, true, true, true);
    }

    private void beginShadowBatch() {
        previousBatching = ActiniumRuntime.options().performance.enableEntityBatching;
        ActiniumRuntime.options().performance.enableEntityBatching = true;
        shadowBatchStarted = true;
        ModelPartBatcher.INSTANCE.clear();
        TesrBatchRenderer.INSTANCE.beginPass(TesrBatchRenderer.PASS_MAIN_0, new Matrix4f(), 0, 0, 0);
        ModelPartBatcher.INSTANCE.begin(ModelPartBatcher.Mode.ENTITIES);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        ModelPartBatcher.onTextureBind(new ResourceLocation("test", "caller"), texture);
    }

    private static final class TestTextures extends TextureManager {
        private ITextureObject shadow;
        private int loads;

        private TestTextures() {
            super(null);
        }

        @Override
        public ITextureObject getTexture(ResourceLocation location) {
            assertEquals(VanillaEntityEffects.SHADOW_TEXTURE, location);
            return shadow;
        }

        @Override
        public boolean loadTexture(ResourceLocation location, ITextureObject requested) {
            assertEquals(VanillaEntityEffects.SHADOW_TEXTURE, location);
            loads++;
            final int id = GLSMTextures.glGenTextures();
            final TestTexture loaded = new TestTexture(id);
            loaded.loadTexture(null);
            shadow = loaded;
            ModelPartBatcher.onTextureBind(location, id);
            return true;
        }

        @Override
        public void deleteTexture(ResourceLocation location) {
            assertEquals(VanillaEntityEffects.SHADOW_TEXTURE, location);
            if (shadow != null) {
                GLSMTextures.glDeleteTextures(shadow.getGlTextureId());
                shadow = null;
            }
        }
    }

    private static final class TestTexture extends AbstractTexture {
        private TestTexture(int id) {
            glTextureId = id;
        }

        @Override
        public void loadTexture(IResourceManager resources) {
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, glTextureId);
        }
    }

    @Test
    void instanceRunsMatchCpuExpandedQuadsWithTextureBlendAndDepth() {
        final ByteBuffer data = records();
        final Matrix4f first = shadowView(-0.125F, 0.125F);
        final Matrix4f second = shadowView(0.25F, -0.125F);
        clear();
        drawOccluder();
        drawOracle(data, 0, first);
        drawOracle(data, 1, second);
        final ByteBuffer expected = read();
        clear();
        drawOccluder();
        renderer.upload(data, 2);
        final Matrix4f incoming = new Matrix4f(GLSMMatrices.getModelViewMatrix());
        renderer.draw(0, 1, first);
        renderer.draw(1, 1, second);
        assertEquals(incoming, GLSMMatrices.getModelViewMatrix(), "the next layer retains its model-view");
        assertPixels(expected, read());
    }

    private enum ProjectionStorage { ORPHAN, PERSISTENT, REJECT_SECOND_RESERVATION }

    @ParameterizedTest
    @EnumSource(ProjectionStorage.class)
    void projectedSegmentsMatchCpuReceiversAndRetireTogetherAtFrameEnd(ProjectionStorage mode) {
        final boolean persistent = mode != ProjectionStorage.ORPHAN;
        assumeTrue(!persistent || GL.getCapabilities().OpenGL44 || GL.getCapabilities().GL_ARB_buffer_storage);
        final int oldVersion = RenderSystem.getMaxGlslVersion();
        final boolean oldStorage = RenderSystem.supportsBufferStorage();
        RenderSystem.setBufferStorageSupportForTesting(persistent);
        RenderSystem.initializeGlslCapabilityForTesting(430);
        EntityShadowInstancesRenderer target = renderer;
        RejectSecondReservation injected = null;
        try {
            assumeTrue(EntityShadowInstancesRenderer.projectionAvailable());
            if (mode == ProjectionStorage.REJECT_SECOND_RESERVATION) {
                final int capacity = 2 * ProjectedShadowInstancedAttribs.ENTITY_STRIDE;
                final PersistentStreamingBuffer original = PersistentStreamingBuffer.createOrNull(capacity, false);
                assertNotNull(original);
                injected = new RejectSecondReservation(original);
                target = new EntityShadowInstancesRenderer(ring, injected, capacity);
            }
            final ShadowInstanceStream stream = new ShadowInstanceStream(new AngelicaBufferSource(),
                RenderLayer.tesr(null, TesrMaterial.CURRENT_STATE, PassOverride.NONE, 0f, 0f,
                    ShaderGlint.NO_TINT, DrawState.DISABLED, false, true));
            final ByteBuffer oracle = BufferUtils.createByteBuffer(ShadowInstancedAttribs.STRIDE);
            final float size = 1F;
            final float x0 = 0.125F - 0.75F - 0.25F;
            final float x1 = 0.125F + 0.75F - 0.25F;
            final float y = 0.25F - 0.25F - 0.5F + 0.015625F;
            final float z0 = -0.125F - 0.125F - 0.75F;
            final float z1 = -0.125F + 1.375F - 0.75F;
            final Matrix4f view = shadowView(0, 0);
            for (int frame = 0; frame < 2; frame++) {
                final long before = PersistentStreamingBuffer.getFencesIssuedByAllRings();
                for (float opacity : new float[]{1F, 0.75F, 0.875F}) {
                    final int alpha = (int) ((opacity - 0.5F / 2F) * 0.5F * 0.75F * 255F);
                    ShadowInstancedAttribs.put(oracle, 0, x0, y, z0, x1, z1,
                        (0.125F - x0) / 2F / size + 0.5F, (-0.125F - z0) / 2F / size + 0.5F,
                        (0.125F - x1) / 2F / size + 0.5F, (-0.125F - z1) / 2F / size + 0.5F,
                        0xFFFFFF | alpha << 24, 0x00F000A0, InstancedAttribs.DEFAULT_ENTITY_IDS, 0);
                    clear();
                    drawOccluder();
                    drawOracle(oracle, 0, view);
                    final ByteBuffer expected = read();
                    stream.clear();
                    stream.begin(view, 0x00F000A0, InstancedAttribs.DEFAULT_ENTITY_IDS, 0, true);
                    stream.projection(0.125F, 0.25F, -0.125F, 0.25F, 0.5F, 0.75F, size, opacity);
                    stream.receiver(-0.75F, -0.25F, -0.125F, 0.75F, 1.375F, 0F, 0.75F);
                    stream.receiver(-0.25F, -0.25F, 0.25F, 0.25F, 0.75F, -4F, 1F);
                    clear();
                    drawOccluder();
                    stream.draw(target, null);
                    assertPixels(expected, read());
                    assertEquals(before, PersistentStreamingBuffer.getFencesIssuedByAllRings());
                }
                target.endFrame();
                assertFalse(target.projectedReady());
                target.endFrame();
                assertEquals(before + (mode == ProjectionStorage.PERSISTENT ? 1 : 0),
                    PersistentStreamingBuffer.getFencesIssuedByAllRings());
                if (injected != null) {
                    assertEquals(2, injected.reservations);
                    assertEquals(1, injected.deletions);
                }
            }
        } finally {
            if (target != renderer) target.delete();
            RenderSystem.setBufferStorageSupportForTesting(oldStorage);
            RenderSystem.initializeGlslCapabilityForTesting(oldVersion);
        }
    }

    private static final class RejectSecondReservation implements InstanceUploadBuffer {
        private final InstanceUploadBuffer original;
        private int reservations;
        private int deletions;

        private RejectSecondReservation(InstanceUploadBuffer original) {
            this.original = original;
        }

        @Override public long reserve(int bytes, int alignment) {
            return ++reservations == 2 ? -1 : original.reserve(bytes, alignment);
        }
        @Override public long address(long offset) { return original.address(offset); }
        @Override public void commit(long offset, int bytes) { original.commit(offset, bytes); }
        @Override public int getBufferId() { return original.getBufferId(); }
        @Override public int getEpoch() { return original.getEpoch(); }
        @Override public void endFrame() { original.endFrame(); }
        @Override public void destroy() {
            final int id = original.getBufferId();
            original.destroy();
            deletions++;
            assertFalse(GLSMBuffers.glIsBuffer(id));
        }
    }

    @Test
    void residualLightingAndSeparateSpecularKeepTheReceiverColor() {
        final ByteBuffer data = records();
        final Matrix4f view = shadowView(0, 0);
        clear();
        renderer.upload(data, 2);
        renderer.draw(0, 2, view);
        final ByteBuffer expected = read();
        clear();
        GLSMEnable.glEnable(GL11.GL_LIGHTING);
        GLSMLighting.glLightModeli(GL12.GL_LIGHT_MODEL_COLOR_CONTROL, GL12.GL_SEPARATE_SPECULAR_COLOR);
        renderer.draw(0, 2, view);
        assertPixels(expected, read());
    }

    @Test
    void irisReceivesOwnerOverlayLightmapNormalAndProjectedUv() {
        RenderSystem.initializeGlslCapabilityForTesting(330);
        final var patched = TransformPatcher.patchAttributesInstanced("""
            #version 120
            uniform int entityId;
            uniform vec4 entityColor;
            varying vec4 result;
            void main() {
                result = vec4((gl_MultiTexCoord0.x + gl_Color.r + entityColor.r + float(entityId) / 255.0) * 0.25,
                    gl_MultiTexCoord1.x / 240.0, gl_Normal.y, gl_Color.a);
                gl_Position = ftransform();
            }
            """, null, null, null, """
            #version 120
            varying vec4 result;
            void main() { gl_FragData[0] = result; }
            """, InputAvailability.of(true, true), Instancing.SHADOW);
        final ProgramBuilder builder = ProgramBuilder.begin("shadowInstanceInputs", patched.get(PatchShaderType.VERTEX),
            null, patched.get(PatchShaderType.FRAGMENT), IntSets.EMPTY_SET);
        builder.uniform4f(ONCE, "iris_ColorModulator", () -> new Vector4f(1));
        final Program program = builder.build();
        final ByteBuffer data = BufferUtils.createByteBuffer(ShadowInstancedAttribs.STRIDE);
        ShadowInstancedAttribs.put(data, 0, -0.5F, 0, -0.5F, 0.5F, 0.5F, 0, 0, 1, 1,
            0x80FFFFFF, 0x00E000A0, InstancedAttribs.packEntityInfo(51, 10, 300), 0x80000040);
        try {
            GLSMEnable.glDisable(GL11.GL_BLEND);
            program.use();
            clear();
            renderer.upload(data, 1);
            renderer.draw(0, 1, shadowView(0, 0));
            final ByteBuffer pixels = read();
            final int center = (32 * SIZE + 32) * 4;
            assertEquals(126, pixels.get(center) & 255, 2, "projected UV, color, owner ID and overlay reach the pack");
            assertEquals(170, pixels.get(center + 1) & 255, 1, "packed block light remains in raw vanilla units");
            assertEquals(255, pixels.get(center + 2) & 255, "the receiver supplies an upward normal");
            assertEquals(128, pixels.get(center + 3) & 255, 1);
        } finally {
            Program.unbind();
            program.destroy();
        }
    }

    @Test
    void streamGrowthAndReusePreserveAllWrittenQuads() {
        final ShadowInstanceStream stream = new ShadowInstanceStream(
            new AngelicaBufferSource(), RenderLayer.tesr(null, TesrMaterial.CURRENT_STATE, PassOverride.NONE, 0f, 0f, ShaderGlint.NO_TINT, DrawState.DISABLED, false, true));
        final Matrix4f view = shadowView(0, 0);
        final ByteBuffer oracle = BufferUtils.createByteBuffer(ShadowInstancedAttribs.STRIDE);
        ShadowInstancedAttribs.put(oracle, 0, -0.5F, 0, -0.5F, 0.5F, 0.5F,
            0, 0, 1, 1, 0x08FFFFFF, 0, 0L, 0);
        for (int count : new int[]{73, 3, 151}) {
            stream.clear();
            stream.begin(view, 0, 0L, 0);
            clear();
            for (int i = 0; i < count; i++) drawOracle(oracle, 0, view);
            final ByteBuffer expected = read();
            clear();
            for (int i = 0; i < count; i++) {
                stream.quad(-0.5F, 0, -0.5F, 0.5F, 0.5F, 0, 0, 1, 1, 0x08FFFFFF);
            }
            stream.draw(renderer, null);
            assertPixels(expected, read());
        }
    }

    private static Matrix4f shadowView(float x, float y) {
        return new Matrix4f().translate(x, y, 0).rotateX((float) (Math.PI * 0.5)).scale(0.875F, 1, 0.75F);
    }

    private static ByteBuffer records() {
        final ByteBuffer data = BufferUtils.createByteBuffer(2 * ShadowInstancedAttribs.STRIDE);
        ShadowInstancedAttribs.put(data, 0, -0.75F, 0, -0.625F, 0.5F, 0.625F,
            0.125F, 0.25F, 0.875F, 0.75F, 0x8080A0FF, 0x00F000A0, InstancedAttribs.DEFAULT_ENTITY_IDS, 0);
        ShadowInstancedAttribs.put(data, 1, -0.625F, 0, -0.5F, 0.625F, 0.75F,
            0, 0.125F, 1, 0.875F, 0x60E0FF80, 0x00A000F0, InstancedAttribs.DEFAULT_ENTITY_IDS, 0);
        return data;
    }

    private void drawOracle(ByteBuffer records, int instance, Matrix4f modelView) {
        final int base = instance * ShadowInstancedAttribs.STRIDE;
        final ByteBuffer vertices = BufferUtils.createByteBuffer(6 * ORACLE_STRIDE);
        final int[] corners = {0, 1, 3, 0, 3, 2};
        final Vector3f position = new Vector3f();
        for (int corner : corners) {
            final int cx = corner >>> 1;
            final int cz = corner & 1;
            modelView.transformPosition(records.getFloat(base) + cx * records.getFloat(base + 12),
                records.getFloat(base + 4), records.getFloat(base + 8) + cz * records.getFloat(base + 16), position);
            vertices.putFloat(position.x).putFloat(position.y).putFloat(position.z).putInt(records.getInt(base + 36));
            vertices.putFloat(records.getFloat(base + 20) + cx * (records.getFloat(base + 28) - records.getFloat(base + 20)));
            vertices.putFloat(records.getFloat(base + 24) + cz * (records.getFloat(base + 32) - records.getFloat(base + 24)));
            vertices.putInt(records.getInt(base + 40));
        }
        vertices.flip();
        GLSMMatrices.setModelViewMatrix(new Matrix4f());
        GLSMVertexInput.glBindVertexArray(oracleVao);
        GLStateManager.getVaoManager().setVertexFlags(VertexFlags.COLOR_BIT | VertexFlags.TEXTURE_BIT | VertexFlags.BRIGHTNESS_BIT);
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, oracleVbo);
        GLSMBuffers.glBufferData(GL15.GL_ARRAY_BUFFER, vertices, GL15.GL_STREAM_DRAW);
        point(0, 3, GL11.GL_FLOAT, false, 0);
        point(1, 4, GL11.GL_UNSIGNED_BYTE, true, 12);
        point(2, 2, GL11.GL_FLOAT, false, 16);
        point(3, 2, GL11.GL_UNSIGNED_SHORT, false, 24);
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 6);
        GLSMVertexInput.glBindVertexArray(0);
    }

    private static void point(int location, int size, int type, boolean normalized, long offset) {
        GLSMVertexInput.glEnableVertexAttribArray(location);
        GLSMVertexInput.glVertexAttribPointer(location, size, type, normalized, ORACLE_STRIDE, offset);
    }

    private void drawOccluder() {
        final ByteBuffer data = records();
        data.putFloat(0, -0.125F).putFloat(8, -0.125F).putFloat(12, 0.25F).putFloat(16, 0.25F);
        data.putInt(36, 0xFFFFFFFF);
        GLSMDepthStencilAlpha.glDepthMask(true);
        drawOracle(data, 0, shadowView(0, 0).translate(0, -0.25F, 0));
        GLSMDepthStencilAlpha.glDepthMask(false);
    }

    private static void clear() {
        GLStateManager.glClearColor(0.07F, 0.11F, 0.14F, 1);
        GLSMDepthStencilAlpha.glDepthMask(true);
        GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
        GLSMDepthStencilAlpha.glDepthMask(false);
    }

    private static ByteBuffer read() {
        final ByteBuffer result = BufferUtils.createByteBuffer(SIZE * SIZE * 4);
        GLSMFramebuffer.glReadPixels(0, 0, SIZE, SIZE, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, result);
        return result;
    }

    private static void assertPixels(ByteBuffer expected, ByteBuffer actual) {
        int painted = 0;
        for (int i = 0; i < expected.capacity(); i++) {
            assertEquals(expected.get(i) & 255, actual.get(i) & 255, 1, "pixel byte " + i);
            if ((i & 3) == 0 && (actual.get(i) & 255) > 24) painted++;
        }
        assertTrue(painted > 300, "the image comparison includes drawn receiver pixels");
    }
}

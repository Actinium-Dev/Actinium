package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.ffp.CubeParams;
import com.gtnewhorizons.angelica.glsm.ffp.InstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.Instancing;
import com.gtnewhorizons.angelica.glsm.ffp.ProjectedShadowInstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.ShadowQuadMesh;
import com.gtnewhorizons.angelica.glsm.ffp.UnitCubeMesh;
import com.gtnewhorizons.angelica.glsm.streaming.GpuCubeDescriptors;
import com.gtnewhorizons.angelica.glsm.streaming.GpuCubeLayout;
import com.gtnewhorizons.angelica.glsm.streaming.GpuModelDrawState;
import it.unimi.dsi.fastutil.ints.IntSets;
import net.coderbot.iris.gbuffer_overrides.matching.InputAvailability;
import net.coderbot.iris.gl.program.Program;
import net.coderbot.iris.gl.program.ProgramBuilder;
import net.coderbot.iris.pipeline.transform.PatchShaderType;
import net.coderbot.iris.pipeline.transform.TransformPatcher;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL43;

import java.nio.ByteBuffer;

import static net.coderbot.iris.gl.uniform.UniformUpdateFrequency.ONCE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class SharedCubeShaderGLTest extends GLStateManagerIntegrationFixture {
    private int previousGlslVersion;
    private static final String VERTEX = """
        uniform int entityId;
        uniform int blockEntityId;
        uniform int currentRenderedItemId;
        uniform vec4 entityColor;
        varying vec4 result;
        void main() {
            result = vec4(float(entityId) / 255.0, float(blockEntityId) / 255.0,
                float(currentRenderedItemId) / 255.0, entityColor.a) * gl_Color;
            gl_Position = ftransform();
        }
        """;
    private static final String FRAGMENT = """
        varying vec4 result;
        void main() { gl_FragData[0] = result; }
        """;

    @BeforeEach
    void initialize() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("SharedCubeShaderGLTest");
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.recreateDefaultVertexArray();
        previousGlslVersion = RenderSystem.getMaxGlslVersion();
        assumeTrue(GL.getCapabilities().OpenGL43);
        RenderSystem.initializeGlslCapabilityForTesting(430);
    }

    @AfterEach
    void restoreGlslVersion() {
        RenderSystem.initializeGlslCapabilityForTesting(previousGlslVersion);
    }

    @ParameterizedTest
    @ValueSource(ints = {120, 330})
    void lowVersionPackReadsStorageIdsAndOverlayBeforeItsMainBody(int version) {
        final String header = "#version " + version + "\n";
        final var patched = TransformPatcher.patchAttributesInstanced(header + VERTEX, null, null, null,
            header + FRAGMENT, InputAvailability.of(true, true), Instancing.SHARED_CUBE);
        final ProgramBuilder builder = ProgramBuilder.begin("sharedCubePackInputs", patched.get(PatchShaderType.VERTEX),
            null, patched.get(PatchShaderType.FRAGMENT), IntSets.EMPTY_SET);
        builder.uniformMatrix(ONCE, "iris_ProjectionMatrix", Matrix4f::new);
        builder.uniform4f(ONCE, "iris_ColorModulator", () -> new Vector4f(1));
        builder.uniform1i("actinium_CubePartBase", GpuModelDrawState::partBase,
            GpuModelDrawState::setPartBaseListener);
        final Program program = builder.build();
        final ByteBuffer part = MemoryUtilities.memCalloc(3 * GpuCubeLayout.PART_STRIDE);
        final ByteBuffer reference = MemoryUtilities.memAlloc(GpuCubeLayout.REFERENCE_STRIDE);
        final GpuCubeDescriptors descriptions = new GpuCubeDescriptors();
        final int partBuffer = GLSMBuffers.glGenBuffers();
        final int descriptorBuffer = GLSMBuffers.glGenBuffers();
        final int referenceBuffer = GLSMBuffers.glGenBuffers();
        final int previousBase = GpuModelDrawState.partBase();
        GLSMAttribStack.glPushAttrib(GL11.GL_CURRENT_BIT);
        try {
            descriptions.register(new CubeParams[] {
                new CubeParams(0, 0, 0, 1, 1, 0.125f, 0, 0, 0.125f, 0.125f, 0.125f, 0.125f)
            }, null, 0, 0, 1, 1);
            GpuCubeLayout.writePart(MemoryUtilities.memAddress(part) + GpuCubeLayout.PART_STRIDE, new Matrix4f().translate(-0.5f, -0.5f, 0)
                .get(new float[16]), 0, 0x00F000D0, -1, 0x80000000,
                InstancedAttribs.packEntityInfo(51, 102, 153), 1.0f);
            GpuCubeLayout.writePart(MemoryUtilities.memAddress(part) + 2L * GpuCubeLayout.PART_STRIDE,
                new Matrix4f().translate(-0.5f, -0.5f, 0).get(new float[16]), 0, 0x00F000D0,
                -1, 0x40000000, InstancedAttribs.packEntityInfo(153, 102, 51), 1.0f);
            reference.putInt(0).putInt(0).flip();
            GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, partBuffer);
            GLSMBuffers.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, part, GL15.GL_STATIC_DRAW);
            GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, descriptorBuffer);
            GLSMBuffers.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, descriptions.buffer(), GL15.GL_STATIC_DRAW);
            GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 6, partBuffer);
            GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 7, descriptorBuffer);
            GLSMVertexInput.glBindVertexArray(UnitCubeMesh.vao());
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, referenceBuffer);
            GLSMBuffers.glBufferData(GL15.GL_ARRAY_BUFFER, reference, GL15.GL_STATIC_DRAW);
            GLSMVertexInput.glVertexAttribIPointer(5, 2, GL11.GL_UNSIGNED_INT, GpuCubeLayout.REFERENCE_STRIDE, 0);
            GLSMVertexInput.glEnableVertexAttribArray(5);
            GLSMVertexInput.glVertexAttribDivisor(5, 1);
            GL11.glViewport(0, 0, 64, 64);
            GL11.glDisable(GL11.GL_DEPTH_TEST);
            GL11.glDisable(GL11.GL_BLEND);
            GL11.glDisable(GL11.GL_CULL_FACE);
            GL11.glClearColor(0, 0, 0, 0);
            GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
            GpuModelDrawState.setPartBase(1);
            program.use();
            GLSMDraws.glDrawArraysInstanced(GL11.GL_QUADS, 0, UnitCubeMesh.VERTEX_COUNT, 1);
            final ByteBuffer pixel = BufferUtils.createByteBuffer(4);
            GL11.glReadPixels(32, 32, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
            assertEquals(51, pixel.get(0) & 255, 1);
            assertEquals(102, pixel.get(1) & 255, 1);
            assertEquals(153, pixel.get(2) & 255, 1);
            assertEquals(128, pixel.get(3) & 255, 1);

            Program.unbind();
            GLSMCurrentAttribs.glColor4f(0.5f, 1, 1, 0.25f);
            program.use();
            GpuModelDrawState.setPartBase(2);
            GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
            GLSMDraws.glDrawArraysInstanced(GL11.GL_QUADS, 0, UnitCubeMesh.VERTEX_COUNT, 1);
            GL11.glReadPixels(32, 32, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
            assertEquals(153, pixel.get(0) & 255, 1);
            assertEquals(102, pixel.get(1) & 255, 1);
            assertEquals(51, pixel.get(2) & 255, 1);
            assertEquals(64, pixel.get(3) & 255, 1);
        } finally {
            GpuModelDrawState.setPartBase(previousBase);
            Program.unbind();
            GLSMAttribStack.glPopAttrib();
            program.destroy();
            GLSMVertexInput.glBindVertexArray(0);
            UnitCubeMesh.delete();
            GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 6, 0);
            GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 7, 0);
            GLSMBuffers.glDeleteBuffers(partBuffer);
            GLSMBuffers.glDeleteBuffers(descriptorBuffer);
            GLSMBuffers.glDeleteBuffers(referenceBuffer);
            MemoryUtilities.memFree(part);
            MemoryUtilities.memFree(reference);
            descriptions.destroy();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void projectedReceiverUsesTheCurrentEntityRangeAndRejectsNegativeOpacity(boolean earlyFragmentTests) {
        final String fragmentHeader = earlyFragmentTests
            ? "#version 430\nlayout(early_fragment_tests) in;\n" : "#version 120\n";
        final var patched = TransformPatcher.patchAttributesInstanced("#version 120\n" + VERTEX,
            null, null, null, fragmentHeader + FRAGMENT,
            InputAvailability.of(true, true), Instancing.PROJECTED_SHADOW);
        final ProgramBuilder builder = ProgramBuilder.begin("projectedShadowInputs", patched.get(PatchShaderType.VERTEX),
            null, patched.get(PatchShaderType.FRAGMENT), IntSets.EMPTY_SET);
        builder.uniformMatrix(ONCE, "iris_ProjectionMatrix", () -> new Matrix4f().rotateX((float) (Math.PI / 2)));
        builder.uniformMatrix(ONCE, "iris_ModelViewMatrix", Matrix4f::new);
        builder.uniform4f(ONCE, "iris_ColorModulator", () -> new Vector4f(1));
        builder.uniform1i("actinium_CubePartBase", GpuModelDrawState::partBase,
            GpuModelDrawState::setPartBaseListener);
        final Program program = builder.build();
        final ByteBuffer entities = MemoryUtilities.memCalloc(4 * ProjectedShadowInstancedAttribs.ENTITY_STRIDE);
        final ByteBuffer receiver = MemoryUtilities.memAlloc(ProjectedShadowInstancedAttribs.STRIDE);
        final int storageBuffer = GLSMBuffers.glGenBuffers();
        final int receiverBuffer = GLSMBuffers.glGenBuffers();
        final ShadowQuadMesh mesh = new ShadowQuadMesh(true);
        final int previousBase = GpuModelDrawState.partBase();
        try {
            ProjectedShadowInstancedAttribs.putEntity(entities, 1, 0, 0, 0, 1,
                0, 0, 0, 1, 0, InstancedAttribs.packEntityInfo(41, 82, 123), 0x80000000);
            ProjectedShadowInstancedAttribs.putEntity(entities, 2, 0, 0, 0, 1,
                0, 0, 0, 1, 0, InstancedAttribs.packEntityInfo(123, 82, 41), 0x40000000);
            ProjectedShadowInstancedAttribs.putEntity(entities, 3, 0, 0, 0, 1,
                0, 0, 0, -1, 0, InstancedAttribs.packEntityInfo(255, 255, 255), 0xFF000000);
            ProjectedShadowInstancedAttribs.putReceiver(receiver, 0, -0.5F, 0, -0.5F, 0.5F, 0.5F, 0, 1, 0);
            GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, storageBuffer);
            GLSMBuffers.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, entities, GL15.GL_STATIC_DRAW);
            GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 6, storageBuffer);
            GLSMVertexInput.glBindVertexArray(mesh.vao());
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, receiverBuffer);
            GLSMBuffers.glBufferData(GL15.GL_ARRAY_BUFFER, receiver, GL15.GL_STATIC_DRAW);
            ProjectedShadowInstancedAttribs.pointInstanceAttribs(0);
            GL11.glViewport(0, 0, 64, 64);
            GL11.glDisable(GL11.GL_DEPTH_TEST);
            GL11.glDisable(GL11.GL_BLEND);
            GL11.glDisable(GL11.GL_CULL_FACE);
            GL11.glClearColor(0, 0, 0, 0);
            GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
            GpuModelDrawState.setPartBase(1);
            program.use();
            GLSMDraws.glDrawArraysInstanced(GL11.GL_TRIANGLE_STRIP, 0, ShadowQuadMesh.VERTEX_COUNT, 1);
            final ByteBuffer pixel = BufferUtils.createByteBuffer(4);
            GL11.glReadPixels(32, 32, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
            assertEquals(41, pixel.get(0) & 255, 1);
            assertEquals(82, pixel.get(1) & 255, 1);
            assertEquals(123, pixel.get(2) & 255, 1);
            assertEquals(64, pixel.get(3) & 255, 1);

            GpuModelDrawState.setPartBase(2);
            GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
            GLSMDraws.glDrawArraysInstanced(GL11.GL_TRIANGLE_STRIP, 0, ShadowQuadMesh.VERTEX_COUNT, 1);
            GL11.glReadPixels(32, 32, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
            assertEquals(123, pixel.get(0) & 255, 1);
            assertEquals(82, pixel.get(1) & 255, 1);
            assertEquals(41, pixel.get(2) & 255, 1);
            assertEquals(32, pixel.get(3) & 255, 1);

            GpuModelDrawState.setPartBase(3);
            GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
            GLSMDraws.glDrawArraysInstanced(GL11.GL_TRIANGLE_STRIP, 0, ShadowQuadMesh.VERTEX_COUNT, 1);
            GL11.glReadPixels(32, 32, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
            assertEquals(0, pixel.getInt(0));
        } finally {
            GpuModelDrawState.setPartBase(previousBase);
            Program.unbind();
            program.destroy();
            GLSMVertexInput.glBindVertexArray(0);
            mesh.delete();
            GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 6, 0);
            GLSMBuffers.glDeleteBuffers(storageBuffer);
            GLSMBuffers.glDeleteBuffers(receiverBuffer);
            MemoryUtilities.memFree(entities);
            MemoryUtilities.memFree(receiver);
        }
    }

    @Test
    void fragmentStorageBindingConflictRejectsOnlyTheSharedVariant() {
        final String fragment = """
            #version 430
            layout(std430,binding=6) readonly buffer PackStorage { vec4 packValue[]; };
            void main() { gl_FragData[0] = packValue[0]; }
            """;
        assertThrows(IllegalStateException.class, () -> TransformPatcher.patchAttributesInstanced(
            "#version 120\n" + VERTEX, null, null, null, fragment,
            InputAvailability.of(true, true), Instancing.SHARED_CUBE));
    }
}

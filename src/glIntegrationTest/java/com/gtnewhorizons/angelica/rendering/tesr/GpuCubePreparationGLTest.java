package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.ffp.CubeParams;
import com.gtnewhorizons.angelica.glsm.ffp.InstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.Instancing;
import com.gtnewhorizons.angelica.glsm.ffp.UnitCubeMesh;
import com.gtnewhorizons.angelica.glsm.streaming.GlSharedCubeInstancesImpl;
import com.gtnewhorizons.angelica.glsm.streaming.GpuCubeInstances;
import com.gtnewhorizons.angelica.glsm.streaming.GpuModelDrawState;
import com.gtnewhorizons.angelica.rendering.tesr.RetainedTesrGroups.InstanceColumns;
import com.gtnewhorizons.angelica.rendering.tesr.RetainedTesrGroups.TexRun;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL43;

import java.nio.ByteBuffer;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;
import static net.coderbot.iris.gl.uniform.UniformUpdateFrequency.ONCE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class GpuCubePreparationGLTest extends GLStateManagerIntegrationFixture {
    private boolean previousStorage;
    private int previousGlsl;

    @BeforeEach
    void initialize() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("GpuCubePreparationGLTest");
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.recreateDefaultVertexArray();
        previousStorage = RenderSystem.supportsBufferStorage();
        previousGlsl = RenderSystem.getMaxGlslVersion();
        assumeTrue(GlSharedCubeInstancesImpl.isSupported(RENDER_BACKEND));
        RenderSystem.initializeGlslCapabilityForTesting(430);
    }

    @AfterEach
    void restore() {
        RenderSystem.setBufferStorageSupportForTesting(previousStorage);
        RenderSystem.initializeGlslCapabilityForTesting(previousGlsl);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void nativeCapacityFragmentsDrawInReverseAndReplayWithTheOriginalPartData(boolean persistent) {
        assumeTrue(!persistent || GL.getCapabilities().OpenGL44 || GL.getCapabilities().GL_ARB_buffer_storage);
        RenderSystem.setBufferStorageSupportForTesting(persistent);
        final var patched = TransformPatcher.patchAttributesInstanced("""
            #version 330
            uniform int entityId;
            varying vec4 result;
            void main() { result = vec4(float(entityId) / 255.0, 0.0, 0.0, 1.0); gl_Position = ftransform(); }
            """, null, null, null,
            "#version 330\nvarying vec4 result; void main() { gl_FragData[0] = result; }",
            InputAvailability.of(true, true), Instancing.SHARED_CUBE);
        final ProgramBuilder builder = ProgramBuilder.begin("cubeCapacityFragments", patched.get(PatchShaderType.VERTEX),
            null, patched.get(PatchShaderType.FRAGMENT), IntSets.emptySet());
        builder.uniformMatrix(ONCE, "iris_ProjectionMatrix", Matrix4f::new);
        builder.uniform4f(ONCE, "iris_ColorModulator", () -> new Vector4f(1));
        builder.uniform1i("actinium_CubePartBase", GpuModelDrawState::partBase, GpuModelDrawState::setPartBaseListener);
        final Program program = builder.build();
        final GpuCubeInstances backend = new GlSharedCubeInstancesImpl(RENDER_BACKEND, 256);
        final GpuCubePreparation preparation = new GpuCubePreparation();
        final InstanceColumns columns = new InstanceColumns();
        final ByteBuffer pixel = BufferUtils.createByteBuffer(4);
        try {
            GL11.glViewport(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT);
            GL11.glDisable(GL11.GL_DEPTH_TEST);
            GL11.glDisable(GL11.GL_BLEND);
            GL11.glDisable(GL11.GL_CULL_FACE);
            GL11.glClearColor(0, 0, 0, 0);
            for (int part = 0; part < 2; part++) {
                final CubeParams[] cubes = new CubeParams[part == 0 ? 53 : 1];
                for (int cube = 0; cube < cubes.length; cube++) cubes[cube] = new CubeParams(0, 0, 0, 1, 1, .125F, 0, 0, .125F, .125F, .125F, .125F);
                columns.addCubes(null, cubes, 1, new Matrix4f().translate(-.5F, -.5F, 0),
                    0x00F000F0, -1, 0, InstancedAttribs.packEntityInfo(64 + part * 64, 0, 0), null);
                final TexRun run = new TexRun();
                run.start = part;
                run.end = part + 1;
                run.parts = 1;
                run.instances = cubes.length;
                columns.runs.add(run);
            }
            GLSMVertexInput.glBindVertexArray(UnitCubeMesh.vao());
            program.use();
            for (int pass = 0; pass < 2; pass++) {
                preparation.begin(columns, 0, columns.runs.size(), 1, pass != 0);
                int instances = 0;
                while (preparation.prepare(backend)) {
                    for (int draw = 0; draw < preparation.size(); draw++) {
                        final int index = pass == 0 ? preparation.size() - 1 - draw : draw;
                        final GpuCubeSlices.Slice slice = preparation.get(index);
                        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
                        backend.bind(slice.token);
                        try {
                            GLSMDraws.glDrawArraysInstanced(GL11.GL_QUADS, 0, UnitCubeMesh.VERTEX_COUNT, slice.cubes);
                            GL11.glReadPixels(32, 32, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
                            assertEquals(64 + slice.run.start * 64, pixel.get(0) & 255, 1);
                        } finally {
                            backend.unbind();
                        }
                        instances += slice.cubes;
                    }
                    preparation.finish(backend);
                }
                assertEquals(54, instances);
            }
            assertTrue(columns.runs.get(0).gpuSlices.size() > 1);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            Program.unbind();
            program.destroy();
            preparation.destroy();
            backend.destroy();
            GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 6, 0);
            GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 7, 0);
            GLSMVertexInput.glBindVertexArray(0);
            UnitCubeMesh.delete();
        }
    }
}

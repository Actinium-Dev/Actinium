package net.coderbot.iris.celeritas;

import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import dhj.embeddedt.embeddium.impl.gl.shader.ShaderBindingContext;
import it.unimi.dsi.fastutil.ints.IntSets;
import net.coderbot.iris.debug.IrisDebugOptions;
import net.coderbot.iris.gl.program.ProgramBuilder;
import net.coderbot.iris.gl.program.ProgramImages;
import net.coderbot.iris.gl.program.ProgramSamplers;
import net.coderbot.iris.gl.shader.ProgramCreator;
import net.coderbot.iris.gl.uniform.UniformUpdateFrequency;
import net.coderbot.iris.shaderpack.ProgramFallbackResolver;
import net.coderbot.iris.uniforms.custom.CustomUniforms;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.mockito.MockMakers;

import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.withSettings;

class TerrainUniformLifecycleGLTest extends GLStateManagerIntegrationFixture {
    @ParameterizedTest
    @ValueSource(strings = {"samplers", "images", "validation"})
    void onlySuccessfulTerrainLinksActivateTheirInputs(String stage) {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        int id = ProgramBuilder.compileGraphics("gbuffers_terrain", null,
            "#version 120\nvoid main() { gl_Position = gl_Vertex; }", null, null, null,
            "#version 120\nuniform int sampleId; void main() { gl_FragColor = vec4(float(sampleId)); }",
            GLSMPrograms::glShaderSource, ProgramCreator::bindDefaultAttributes);
        var samples = new AtomicInteger();
        var uniforms = new CustomUniforms.Builder().build(inputs ->
            inputs.uniform1i(UniformUpdateFrequency.PER_FRAME, "sampleId", samples::incrementAndGet));
        uniforms.optimise();
        uniforms.update();
        var failure = new IllegalStateException(stage);
        var fail = new AtomicBoolean(true);
        var bindings = mock(ShaderBindingContext.class, withSettings().mockMaker(MockMakers.PROXY));
        var resolver = mock(ProgramFallbackResolver.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        try {
            var terrain = new CeleritasTerrainPipeline(linked -> {
                if (fail.get() && stage.equals("samplers")) throw failure;
                return ProgramSamplers.builder(linked, IntSets.EMPTY_SET).build();
            }, null, linked -> {
                if (fail.get() && stage.equals("images")) throw failure;
                return ProgramImages.builder(linked).build();
            }, null, uniforms, resolver, Map.of(), pass -> null);
            var info = terrain.getPassInfo(IrisTerrainPass.GBUFFER_SOLID);
            try (var options = mockStatic(IrisDebugOptions.class)) {
                if (stage.equals("validation")) options.when(IrisDebugOptions::enableHardcodedCustomUniforms).thenThrow(failure);
                assertSame(failure, assertThrows(IllegalStateException.class,
                    () -> new IrisCeleritasChunkShaderInterface(id, bindings, terrain, info)));
            }
            uniforms.optimise();
            uniforms.update();
            assertEquals(0, samples.get());
            fail.set(false);
            var pass = new IrisCeleritasChunkShaderInterface(id, bindings, terrain, info);
            GLSMPrograms.glUseProgram(id);
            uniforms.push(pass);
            assertEquals(1, GL20.glGetUniformi(id, GL20.glGetUniformLocation(id, "sampleId")));
            pass.deleteUniformBindings();
            uniforms.optimise();
            uniforms.update();
            assertEquals(1, samples.get());
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLSMPrograms.glUseProgram(0);
            GLSMPrograms.glDeleteProgram(id);
        }
    }
}

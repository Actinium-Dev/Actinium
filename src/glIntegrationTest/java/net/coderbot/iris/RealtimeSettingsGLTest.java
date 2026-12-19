package net.coderbot.iris;

import com.google.common.collect.ImmutableList;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import net.coderbot.iris.gl.program.ProgramUniforms;
import net.coderbot.iris.gl.shader.GlShader;
import net.coderbot.iris.gl.shader.ProgramCreator;
import net.coderbot.iris.gl.shader.ShaderType;
import net.coderbot.iris.shaderpack.ShaderProperties;
import net.coderbot.iris.shaderpack.include.AbsolutePackPath;
import net.coderbot.iris.shaderpack.include.IncludeGraph;
import net.coderbot.iris.shaderpack.include.IncludeProcessor;
import net.coderbot.iris.shaderpack.option.RealtimeSettings;
import net.coderbot.iris.shaderpack.option.ShaderPackOptions;
import net.coderbot.iris.shaderpack.preprocessor.JcppProcessor;
import net.coderbot.iris.uniforms.custom.CustomUniforms;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RealtimeSettingsGLTest extends GLStateManagerIntegrationFixture {
    @Test
    void updatesLateBoundUniformsAndPersistsOnlyOverrides(@TempDir Path root) throws IOException {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        Properties declarations = new Properties();
        declarations.setProperty("GAIN", "float");
        declarations.setProperty("MODE", "int");
        declarations.setProperty("TINT", "bool");
        String properties = "uniform.float.scaled=GAIN * 2.0\n";
        Files.writeString(root.resolve("final.fsh"), """
            #version 120
            #define GAIN 0.5 // [0.5 0.75]
            #define MODE 1 // [0 1 2]
            #define TINT true // [true false]
            uniform float scaled;
            void main() {
            #if MODE > 0
                gl_FragColor = vec4(GAIN, float(MODE), TINT ? scaled : 0.0, 1.0);
            #else
                gl_FragColor = vec4(0.0);
            #endif
            }
            """);
        var path = AbsolutePackPath.fromAbsolutePath("/final.fsh");
        var graph = new IncludeGraph(root, ImmutableList.of(path));
        var options = new ShaderPackOptions(graph, Map.of(), declarations, Map.of("shaders.properties", properties));
        RealtimeSettings settings = options.getRealtimeSettings();
        var builder = new ShaderProperties(properties, options, List.of(), () -> true).getCustomUniforms();
        CustomUniforms uniforms = builder.build(settings::registerUniforms);
        uniforms.optimise(settings);
        String source = String.join("\n", new IncludeProcessor(options.getIncludes()).getIncludedFile(path)) + "\n";
        int program = link(JcppProcessor.glslPreprocessSource(source, List.of(), settings));
        try {
            var holder = ProgramUniforms.builder("final", program);
            uniforms.assignTo(holder);
            GLSMPrograms.glUseProgram(program);
            uniforms.update();
            uniforms.push(holder);
            assertEquals(0.5f, GL20.glGetUniformf(program, location(program, "settingsUniform_GAIN")));
            assertEquals(1, GL20.glGetUniformi(program, location(program, "settingsUniform_TINT")));
            assertEquals(0, GL20.glGetUniformi(program, location(program, "settingsUniform_MODE")));
            assertTrue(settings.set("GAIN", "0.75"));
            assertTrue(settings.set("TINT", "false"));
            assertTrue(settings.set("MODE", "2"));
            assertFalse(settings.canApplyLive("MODE", "0"));
            uniforms.update();
            uniforms.push(holder);
            assertEquals(0.75f, GL20.glGetUniformf(program, location(program, "settingsUniform_GAIN")));
            assertEquals(1.5f, GL20.glGetUniformf(program, location(program, "scaled")));
            assertEquals(0, GL20.glGetUniformi(program, location(program, "settingsUniform_TINT")));
            assertEquals(1, GL20.glGetUniformi(program, location(program, "settingsUniform_MODE")));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLSMPrograms.glUseProgram(0);
            GLSMPrograms.glDeleteProgram(program);
        }

        Path config = root.resolve("pack.txt");
        assertThrows(IOException.class, () -> Iris.saveShaderPackConfig(options.getOptionValues(), root));
        Iris.saveShaderPackConfig(options.getOptionValues(), config);
        Properties saved = new Properties();
        try (var input = Files.newInputStream(config)) {
            saved.load(input);
        }
        assertEquals("0.75", saved.getProperty("GAIN"));
        assertEquals("false", saved.getProperty("TINT"));
        assertEquals("2", saved.getProperty("MODE"));
        assertTrue(settings.set("GAIN", "0.5"));
        assertTrue(settings.set("TINT", "true"));
        assertTrue(settings.set("MODE", "1"));
        assertThrows(IOException.class, () -> Iris.saveShaderPackConfig(options.getOptionValues(), root));
        Iris.saveShaderPackConfig(options.getOptionValues(), config);
        assertFalse(Files.exists(config));

        // A setup pass using only the derived expression must see the initial gain before the first frame.
        CustomUniforms setup = builder.build(settings::registerUniforms);
        int setupProgram = link("#version 120\nuniform float scaled;\nvoid main() { gl_FragColor = vec4(scaled); }\n");
        try {
            var holder = ProgramUniforms.builder("setup", setupProgram);
            setup.assignTo(holder);
            setup.initializeSetupInputs(holder, settings);
            GLSMPrograms.glUseProgram(setupProgram);
            setup.push(holder);
            assertEquals(1.0f, GL20.glGetUniformf(setupProgram, location(setupProgram, "scaled")));
            assertFalse(settings.canApplyLive("GAIN", "0.75"));
            assertTrue(settings.canApplyLive("MODE", "2"));
        } finally {
            GLSMPrograms.glUseProgram(0);
            GLSMPrograms.glDeleteProgram(setupProgram);
        }
    }

    private static int location(int program, String name) {
        int location = GL20.glGetUniformLocation(program, name);
        assertTrue(location >= 0, name);
        return location;
    }

    private static int link(String source) {
        GlShader vertex = new GlShader(ShaderType.VERTEX, "final", "#version 120\nvoid main() { gl_Position = gl_Vertex; }\n");
        try {
            GlShader fragment = new GlShader(ShaderType.FRAGMENT, "final", source);
            try {
                return ProgramCreator.create("final", vertex, fragment);
            } finally {
                fragment.destroy();
            }
        } finally {
            vertex.destroy();
        }
    }
}

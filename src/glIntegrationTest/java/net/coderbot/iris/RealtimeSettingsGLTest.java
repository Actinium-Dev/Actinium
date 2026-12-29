package net.coderbot.iris;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import net.coderbot.iris.gl.program.ProgramUniforms;
import net.coderbot.iris.gl.uniform.UniformUpdateFrequency;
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
import net.coderbot.iris.uniforms.SystemTimeUniforms;
import net.coderbot.iris.uniforms.custom.CustomUniformFixedInputUniformsHolder;
import net.coderbot.iris.uniforms.custom.CustomUniforms;
import net.coderbot.iris.uniforms.custom.cached.FloatCachedUniform;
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
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RealtimeSettingsGLTest extends GLStateManagerIntegrationFixture {
    @Test
    void cachedProgramUpdatesWhenAnotherWorldResetThePackFrameCounter() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        int program = link("#version 120\nuniform int sampleId;\nvoid main(){gl_FragColor = vec4(float(sampleId));}\n");
        var counter = SystemTimeUniforms.COUNTER;
        counter.reset();
        try {
            var samples = new AtomicInteger();
            var holder = ProgramUniforms.builder("cached", program);
            holder.uniform1i(UniformUpdateFrequency.PER_FRAME, "sampleId", samples::incrementAndGet);
            var uniforms = holder.buildUniforms();
            int location = location(program, "sampleId");
            GLSMPrograms.glUseProgram(program);
            counter.beginFrame();
            uniforms.update();
            uniforms.update();
            int first = GL20.glGetUniformi(program, location);
            counter.beginFrame();
            counter.reset();
            counter.beginFrame();
            uniforms.update();
            assertEquals(first + 1, GL20.glGetUniformi(program, location));
            assertEquals(1, first);
        } finally {
            ProgramUniforms.clearActiveUniforms();
            counter.reset();
            GLSMPrograms.glUseProgram(0);
            GLSMPrograms.glDeleteProgram(program);
        }
    }

    @Test
    void lateLinkRestoresOnlyTheNewDependenciesAndTheirViewportUpdates() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        var frames = new AtomicInteger();
        var width = new AtomicInteger(16);
        var unused = new AtomicInteger();
        var builder = new CustomUniforms.Builder();
        builder.addVariable("float", "halfWidth", "viewWidth * 0.5", false);
        builder.addVariable("float", "offset", "halfWidth + sampleId", true);
        var uniforms = builder.build(inputs -> inputs
            .uniform1f(UniformUpdateFrequency.PER_FRAME, "sampleId", frames::incrementAndGet)
            .uniform1f(UniformUpdateFrequency.PER_FRAME, "viewWidth", width::get)
            .uniform1i(UniformUpdateFrequency.PER_FRAME, "unrelated", unused::incrementAndGet));
        int base = link("#version 120\nuniform float sampleId;\nvoid main(){gl_FragColor = vec4(sampleId);}\n");
        int late = 0;
        try {
            uniforms.assignTo(ProgramUniforms.builder("base", base));
            uniforms.optimise();
            uniforms.update();
            uniforms.refreshViewport();
            late = link("#version 120\nuniform float offset;\nvoid main(){gl_FragColor = vec4(offset);}\n");
            int location = location(late, "offset");
            var holder = ProgramUniforms.builder("terrain", late);
            uniforms.assignTo(holder);
            GLSMPrograms.glUseProgram(late);
            uniforms.pushForProgram(holder);
            assertEquals(9f, GL20.glGetUniformf(late, location));
            width.set(32);
            uniforms.refreshViewport();
            uniforms.pushForProgram(holder);
            assertEquals(17f, GL20.glGetUniformf(late, location));
            uniforms.update();
            uniforms.pushForProgram(holder);
            assertEquals(18f, GL20.glGetUniformf(late, location));
            assertEquals(2, frames.get());
            assertEquals(0, unused.get());
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLSMPrograms.glUseProgram(0);
            if (late != 0) GLSMPrograms.glDeleteProgram(late);
            GLSMPrograms.glDeleteProgram(base);
        }
    }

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

    @Test
    void keepsUploadsSeparateAcrossProgramsAndRetriesFailedPushes() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        class Gain extends FloatCachedUniform {
            int uploads;
            boolean fail;

            Gain(float[] input) {
                super("gain", UniformUpdateFrequency.CUSTOM, () -> input[0]);
            }

            @Override
            public void push(int location) {
                if (fail) throw new IllegalStateException("upload interrupted");
                uploads++;
                super.push(location);
            }
        }
        float[] input = {0.25f};
        Gain gain = new Gain(input);
        CustomUniforms uniforms = new CustomUniforms.Builder().build(
            new CustomUniformFixedInputUniformsHolder(ImmutableMap.of("gain", gain)));
        String shader = "#version 120\nuniform float gain;\nvoid main() { gl_FragColor = vec4(gain); }\n";
        int base = link(shader);
        int variant = 0;
        try {
            var holder = ProgramUniforms.builder("base", base);
            Object pass = new Object();
            Object shared = new Object();
            uniforms.assignTo(holder);
            uniforms.mapholderToPass(holder, pass);
            uniforms.mapPassLike(pass, shared);
            uniforms.optimise();
            uniforms.update();
            GLSMPrograms.glUseProgram(base);
            uniforms.pushForProgram(pass);
            uniforms.pushForProgram(shared);
            assertEquals(1, gain.uploads);
            assertEquals(0.25f, GL20.glGetUniformf(base, location(base, "gain")));

            // An instanced variant can be linked after the base program has already drawn.
            variant = link(shader);
            var late = ProgramUniforms.builder("variant", variant);
            uniforms.assignTo(late);
            GLSMPrograms.glUseProgram(variant);
            gain.fail = true;
            assertThrows(IllegalStateException.class, () -> uniforms.pushForProgram(late));
            gain.fail = false;
            uniforms.pushForProgram(late);
            assertEquals(0.25f, GL20.glGetUniformf(variant, location(variant, "gain")));
            GLSMPrograms.glUseProgram(base);
            uniforms.pushForProgram(pass);
            assertEquals(2, gain.uploads);

            input[0] = 0.75f;
            uniforms.update();
            uniforms.pushForProgram(shared);
            GLSMPrograms.glUseProgram(variant);
            uniforms.pushForProgram(late);
            assertEquals(4, gain.uploads);
            assertEquals(0.75f, GL20.glGetUniformf(base, location(base, "gain")));
            assertEquals(0.75f, GL20.glGetUniformf(variant, location(variant, "gain")));

            GLStateManager.beginForeignDraw();
            try {
                GL20.glUniform1f(location(variant, "gain"), 0.0f);
            } finally {
                GLStateManager.endForeignDraw();
            }
            uniforms.pushForProgram(late);
            assertEquals(0.75f, GL20.glGetUniformf(variant, location(variant, "gain")));
            GL20.glUniform1f(location(variant, "gain"), 0.0f);
            uniforms.invalidateProgramUploads();
            uniforms.pushForProgram(late);
            assertEquals(0.75f, GL20.glGetUniformf(variant, location(variant, "gain")));
            input[0] = 1.0f;
            uniforms.initializeSetupInputs(late, RealtimeSettings.NONE);
            uniforms.pushForProgram(late);
            assertEquals(1.0f, GL20.glGetUniformf(variant, location(variant, "gain")));
            uniforms.push(late);
            uniforms.push(late);
            assertEquals(9, gain.uploads);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLSMPrograms.glUseProgram(0);
            if (variant != 0) GLSMPrograms.glDeleteProgram(variant);
            GLSMPrograms.glDeleteProgram(base);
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

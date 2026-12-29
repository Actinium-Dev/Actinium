package net.coderbot.iris.shaderpack.include;

import com.google.common.collect.ImmutableList;
import net.coderbot.iris.gl.texture.InternalTextureFormat;
import net.coderbot.iris.shaderpack.ProgramFallbackResolver;
import net.coderbot.iris.shaderpack.ProgramSet;
import net.coderbot.iris.shaderpack.ShaderPack;
import net.coderbot.iris.shaderpack.ShaderProperties;
import net.coderbot.iris.shaderpack.loading.ProgramId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.MockMakers;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.withSettings;

class ShaderPackSourceNamesTest {
    @TempDir
    Path packRoot;

    @ParameterizedTest(name = "entities={0}, block={1}, water={2}, lightning={3}")
    @CsvSource({
        "true,  true,  true,  true,  shadow_lightning",
        "true,  false, true,  false, shadow_entities",
        "false, true,  true,  true,  shadow_lightning",
        "false, false, true,  false, shadow",
        "true,  true,  false, false, shadow_entities"
    })
    void discoversAndResolvesShadowProgramsIndependently(boolean entities, boolean block, boolean water,
                                                         boolean lightning, String lightningProgram) throws IOException {
        writeProgram("shadow");
        if (entities) writeProgram("shadow_entities");
        if (lightning) writeProgram("shadow_lightning");
        if (block) writeProgram("shadow_block");
        if (water) writeProgram("shadow_water");

        ProgramSet programs = loadPrograms();

        assertEquals(entities, programs.get(ProgramId.ShadowEntities).isPresent());
        assertEquals(block, programs.get(ProgramId.ShadowBlock).isPresent());
        assertEquals(water, programs.getShadowWater().isPresent());

        ProgramFallbackResolver resolver = new ProgramFallbackResolver(programs);
        assertEquals("shadow", resolver.resolve(ProgramId.Shadow).orElseThrow().getName());
        assertEquals(entities ? "shadow_entities" : "shadow", resolver.resolve(ProgramId.ShadowEntities).orElseThrow().getName());
        assertEquals(lightningProgram, resolver.resolve(ProgramId.ShadowLightning).orElseThrow().getName());
        assertEquals(block ? "shadow_block" : "shadow", resolver.resolve(ProgramId.ShadowBlock).orElseThrow().getName());
        assertEquals(water ? "shadow_water" : "shadow", resolver.resolve(ProgramId.ShadowWater).orElseThrow().getName());
    }

    @Test
    void mainLightningUsesItsOwnProgramAndFallsBackToEntities() throws IOException {
        writeProgram("gbuffers_entities");
        writeProgram("shadow_lightning");
        var fallback = new ProgramFallbackResolver(loadPrograms());
        assertEquals("gbuffers_entities", fallback.resolve(ProgramId.Lightning).orElseThrow().getName());
        writeProgram("gbuffers_lightning");
        var dedicated = new ProgramFallbackResolver(loadPrograms());
        assertEquals("gbuffers_lightning", dedicated.resolve(ProgramId.Lightning).orElseThrow().getName());
        assertEquals("shadow_lightning", dedicated.resolve(ProgramId.ShadowLightning).orElseThrow().getName());
    }

    @ParameterizedTest
    @EnumSource(value = ProgramId.class, names = {"Line", "Particles", "ParticlesTrans", "Item", "ShadowWater", "Final"})
    void readsPackSettingsFromTheDeclaringProgram(ProgramId id) throws IOException {
        writeProgram(id.getSourceName());
        Files.writeString(packRoot.resolve(id.getSourceName() + ".fsh"), """
            #version 120
            const int shadowMapResolution = 1536;
            const int colortex31Format = RGBA32I;
            void main() { gl_FragColor = vec4(1.0); }
            """);
        var programs = loadPrograms();
        var settings = programs.getPackDirectives();
        assertEquals(1536, settings.getShadowDirectives().getResolution());
        assertEquals(InternalTextureFormat.RGBA32I,
            settings.getRenderTargetDirectives().getRenderTargetSettings().get(31).getInternalFormat());
        assertEquals(id.getSourceName(), new ProgramFallbackResolver(programs).resolve(id).orElseThrow().getName());
    }

    @Test
    void compositeDirectivesTakePrecedenceOverDeferredAndFinal() throws IOException {
        int angle = 10;
        for (String name : List.of("final", "deferred", "composite")) {
            writeProgram(name);
            Files.writeString(packRoot.resolve(name + ".fsh"), """
                #version 120
                const float sunPathRotation = %d.0;
                void main() { gl_FragColor = vec4(1.0); }
                """.formatted(angle));
            angle += 10;
        }
        assertEquals(30.0f, loadPrograms().getPackDirectives().getSunPathRotation());
    }

    private ProgramSet loadPrograms() throws IOException {
        AbsolutePackPath root = AbsolutePackPath.fromAbsolutePath("/");
        ImmutableList.Builder<AbsolutePackPath> starts = ImmutableList.builder();
        assertTrue(ShaderPackSourceNames.findPresentSources(starts, packRoot, root, ShaderPackSourceNames.POTENTIAL_STARTS));
        IncludeProcessor sources = new IncludeProcessor(new IncludeGraph(packRoot, starts.build()));
        ShaderPack pack = mock(ShaderPack.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        return new ProgramSet(root, path -> {
            List<String> lines = sources.getIncludedFile(path);
            return lines == null ? null : String.join("\n", lines);
        }, ShaderProperties.empty(), pack);
    }

    private void writeProgram(String name) throws IOException {
        Files.writeString(packRoot.resolve(name + ".vsh"), "#version 120\nvoid main() { gl_Position = ftransform(); }\n");
        Files.writeString(packRoot.resolve(name + ".fsh"), "#version 120\nvoid main() { gl_FragColor = vec4(1.0); }\n");
    }

    @Test
    void includesComputeOnlySetupAndBeginProgramArrays() {
        List<String> starts = ShaderPackSourceNames.POTENTIAL_STARTS;

        assertTrue(starts.contains("setup.csh"));
        assertTrue(starts.contains("setup1.csh"));
        assertTrue(starts.contains("setup99_z.csh"));
        assertTrue(starts.contains("begin.csh"));
        assertTrue(starts.contains("begin1.csh"));
        assertTrue(starts.contains("begin99_z.csh"));
        assertTrue(starts.contains("composite.tcs"));
        assertTrue(starts.contains("composite.tes"));
    }

    @Test
    void discoversTessellationSourcesWithTheirIncludes() throws IOException {
        Path world0 = Files.createDirectories(packRoot.resolve("world0"));
        Path includeDirectory = Files.createDirectories(packRoot.resolve("lib"));
        Files.writeString(includeDirectory.resolve("shared.glsl"), "const int sharedValue = 7;\n");
        Files.writeString(world0.resolve("composite.tcs"), "#version 400\n#include \"/lib/shared.glsl\"\nvoid main() {}\n");
        Files.writeString(world0.resolve("composite.tes"), "#version 400\n#include \"/lib/shared.glsl\"\nvoid main() {}\n");

        ImmutableList.Builder<AbsolutePackPath> starts = ImmutableList.builder();
        boolean found = ShaderPackSourceNames.findPresentSources(
            starts,
            packRoot,
            AbsolutePackPath.fromAbsolutePath("/world0"),
            ShaderPackSourceNames.POTENTIAL_STARTS
        );

        assertTrue(found);
        ImmutableList<AbsolutePackPath> discoveredSources = starts.build();
        assertTrue(discoveredSources.contains(AbsolutePackPath.fromAbsolutePath("/world0/composite.tcs")));
        assertTrue(discoveredSources.contains(AbsolutePackPath.fromAbsolutePath("/world0/composite.tes")));

        IncludeProcessor processor = new IncludeProcessor(new IncludeGraph(packRoot, discoveredSources));
        assertEquals(
            List.of("#version 400", "const int sharedValue = 7;", "void main() {}"),
            processor.getIncludedFile(AbsolutePackPath.fromAbsolutePath("/world0/composite.tcs"))
        );
        assertEquals(
            List.of("#version 400", "const int sharedValue = 7;", "void main() {}"),
            processor.getIncludedFile(AbsolutePackPath.fromAbsolutePath("/world0/composite.tes"))
        );
    }

    @Test
    void discoversComputeOnlySetupAndBeginSourcesWithTheirIncludes() throws IOException {
        Path world0 = Files.createDirectories(packRoot.resolve("world0"));
        Path includeDirectory = Files.createDirectories(packRoot.resolve("lib"));
        Files.writeString(includeDirectory.resolve("shared.glsl"), "const int sharedValue = 7;\n");
        Files.writeString(world0.resolve("setup.csh"), "#version 430\n#include \"/lib/shared.glsl\"\nvoid setupPass() {}\n");
        Files.writeString(world0.resolve("begin.csh"), "#version 430\n#include \"/lib/shared.glsl\"\nvoid beginPass() {}\n");

        ImmutableList.Builder<AbsolutePackPath> starts = ImmutableList.builder();
        boolean found = ShaderPackSourceNames.findPresentSources(
            starts,
            packRoot,
            AbsolutePackPath.fromAbsolutePath("/world0"),
            ShaderPackSourceNames.POTENTIAL_STARTS
        );

        assertTrue(found);
        ImmutableList<AbsolutePackPath> discoveredSources = starts.build();
        assertEquals(
            List.of(
                AbsolutePackPath.fromAbsolutePath("/world0/setup.csh"),
                AbsolutePackPath.fromAbsolutePath("/world0/begin.csh")
            ),
            discoveredSources
        );

        IncludeProcessor processor = new IncludeProcessor(new IncludeGraph(packRoot, discoveredSources));
        assertEquals(
            List.of("#version 430", "const int sharedValue = 7;", "void setupPass() {}"),
            processor.getIncludedFile(AbsolutePackPath.fromAbsolutePath("/world0/setup.csh"))
        );
        assertEquals(
            List.of("#version 430", "const int sharedValue = 7;", "void beginPass() {}"),
            processor.getIncludedFile(AbsolutePackPath.fromAbsolutePath("/world0/begin.csh"))
        );
    }
}

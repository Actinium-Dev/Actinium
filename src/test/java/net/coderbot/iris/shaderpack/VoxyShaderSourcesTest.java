package net.coderbot.iris.shaderpack;

import com.google.common.collect.ImmutableList;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import net.coderbot.iris.shaderpack.include.AbsolutePackPath;
import net.coderbot.iris.shaderpack.include.IncludeGraph;
import net.coderbot.iris.shaderpack.include.ShaderPackSourceNames;
import net.coderbot.iris.shaderpack.option.RealtimeSettings;
import net.coderbot.iris.shaderpack.option.ShaderPackOptions;
import net.coderbot.iris.shaderpack.preprocessor.JcppProcessor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockMakers;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.withSettings;

class VoxyShaderSourcesTest {
    private static final AbsolutePackPath ROOT = AbsolutePackPath.fromAbsolutePath("/");
    private static final String OPTIONS = """
        #define GLOW true // [true false]
        #define LEVEL 2 // [1 2 3]
        #define SCALE 0.5 // [0.5 1.0]
        """;
    private static final String BODY = """
        #include "/lib/settings.glsl"
        #ifdef PACK_TEST
        float lighting() { return GLOW ? float(LEVEL) * SCALE : 0.0; }
        #endif
        """;

    @TempDir Path root;

    @AfterEach
    void resetCache() {
        ShaderDiskCache.resetForTesting();
    }

    private ShaderPackOptions options(boolean includeDimension) throws IOException {
        Files.createDirectories(root.resolve("lib"));
        Files.writeString(root.resolve("lib/settings.glsl"), OPTIONS);
        Files.writeString(root.resolve("final.vsh"), "#version 330\nvoid main() { gl_Position = vec4(0.0); }\n");
        Files.writeString(root.resolve("final.fsh"), BODY);
        Files.writeString(root.resolve("voxy_opaque.glsl"), BODY);
        var starts = ImmutableList.<AbsolutePackPath>builder();
        ShaderPackSourceNames.findPresentSources(starts, root, ROOT, ShaderPackSourceNames.POTENTIAL_STARTS);
        if (includeDimension) {
            ShaderPackSourceNames.findPresentSources(starts, root, ROOT.resolve("world-1"), ShaderPackSourceNames.POTENTIAL_STARTS);
        }
        var properties = new Properties();
        properties.setProperty("GLOW", "bool");
        properties.setProperty("LEVEL", "int");
        properties.setProperty("SCALE", "float");
        return new ShaderPackOptions(new IncludeGraph(root, starts.build()), Map.of(), properties, Map.of());
    }

    private static Function<AbsolutePackPath, String> provider(ShaderPackOptions options, List<String> disabled) {
        return ShaderPack.createSourceProvider(options.getIncludes(), List.of(new StringPair("PACK_TEST", "")),
            options.getRealtimeSettings(), disabled);
    }

    private static ProgramSet programs(AbsolutePackPath directory, Function<AbsolutePackPath, String> sources) {
        ShaderPack pack = mock(ShaderPack.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        return new ProgramSet(directory, sources, ShaderProperties.empty(), pack);
    }

    private static String compact(String source) {
        return source.replaceAll("//[^\\n]*", "").replaceAll("\\s+", "");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void descriptorDeclaresTheSettingsAheadOfExistingUniforms(boolean existing) throws IOException {
        Files.writeString(root.resolve("voxy.json"), """
            #ifdef PACK_TEST
            {"version": 1, "uniforms" : [
                %s
            ]}
            #endif
            """.formatted(existing ? "\"frameTime\", \"cameraPosition\"" : ""));
        var pack = programs(ROOT, provider(options(false), List.of()));
        String descriptor = pack.getVoxySource("voxy.json").orElseThrow();
        var json = new Gson().fromJson(descriptor, JsonObject.class);
        List<String> names = new ArrayList<>();
        json.getAsJsonArray("uniforms").forEach(element -> names.add(element.getAsString()));
        var expected = new ArrayList<>(List.of("settingsUniform_GLOW", "settingsUniform_LEVEL", "settingsUniform_SCALE"));
        if (existing) expected.addAll(List.of("frameTime", "cameraPosition"));
        assertEquals(expected, names);
    }

    @Test
    void equalShaderTextUsesDifferentCachedUniformRulesForVoxyAndRegularPrograms() throws IOException {
        Path cache = Files.createDirectories(root.resolve("cache"));
        ShaderDiskCache.configure(cache, "test");
        var options = options(false);
        var first = provider(options, List.of());
        String standard = first.apply(ROOT.resolve("final.fsh"));
        String voxy = first.apply(ROOT.resolve("voxy_opaque.glsl"));
        assertEquals("uniformboolsettingsUniform_GLOW;uniformintsettingsUniform_LEVEL;uniformfloatsettingsUniform_SCALE;"
            + "floatlighting(){returnsettingsUniform_GLOW?float(settingsUniform_LEVEL)*settingsUniform_SCALE:0.0;}", compact(standard));
        assertEquals("floatlighting(){return(settingsUniform_GLOW!=0)?float(settingsUniform_LEVEL)*settingsUniform_SCALE:0.0;}", compact(voxy));
        assertTrue(options.getRealtimeSettings().set("GLOW", "false"));
        ShaderDiskCache.resetForTesting();
        ShaderDiskCache.configure(cache, "test");
        var second = provider(options, List.of());
        assertEquals(voxy, second.apply(ROOT.resolve("voxy_opaque.glsl")));
        assertEquals(standard, second.apply(ROOT.resolve("final.fsh")));
    }

    @Test
    void dimensionSourcesRespectLocalIncludesAndProfileExclusions() throws IOException {
        Path nether = Files.createDirectories(root.resolve("world-1"));
        Files.writeString(nether.resolve("final.fsh"), BODY);
        Files.writeString(nether.resolve("voxy.json"), "{\"uniforms\":[]}");
        Files.writeString(nether.resolve("voxy_opaque.glsl"), "float hidden() { return 0.; }");
        Files.writeString(nether.resolve("voxy_taa.glsl"), "#include \"taa.glsl\"\n");
        Files.writeString(nether.resolve("taa.glsl"), "#include \"/lib/settings.glsl\"\nfloat offset = SCALE;");
        Files.writeString(root.resolve("voxy_translucent.glsl"), BODY);
        var sources = provider(options(true), List.of("world-1/voxy_opaque"));
        var world = programs(ROOT.resolve("world-1"), sources);
        assertEquals("floatoffset=settingsUniform_SCALE;", compact(world.getVoxySource("voxy_taa.glsl").orElseThrow()));
        assertTrue(world.getVoxySource("voxy_opaque.glsl").isEmpty());
        assertTrue(world.getVoxySource("voxy_translucent.glsl").isEmpty());
        assertTrue(world.getVoxySource("../voxy_opaque.glsl").isEmpty());
        assertTrue(world.getVoxySource("final.fsh").isEmpty());
        var base = programs(ROOT, sources);
        assertEquals(base.getVoxySource("voxy_opaque.glsl").orElseThrow(), base.getVoxySource("voxy_translucent.glsl").orElseThrow());
    }

    @Test
    void companionFilesAloneDoNotOverrideARegularProgramSet() throws IOException {
        Path world = Files.createDirectories(root.resolve("world0"));
        Files.writeString(world.resolve("voxy.json"), "{\"uniforms\":[]}");
        assertFalse(ShaderPackSourceNames.findPresentSources(ImmutableList.builder(), root, ROOT.resolve("world0"),
            ShaderPackSourceNames.POTENTIAL_STARTS));
    }

    @Test
    void cacheSeparatesJsonFromShaderFragmentsAndTracksTheSettingSchema() throws IOException {
        ShaderDiskCache.configure(Files.createDirectories(root.resolve("cache")), "test");
        var settings = options(false).getRealtimeSettings();
        String raw = "{\"uniforms\":[]}";
        byte[] hash = {11, 29, 30};
        String shader = JcppProcessor.voxyPreprocessSource("voxy_custom.glsl", hash, () -> raw, List.of(), settings);
        String json = JcppProcessor.voxyPreprocessSource("voxy.json", hash, () -> raw, List.of(), settings);
        String plain = JcppProcessor.voxyPreprocessSource("voxy.json", hash, () -> raw, List.of(), RealtimeSettings.NONE);
        assertEquals(raw, shader.trim());
        assertEquals(raw, plain.trim());
        assertEquals(3, new Gson().fromJson(json, JsonObject.class).getAsJsonArray("uniforms").size());
        assertEquals(json, JcppProcessor.voxyPreprocessSource("voxy.json", hash, () -> {
            throw new AssertionError("Reprocessed a cached descriptor");
        }, List.of(), settings));
    }
}

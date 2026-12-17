package net.coderbot.iris.shaderpack.preprocessor;

import com.google.common.collect.ImmutableList;
import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import kroppeb.stareval.function.FunctionReturn;
import net.coderbot.iris.shaderpack.ShaderProperties;
import net.coderbot.iris.shaderpack.StringPair;
import net.coderbot.iris.shaderpack.include.AbsolutePackPath;
import net.coderbot.iris.shaderpack.include.IncludeGraph;
import net.coderbot.iris.shaderpack.option.RealtimeSettings;
import net.coderbot.iris.shaderpack.option.ShaderPackOptions;
import net.coderbot.iris.uniforms.custom.CustomUniforms;
import net.coderbot.iris.uniforms.custom.cached.CachedUniform;
import net.minecraft.launchwrapper.Launch;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The preprocessed-source cache must not answer from a key that ignores the macro environment: every define
 * handed to jcpp changes the output, so two packs (or two option sets) that differ only in a define have to
 * produce different entries.
 */
class PreprocessedSourceCacheTest {
    private static final String SOURCE = """
        #version 120
        #ifdef ENABLED
        void main() { gl_FragColor = vec4(1.0); }
        #else
        void main() { gl_FragColor = vec4(0.0); }
        #endif
        """;

    @TempDir
    Path cacheDir;

    @AfterEach
    void resetCache() {
        ShaderDiskCache.resetForTesting();
    }

    @Test
    void glslOutputSurvivesAReloadAndStillTracksDefines() {
        ShaderDiskCache.configure(cacheDir, "test");
        byte[] enabledHash = { 1 };
        byte[] disabledHash = { 2 };
        List<StringPair> enabled = List.of(new StringPair("ENABLED", ""));

        String enabledSource = JcppProcessor.glslPreprocessSource(enabledHash, () -> SOURCE, enabled);
        String disabledSource = JcppProcessor.glslPreprocessSource(disabledHash, () -> SOURCE, List.of());
        ShaderDiskCache.resetForTesting();
        ShaderDiskCache.configure(cacheDir, "test");

        assertEquals(enabledSource, JcppProcessor.glslPreprocessSource(enabledHash, () -> SOURCE, enabled));
        assertEquals(disabledSource, JcppProcessor.glslPreprocessSource(disabledHash, () -> SOURCE, List.of()));
        assertNotEquals(enabledSource, disabledSource);
    }

    @Test
    void contentHashKeySkipsSourceUntilTheCacheMisses() throws IOException {
        ShaderDiskCache.configure(cacheDir, "test");
        byte[] hash = { 1, 2, 3 };
        AtomicInteger evaluations = new AtomicInteger();
        Supplier<String> source = () -> {
            evaluations.incrementAndGet();
            return SOURCE;
        };

        String first = JcppProcessor.glslPreprocessSource(hash, source, List.of());
        String second = JcppProcessor.glslPreprocessSource(hash, source, List.of());

        assertEquals(1, evaluations.get());
        assertEquals(first, second);
        assertEquals(1, binCount());
    }

    @Test
    void propertiesOutputIsCachedPerDefineSet() throws IOException {
        ShaderDiskCache.configure(cacheDir, "test");
        ShaderPackOptions options = new ShaderPackOptions(graph("void main() {}\n"), Map.of());

        String enabled = PropertiesPreprocessor.preprocessSource(SOURCE, options, List.of(new StringPair("ENABLED", "")));
        String disabled = PropertiesPreprocessor.preprocessSource(SOURCE, options, List.of());

        assertEquals(2, binCount());
        ShaderDiskCache.resetForTesting();
        ShaderDiskCache.configure(cacheDir, "test");
        assertEquals(enabled, PropertiesPreprocessor.preprocessSource(SOURCE, options, List.of(new StringPair("ENABLED", ""))));
        assertEquals(disabled, PropertiesPreprocessor.preprocessSource(SOURCE, options, List.of()));
    }

    @Test
    void realtimeExpressionsAndStaticPropertiesShareConditionsButUseSeparateCacheEntries() throws IOException {
        ShaderDiskCache.configure(cacheDir, "test");
        String source = """
            #if QUALITY > 1
            fallbackTex = 2
            variable.int.level = QUALITY
            uniform.int.probe = level + QUALITY
            #endif
            """;
        Properties realtime = new Properties();
        realtime.setProperty("QUALITY", "int");
        IncludeGraph graph = graph("#define QUALITY 2 // [1 2 3]\n");
        ShaderPackOptions options = new ShaderPackOptions(graph, Map.of(), realtime, Map.of("shaders.properties", source));
        RealtimeSettings settings = options.getRealtimeSettings();
        ShaderProperties properties;
        var previous = Launch.blackboard;
        try {
            Launch.blackboard = new HashMap<>();
            Launch.blackboard.put("fml.deobfuscatedEnvironment", false);
            properties = new ShaderProperties(source, options, List.of(), () -> true);
        } finally {
            Launch.blackboard = previous;
        }
        assertEquals(2, binCount());
        assertEquals(2, properties.getFallbackTex());
        assertFalse(settings.canApplyLive("QUALITY", "1"));
        assertTrue(settings.canApplyLive("QUALITY", "3"));

        CustomUniforms uniforms = properties.getCustomUniforms().build(settings::registerUniforms);
        FunctionReturn result = new FunctionReturn();
        CachedUniform probe = (CachedUniform) uniforms.getVariable("probe");
        uniforms.update();
        probe.writeTo(result);
        assertEquals(4, result.intReturn);
        assertTrue(settings.set("QUALITY", "3"));
        uniforms.update();
        probe.writeTo(result);
        assertEquals(6, result.intReturn);
        assertEquals(2, properties.getFallbackTex());
    }

    private IncludeGraph graph(String source) throws IOException {
        Files.writeString(cacheDir.resolve("entry.glsl"), source);
        return new IncludeGraph(cacheDir, ImmutableList.of(AbsolutePackPath.fromAbsolutePath("/entry.glsl")));
    }

    @Test
    void disabledCacheRecomputesEveryTime() {
        byte[] hash = { 4, 5, 6 };
        AtomicInteger evaluations = new AtomicInteger();
        Supplier<String> source = () -> {
            evaluations.incrementAndGet();
            return SOURCE;
        };

        JcppProcessor.glslPreprocessSource(hash, source, List.of());
        JcppProcessor.glslPreprocessSource(hash, source, List.of());

        assertEquals(2, evaluations.get());
    }

    private long binCount() throws IOException {
        try (Stream<Path> walk = Files.walk(cacheDir)) {
            return walk.filter(path -> path.getFileName().toString().endsWith(".bin")).count();
        }
    }
}

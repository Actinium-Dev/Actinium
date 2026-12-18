package net.coderbot.iris.shaderpack.option;

import com.google.common.collect.ImmutableList;
import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import kroppeb.stareval.function.FunctionReturn;
import kroppeb.stareval.function.Type;
import net.coderbot.iris.shaderpack.ShaderProperties;
import net.coderbot.iris.shaderpack.include.AbsolutePackPath;
import net.coderbot.iris.shaderpack.include.IncludeGraph;
import net.coderbot.iris.shaderpack.include.IncludeProcessor;
import net.coderbot.iris.shaderpack.preprocessor.JcppProcessor;
import net.coderbot.iris.uniforms.custom.CustomUniformFixedInputUniformsHolder;
import net.coderbot.iris.uniforms.custom.CustomUniforms;
import net.coderbot.iris.uniforms.custom.cached.CachedUniform;
import net.minecraft.launchwrapper.Launch;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RealtimeSettingsTest {
    private static final AbsolutePackPath FINAL = AbsolutePackPath.fromAbsolutePath("/final.fsh");

    private static final String SOURCE = String.join("\n",
        "#version 330 core",
        "#extension GL_ARB_explicit_attrib_location : enable",
        "#define FLOAT_OPT 0.5 // [0.25 0.5 1.0]",
        "#define INT_OPT 2 // [1 2 3]",
        "#define BOOL_OPT true // [true false]",
        "#define HYBRID 2 // [0 1 2 3 4]",
        "#define MACRO_OPT 1 // [1 2]",
        "#define DERIVED (MACRO_OPT * 2)",
        "#define UNUSED_OPT 1.0 // [1.0 2.0]",
        "#define TOGGLE",
        "const float sunPathRotation = 0.0; // [0.0 10.0]",
        "#define BAD_TYPE 1 // [1 2]",
        "#define INT_WITH_FLOAT_VALUES 1 // [1 1.5]",
        "#define UNSUPPORTED_COND 1 // [0 1]",
        "#define FLOAT_COMPARED 1 // [1 2]",
        "#define PROPS_COMPARED 1 // [1 2]",
        "#if HYBRID > 1 && HYBRID != 4",
        "#define HYBRID_ON",
        "#endif",
        "#if DERIVED == 2",
        "#endif",
        "#ifdef TOGGLE",
        "#endif",
        "#if UNSUPPORTED_COND",
        "#endif",
        "#if FLOAT_COMPARED > 0",
        "#endif",
        "#define CHAIN_OPT 1 // [1 2]",
        "#define CHAIN_A CHAIN_OPT",
        "#define CHAIN_B CHAIN_A",
        "#if CHAIN_B > 1",
        "#endif",
        "#define BLOCK_COMPARED 1 // [1 2]",
        "out vec4 color;",
        "void main() {",
        "#ifdef HYBRID_ON",
        "    color = vec4(FLOAT_OPT, float(INT_OPT + HYBRID + MACRO_OPT + PROPS_COMPARED), BOOL_OPT ? 1.0 : 0.0, sunPathRotation);",
        "#endif",
        "}",
        "");

    private static final String REALTIME_PROPERTIES = String.join("\n",
        "FLOAT_OPT=float",
        "INT_OPT=int",
        "BOOL_OPT=bool",
        "HYBRID=int",
        "MACRO_OPT=int",
        "UNUSED_OPT=float",
        "TOGGLE=bool",
        "sunPathRotation=float",
        "BAD_TYPE=vec3",
        "INT_WITH_FLOAT_VALUES=int",
        "UNSUPPORTED_COND=int",
        "FLOAT_COMPARED=float",
        "PROPS_COMPARED=float",
        "CHAIN_OPT=int",
        "BLOCK_COMPARED=int",
        "");

    private static final String SHADERS_PROPERTIES = "#if PROPS_COMPARED == 1\nsunPathRotation = 1.0\n#endif\n";
    private static final String BLOCK_PROPERTIES = "# 08/33/58 - Cyan-blue\n#if BLOCK_COMPARED == 1\nblock.1=stone\n#endif\n";

    @TempDir
    Path dir;

    private ShaderPackOptions load(String packName, String source, String realtimeProperties) throws IOException {
        return load(packName, source, realtimeProperties, Map.of());
    }

    private ShaderPackOptions load(String packName, String source, String realtimeProperties,
                                   Map<String, String> changedConfigs) throws IOException {
        final Path root = Files.createDirectories(dir.resolve(packName).resolve("shaders"));
        Files.writeString(root.resolve("final.fsh"), source);
        final Properties properties = new Properties();
        properties.load(new StringReader(realtimeProperties));
        return new ShaderPackOptions(new IncludeGraph(root, ImmutableList.of(FINAL)), changedConfigs, properties,
            Map.of("shaders.properties", SHADERS_PROPERTIES, "block.properties", BLOCK_PROPERTIES));
    }

    private static String sourceOf(ShaderPackOptions options) {
        return String.join("\n", new IncludeProcessor(options.getIncludes()).getIncludedFile(FINAL)) + "\n";
    }

    private static String preprocess(ShaderPackOptions options) {
        return JcppProcessor.glslPreprocessSource(sourceOf(options), List.of(), options.getRealtimeSettings());
    }

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {
        "FLOAT_OPT, true, float, 'vec4(settingsUniform_FLOAT_OPT,'",
        "INT_OPT, true, int, float(settingsUniform_INT_OPT +",
        "BOOL_OPT, true, bool, settingsUniform_BOOL_OPT ?",
        "HYBRID, true, int, (2 + settingsUniform_HYBRID)",
        "UNUSED_OPT, true, -, -",
        "MACRO_OPT, false, -, -",
        "TOGGLE, false, -, -",
        "sunPathRotation, false, -, -",
        "BAD_TYPE, false, -, -",
        "INT_WITH_FLOAT_VALUES, false, -, -",
        "UNSUPPORTED_COND, false, -, -",
        "FLOAT_COMPARED, false, -, -",
        "PROPS_COMPARED, false, -, -",
        "CHAIN_OPT, false, -, -",
        "BLOCK_COMPARED, true, -, -",
    })
    void classifiesOptionAndDeclaresOnlyUsedUniformsAfterExtensions(String name, boolean realtime, String glslType, String use) throws IOException {
        final ShaderPackOptions options = load("pack", SOURCE, REALTIME_PROPERTIES);
        final String output = preprocess(options);
        final String uniform = RealtimeSettings.uniformName(name);

        assertEquals(realtime, options.getRealtimeSettings().isRealtime(name));
        if (glslType == null) {
            assertFalse(output.contains(uniform), output);
            return;
        }
        final String declaration = "uniform " + glslType + " " + uniform + ";\n";
        final int declared = output.indexOf(declaration);
        assertEquals(declared, output.lastIndexOf(declaration), output);
        assertTrue(declared > output.indexOf("#extension GL_ARB_explicit_attrib_location"), output);
        assertTrue(declared < output.indexOf("out vec4 color;"), output);
        assertTrue(output.indexOf(use) > output.indexOf("out vec4 color;"), output);
    }

    @ParameterizedTest
    @CsvSource({
        "FLOAT_OPT, 1.0, true",
        "HYBRID, 2, true",
        "HYBRID, 3, true",
        "HYBRID, 1, false",
        "HYBRID, 4, false",
        "MACRO_OPT, 2, false",
        "BLOCK_COMPARED, 2, false",
    })
    void canApplyLiveOnlyWhenEveryComparisonKeepsItsResult(String name, String value, boolean live) throws IOException {
        assertEquals(live, load("pack", SOURCE, REALTIME_PROPERTIES).getRealtimeSettings().canApplyLive(name, value));
    }

    @ParameterizedTest
    @CsvSource({
        "FLOAT_OPT, 0.25, 0.25",
        "INT_OPT, 3, 3",
        "BOOL_OPT, true, true",
        "BOOL_OPT, false, false",
        "HYBRID, 2, 0",
        "HYBRID, 3, 1",
    })
    void setParsesValueIntoUniformAndOptionValues(String name, String value, String uniformValue) throws IOException {
        final ShaderPackOptions options = load("pack", SOURCE, REALTIME_PROPERTIES);
        final RealtimeSettings settings = options.getRealtimeSettings();

        assertTrue(settings.set(name, value));
        assertEquals(value, options.getOptionValues().getStringValueOrDefault(name));

        assertEquals(uniformValue, uniformValue(settings, name));
    }

    private static String uniformValue(RealtimeSettings settings, String name) {
        final CustomUniformFixedInputUniformsHolder.Builder builder = new CustomUniformFixedInputUniformsHolder.Builder();
        settings.registerUniforms(builder);
        final CustomUniformFixedInputUniformsHolder holder = builder.build();
        holder.updateAll();
        final CachedUniform uniform = holder.getUniform(RealtimeSettings.uniformName(name));
        final FunctionReturn ret = new FunctionReturn();
        uniform.writeTo(ret);
        final Type type = uniform.getType();
        if (type == Type.Float) {
            return String.valueOf(ret.floatReturn);
        }
        return type == Type.Int ? String.valueOf(ret.intReturn) : String.valueOf(ret.booleanReturn);
    }

    @ParameterizedTest
    @CsvSource({
        "FLOAT_OPT, x", "FLOAT_OPT, NaN", "FLOAT_OPT, Infinity", "FLOAT_OPT, -Infinity", "FLOAT_OPT, 1e100",
        "FLOAT_OPT, 0.75", "INT_OPT, 1.5", "INT_OPT, 5", "BOOL_OPT, 1", "MACRO_OPT, 2",
        "HYBRID, 0", "HYBRID, 1", "HYBRID, 4", "HYBRID, 5", "HYBRID, x", "HYBRID, ", "BLOCK_COMPARED, 2"
    })
    void setRejectsInvalidValueOrNonRealtimeOption(String name, String value) throws IOException {
        final ShaderPackOptions options = load("pack", SOURCE, REALTIME_PROPERTIES);
        final String before = options.getOptionValues().getStringValueOrDefault(name);

        final RealtimeSettings settings = options.getRealtimeSettings();
        assertFalse(settings.canApplyLive(name, value));
        assertFalse(settings.set(name, value));
        assertEquals(before, options.getOptionValues().getStringValueOrDefault(name));
    }

    @Test
    void preservesUnlistedConfigAndUsesLoadedComparisonBaseline() throws IOException {
        ShaderPackOptions options = load("pack", SOURCE, REALTIME_PROPERTIES, Map.of("FLOAT_OPT", "0.75", "HYBRID", "5"));
        RealtimeSettings settings = options.getRealtimeSettings();
        assertEquals("0.75", options.getOptionValues().getStringValueOrDefault("FLOAT_OPT"));
        assertEquals("0.75", uniformValue(settings, "FLOAT_OPT"));
        assertEquals("(5 + settingsUniform_HYBRID)", settings.sourceValue("HYBRID"));
        assertTrue(settings.set("HYBRID", "3"));
        assertFalse(settings.set("HYBRID", "4"));
        assertEquals("-2", uniformValue(settings, "HYBRID"));
        assertEquals("3", options.getOptionValues().getStringValueOrDefault("HYBRID"));
        assertTrue(settings.set("HYBRID", "2"));
        assertTrue(options.getOptionValues().getStringValue("HYBRID").isEmpty());
        assertEquals("0.75", options.getOptionValues().getStringValueOrDefault("FLOAT_OPT"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"NaN", "Infinity", "-Infinity", "1e100", "invalid"})
    void rejectsInvalidDeclaredValuesAndResetsInvalidSavedValues(String badValue) throws IOException {
        String source = "#define BAD 1.0 // [1.0 " + badValue + "]\n#define GOOD 1.0 // [1.0 2.0]\n";
        ShaderPackOptions options = load("pack", source, "BAD=float\nGOOD=float", Map.of("GOOD", badValue));
        RealtimeSettings settings = options.getRealtimeSettings();
        assertFalse(settings.isRealtime("BAD"));
        assertTrue(options.getOptionValues().getStringValue("GOOD").isEmpty());
        assertEquals("1.0", uniformValue(settings, "GOOD"));
    }

    @Test
    void requiresReloadOnlyForTheLinkedUniformAndKeepsItsBinding() throws IOException {
        ShaderPackOptions options = load("pack", SOURCE, REALTIME_PROPERTIES);
        RealtimeSettings settings = options.getRealtimeSettings();
        List<String> signature = settings.signature();
        settings.requireReloadForUniform("FLOAT_OPT");
        settings.requireReloadForUniform("settingsUniform_UNKNOWN");
        assertTrue(settings.set("FLOAT_OPT", "1.0"));
        settings.requireReloadForUniform("settingsUniform_FLOAT_OPT");
        assertFalse(settings.canApplyLive("FLOAT_OPT", "0.25"));
        assertFalse(settings.set("FLOAT_OPT", "0.25"));
        assertEquals("1.0", uniformValue(settings, "FLOAT_OPT"));
        assertEquals("settingsUniform_FLOAT_OPT", settings.sourceValue("FLOAT_OPT"));
        assertEquals(signature, settings.signature());
        assertTrue(settings.set("INT_OPT", "3"));
    }

    @Test
    void rewritesOnlyRealtimePropertiesAndResolvesMacroValues() throws IOException {
        String source = "#define LOW 1\n#define HIGH 2\n#define MODE LOW // [LOW HIGH]\n";
        RealtimeSettings settings = load("pack", source, "MODE=int").getRealtimeSettings();
        Properties original = new Properties();
        original.setProperty("MODE", "LOW");
        original.setProperty("OTHER", "HIGH");
        Properties rewritten = settings.withSourceValues(original);
        assertEquals("LOW", original.getProperty("MODE"));
        assertEquals("settingsUniform_MODE", rewritten.getProperty("MODE"));
        assertEquals("HIGH", rewritten.getProperty("OTHER"));
        assertFalse(settings.set("MODE", "2"));
        assertTrue(settings.set("MODE", "HIGH"));
        assertEquals("2", uniformValue(settings, "MODE"));
    }

    @Test
    void customUniformsFollowRealtimeValues() throws IOException {
        final ShaderPackOptions options = load("pack", SOURCE, REALTIME_PROPERTIES);
        final RealtimeSettings settings = options.getRealtimeSettings();
        final CustomUniforms uniforms;
        var previous = Launch.blackboard;
        try {
            Launch.blackboard = new HashMap<>();
            Launch.blackboard.put("fml.deobfuscatedEnvironment", false);
            uniforms = new ShaderProperties("uniform.float.probe = FLOAT_OPT * 2.0\n", options, List.of(), () -> true)
                .getCustomUniforms().build(settings::registerUniforms);
        } finally {
            Launch.blackboard = previous;
        }
        final FunctionReturn ret = new FunctionReturn();

        uniforms.update();
        ((CachedUniform) uniforms.getVariable("probe")).writeTo(ret);
        assertEquals(1.0f, ret.floatReturn);

        assertTrue(settings.set("FLOAT_OPT", "1.0"));
        uniforms.update();
        ((CachedUniform) uniforms.getVariable("probe")).writeTo(ret);
        assertEquals(2.0f, ret.floatReturn);
    }

    @Test
    void staticPropertiesKeepTheirOptionValuesWhileMenuAndExpressionReferencesStayLive() throws IOException {
        String source = """
            #define SCALE 1 // [1 2]
            #define EFFECT true // [true false]
            #define GAIN 1 // [1 2]
            """;
        String properties = """
            screen=GAIN EFFECT SCALE
            sliders=GAIN SCALE
            scale.composite=SCALE
            program.composite.enabled=EFFECT
            uniform.float.gain=GAIN * 0.5
            """;
        Files.writeString(dir.resolve("final.fsh"), source);
        Properties declarations = new Properties();
        declarations.load(new StringReader("SCALE=int\nEFFECT=bool\nGAIN=int\n"));
        var graph = new IncludeGraph(dir, ImmutableList.of(FINAL));
        var options = new ShaderPackOptions(graph, Map.of(), declarations, Map.of("shaders.properties", properties));
        RealtimeSettings settings = options.getRealtimeSettings();
        assertFalse(settings.isRealtime("EFFECT"));
        assertFalse(settings.isRealtime("SCALE"));
        assertTrue(settings.set("GAIN", "2"));
    }

    @Test
    void profileProgramSelectionSeparatesCacheEntriesAndRequiresReloadWhenMatchingChanges() throws IOException {
        String source = "#define QUALITY 2 // [1 2 3]\n#define MODE 1 // [0 1]\n";
        String declarations = "QUALITY=int\nMODE=int";
        var options = load("pack", source, declarations);
        var profiles = ProfileSet.fromTree(Map.of("LOW", List.of("QUALITY:1", "MODE:1", "!program.composite")), options.getOptionSet());
        RealtimeSettings settings = options.getRealtimeSettings();
        settings.trackProgramProfiles(profiles);
        Properties initial = settings.withSourceValues(new Properties());
        assertTrue(settings.set("QUALITY", "3"));
        assertFalse(settings.canApplyLive("QUALITY", "1"));
        assertTrue(settings.set("MODE", "0"));
        assertTrue(settings.set("QUALITY", "1"));
        assertFalse(settings.canApplyLive("MODE", "1"));
        Properties low = new Properties();
        low.setProperty("QUALITY", "1");
        assertEquals(initial, settings.withSourceValues(low));
        var reloaded = load("other", source, declarations, Map.of("QUALITY", "1")).getRealtimeSettings();
        reloaded.trackProgramProfiles(profiles);
        assertNotEquals(initial, reloaded.withSourceValues(low));
    }

    @Test
    void constantsRequireCompileTimeValuesEvenThroughAnAlias() throws IOException {
        var options = load("pack", """
            #define RES 1024 // [512 1024]
            #define SHADOW_SIZE RES
            const int shadowMapResolution = SHADOW_SIZE;
            """, "RES=int");
        assertFalse(options.getRealtimeSettings().isRealtime("RES"));
    }

    @Test
    void preprocessedCacheKeyChangesWithDeclaredType() throws Exception {
        final String source = "#version 330 core\n#define X 1 // [1 2]\nout vec4 color;\nvoid main() { color = vec4(float(X)); }\n";
        final ShaderPackOptions asFloat = load("float", source, "X=float\n");
        final ShaderPackOptions asInt = load("int", source, "X=int\n");
        assertEquals(sourceOf(asFloat), sourceOf(asInt));

        final byte[] hash = {1, 2, 3, 4};
        final AtomicInteger misses = new AtomicInteger();
        final Supplier<String> supplier = () -> {
            misses.incrementAndGet();
            return sourceOf(asFloat);
        };
        ShaderDiskCache.configure(dir.resolve("cache"), "t");
        try {
            final String first = JcppProcessor.glslPreprocessSource(hash, supplier, List.of(), asFloat.getRealtimeSettings());
            final String hit = JcppProcessor.glslPreprocessSource(hash, supplier, List.of(), asFloat.getRealtimeSettings());
            final String retyped = JcppProcessor.glslPreprocessSource(hash, supplier, List.of(), asInt.getRealtimeSettings());

            assertEquals(first, hit);
            assertTrue(first.contains("uniform float settingsUniform_X;\n"), first);
            assertTrue(retyped.contains("uniform int settingsUniform_X;\n"), retyped);
            assertEquals(2, misses.get());
        } finally {
            ShaderDiskCache.resetForTesting();
        }
    }
}

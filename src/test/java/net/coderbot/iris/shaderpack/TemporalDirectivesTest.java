package net.coderbot.iris.shaderpack;

import com.google.common.collect.ImmutableList;
import it.unimi.dsi.fastutil.ints.IntSets;
import net.coderbot.iris.gl.texture.InternalTextureFormat;
import net.coderbot.iris.rendertarget.ShaderFrame.ColorSpace;
import net.coderbot.iris.rendertarget.ShaderFrame.Coverage;
import net.coderbot.iris.shaderpack.include.AbsolutePackPath;
import net.coderbot.iris.shaderpack.include.IncludeGraph;
import net.coderbot.iris.shaderpack.option.ShaderPackOptions;
import net.minecraft.launchwrapper.Launch;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.joml.Vector2i;
import org.mockito.MockMakers;

import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import static net.coderbot.iris.gl.uniform.UniformUpdateFrequency.PER_FRAME;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.withSettings;

class TemporalDirectivesTest {
    @BeforeAll
    static void initializeLaunchEnvironment() {
        if (Launch.blackboard == null) Launch.blackboard = new HashMap<>();
        Launch.blackboard.putIfAbsent("fml.deobfuscatedEnvironment", false);
    }

    @Test
    void preprocessesTheSelectedInputsAndKeepsJitterDependenciesAlive(@TempDir Path root) throws IOException {
        Files.writeString(root.resolve("composite.fsh"), "void main() {}\n");
        var graph = new IncludeGraph(root, ImmutableList.of(AbsolutePackPath.fromAbsolutePath("/composite.fsh")));
        var options = new ShaderPackOptions(graph, Map.of());
        String source = """
            #ifdef USE_NATIVE_FINAL
            actinium.temporal.scene=colortex8
            actinium.temporal.motion=colortex12
            actinium.temporal.motionMask=colortex11
            actinium.temporal.coverage=dynamic_objects
            actinium.temporal.exposure=colortex6
            size.buffer.colortex6=1 1
            actinium.temporal.reactiveMask=colortex9
            actinium.temporal.transparencyMask=colortex10
            actinium.temporal.colorSpace=linear
            actinium.temporal.jitter=sampleOffset
            variable.float.shift=phase * 0.5
            uniform.vec2.sampleOffset=vec2(shift, -shift)
            #endif
            """;
        var disabled = new ShaderProperties(source, options, List.of(), () -> true);
        assertEquals(TemporalDirectives.NONE, disabled.getTemporalDirectives());
        var enabled = new ShaderProperties(source, options, List.of(new StringPair("USE_NATIVE_FINAL", "1")), () -> true);
        var pack = new PackDirectives(PackRenderTargetDirectives.BASELINE_SUPPORTED_RENDER_TARGETS, enabled);
        var declared = new TemporalDirectives(8, 12, 11, Coverage.DYNAMIC_OBJECTS, 6, 9, 10, ColorSpace.LINEAR,
            "sampleOffset");
        assertEquals(declared, pack.getTemporalDirectives());
        assertEquals(declared, new PackDirectives(IntSets.singleton(8), pack).getTemporalDirectives());

        float[] phase = {0.5f};
        var uniforms = enabled.getCustomUniforms().build(holder -> holder.uniform1f(PER_FRAME, "phase", () -> phase[0]));
        var jitter = uniforms.retainTemporalJitter(declared.jitter());
        uniforms.optimise();
        uniforms.update();
        assertEquals(0.25f, jitter.x());
        assertEquals(-0.25f, jitter.y());
        phase[0] = -0.75f;
        uniforms.update();
        assertEquals(-0.375f, jitter.x());
        assertEquals(0.375f, jitter.y());
        assertThrows(IllegalArgumentException.class, () -> uniforms.retainTemporalJitter("shift"));
        assertThrows(IllegalArgumentException.class, () -> uniforms.retainTemporalJitter("unknown"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "scene=colortex3\nsize.buffer.colortex3=1920 1080",
        "scene=colortex3\nsize.buffer.colortex3=1.0 1.0\nsize.buffer.composite=1920 1080",
        "motion=colortex1\nsize.buffer.gdepth=1.0 720",
        "motion=colortex0\nactinium.temporal.coverage=DYNAMIC_OBJECTS\nactinium.temporal.motionMask=colortex8\nsize.buffer.colortex8=0.5 0.5",
        "reactiveMask=colortex4\nsize.buffer.gaux1=0.5 1.0",
        "transparencyMask=colortex10\nsize.buffer.colortex10=1 1",
        "exposure=colortex2",
        "exposure=colortex2\nsize.buffer.gnormal=1.0 1",
        "exposure=colortex2\nsize.buffer.colortex2=1 1\nsize.buffer.gnormal=2 1"
    })
    void rejectsTemporalBuffersThatOnlyMatchAtOneResolution(String declaration, @TempDir Path root) throws IOException {
        var properties = properties(root, "actinium.temporal." + declaration);
        assertThrows(IllegalArgumentException.class,
            () -> new PackDirectives(PackRenderTargetDirectives.BASELINE_SUPPORTED_RENDER_TARGETS, properties));
    }

    @Test
    void legacyDimensionsApplyToValidationAndResizingWithoutConstrainingOtherTextures(@TempDir Path root)
            throws IOException {
        var properties = properties(root, """
            actinium.temporal.scene=colortex0
            actinium.temporal.motion=colortex1
            actinium.temporal.exposure=colortex2
            size.buffer.colortex0=1920 1080
            size.buffer.gcolor=1.0 1.0
            size.buffer.gnormal=1 1
            size.buffer.colortex8=0.5 0.5
            """);
        var directives = new PackDirectives(PackRenderTargetDirectives.BASELINE_SUPPORTED_RENDER_TARGETS, properties);
        for (var size : List.of(new Vector2i(1920, 1080), new Vector2i(961, 541))) {
            assertEquals(size, directives.getTextureScaleOverride(0, size.x, size.y));
            assertEquals(size, directives.getTextureScaleOverride(1, size.x, size.y));
            assertEquals(new Vector2i(1, 1), directives.getTextureScaleOverride(2, size.x, size.y));
            assertEquals(new Vector2i(size.x / 2, size.y / 2), directives.getTextureScaleOverride(8, size.x, size.y));
        }
    }

    @Test
    void resolvesSparseTemporalAndCompositeTargetsAcrossTheWholeRange(@TempDir Path root) throws IOException {
        var properties = properties(root, """
            actinium.temporal.scene=colortex31
            actinium.temporal.exposure=colortex17
            size.buffer.colortex17=1 1
            flip.composite.colortex31=true
            """);
        var programs = new ProgramSet(AbsolutePackPath.fromAbsolutePath("/"), path -> switch (path.getPathString()) {
            case "/composite.vsh" -> "void main() {}";
            case "/composite.fsh" -> """
                /* RENDERTARGETS:31,17 */
                const bool colortex31MipmapEnabled = true;
                const int colortex31Format = RGBA16F;
                void main() {}
                """;
            default -> null;
        }, properties, mock(ShaderPack.class, withSettings().mockMaker(MockMakers.SUBCLASS)));
        var pass = programs.getComposite()[0].getDirectives();
        var pack = programs.getPackDirectives();
        int scene = pack.getTemporalDirectives().scene();
        int exposure = pack.getTemporalDirectives().exposure();
        assertArrayEquals(new int[]{scene, exposure}, pass.getDrawBuffers());
        assertEquals(IntSets.singleton(scene), pass.getMipmappedBuffers());
        assertEquals(IntSets.singleton(scene), pass.getExplicitFlips().keySet());
        assertEquals(InternalTextureFormat.RGBA16F,
            pack.getRenderTargetDirectives().getRenderTargetSettings().get(scene).getInternalFormat());
        assertEquals(new Vector2i(1, 1), pack.getTextureScaleOverride(exposure, 960, 540));
    }

    private static ShaderProperties properties(Path root, String declarations) throws IOException {
        Files.writeString(root.resolve("composite.fsh"), "void main() {}\n");
        var graph = new IncludeGraph(root, ImmutableList.of(AbsolutePackPath.fromAbsolutePath("/composite.fsh")));
        return new ShaderProperties(declarations, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "scene=depthtex0",
        "motion=colortex-1",
        "scene=colortex32",
        "scene=colortex128",
        "jitter=vec2(0,0)",
        "colour=colortex1",
        "coverage=CAMERA",
        "motion=colortex1\nactinium.temporal.coverage=DYNAMIC_OBJECTS",
        "motion=colortex1\nactinium.temporal.motionMask=colortex2",
        "motion=colortex1\nactinium.temporal.motionMask=colortex1\nactinium.temporal.coverage=DYNAMIC_OBJECTS"
    })
    void rejectsInputsThatCannotBeResolvedUnambiguously(String property) throws IOException {
        Properties properties = new Properties();
        properties.load(new StringReader("actinium.temporal." + property));
        assertThrows(IllegalArgumentException.class, () -> TemporalDirectives.parse(properties));
    }
}

package net.coderbot.iris.gui.element.widget;

import com.google.common.collect.ImmutableList;
import kroppeb.stareval.function.FunctionReturn;
import net.coderbot.iris.shaderpack.include.AbsolutePackPath;
import net.coderbot.iris.shaderpack.include.IncludeGraph;
import net.coderbot.iris.shaderpack.option.ShaderPackOptions;
import net.coderbot.iris.uniforms.custom.CustomUniformFixedInputUniformsHolder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class ShaderOptionEditTest {
    private final Map<String, String> queue = new HashMap<>();
    private final List<String> saved = new ArrayList<>();
    private IncludeGraph graph;
    private ShaderPackOptions options;
    private ShaderOptionEdit edit;

    @BeforeEach
    void loadOptions(@TempDir Path root) throws IOException {
        Files.writeString(root.resolve("final.fsh"), """
            #define LEVEL 2 // [0 1 2 3]
            #define QUALITY 1 // [0 1]
            #if LEVEL >= 2
            #endif
            """);
        graph = new IncludeGraph(root, ImmutableList.of(AbsolutePackPath.fromAbsolutePath("/final.fsh")));
        reload();
    }

    @Test
    void reportsLiveSliderDragsAndSingleFrameChanges() {
        var settings = options.getRealtimeSettings();
        var builder = new CustomUniformFixedInputUniformsHolder.Builder();
        settings.registerUniforms(builder);
        var holder = builder.build();

        assertFalse(adjusting(holder));
        edit.preview("2");
        assertTrue(adjusting(holder));
        assertTrue(adjusting(holder));
        edit.cancel();
        assertFalse(adjusting(holder));

        edit.preview("3");
        assertTrue(adjusting(holder));
        edit.commit("3", queue, () -> saved.add(level()), null);
        assertFalse(adjusting(holder));
        assertFalse(settings.set("LEVEL", "0"));
        assertFalse(adjusting(holder));
        assertTrue(settings.set("LEVEL", "2"));
        assertTrue(adjusting(holder));
        assertFalse(adjusting(holder));
    }

    private static boolean adjusting(CustomUniformFixedInputUniformsHolder holder) {
        holder.updateAll();
        var result = new FunctionReturn();
        holder.getUniform("isChangingRealtimeSetting").writeTo(result);
        return result.booleanReturn;
    }

    private void reload() {
        var realtime = new Properties();
        realtime.setProperty("LEVEL", "int");
        options = new ShaderPackOptions(graph, queue, realtime, Map.of());
        queue.clear();
        edit = new ShaderOptionEdit(options.getRealtimeSettings(), "LEVEL", level());
    }

    private String level() {
        return options.getOptionValues().getStringValueOrDefault("LEVEL");
    }

    @Test
    void returningAcrossThresholdResumesPreviewAndReplacesOnlyTheImportedValue() {
        queue.put("QUALITY", "0");
        queue.put("LEVEL", "1");
        edit.preview("3");
        assertEquals("3", level());
        edit.preview("0");
        assertEquals("2", level());
        edit.preview("3");
        assertEquals("3", level());
        assertEquals("1", queue.get("LEVEL"));

        edit.commit("3", queue, () -> saved.add(level()), () -> fail("Unexpected reload"));
        assertEquals(List.of("3"), saved);
        assertEquals(Map.of("QUALITY", "0"), queue);
    }

    @Test
    void releasingAtOriginalValueDiscardsPreviewAndStaleQueuedValue() {
        queue.put("LEVEL", "0");
        edit.preview("3");
        edit.commit("2", queue, () -> fail("Unexpected save"), () -> fail("Unexpected reload"));
        assertEquals("2", level());
        assertEquals(Map.of(), queue);
    }

    @Test
    void crossingOnReleaseReloadsOnlyTheSelectedOption() {
        queue.put("QUALITY", "0");
        queue.put("LEVEL", "1");
        edit.preview("3");
        edit.commit("0", queue, () -> fail("Unexpected save"), () -> {
            assertEquals("2", level());
            assertEquals(Map.of("LEVEL", "0"), queue);
            queue.clear();
        });
        assertEquals(Map.of("QUALITY", "0"), queue);
    }

    @Test
    void returningAfterReloadUsesTheNewComparisonBaseline() {
        queue.put("QUALITY", "0");
        edit.commit("1", queue, () -> fail("Unexpected save"), this::reload);
        assertEquals("1", level());
        edit.preview("0");
        assertEquals("0", level());
        edit.preview("3");
        assertEquals("1", level());
        edit.commit("3", queue, () -> fail("Unexpected save"), this::reload);
        assertEquals("3", level());
        assertEquals("1", options.getOptionValues().getStringValueOrDefault("QUALITY"));
        assertEquals(Map.of("QUALITY", "0"), queue);
    }

    @Test
    void failedReloadRestoresUnrelatedEdits() {
        queue.put("QUALITY", "0");
        assertThrows(IllegalStateException.class, () -> edit.commit("1", queue, () -> fail("Unexpected save"), () -> {
            queue.clear();
            throw new IllegalStateException("Reload failed");
        }));
        assertEquals(Map.of("QUALITY", "0"), queue);
    }

    @Test
    void closingBeforeReleaseSavesLiveValuesAndQueuesCompileChanges() {
        edit.preview("3");
        edit.commit("1", queue, () -> fail("Unexpected save"), null);
        assertEquals("2", level());
        assertEquals(Map.of("LEVEL", "1"), queue);

        var next = new ShaderOptionEdit(options.getRealtimeSettings(), "LEVEL", level());
        next.preview("3");
        next.commit("3", queue, () -> saved.add(level()), null);
        assertEquals(List.of("3"), saved);
        assertEquals(Map.of(), queue);
    }

    @Test
    void cancelRestoresAppliedValueAndKeepsQueuedChanges() {
        queue.put("LEVEL", "1");
        edit.preview("3");
        edit.cancel();
        assertEquals("2", level());
        assertEquals(Map.of("LEVEL", "1"), queue);
    }

    @Test
    void ordinaryOptionsWaitForApply() {
        var ordinary = new ShaderOptionEdit(options.getRealtimeSettings(), "QUALITY", "1");
        ordinary.preview("0");
        ordinary.commit("0", queue, () -> fail("Unexpected save"), () -> fail("Unexpected reload"));
        assertEquals("1", options.getOptionValues().getStringValueOrDefault("QUALITY"));
        assertEquals(Map.of("QUALITY", "0"), queue);
    }
}

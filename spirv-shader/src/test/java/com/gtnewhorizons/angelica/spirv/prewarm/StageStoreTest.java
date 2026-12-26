package com.gtnewhorizons.angelica.spirv.prewarm;

import com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.spirv.prewarm.PrewarmCache.Stage;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflection;
import com.gtnewhorizons.angelica.spirv.transform.ShaderTransform.Transformed;
import com.gtnewhorizons.angelica.spirv.transform.TransformOptions;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL20;

import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class StageStoreTest {
    private static final int VERTEX = GL20.GL_VERTEX_SHADER;
    private static final byte[] MODULE = {1, 2, 3, 4};
    private static final Map<String, int[]> DEFAULTS = Map.of("weights", new int[]{1, -2}, "unresolved", new int[0]);

    private static final class IntStore extends StageStore<int[]> {
        IntStore(int version, boolean remapDepth) {
            super("test", version, new TransformOptions(true, remapDepth, true, 16, 8, true,
                SpirvCompiler.Options.vulkanForced460Core()));
        }

        @Override
        protected void writeBindings(DataOutputStream out, int[] bindings) throws IOException {
            ShaderCacheIO.writeInts(out, bindings);
        }

        @Override
        protected int[] readBindings(ByteBuffer in) {
            return ShaderCacheIO.readInts(in);
        }
    }

    private final IntStore store = new IntStore(1, true);

    @Test
    void prewarmedAndCompiledStagesKeepDifferentMetadata() {
        final var stage = new Stage<>(MODULE, StageReflection.EMPTY, new int[]{7}, Set.of("enabled"), DEFAULTS, "source");
        final var read = store.decode(store.encode(stage));
        assertArrayEquals(MODULE, read.spirv());
        assertArrayEquals(stage.bindingMap(), read.bindingMap());
        assertEquals(stage.source(), read.source());
        assertEquals(stage.boolUniforms(), read.boolUniforms());
        assertArrayEquals(DEFAULTS.get("weights"), read.uniformDefaults().get("weights"));
        assertArrayEquals(DEFAULTS.get("unresolved"), read.uniformDefaults().get("unresolved"));
        final var binary = store.decode(store.encode(new Stage<>(MODULE, StageReflection.EMPTY, new int[0], null, null, null)));
        assertNull(binary.source());
        assertEquals(Set.of(), binary.boolUniforms());
        assertEquals(Map.of(), binary.uniformDefaults());
    }

    @Test
    void transformsAndStagesAreIndependentOfSetIterationOrder() {
        final Set<String> forward = new LinkedHashSet<>(List.of("a", "b"));
        final Set<String> reverse = new LinkedHashSet<>(List.of("b", "a"));
        final var a = new Transformed("source", forward, DEFAULTS, reverse);
        final var b = new Transformed("source", reverse, DEFAULTS, forward);
        assertArrayEquals(store.encodeTransform(a), store.encodeTransform(b));
        assertArrayEquals(store.encode(new Stage<>(MODULE, StageReflection.EMPTY, new int[0], forward, DEFAULTS, "source")),
            store.encode(new Stage<>(MODULE, StageReflection.EMPTY, new int[0], reverse, DEFAULTS, "source")));
        assertEquals(store.stageKey(a, VERTEX, false).hex(), store.stageKey(b, VERTEX, false).hex());
        final var read = store.decodeTransform(store.encodeTransform(a));
        assertEquals(a.explicitVsInputs(), read.explicitVsInputs());
        assertEquals(a.boolUniforms(), read.boolUniforms());
        assertArrayEquals(DEFAULTS.get("weights"), read.uniformDefaults().get("weights"));
    }

    @Test
    void invalidLengthsTruncationTrailingBytesAndFormatChangesAreCacheMisses() {
        final var next = new IntStore(2, true);
        final byte[] stage = store.encode(new Stage<>(MODULE, StageReflection.EMPTY, new int[]{1}, Set.of(), DEFAULTS, "source"));
        final byte[] transform = store.encodeTransform(new Transformed("source", Set.of(), DEFAULTS, Set.of("position")));
        assertNull(next.decode(stage));
        assertNull(next.decodeTransform(transform));
        assertNull(store.decode(Arrays.copyOf(stage, stage.length - 1)));
        assertNull(store.decodeTransform(Arrays.copyOf(transform, transform.length - 1)));
        assertNull(store.decode(Arrays.copyOf(stage, stage.length + 1)));
        assertNull(store.decodeTransform(Arrays.copyOf(transform, transform.length + 1)));
        ByteBuffer.wrap(stage).putInt(Integer.BYTES, Integer.MAX_VALUE);
        assertNull(store.decode(stage));
    }

    @Test
    void optionsSeparateEveryLayerAndReflectionDependsOnExplicitLocations() {
        final var source = new Transformed("source", Set.of(), DEFAULTS, Set.of("position"));
        final String stage = store.stageKey(source, VERTEX, false).hex();
        final String prewarm = store.prewarmKey("source", VERTEX, null, null, false).hex();
        final String transform = store.transformKey("source", VERTEX, null, null).hex();
        assertEquals(3, Set.of(stage, prewarm, transform).size());
        for (var other : List.of(new IntStore(1, false), new IntStore(2, true))) {
            assertNotEquals(stage, other.stageKey(source, VERTEX, false).hex());
            assertNotEquals(prewarm, other.prewarmKey("source", VERTEX, null, null, false).hex());
            assertNotEquals(transform, other.transformKey("source", VERTEX, null, null).hex());
        }
        assertNotEquals(stage, store.stageKey("source", VERTEX, false, Set.of()).hex());
        assertNotEquals(stage, store.stageKey(source, GL20.GL_FRAGMENT_SHADER, false).hex());
        final var otherDefaults = new Transformed("source", Set.of("enabled"), Map.of(), source.explicitVsInputs());
        assertEquals(stage, store.stageKey(otherDefaults, VERTEX, false).hex());
    }
}

package net.coderbot.iris.uniforms.custom;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static net.coderbot.iris.gl.uniform.UniformUpdateFrequency.PER_FRAME;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class UniformReadoutTest {
    @Test
    void readsLiveValuesWithoutAdvancingInputsAndRefreshesPrunedDependenciesOnce() {
        var counter = new AtomicInteger();
        var builder = new CustomUniforms.Builder();
        builder.addVariable("int", "twice", "frameNumber * 2", false);
        builder.addVariable("int", "next", "twice + 1", true);
        builder.addVariable("vec3", "tint", "vec3(0.25, 0.5, 0.75)", true);
        var uniforms = builder.build(holder -> holder.uniform1i(PER_FRAME, "frameNumber", counter::incrementAndGet));
        var names = List.of("next", "frameNumber", "twice", "tint", "missing");
        uniforms.update();
        var live = uniforms.readValues(names);
        assertEquals("3", live.get("next"));
        assertEquals("(0.25, 0.5, 0.75)", live.get("tint"));
        assertEquals(live, uniforms.readValues(names));
        assertEquals(1, counter.get());

        uniforms.optimise();
        var pruned = uniforms.readValues(names);
        assertEquals("5", pruned.get("next"));
        assertEquals("2", pruned.get("frameNumber"));
        assertEquals("4", pruned.get("twice"));
        assertNull(pruned.get("missing"));
        assertEquals(2, counter.get());
    }
}

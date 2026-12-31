package net.coderbot.iris.postprocess;

import com.google.common.primitives.Ints;
import net.coderbot.iris.gl.blending.BlendModeOverride;
import net.coderbot.iris.gl.blending.BufferBlendOverride;
import net.coderbot.iris.shaderpack.ProgramDirectives;

import java.util.ArrayList;

/** Resolves pack attachment indices to the draw slots of a fullscreen pass. */
public final class FullscreenBlend implements AutoCloseable {
    private final BlendModeOverride global;
    private final BufferBlendOverride[] indexed;

    public FullscreenBlend(ProgramDirectives directives) {
        var overrides = new ArrayList<BufferBlendOverride>();
        for (var rule : directives.getBufferBlendOverrides()) {
            int slot = Ints.indexOf(directives.getDrawBuffers(), rule.getIndex());
            if (slot >= 0) overrides.add(new BufferBlendOverride(slot, rule.getBlendMode()));
        }
        indexed = overrides.toArray(new BufferBlendOverride[0]);
        global = directives.getBlendModeOverride().orElse(indexed.length == 0 ? null : BlendModeOverride.OFF);
    }

    public void apply() {
        if (global == null) {
            BlendModeOverride.restore();
            return;
        }
        global.apply();
        for (var override : indexed) override.apply();
    }

    @Override
    public void close() {
        if (global != null) BlendModeOverride.restore();
    }
}

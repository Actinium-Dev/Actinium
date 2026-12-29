package net.coderbot.iris.gl.state;

import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import org.lwjgl.opengl.GL40;

/** Preserves the caller's patch size while a shader consumes the triangulated index stream. */
public final class TessellationState {
    private final boolean enabled;
    private int previousVertices;

    public TessellationState(boolean enabled) {
        this.enabled = enabled;
    }

    public int mode(int original) {
        return enabled ? GL40.GL_PATCHES : original;
    }

    public void setup() {
        if (!enabled || previousVertices != 0) return;
        previousVertices = GLSMQueries.glGetInteger(GL40.GL_PATCH_VERTICES);
        GLSMDraws.glPatchParameteri(GL40.GL_PATCH_VERTICES, 3);
    }

    public void restore() {
        if (previousVertices == 0) return;
        GLSMDraws.glPatchParameteri(GL40.GL_PATCH_VERTICES, previousVertices);
        previousVertices = 0;
    }
}

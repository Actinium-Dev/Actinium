package net.coderbot.iris.gl.program;

import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import net.coderbot.iris.gl.GlResource;
import net.coderbot.iris.gl.blending.DepthColorStorage;
import org.jetbrains.annotations.Nullable;

/** Only a completed pipeline may retain linked programs for the next load. */
public abstract class LinkedProgram extends GlResource {
    @Nullable private RetainedPrograms.Sources sources;

    LinkedProgram(int program, @Nullable RetainedPrograms.Sources sources) {
        super(program);
        this.sources = sources;
    }

    /** Delete this link immediately without flushing other worlds' reusable links. */
    public final void discard() {
        sources = null;
        destroy();
    }

    @Override
    public final void destroyInternal() {
        int id = getGlId();
        DepthColorStorage.unregisterOwnedProgram(id);
        if (sources != null) RetainedPrograms.retain(sources, id);
        else GLSMPrograms.glDeleteProgram(id);
    }
}

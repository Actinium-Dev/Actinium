package com.gtnewhorizons.angelica.glsm.ffp;

import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import org.lwjgl.opengl.GL11;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memPutFloat;

/** Extends the unchanged template prefix with an instance-local atlas rectangle. */
public final class TemplateAtlasInstancedAttribs {
    public static final int LOC_RECT = 15;
    public static final int OFFSET_RECT = InstancedAttribs.STRIDE;
    public static final int STRIDE = OFFSET_RECT + 4 * Float.BYTES;

    private TemplateAtlasInstancedAttribs() {}

    /** Points the current VAO at one atlas-template record. */
    public static void pointInstanceAttribs(long base) {
        InstancedAttribs.pointTemplate(base, STRIDE);
        GLSMVertexInput.glVertexAttribPointer(LOC_RECT, 4, GL11.GL_FLOAT, false, STRIDE, base + OFFSET_RECT);
    }

    /** Appends the normalized origin and positive span to an existing template record. */
    public static void writeRect(long pointer, float u, float v, float width, float height) {
        memPutFloat(pointer + OFFSET_RECT, u);
        memPutFloat(pointer + OFFSET_RECT + 4, v);
        memPutFloat(pointer + OFFSET_RECT + 8, width);
        memPutFloat(pointer + OFFSET_RECT + 12, height);
    }

    /** Enables all instance attributes when a template VAO adopts this variant. */
    public static void enableInstanceArrays() {
        InstancedAttribs.enableHeadArrays();
        InstancedAttribs.enableInstanced(LOC_RECT);
    }
}

package com.gtnewhorizons.angelica.glsm.ffp;

import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import org.lwjgl.opengl.GL11;

import java.nio.ByteBuffer;

/** A receiver rectangle and its material, expanded into four shadow vertices by the GPU. */
public final class ShadowInstancedAttribs {
    public static final int STRIDE = 56;
    public static final int LOC_ORIGIN = InstancedAttribs.LOC_ROW0;
    public static final int LOC_SPAN = InstancedAttribs.LOC_ROW1;
    public static final int LOC_UV = InstancedAttribs.LOC_ROW2;
    public static final int OFFSET_ORIGIN = 0;
    public static final int OFFSET_SPAN = 12;
    public static final int OFFSET_UV = 20;
    public static final int OFFSET_COLOR = 36;
    public static final int OFFSET_LIGHTMAP = 40;
    public static final int OFFSET_ENTITY = 44;
    public static final int OFFSET_OVERLAY = 52;

    /** Writes one projected receiver, retaining vanilla's independently narrowed rectangle bounds. */
    public static void put(ByteBuffer data, int index, float minX, float y, float minZ, float maxX,
                           float maxZ, float u0, float v0, float u1, float v1, int color, int light,
                           long entityInfo, int overlay) {
        final int base = index * STRIDE;
        data.putFloat(base + OFFSET_ORIGIN, minX);
        data.putFloat(base + OFFSET_ORIGIN + 4, y);
        data.putFloat(base + OFFSET_ORIGIN + 8, minZ);
        data.putFloat(base + OFFSET_SPAN, maxX - minX);
        data.putFloat(base + OFFSET_SPAN + 4, maxZ - minZ);
        data.putFloat(base + OFFSET_UV, u0);
        data.putFloat(base + OFFSET_UV + 4, v0);
        data.putFloat(base + OFFSET_UV + 8, u1);
        data.putFloat(base + OFFSET_UV + 12, v1);
        data.putInt(base + OFFSET_COLOR, color);
        data.putInt(base + OFFSET_LIGHTMAP, light);
        data.putLong(base + OFFSET_ENTITY, entityInfo);
        data.putInt(base + OFFSET_OVERLAY, overlay);
    }

    /** Points the current VAO at a range of the backend's instance buffer. */
    public static void pointInstanceAttribs(long base) {
        GLSMVertexInput.glVertexAttribPointer(LOC_ORIGIN, 3, GL11.GL_FLOAT, false, STRIDE, base + OFFSET_ORIGIN);
        GLSMVertexInput.glVertexAttribPointer(LOC_SPAN, 2, GL11.GL_FLOAT, false, STRIDE, base + OFFSET_SPAN);
        GLSMVertexInput.glVertexAttribPointer(LOC_UV, 4, GL11.GL_FLOAT, false, STRIDE, base + OFFSET_UV);
        GLSMVertexInput.glVertexAttribPointer(InstancedAttribs.LOC_COLOR, 4, GL11.GL_UNSIGNED_BYTE, true, STRIDE, base + OFFSET_COLOR);
        GLSMVertexInput.glVertexAttribPointer(InstancedAttribs.LOC_LIGHTMAP, 2, GL11.GL_UNSIGNED_SHORT, false, STRIDE, base + OFFSET_LIGHTMAP);
        InstancedAttribs.pointEntityIds(InstancedAttribs.LOC_ENTITY, STRIDE, base + OFFSET_ENTITY);
        GLSMVertexInput.glVertexAttribPointer(InstancedAttribs.LOC_OVERLAY, 4, GL11.GL_UNSIGNED_BYTE, true, STRIDE, base + OFFSET_OVERLAY);
    }

    static void enableInstanceArrays() {
        for (int location = LOC_ORIGIN; location <= InstancedAttribs.LOC_ENTITY; location++) {
            InstancedAttribs.enableInstanced(location);
        }
    }

    private ShadowInstancedAttribs() {}
}

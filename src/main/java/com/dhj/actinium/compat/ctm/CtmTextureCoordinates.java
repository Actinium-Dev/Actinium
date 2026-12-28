package com.dhj.actinium.compat.ctm;

import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.client.renderer.vertex.VertexFormatElement;

import java.util.List;

/** Separates sprite UVs from other channels grouped under the same usage by CTM's quad builder. */
public final class CtmTextureCoordinates {
    private CtmTextureCoordinates() { }

    /** Returns the four UV0 rows, leaving the builder's original data available for rebaking. */
    public static List<float[]> spriteRows(VertexFormat format, List<float[]> rows) {
        if (rows.size() <= 4) return rows;

        int channels = 0;
        int primary = -1;
        for (int i = 0; i < format.getElementCount(); i++) {
            VertexFormatElement element = format.getElement(i);
            if (element.getUsage() != VertexFormatElement.EnumUsage.UV) continue;
            if (element.getIndex() == 0) {
                if (primary >= 0) return rows;
                primary = channels;
            }
            channels++;
        }
        if (primary < 0 || rows.size() != 4 * channels) return rows;
        return List.of(rows.get(primary), rows.get(primary + channels),
                rows.get(primary + 2 * channels), rows.get(primary + 3 * channels));
    }
}

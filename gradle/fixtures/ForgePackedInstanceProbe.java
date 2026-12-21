package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.ffp.InstancedAttribs;
import dhj.embeddedt.embeddium.impl.shadow.joml.Matrix4f;

import java.nio.ByteBuffer;

/** Exercises entity records against the distributed jar with only LWJGL 2 on the classpath. */
public final class ForgePackedInstanceProbe {
    public static void main(String[] args) {
        PackedInstanceRecords records = new PackedInstanceRecords();
        Matrix4f pose = new Matrix4f();
        ByteBuffer copy = MemoryUtilities.memAlloc(InstancedAttribs.STRIDE);
        try {
            records.addTemplate(0, pose, 0, 0, 0, 1L);
            int last = records.capacity() / InstancedAttribs.STRIDE;
            for (int i = 1; i <= last; i++) {
                records.addTemplate(i, pose, 0, 0, 0, i + 1L);
            }
            for (int i : new int[] {0, last}) {
                records.copyTemplateHead(MemoryUtilities.memAddress(copy), i);
                if (copy.getLong(InstancedAttribs.OFFSET_ENTITY) != i + 1L) {
                    throw new AssertionError("Entity ID lost after growing packed records at index " + i);
                }
            }
        } finally {
            MemoryUtilities.memFree(copy);
            records.delete();
        }
    }
}

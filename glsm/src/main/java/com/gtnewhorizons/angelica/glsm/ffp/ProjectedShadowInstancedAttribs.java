package com.gtnewhorizons.angelica.glsm.ffp;

import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import org.lwjgl.opengl.GL11;

import java.nio.ByteBuffer;

/** Stores sampled receivers and one shared set of projection parameters per entity. */
public final class ProjectedShadowInstancedAttribs {
    /** Bytes occupied by one sampled receiver. */
    public static final int STRIDE = 32;
    /** Bytes shared by all receivers belonging to one entity. */
    public static final int ENTITY_STRIDE = 48;
    /** Storage slot reserved for the shared entity projection records. */
    public static final int STORAGE_BINDING = 6;
    /** Attribute containing receiver minimum coordinates and maximum X. */
    public static final int LOC_RECEIVER0 = InstancedAttribs.LOC_ROW0;
    /** Attribute containing maximum Z, unshifted block height and sampled brightness. */
    public static final int LOC_RECEIVER1 = InstancedAttribs.LOC_ROW1;
    /** Attribute selecting the entity record relative to the current storage base. */
    public static final int LOC_ENTITY_INDEX = InstancedAttribs.LOC_ROW2;

    private ProjectedShadowInstancedAttribs() {}

    /** Stores bounds relative to the entity's integer world anchor. */
    public static void putReceiver(ByteBuffer data, int index, float minX, float minY, float minZ,
                                   float maxX, float maxZ, float blockY, float brightness, int entity) {
        final int offset = index * STRIDE;
        data.putFloat(offset, minX).putFloat(offset + 4, minY).putFloat(offset + 8, minZ);
        data.putFloat(offset + 12, maxX).putFloat(offset + 16, maxZ);
        data.putFloat(offset + 20, blockY).putFloat(offset + 24, brightness).putInt(offset + 28, entity);
    }

    /** Stores projection inputs without projecting a receiver or calculating its UV and opacity. */
    public static void putEntity(ByteBuffer data, int index, float x, float y, float z, float size,
                                 float fractionX, float fractionY, float fractionZ, float alpha,
                                 int light, long ids, int overlay) {
        final int offset = index * ENTITY_STRIDE;
        data.putFloat(offset, x).putFloat(offset + 4, y).putFloat(offset + 8, z).putFloat(offset + 12, size);
        data.putFloat(offset + 16, fractionX).putFloat(offset + 20, fractionY)
            .putFloat(offset + 24, fractionZ).putFloat(offset + 28, alpha);
        data.putInt(offset + 32, light).putLong(offset + 36, ids).putInt(offset + 44, overlay);
    }

    /** Points the current VAO at sampled receiver records. */
    public static void pointInstanceAttribs(long offset) {
        GLSMVertexInput.glVertexAttribPointer(LOC_RECEIVER0, 4, GL11.GL_FLOAT, false, STRIDE, offset);
        GLSMVertexInput.glVertexAttribPointer(LOC_RECEIVER1, 3, GL11.GL_FLOAT, false, STRIDE, offset + 16);
        GLSMVertexInput.glVertexAttribIPointer(LOC_ENTITY_INDEX, 1, GL11.GL_UNSIGNED_INT, STRIDE, offset + 28);
    }

    static void enableInstanceArrays() {
        InstancedAttribs.enableInstanced(LOC_RECEIVER0);
        InstancedAttribs.enableInstanced(LOC_RECEIVER1);
        InstancedAttribs.enableInstanced(LOC_ENTITY_INDEX);
    }
}

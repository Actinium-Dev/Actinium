package com.gtnewhorizons.angelica.rendering;

import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormatElement.Usage;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.coderbot.iris.gl.shader.ProgramCreator;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VertexAttributeLayoutTest {

    private static final int MAX_VERTEX_ATTRIBS = 16;

    private final Int2ObjectMap<String> claimed = new Int2ObjectOpenHashMap<>();

    private void claim(int location, String owner) {
        assertTrue(
            location >= 0 && location < MAX_VERTEX_ATTRIBS,
            owner + " uses location " + location + ", outside 0.." + (MAX_VERTEX_ATTRIBS - 1));
        final String previous = claimed.put(location, owner);
        assertNull(previous, "location " + location + " claimed by both " + previous + " and " + owner);
    }

    private static int[] supportedIndices(Usage usage) {
        return switch (usage) {
            case SECONDARY_UV -> new int[] { 1, 2, 3 };
            case PADDING, GENERIC -> new int[0];
            default -> new int[] { 0 };
        };
    }

    @Test
    void reservedAttributeLocationsDoNotOverlap() {
        for (Usage usage : Usage.values()) {
            for (int index : supportedIndices(usage)) {
                claim(usage.getAttributeLocation(index), usage.name() + "[index " + index + "]");
            }
        }

        claim(ProgramCreator.MC_ENTITY, "ProgramCreator.MC_ENTITY");
        claim(ProgramCreator.MC_MID_TEX_COORD, "ProgramCreator.MC_MID_TEX_COORD");
        claim(ProgramCreator.AT_TANGENT, "ProgramCreator.AT_TANGENT");
        claim(ProgramCreator.AT_MIDBLOCK, "ProgramCreator.AT_MIDBLOCK");
    }

    @Test
    void uvAttributeLocationMatchesUsageLookup() {
        assertEquals(Usage.PRIMARY_UV.getAttributeLocation(0), Usage.uvAttributeLocation(0));
        for (int unit = 1; unit <= 3; unit++) {
            assertEquals(Usage.SECONDARY_UV.getAttributeLocation(unit), Usage.uvAttributeLocation(unit));
        }
    }
}

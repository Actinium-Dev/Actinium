package net.coderbot.iris.pipeline;

import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ClearPassInformationTest {
    @Test
    void fogColorAndExplicitBlackRemainDistinctInBothComparisonDirections() {
        var fog = new ClearPassInformation(null, 640, 480);
        var black = new ClearPassInformation(new Vector4f(0.0f), 640, 480);

        assertNotEquals(black, fog);
        assertNotEquals(fog, black);
        assertEquals(fog, new ClearPassInformation(null, 640, 480));
    }

    @Test
    void lookupGroupsEqualColorsOnlyAtTheSameDimensions() {
        var groups = new Object2ObjectOpenHashMap<ClearPassInformation, String>();
        var white = new Vector4f(1.0f);
        groups.put(new ClearPassInformation(null, 640, 480), "fog");
        groups.put(new ClearPassInformation(white, 640, 480), "white");

        assertEquals("fog", groups.get(new ClearPassInformation(null, 640, 480)));
        assertEquals("white", groups.get(new ClearPassInformation(new Vector4f(white), 640, 480)));
        assertNull(groups.get(new ClearPassInformation(new Vector4f(0.0f), 640, 480)));
        assertNull(groups.get(new ClearPassInformation(white, 320, 480)));
        assertNull(groups.get(new ClearPassInformation(white, 640, 240)));
    }
}

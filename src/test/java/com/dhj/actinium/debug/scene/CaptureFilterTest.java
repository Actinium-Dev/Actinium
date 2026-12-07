package com.dhj.actinium.debug.scene;

import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureFilter;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderSubject;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CaptureFilterTest {
    @Test void filtersMatchAllFieldsAndNormalizeNumbers() {
        CaptureFilter filter = CaptureFilter.parse(RenderSubject.Kind.ENTITY, " id=007 ; type=minecraft:pig " );
        assertTrue(filter.matches(new RenderSubject(RenderSubject.Kind.ENTITY, Map.of("id", "7", "type", "minecraft:pig"))));
        assertFalse(filter.matches(new RenderSubject(RenderSubject.Kind.ENTITY, Map.of("id", "7", "type", "minecraft:cow"))));
        assertFalse(filter.matches(new RenderSubject(RenderSubject.Kind.RESOURCE, Map.of("id", "7", "type", "minecraft:pig"))));
        assertTrue(CaptureFilter.parse(RenderSubject.Kind.ANY, "").matches(new RenderSubject(RenderSubject.Kind.PASS, Map.of("name", "shadow"))));
    }

    @Test void rejectsAmbiguousAndUnsupportedFilters() {
        for (String expression : new String[] { "id", "id=", "id=1;", "id=1;id=2", "id=abc", "missing=1" }) {
            assertThrows(IllegalArgumentException.class, () -> CaptureFilter.parse(RenderSubject.Kind.ENTITY, expression));
        }
        assertThrows(IllegalArgumentException.class, () -> CaptureFilter.parse(RenderSubject.Kind.ANY, "id=1"));
    }

    @Test void subjectsAndFiltersRetainCopies() {
        Map<String, String> fields = new HashMap<>(Map.of("id", "7"));
        RenderSubject subject = new RenderSubject(RenderSubject.Kind.ENTITY, fields);
        CaptureFilter filter = new CaptureFilter(RenderSubject.Kind.ENTITY, fields);
        fields.put("id", "8");
        assertTrue(filter.matches(subject));
        assertFalse(filter.matches(new RenderSubject(RenderSubject.Kind.ENTITY, fields)));
        assertThrows(UnsupportedOperationException.class, () -> subject.attributes().put("id", "9"));
    }
}

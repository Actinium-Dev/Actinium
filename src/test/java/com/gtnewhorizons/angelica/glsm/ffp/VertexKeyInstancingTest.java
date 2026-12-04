package com.gtnewhorizons.angelica.glsm.ffp;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VertexKeyInstancingTest {
    @Test
    void everyLayoutRoundTripsWithoutChangingClipOrOtherPackedState() {
        for (long original : new long[] {0L, -1L, 0x0123456789ABCDEFL}) {
            final long baseline = VertexKey.withInstancing(original, Instancing.NONE);
            final VertexKey state = VertexKey.fromPacked(baseline);
            final Set<Long> variants = new HashSet<>();
            for (Instancing kind : Instancing.VALUES) {
                final long encoded = VertexKey.withInstancing(baseline, kind);
                final VertexKey key = VertexKey.fromPacked(encoded);
                assertEquals(kind, key.instancing());
                assertEquals(state.clipEmulated(), key.clipEmulated());
                assertEquals(baseline, VertexKey.withInstancing(encoded, Instancing.NONE));
                assertTrue(variants.add(encoded));
            }
        }
    }
}

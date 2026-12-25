package com.gtnewhorizons.angelica.glsm.shader;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ShaderCacheIOTest {
    private static byte[] encode(Map<String, int[]> defaults) throws IOException {
        final var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            ShaderCacheIO.writeIntsByName(out, defaults);
        }
        return bytes.toByteArray();
    }

    @Test
    void defaultsRoundTripInStableOrderWithUnresolvedAndZeroValues() throws IOException {
        final var defaults = new LinkedHashMap<String, int[]>();
        defaults.put("unresolved", new int[0]);
        defaults.put("offset", new int[] {Float.floatToRawIntBits(-0f), Float.floatToRawIntBits(0.25f)});
        defaults.put("enabled", new int[] {0});
        final byte[] encoded = encode(defaults);
        final var decoded = ShaderCacheIO.readIntsByName(ByteBuffer.wrap(encoded));
        assertEquals(defaults.keySet(), decoded.keySet());
        defaults.forEach((name, words) -> assertArrayEquals(words, decoded.get(name)));
        defaults.put("unresolved", defaults.remove("unresolved"));
        assertArrayEquals(encoded, encode(defaults));
    }

    @Test
    void rejectsTruncatedComponents() throws IOException {
        final var data = ByteBuffer.wrap(encode(Map.of("pair", new int[] {1, 2})));
        data.limit(data.limit() - 1);
        assertThrows(BufferUnderflowException.class, () -> ShaderCacheIO.readIntsByName(data));
    }
}

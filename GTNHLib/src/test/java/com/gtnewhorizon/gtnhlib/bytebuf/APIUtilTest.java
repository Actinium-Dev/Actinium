package com.gtnewhorizon.gtnhlib.bytebuf;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class APIUtilTest {
    @Test
    void missingTokensIgnorePrimitiveDefaultReturnValue() {
        Int2ObjectOpenHashMap<String> target = new Int2ObjectOpenHashMap<>();
        target.defaultReturnValue("missing");

        Map<Integer, String> result = APIUtil.apiClassTokens(null, target, Tokens.class);

        assertSame(target, result);
        assertEquals("TOKEN", result.get(Tokens.TOKEN));
        assertEquals("missing", target.defaultReturnValue());
    }

    @Test
    void existingAliasEqualToDefaultReturnValueIsRetained() {
        Int2ObjectOpenHashMap<String> target = new Int2ObjectOpenHashMap<>();
        target.defaultReturnValue("alias");
        target.put(Tokens.TOKEN, "alias");

        APIUtil.apiClassTokens(null, target, Tokens.class);

        assertEquals("alias|TOKEN", target.get(Tokens.TOKEN));
    }

    public static final class Tokens {
        public static final int TOKEN = 17;
    }
}

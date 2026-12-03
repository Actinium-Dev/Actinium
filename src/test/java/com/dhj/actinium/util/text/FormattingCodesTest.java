package com.dhj.actinium.util.text;

import org.junit.jupiter.api.Test;

import java.util.Random;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class FormattingCodesTest {
    private static final Pattern VANILLA = Pattern.compile("(?i)\u00a7[0-9A-FK-OR]");

    @Test
    void preservesNullAndUnformattedInputReferences() {
        assertNull(FormattingCodes.strip(null));
        for (String input : new String[] {"", "Dinnerbone", "Grumm", "\u722c\u884c\u8005", "trailing\u00a7",
            "\u00a7", "\u00a7\u00a7", "before\u00a7xafter", "\ud83d\ude00\u00a7z", "\u00a7\u212a", "\u00a7\u017f"}) {
            assertSame(input, FormattingCodes.strip(input));
        }
    }

    @Test
    void matchesVanillaForEveryUtf16CodeUnitAfterASectionSign() {
        for (int code = Character.MIN_VALUE; code <= Character.MAX_VALUE; code++) {
            final String input = "prefix\u00a7" + (char) code + "suffix";
            assertEquals(vanilla(input), FormattingCodes.strip(input), "code unit " + code);
        }
    }

    @Test
    void preservesVanillaOrderForAdjacentAndOverlappingCandidates() {
        for (String input : new String[] {"\u00a7aDinnerbone\u00a7r", "\u00a7K\u00a7LGrumm\u00a7R", "\u00a7\u00a7a",
            "\u00a7\u00a7\u00a7a", "\u00a7a\u00a7b", "\u00a7a\u00a7\u00a7b\u00a7", "\u00a7x\u00a7A\u00a7y",
            "\u00a7a\ud83d\ude00\u00a7F\u722c\u884c\u8005\u00a7r", "\u00a7\ud83d\ude00\u00a7r"}) {
            assertEquals(vanilla(input), FormattingCodes.strip(input));
        }
    }

    @Test
    void matchesVanillaForMixedUnicodeAndFormattingRuns() {
        final Random random = new Random(0x1122);
        for (int sample = 0; sample < 4000; sample++) {
            final int length = random.nextInt(256);
            final StringBuilder input = new StringBuilder(length);
            for (int i = 0; i < length; i++) {
                input.append(switch (random.nextInt(4)) {
                    case 0 -> '\u00a7';
                    case 1 -> (char) ('0' + random.nextInt('z' - '0' + 1));
                    default -> (char) random.nextInt(Character.MAX_VALUE + 1);
                });
            }
            final String text = input.toString();
            assertEquals(vanilla(text), FormattingCodes.strip(text), "sample " + sample);
        }
    }

    @Test
    void handlesLongPlainPrefixesAndDenseFormattingWithoutChangingOtherCharacters() {
        final String input = "plain\u00a7x".repeat(8192) + "\u00a7a\u00a7L\u00a7r\u00a7\u00a7F".repeat(8192) + "tail\u00a7";
        assertEquals(vanilla(input), FormattingCodes.strip(input));
    }

    private static String vanilla(String text) {
        return VANILLA.matcher(text).replaceAll("");
    }
}

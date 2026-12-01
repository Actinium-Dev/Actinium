package com.dhj.actinium.util.text;

import javax.annotation.Nullable;

/** Removes vanilla formatting pairs without allocating for unformatted text. */
public final class FormattingCodes {
    private FormattingCodes() {}

    /** Compares the stripped characters directly, without creating a temporary string. */
    public static boolean equalsStripped(@Nullable String text, String expected) {
        if (text == null) return false;
        int matched = 0;
        for (int i = 0; i < text.length(); i++) {
            final char character = text.charAt(i);
            if (character == '\u00a7' && i + 1 < text.length() && isCode(text.charAt(i + 1))) {
                i++;
                continue;
            }
            if (matched == expected.length() || character != expected.charAt(matched++)) return false;
        }
        return matched == expected.length();
    }

    /** Strips ASCII formatting codes while retaining unrecognized or incomplete section-sign pairs. */
    @Nullable
    public static String strip(@Nullable String text) {
        if (text == null) return null;
        final int length = text.length();
        int index = text.indexOf('\u00a7');
        while (index >= 0 && index + 1 < length && !isCode(text.charAt(index + 1))) {
            index = text.indexOf('\u00a7', index + 1);
        }
        if (index < 0 || index + 1 >= length) return text;

        final StringBuilder result = new StringBuilder(length - 2);
        result.append(text, 0, index);
        int copiedThrough = index + 2;
        index = text.indexOf('\u00a7', copiedThrough);
        while (index >= 0 && index + 1 < length) {
            if (isCode(text.charAt(index + 1))) {
                result.append(text, copiedThrough, index);
                copiedThrough = index + 2;
                index = text.indexOf('\u00a7', copiedThrough);
            } else {
                index = text.indexOf('\u00a7', index + 1);
            }
        }
        return result.append(text, copiedThrough, length).toString();
    }

    private static boolean isCode(char code) {
        if (code >= '0' && code <= '9') return true;
        final int lower = code | 0x20;
        return lower >= 'a' && lower <= 'f' || lower >= 'k' && lower <= 'o' || lower == 'r';
    }
}

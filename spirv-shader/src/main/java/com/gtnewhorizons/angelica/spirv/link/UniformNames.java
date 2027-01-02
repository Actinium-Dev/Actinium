package com.gtnewhorizons.angelica.spirv.link;

public final class UniformNames {

    private UniformNames() {}

    /** An indexed field such as lights[1].enabled shares its declared type with all elements. */
    public static String declaration(String name) {
        int bracket = name.indexOf('[');
        if (bracket < 0) return name;
        StringBuilder result = new StringBuilder(name.length());
        int start = 0;
        while (bracket >= 0) {
            result.append(name, start, bracket);
            int closing = name.indexOf(']', bracket);
            if (closing < 0) throw new IllegalArgumentException("Malformed reflected uniform name " + name);
            start = closing + 1;
            bracket = name.indexOf('[', start);
        }
        return result.append(name, start, name.length()).toString();
    }

    public static int arrayIndex(String name) {
        final int len = name.length();
        if (len == 0 || name.charAt(len - 1) != ']') return -1;
        int i = len - 1;
        while (i > 0 && isDigit(name.charAt(i - 1))) i--;
        if (i <= 1 || i == len - 1 || name.charAt(i - 1) != '[') return -1;
        if (name.charAt(i) == '0' && i + 1 != len - 1) return -1;
        long index = 0;
        for (int c = i; c < len - 1; c++) {
            index = index * 10 + (name.charAt(c) - '0');
            if (index > Integer.MAX_VALUE) return -1;
        }
        return (int) index;
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }
}

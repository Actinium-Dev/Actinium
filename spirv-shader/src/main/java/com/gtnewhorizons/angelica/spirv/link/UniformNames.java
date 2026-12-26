package com.gtnewhorizons.angelica.spirv.link;

public final class UniformNames {

    private UniformNames() {}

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

    public static String withoutIndices(String name) {
        if (name.indexOf('[') < 0) return name;
        final StringBuilder out = new StringBuilder(name);
        for (int open = out.indexOf("["); open >= 0; open = out.indexOf("[", open)) {
            final int close = out.indexOf("]", open);
            if (close < 0) throw new IllegalArgumentException("Unclosed array index in uniform " + name);
            out.delete(open, close + 1);
        }
        return out.toString();
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }
}
